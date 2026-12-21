package com.wendify.rewatch.actor;

import com.mojang.authlib.GameProfile;
import com.wendify.rewatch.ReWatch;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.wendify.rewatch.timeline.Actor;
import com.wendify.rewatch.timeline.GaitCycle;
import com.wendify.rewatch.timeline.Pose;
import com.wendify.rewatch.timeline.MoveBlend;
import com.wendify.rewatch.timeline.PuppetSpec;
import com.wendify.rewatch.timeline.Timeline;
import com.wendify.rewatch.timeline.TrackKey;
import com.wendify.rewatch.timeline.Xform;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Keeps the timeline's puppet actors in the client level as real entities (so everything that finds entities by
 * UUID or id works on them) and places them every frame from their Move lane. Idempotent: a seek that clears the
 * world, a dimension change that makes a new level, or a recorded entity taking a puppet's id are all repaired on the
 * next frame. Puppet ticks are cancelled, so nothing but this class moves them.
 */
@EventBusSubscriber(modid = ReWatch.MOD_ID, value = Dist.CLIENT)
public final class PuppetDirector {
    /** One puppet entity, by actor UUID. */
    private static final class Puppet {
        final UUID uuid;
        Entity entity;
        ClientLevel level;
        int block = -1;
        String type;
        @Nullable
        String appearance;
        Map<String, String> gear = Map.of();
        @Nullable
        Boolean baby;
        @Nullable
        String name;
        boolean showName;
        /** Walk phase: running sum of the per-tick walk speed from {@link #walkStartTick} (index = ticks since). */
        double[] walkSum = new double[0];
        int walkFilled;
        long walkStartTick;
        int walkSignature;
        PuppetSpec.Gait walkGait = PuppetSpec.Gait.AUTO;

        Puppet(UUID uuid) {
            this.uuid = uuid;
        }
    }

    private static final Map<UUID, Puppet> PUPPETS = new HashMap<>();
    /** Ids of live puppet entities, for the tick and name tag events (no map walk there). */
    private static final Map<Integer, Puppet> BY_ID = new HashMap<>();
    /** This frame's run look per puppet entity id: {lean degrees, extra arm swing}; only puppets that show one. */
    private static final Map<Integer, float[]> GAIT = new HashMap<>();

    private PuppetDirector() {
    }

    /**
     * Makes the level's puppets match the timeline at a replay time: creates missing ones, removes those whose actor
     * is gone (or lives in another dimension), and places every one. Call once per rendered frame before poses are
     * resolved. A null timeline (or the edits toggle off) removes every puppet.
     */
    public static void sync(@Nullable ClientLevel level, @Nullable Timeline timeline, double replayMs) {
        GAIT.clear();
        if (level == null || timeline == null || !ActorDirector.showEdits) {
            clear();
            return;
        }
        String dimension = level.dimension().location().toString();
        Set<UUID> wanted = new HashSet<>();
        for (Actor a : timeline.actors()) {
            if (a.kind != Actor.Kind.PUPPET || a.puppet == null || !dimension.equals(a.puppet.dimension())) {
                continue;
            }
            wanted.add(a.entity);
            Puppet p = PUPPETS.computeIfAbsent(a.entity, Puppet::new);
            try {
                if (!ensure(p, a, level, replayMs)) {
                    continue;
                }
                drive(p, a, replayMs);
            } catch (RuntimeException e) {
                ReWatch.LOGGER.warn("Puppet {} failed", a.name, e);
                remove(p);
                PUPPETS.remove(a.entity);
            }
        }
        for (Iterator<Map.Entry<UUID, Puppet>> it = PUPPETS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Puppet> e = it.next();
            if (!wanted.contains(e.getKey())) {
                remove(e.getValue());
                it.remove();
            }
        }
    }

    /** Removes every puppet from its level (replay closed, logout, edits turned off). */
    public static void clear() {
        if (PUPPETS.isEmpty()) {
            return;
        }
        for (Puppet p : PUPPETS.values()) {
            remove(p);
        }
        PUPPETS.clear();
        BY_ID.clear();
        GAIT.clear();
    }

    /** The puppet entity of an actor, if it is in the level now. */
    @Nullable
    public static Entity entityOf(UUID actorEntity) {
        Puppet p = PUPPETS.get(actorEntity);
        return p != null && alive(p) ? p.entity : null;
    }

    // ------------------------------------------------------------------ create / remove

    private static boolean alive(Puppet p) {
        return p.entity != null && !p.entity.isRemoved() && p.level != null && p.level.getEntity(p.entity.getId()) == p.entity;
    }

    /** Makes sure the puppet's entity is in this level and of the right type; false if it cannot be made. */
    private static boolean ensure(Puppet p, Actor a, ClientLevel level, double replayMs) {
        PuppetSpec spec = a.puppet;
        boolean ok = alive(p) && p.level == level && spec.type().equals(p.type)
                && Objects.equals(spec.appearance(), p.appearance);
        if (ok) {
            return true;
        }
        remove(p);
        Entity e = create(spec, a, level);
        if (e == null) {
            return false;
        }
        int block = freeBlock(level, p.block >= 0 ? p.block : a.id);
        if (block < 0) {
            ReWatch.LOGGER.warn("No free puppet id for {}", a.name);
            return false;
        }
        e.setId(PuppetIds.idFor(block));
        e.setUUID(a.entity);
        Xform at = MoveBlend.at(a.move().keys(), replayMs);
        Vec3 pos;
        if (at != null) {
            pos = new Vec3(at.x(), at.y(), at.z());
        } else if (p.entity != null) {
            pos = p.entity.position();
        } else {
            pos = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        }
        e.moveTo(pos.x, pos.y, pos.z, at != null ? at.yaw() : 0, at != null ? at.pitch() : 0);
        p.entity = e;
        p.level = level;
        p.block = block;
        p.type = spec.type();
        p.appearance = spec.appearance();
        p.gear = Map.of();
        p.baby = null;
        p.name = null;
        if (spec.appearance() != null) {
            PuppetLook.apply(e, spec.appearance());
        }
        applyGear(p, spec);
        level.addEntity(e);
        if (level.getEntity(e.getId()) != e) {
            // Another mod cancelled the join.
            p.entity = null;
            return false;
        }
        BY_ID.put(e.getId(), p);
        return true;
    }

    @Nullable
    private static Entity create(PuppetSpec spec, Actor a, ClientLevel level) {
        if (spec.isPlayer()) {
            String name = a.name == null || a.name.isBlank() ? "Puppet" : a.name;
            name = name.replaceAll("[^A-Za-z0-9_]", "_");
            if (name.length() > 16) {
                name = name.substring(0, 16);
            }
            PuppetPlayer player = new PuppetPlayer(level, new GameProfile(a.entity, name));
            player.setPuppetSkin(spec.skin());
            return player;
        }
        Optional<EntityType<?>> type = EntityType.byString(spec.type());
        if (type.isEmpty()) {
            return null;
        }
        return type.get().create(level);
    }

    /** A block whose 16 ids are all free in the level and not held by another puppet, starting at the preferred one. */
    private static int freeBlock(ClientLevel level, int preferred) {
        for (int i = 0; i < PuppetIds.BLOCKS; i++) {
            int block = Math.floorMod(preferred + i, PuppetIds.BLOCKS);
            int base = PuppetIds.idFor(block);
            boolean free = true;
            for (int k = 0; k < PuppetIds.BLOCK && free; k++) {
                Puppet holder = BY_ID.get(base + k);
                free = level.getEntity(base + k) == null && (holder == null || !alive(holder));
            }
            if (free) {
                return block;
            }
        }
        return -1;
    }

    private static void remove(Puppet p) {
        if (p.entity != null) {
            BY_ID.remove(p.entity.getId(), p);
            if (p.level != null && p.level.getEntity(p.entity.getId()) == p.entity) {
                p.level.removeEntity(p.entity.getId(), Entity.RemovalReason.DISCARDED);
            }
        }
    }

    // ------------------------------------------------------------------ drive

    private static void drive(Puppet p, Actor a, double replayMs) {
        Entity e = p.entity;
        PuppetSpec spec = a.puppet;
        List<TrackKey<Xform>> keys = a.move().keys();
        Xform at = MoveBlend.at(keys, replayMs);
        if (at != null) {
            place(e, at);
        } else {
            // No Move keys: stay where it was made, with no motion between frames.
            e.xo = e.xOld = e.getX();
            e.yo = e.yOld = e.getY();
            e.zo = e.zOld = e.getZ();
            e.yRotO = e.getYRot();
            e.xRotO = e.getXRot();
        }
        e.tickCount = (int) Math.floor(replayMs / 50.0);
        e.setDeltaMovement(Vec3.ZERO);

        if (e instanceof PuppetPlayer player) {
            player.setPuppetSkin(spec.skin());
        }
        if (!Objects.equals(spec.gear(), p.gear)) {
            if (spec.appearance() != null && !p.gear.isEmpty()) {
                // Slots dropped from the gear go back to the copied look.
                PuppetLook.apply(e, spec.appearance());
            }
            applyGear(p, spec);
        }
        if (e instanceof Mob mob && (p.baby == null || p.baby != spec.baby())) {
            // With a copied look, "not baby" keeps whatever the copied entity was.
            if (spec.baby() || spec.appearance() == null) {
                mob.setBaby(spec.baby());
            }
            p.baby = spec.baby();
        }
        if (!Objects.equals(a.name, p.name) || spec.showName() != p.showName) {
            p.name = a.name;
            p.showName = spec.showName();
            if (!(e instanceof PuppetPlayer)) {
                e.setCustomName(a.name == null || a.name.isEmpty() ? null : Component.literal(a.name));
            }
            e.setCustomNameVisible(spec.showName());
        }
        if (e instanceof LivingEntity living) {
            walk(p, living, keys, replayMs, at != null ? spec.gait() : PuppetSpec.Gait.NONE);
        }
        if (e instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon dragon) {
            DragonPuppetDriver.drive(dragon, keys, replayMs, renderPartial(e));
        }
    }

    private static void place(Entity e, Xform at) {
        e.setPos(at.x(), at.y(), at.z());
        e.xo = e.xOld = at.x();
        e.yo = e.yOld = at.y();
        e.zo = e.zOld = at.z();
        // A dragon's body faces away from its yaw.
        float yaw = e instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon ? DragonPuppetDriver.entityYaw(at.yaw()) : at.yaw();
        e.setYRot(yaw);
        e.yRotO = yaw;
        e.setXRot(at.pitch());
        e.xRotO = at.pitch();
        if (e instanceof LivingEntity living) {
            living.yBodyRot = living.yBodyRotO = at.yaw();
            living.yHeadRot = living.yHeadRotO = at.headYaw();
        } else {
            e.setYHeadRot(at.headYaw());
        }
    }

    private static void applyGear(Puppet p, PuppetSpec spec) {
        p.gear = spec.gear();
        if (!(p.entity instanceof LivingEntity living)) {
            return;
        }
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            String id = spec.gear().get(slot.getName());
            if (id != null) {
                ResourceLocation rl = ResourceLocation.tryParse(id);
                Item item = rl == null ? Items.AIR : BuiltInRegistries.ITEM.get(rl);
                living.setItemSlot(slot, item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item));
            } else if (spec.appearance() == null) {
                living.setItemSlot(slot, ItemStack.EMPTY);
            }
        }
    }

    /**
     * Legs from the speed along the path, through the game's own walk animation (which every vanilla model reads in
     * setupAnim): the phase is the sum of the per-tick phase steps of the gait ({@link GaitCycle#rate}), worked out
     * from the time so it is exact after any seek, and the swing size is {@link GaitCycle#amount} of the speed averaged
     * over a short window, so moves start and stop without a pop. The renderer draws
     * {@code position - speed * (1 - partial)}, so the partial tick it will use is added back. A run also leans the
     * body and swings the arms wider ({@link #gaitRoot}, {@link #gaitParts}).
     */
    private static void walk(Puppet p, LivingEntity e, List<TrackKey<Xform>> keys, double replayMs, PuppetSpec.Gait gait) {
        if (gait == PuppetSpec.Gait.NONE || keys.size() < 2) {
            e.walkAnimation.speedOld = 0;
            e.walkAnimation.speed = 0;
            e.walkAnimation.position = 0;
            return;
        }
        int sig = signature(keys);
        long start = Math.floorDiv(keys.getFirst().timeMs, 50);
        if (sig != p.walkSignature || start != p.walkStartTick || gait != p.walkGait) {
            p.walkSignature = sig;
            p.walkStartTick = start;
            p.walkGait = gait;
            p.walkFilled = 0;
        }
        double ticks = replayMs / 50.0 - start;
        float rate = (float) GaitCycle.rate(gait, GaitCycle.groundSpeed(keys, replayMs));
        double phase;
        if (ticks <= 0) {
            phase = 0;
        } else {
            int whole = (int) Math.min(Math.floor(ticks), 1 << 24);
            fill(p, keys, whole, gait);
            phase = p.walkSum[whole] + (ticks - whole) * rate;
        }
        double smooth = GaitCycle.smoothSpeed(keys, replayMs);
        float amount = (float) GaitCycle.amount(gait, smooth);
        float partial = renderPartial(e);
        e.walkAnimation.speedOld = amount;
        e.walkAnimation.speed = amount;
        e.walkAnimation.position = (float) (phase + amount * (1 - partial));
        double run = GaitCycle.runShow(gait, smooth);
        if (run > 1e-3) {
            GAIT.put(e.getId(), new float[] {(float) (GaitCycle.RUN_LEAN * run), (float) (GaitCycle.RUN_ARMS * run)});
        }
    }

    /** walkSum[n] = sum of the phase steps over the first n ticks after the first key. */
    private static void fill(Puppet p, List<TrackKey<Xform>> keys, int upTo, PuppetSpec.Gait gait) {
        if (p.walkSum.length <= upTo) {
            p.walkSum = Arrays.copyOf(p.walkSum, Math.max(upTo + 1, p.walkSum.length * 2 + 16));
        }
        if (p.walkFilled == 0) {
            p.walkSum[0] = 0;
            p.walkFilled = 1;
        }
        for (int n = p.walkFilled; n <= upTo; n++) {
            double t = (p.walkStartTick + n - 1) * 50.0 + 25.0;
            p.walkSum[n] = p.walkSum[n - 1] + GaitCycle.rate(gait, GaitCycle.groundSpeed(keys, t));
        }
        p.walkFilled = Math.max(p.walkFilled, upTo + 1);
    }

    // ------------------------------------------------------------------ run look (render hooks)

    /** Whether any puppet shows a run look this frame (the render hooks skip everything otherwise). */
    public static boolean hasGait() {
        return !GAIT.isEmpty();
    }

    @Nullable
    private static float[] gaitOf(LivingEntity e, EntityModel<?> model) {
        if (GAIT.isEmpty() || !(model instanceof HumanoidModel<?>)) {
            return null;
        }
        float[] g = GAIT.get(e.getId());
        if (g == null) {
            return null;
        }
        Puppet p = BY_ID.get(e.getId());
        if (p == null || p.entity != e) {
            return null;
        }
        ActorDirector.Resolved r = ActorDirector.get(e);
        // A pose that freezes the walk cycle stops the run look too.
        return r != null && r.pose() != null && r.pose().freeze() ? null : g;
    }

    /** Living renderer, after the body turn and the actor's root pose: a running humanoid leans forward from its feet. */
    public static void gaitRoot(LivingEntity e, EntityModel<?> model, PoseStack poseStack) {
        float[] g = gaitOf(e, model);
        if (g != null && g[0] > 0) {
            poseStack.mulPose(Axis.XP.rotationDegrees(-g[0]));
        }
    }

    /**
     * Living renderer, after setupAnim and before the actor's part poses (so posed bones still win): a running
     * humanoid swings its arms wider and lifts its head against the lean, as additive bones.
     */
    public static void gaitParts(LivingEntity e, EntityModel<?> model) {
        float[] g = gaitOf(e, model);
        if (g == null || !(model instanceof HumanoidModel<?> h)) {
            return;
        }
        double boost = g[1];
        Map<String, Pose.Bone> bones = new LinkedHashMap<>();
        bones.put("right_arm", new Pose.Bone(Math.toDegrees(h.rightArm.xRot) * boost, 0, 0, Pose.Mode.ADDITIVE, 1));
        bones.put("left_arm", new Pose.Bone(Math.toDegrees(h.leftArm.xRot) * boost, 0, 0, Pose.Mode.ADDITIVE, 1));
        bones.put("head", new Pose.Bone(-g[0] * 0.6, 0, 0, Pose.Mode.ADDITIVE, 1));
        Rigs.apply(e, model, bones);
    }

    private static int signature(List<TrackKey<Xform>> keys) {
        int h = keys.size();
        for (TrackKey<Xform> k : keys) {
            h = h * 31 + Long.hashCode(k.timeMs);
            h = h * 31 + Objects.hashCode(k.value);
            h = h * 31 + Objects.hashCode(k.easing);
            h = h * 31 + Arrays.hashCode(k.curve);
        }
        return h;
    }

    /** The partial tick the level renderer will draw this entity at (frozen entities are drawn at 1). */
    private static float renderPartial(Entity e) {
        Minecraft mc = Minecraft.getInstance();
        boolean runsNormally = !e.level().tickRateManager().isEntityFrozen(e);
        return Mth.clamp(mc.getTimer().getGameTimeDeltaPartialTick(runsNormally), 0F, 1F);
    }

    // ------------------------------------------------------------------ events

    @SubscribeEvent
    public static void onEntityTick(EntityTickEvent.Pre event) {
        if (BY_ID.isEmpty() || !PuppetIds.isPuppet(event.getEntity())) {
            return;
        }
        Puppet p = BY_ID.get(event.getEntity().getId());
        if (p != null && p.entity == event.getEntity()) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onNameTag(RenderNameTagEvent event) {
        if (BY_ID.isEmpty()) {
            return;
        }
        Puppet p = BY_ID.get(event.getEntity().getId());
        if (p == null || p.entity != event.getEntity()) {
            return;
        }
        if (p.showName && p.name != null && !p.name.isEmpty()) {
            event.setCanRender(TriState.TRUE);
            event.setContent(Component.literal(p.name));
        } else {
            event.setCanRender(TriState.FALSE);
        }
    }
}
