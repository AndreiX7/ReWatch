package com.wendify.rewatch.actor;

import com.wendify.rewatch.actor.EventScanner.Event;
import com.wendify.rewatch.actor.EventScanner.Kind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * The pure half of {@link EventScanner}: turns a time-ordered sequence of simplified packet facts ({@link Signal}s)
 * into suggested events. No Minecraft classes are touched here, so it is unit tested directly; the packet half
 * ({@link EventScannerPackets}) only translates decoded packets into signals.
 *
 * <p>Directions are Minecraft yaw in degrees (0 = towards +Z / south, 90 = towards -X / west), see {@link Event#yaw()}.
 */
public final class EventScannerCore {
    /** A hurt animation this close to a damage event of the same entity is the same hit. */
    static final long HURT_MERGE_MS = 150;
    /** A motion packet this soon after a damage event is the knockback of that hit. */
    static final long KNOCKBACK_WINDOW_MS = 250;
    /** Horizontal speed (blocks per tick) a knockback must reach to be worth a marker. */
    static final double KNOCKBACK_MIN_SPEED = 0.2;
    /** Swings of the same entity closer than this are one swing (a repeated packet). */
    static final long SWING_DEDUPE_MS = 150;
    /** How long after a damage event a removal of the entity still reads as "it died". */
    static final long REMOVE_DEATH_WINDOW_MS = 250;
    /** How long after a damage event its type still explains a death. */
    static final long DEATH_CAUSE_WINDOW_MS = 2000;
    /** A fall damage event waits this long for the landing position before it settles with what it has. */
    static final long FALL_RESOLVE_MS = 1000;
    /** A landing this long before the fall damage still belongs to it. */
    static final long FALL_LANDED_BEFORE_MS = 300;
    /** Falls of at least this many blocks (or deadly ones) are BIG_FALL. */
    static final double BIG_FALL_BLOCKS = 10;
    /** An arrow that vanishes within this many blocks of a living entity probably hit it. */
    static final double ARROW_NEAR_BLOCKS = 1.5;
    /** ... if it was still flying this recently. */
    static final long ARROW_FLYING_MS = 600;

    private EventScannerCore() {
    }

    // ------------------------------------------------------------------ signals

    /** One fact from the packet stream, already stripped of Minecraft types. */
    public sealed interface Signal permits Reset, Spawn, Move, Teleport, Motion, Damage, HurtAnimation, EntityEvent,
            Remove, Explode, Swing, Killed, Pickup {
    }

    /** Login or respawn: entity ids start over. */
    public record Reset() implements Signal {
    }

    /**
     * An entity appeared. {@code type} is its registry id ("minecraft:arrow"); {@code living} says whether it is a
     * {@code LivingEntity}; {@code data} is the add-entity data field (for projectiles: the owner's id, 0 = none);
     * {@code v*} its starting motion in blocks per tick.
     */
    public record Spawn(int id, UUID uuid, String type, boolean living, int data, double x, double y, double z,
                        double vx, double vy, double vz) implements Signal {
    }

    /** A relative move, in blocks (a rotation-only move is not a signal). */
    public record Move(int id, double dx, double dy, double dz, boolean onGround) implements Signal {
    }

    public record Teleport(int id, double x, double y, double z, boolean onGround) implements Signal {
    }

    /** Motion in blocks per tick. */
    public record Motion(int id, double vx, double vy, double vz) implements Signal {
    }

    /**
     * A damage event. {@code damageType} is the damage type id ("minecraft:arrow"); cause and direct ids are -1 when
     * absent; the source position is only there when the packet carried one.
     */
    public record Damage(int id, String damageType, int causeId, int directId, boolean hasSourcePos, double sx,
                         double sy, double sz) implements Signal {
        public Damage(int id, String damageType, int causeId, int directId) {
            this(id, damageType, causeId, directId, false, 0, 0, 0);
        }
    }

    /** The hurt animation packet; {@code yaw} is relative to the entity's body, so it is only kept as detail. */
    public record HurtAnimation(int id, float yaw) implements Signal {
    }

    /** An entity event (3 = death). */
    public record EntityEvent(int id, byte event) implements Signal {
    }

    public record Remove(int[] ids) implements Signal {
    }

    public record Explode(double x, double y, double z, float power) implements Signal {
    }

    public record Swing(int id, boolean offHand) implements Signal {
    }

    /** The recording player was killed (combat kill packet). */
    public record Killed(int id) implements Signal {
    }

    /** {@code collectorId} picked up {@code itemId} (an item, arrow or orb). */
    public record Pickup(int itemId, int collectorId) implements Signal {
    }

    public record Timed(long timeMs, Signal signal) {
    }

    // ------------------------------------------------------------------ entry points

    /** Runs the whole sequence (which must be in time order) and returns the events sorted by time. */
    public static List<Event> analyse(Iterable<Timed> signals) {
        Analyser a = new Analyser();
        for (Timed t : signals) {
            a.accept(t.timeMs(), t.signal());
        }
        return a.finish();
    }

    static boolean isArrowType(@Nullable String type) {
        return type != null && (type.endsWith(":arrow") || type.endsWith(":spectral_arrow") || type.endsWith(":trident"));
    }

    static boolean isArrowDamage(String damageType) {
        return damageType.endsWith(":arrow") || damageType.endsWith(":trident");
    }

    static boolean isFallDamage(String damageType) {
        return damageType.endsWith(":fall") || damageType.endsWith(":stalagmite");
    }

    /** Yaw (Minecraft convention) of the horizontal vector, or NaN if it has no horizontal length. */
    static float yawOf(double dx, double dz) {
        if (dx * dx + dz * dz < 1.0E-8) {
            return Float.NaN;
        }
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        return yaw < 0 ? yaw + 360f : yaw;
    }

    private static String shortId(String id) {
        return id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
    }

    // ------------------------------------------------------------------ streaming analyser

    /** Feed signals in time order with {@link #accept}, then call {@link #finish} once. */
    public static final class Analyser {
        private final Map<Integer, Tracked> entities = new HashMap<>();
        private final List<Event> events = new ArrayList<>();
        private final List<PendingFall> pendingFalls = new ArrayList<>();
        /** Arrows that a damage event already accounts for, and arrows that were picked up. */
        private final Set<Integer> spentArrows = new HashSet<>();
        private long now;

        public void accept(long timeMs, Signal signal) {
            now = timeMs;
            resolveTimedOutFalls();
            switch (signal) {
                case Reset r -> {
                    settleAllFalls();
                    entities.clear();
                    spentArrows.clear();
                }
                case Spawn s -> onSpawn(s);
                case Move m -> {
                    Tracked e = entities.get(m.id());
                    if (e != null) {
                        e.moveTo(e.x + m.dx(), e.y + m.dy(), e.z + m.dz(), m.onGround(), now);
                        if (m.dx() != 0 || m.dy() != 0 || m.dz() != 0) {
                            e.lastMovingMs = now;
                        }
                        onPositionUpdate(e);
                    }
                }
                case Teleport t -> {
                    Tracked e = entities.get(t.id());
                    if (e != null) {
                        if (Math.abs(t.x() - e.x) + Math.abs(t.y() - e.y) + Math.abs(t.z() - e.z) > 1.0E-6) {
                            e.lastMovingMs = now;
                        }
                        e.moveTo(t.x(), t.y(), t.z(), t.onGround(), now);
                        onPositionUpdate(e);
                    }
                }
                case Motion m -> onMotion(m);
                case Damage d -> onDamage(d);
                case HurtAnimation h -> onHurtAnimation(h);
                case EntityEvent ev -> {
                    if (ev.event() == 3) {
                        onDeath(ev.id(), null);
                    }
                }
                case Killed k -> onDeath(k.id(), null);
                case Remove r -> onRemove(r);
                case Explode x -> events.add(new Event(now, Kind.EXPLOSION, -1, null,
                        String.format(java.util.Locale.ROOT, "power %.1f at %.1f %.1f %.1f", x.power(), x.x(), x.y(), x.z()),
                        null, Float.NaN, null));
                case Swing s -> onSwing(s);
                case Pickup p -> spentArrows.add(p.itemId());
            }
        }

        public List<Event> finish() {
            settleAllFalls();
            List<Event> out = new ArrayList<>(events);
            out.sort(Comparator.comparingLong(Event::timeMs));
            return out;
        }

        // -------------------------------------------------------------- handlers

        private void onSpawn(Spawn s) {
            Tracked e = new Tracked(s.id(), s.uuid(), s.type(), s.living());
            e.x = s.x();
            e.y = s.y();
            e.z = s.z();
            e.peakY = s.y();
            e.vx = s.vx();
            e.vy = s.vy();
            e.vz = s.vz();
            e.ownerId = isArrowType(s.type()) && s.data() != 0 ? s.data() : -1;
            e.lastMovingMs = now;
            entities.put(s.id(), e);
            spentArrows.remove(s.id());
        }

        private void onMotion(Motion m) {
            Tracked e = entities.get(m.id());
            if (e == null) {
                return;
            }
            e.vx = m.vx();
            e.vy = m.vy();
            e.vz = m.vz();
            double h = Math.sqrt(m.vx() * m.vx() + m.vz() * m.vz());
            if (h + Math.abs(m.vy()) > 0.05) {
                e.lastMovingMs = now;
            }
            if (e.lastDamageMs >= 0 && now - e.lastDamageMs <= KNOCKBACK_WINDOW_MS && !e.knockbackNoted
                    && h >= KNOCKBACK_MIN_SPEED) {
                e.knockbackNoted = true;
                events.add(e.event(now, Kind.KNOCKBACK, String.format(java.util.Locale.ROOT, "pushed at %.2f blocks/tick", h),
                        yawOf(m.vx(), m.vz()), e.lastDamageSource));
            }
        }

        private void onDamage(Damage d) {
            Tracked victim = entities.get(d.id());
            Tracked direct = d.directId() >= 0 ? entities.get(d.directId()) : null;
            Tracked cause = d.causeId() >= 0 ? entities.get(d.causeId()) : null;
            if (victim == null) {
                victim = unknown(d.id());
            }
            boolean arrow = isArrowDamage(d.damageType()) || (direct != null && isArrowType(direct.type));
            float yaw = Float.NaN;
            if (arrow && direct != null) {
                yaw = yawOf(-direct.vx, -direct.vz);
                spentArrows.add(direct.id);
            }
            if (Float.isNaN(yaw) && d.hasSourcePos()) {
                yaw = yawOf(d.sx() - victim.x, d.sz() - victim.z);
            }
            if (Float.isNaN(yaw) && direct != null && direct != victim) {
                yaw = yawOf(direct.x - victim.x, direct.z - victim.z);
            }
            if (Float.isNaN(yaw) && cause != null && cause != victim) {
                yaw = yawOf(cause.x - victim.x, cause.z - victim.z);
            }
            if (Double.isNaN(victim.x)) {
                yaw = Float.NaN;
            }
            UUID sourceUuid = cause != null ? cause.uuid : direct != null && direct.ownerId >= 0 && entities.containsKey(direct.ownerId)
                    ? entities.get(direct.ownerId).uuid : null;
            String by = cause != null ? " by " + shortId(cause.type)
                    : direct != null && direct.ownerId >= 0 && entities.containsKey(direct.ownerId)
                    ? " by " + shortId(entities.get(direct.ownerId).type) : "";

            victim.lastDamageMs = now;
            victim.lastDamageType = d.damageType();
            victim.lastDamageSource = sourceUuid;
            victim.knockbackNoted = false;

            // A hurt animation that arrived just before stands for this same hit: replace it.
            if (victim.hurtAnimationEvent >= 0 && now - events.get(victim.hurtAnimationEvent).timeMs() <= HURT_MERGE_MS) {
                events.remove(victim.hurtAnimationEvent);
                shiftIndicesAfter(victim.hurtAnimationEvent);
            }
            victim.hurtAnimationEvent = -1;

            if (isFallDamage(d.damageType())) {
                Event ev = victim.event(now, Kind.FALL, "fall damage", Float.NaN, null);
                events.add(ev);
                PendingFall pf = new PendingFall(victim, events.size() - 1, now, Math.max(victim.peakY, victim.y));
                if (victim.onGround && victim.lastLandMs >= 0 && now - victim.lastLandMs <= FALL_LANDED_BEFORE_MS) {
                    pf.height = victim.lastDrop;
                    settle(pf);
                } else {
                    pendingFalls.add(pf);
                }
                return;
            }
            Kind kind = arrow ? Kind.ARROW_HIT : Kind.HURT;
            events.add(victim.event(now, kind, shortId(d.damageType()) + by, yaw, sourceUuid));
        }

        private void onHurtAnimation(HurtAnimation h) {
            Tracked e = entities.get(h.id());
            if (e == null) {
                e = unknown(h.id());
            }
            if (e.lastDamageMs >= 0 && now - e.lastDamageMs <= HURT_MERGE_MS) {
                return;
            }
            events.add(e.event(now, Kind.HURT, String.format(java.util.Locale.ROOT, "hurt (no damage event, relative yaw %.0f)", h.yaw()),
                    Float.NaN, null));
            e.hurtAnimationEvent = events.size() - 1;
        }

        private void onDeath(int id, @Nullable String fallback) {
            Tracked e = entities.get(id);
            if (e == null) {
                e = unknown(id);
            }
            // Entity event 3 is also a projectile's hit puff (snowballs, eggs): only living things die.
            if (e.dead || !e.living) {
                return;
            }
            e.dead = true;
            String detail = fallback != null ? fallback : "died";
            if (e.lastDamageMs >= 0 && now - e.lastDamageMs <= DEATH_CAUSE_WINDOW_MS && e.lastDamageType != null) {
                detail += " (" + shortId(e.lastDamageType) + ")";
                if (isFallDamage(e.lastDamageType)) {
                    upgradeFall(e, "deadly fall");
                }
            }
            events.add(e.event(now, Kind.DEATH, detail, Float.NaN, e.lastDamageSource));
        }

        private void onRemove(Remove r) {
            for (int id : r.ids()) {
                Tracked e = entities.get(id);
                if (e == null) {
                    continue;
                }
                if (e.living && !e.dead && e.lastDamageMs >= 0 && now - e.lastDamageMs <= REMOVE_DEATH_WINDOW_MS) {
                    onDeath(id, "probably died (removed right after a hit)");
                }
                if (isArrowType(e.type) && !spentArrows.contains(id) && now - e.lastMovingMs <= ARROW_FLYING_MS
                        && !Double.isNaN(e.x)) {
                    Tracked hit = nearestLiving(e);
                    if (hit != null) {
                        UUID owner = e.ownerId >= 0 && entities.containsKey(e.ownerId) ? entities.get(e.ownerId).uuid : null;
                        events.add(hit.event(now, Kind.ARROW_HIT, "probable (" + shortId(e.type) + " vanished next to it)",
                                yawOf(-e.vx, -e.vz), owner));
                    }
                }
                settleFallsOf(e);
                entities.remove(id);
                spentArrows.remove(id);
            }
        }

        private void onSwing(Swing s) {
            Tracked e = entities.get(s.id());
            if (e == null) {
                e = unknown(s.id());
            }
            if (e.lastSwingMs >= 0 && now - e.lastSwingMs < SWING_DEDUPE_MS) {
                return;
            }
            e.lastSwingMs = now;
            events.add(e.event(now, Kind.SWING, s.offHand() ? "off hand" : "main hand", Float.NaN, null));
        }

        // -------------------------------------------------------------- falls

        private void onPositionUpdate(Tracked e) {
            if (!e.onGround) {
                return;
            }
            for (int i = 0; i < pendingFalls.size(); i++) {
                PendingFall pf = pendingFalls.get(i);
                if (pf.entity == e) {
                    pf.height = pf.peak - e.y;
                    pendingFalls.remove(i--);
                    settle(pf);
                }
            }
        }

        private void resolveTimedOutFalls() {
            for (int i = 0; i < pendingFalls.size(); i++) {
                PendingFall pf = pendingFalls.get(i);
                if (now - pf.damageMs > FALL_RESOLVE_MS) {
                    pendingFalls.remove(i--);
                    pf.height = Double.isNaN(pf.entity.y) ? Double.NaN : pf.peak - pf.entity.y;
                    settle(pf);
                }
            }
        }

        private void settleFallsOf(Tracked e) {
            for (int i = 0; i < pendingFalls.size(); i++) {
                PendingFall pf = pendingFalls.get(i);
                if (pf.entity == e) {
                    pendingFalls.remove(i--);
                    pf.height = Double.isNaN(e.y) ? Double.NaN : pf.peak - e.y;
                    settle(pf);
                }
            }
        }

        private void settleAllFalls() {
            for (PendingFall pf : new ArrayList<>(pendingFalls)) {
                pf.height = Double.isNaN(pf.entity.y) ? Double.NaN : pf.peak - pf.entity.y;
                settle(pf);
            }
            pendingFalls.clear();
        }

        private void settle(PendingFall pf) {
            Event ev = events.get(pf.eventIndex);
            boolean known = !Double.isNaN(pf.height) && pf.height > 0;
            boolean big = known && pf.height >= BIG_FALL_BLOCKS;
            String detail = known ? String.format(java.util.Locale.ROOT, "fell %.1f blocks", pf.height) : "fall damage";
            if (ev.kind() == Kind.BIG_FALL && ev.detail().startsWith("deadly")) {
                detail = "deadly fall" + (known ? String.format(java.util.Locale.ROOT, ", %.1f blocks", pf.height) : "");
                big = true;
            }
            events.set(pf.eventIndex, ev.with(big ? Kind.BIG_FALL : Kind.FALL, detail));
            pf.entity.lastFallEvent = pf.eventIndex;
        }

        private void upgradeFall(Tracked e, String detail) {
            for (PendingFall pf : pendingFalls) {
                if (pf.entity == e) {
                    events.set(pf.eventIndex, events.get(pf.eventIndex).with(Kind.BIG_FALL, detail));
                    return;
                }
            }
            if (e.lastFallEvent >= 0 && e.lastFallEvent < events.size()) {
                Event ev = events.get(e.lastFallEvent);
                if (ev.entityId() == e.id && (ev.kind() == Kind.FALL || ev.kind() == Kind.BIG_FALL)) {
                    String rest = ev.detail().startsWith("fell ") ? ", " + ev.detail().substring(5) : "";
                    events.set(e.lastFallEvent, ev.with(Kind.BIG_FALL, detail + rest));
                }
            }
        }

        // -------------------------------------------------------------- helpers

        /** Keeps stored event indices valid after one event was removed from the list. */
        private void shiftIndicesAfter(int removed) {
            for (Tracked t : entities.values()) {
                if (t.hurtAnimationEvent > removed) {
                    t.hurtAnimationEvent--;
                }
                if (t.lastFallEvent > removed) {
                    t.lastFallEvent--;
                } else if (t.lastFallEvent == removed) {
                    t.lastFallEvent = -1;
                }
            }
            for (PendingFall pf : pendingFalls) {
                if (pf.eventIndex > removed) {
                    pf.eventIndex--;
                }
            }
        }

        @Nullable
        private Tracked nearestLiving(Tracked arrow) {
            Tracked best = null;
            double bestD = ARROW_NEAR_BLOCKS * ARROW_NEAR_BLOCKS;
            for (Tracked t : entities.values()) {
                if (!t.living || t.dead || t.id == arrow.ownerId || Double.isNaN(t.x)) {
                    continue;
                }
                double dx = t.x - arrow.x, dz = t.z - arrow.z;
                double dy = arrow.y - t.y;
                if (dy < -0.5 || dy > 2.5) {
                    continue;
                }
                double d = dx * dx + dz * dz;
                if (d <= bestD) {
                    bestD = d;
                    best = t;
                }
            }
            return best;
        }

        /** An entity the stream never introduced (it spawned before the recording's snapshot, or a damaged file). */
        private Tracked unknown(int id) {
            Tracked e = new Tracked(id, null, null, true);
            entities.put(id, e);
            return e;
        }
    }

    private static final class Tracked {
        final int id;
        @Nullable
        final UUID uuid;
        @Nullable
        final String type;
        final boolean living;
        double x = Double.NaN, y = Double.NaN, z = Double.NaN;
        double vx, vy, vz;
        boolean onGround = true;
        /** Highest point since leaving the ground. */
        double peakY = Double.NaN;
        /** How far the last landing fell. */
        double lastDrop = Double.NaN;
        long lastLandMs = -1;
        long lastMovingMs = -1;
        long lastDamageMs = -1;
        @Nullable
        String lastDamageType;
        @Nullable
        UUID lastDamageSource;
        boolean knockbackNoted;
        long lastSwingMs = -1;
        int hurtAnimationEvent = -1;
        int lastFallEvent = -1;
        int ownerId = -1;
        boolean dead;

        Tracked(int id, @Nullable UUID uuid, @Nullable String type, boolean living) {
            this.id = id;
            this.uuid = uuid;
            this.type = type;
            this.living = living;
        }

        void moveTo(double nx, double ny, double nz, boolean ground, long now) {
            boolean wasGround = onGround;
            double oldY = y;
            x = nx;
            y = ny;
            z = nz;
            if (Double.isNaN(peakY)) {
                peakY = ny;
            }
            if (!ground) {
                peakY = Math.max(wasGround && !Double.isNaN(oldY) ? Math.max(oldY, ny) : peakY, ny);
            } else {
                if (!wasGround) {
                    lastDrop = Math.max(peakY, ny) - ny;
                    lastLandMs = now;
                }
                peakY = ny;
            }
            onGround = ground;
        }

        Event event(long t, Kind kind, String detail, float yaw, @Nullable UUID source) {
            return new Event(t, kind, id, uuid, detail, type, yaw, source);
        }
    }

    private static final class PendingFall {
        final Tracked entity;
        int eventIndex;
        final long damageMs;
        final double peak;
        double height = Double.NaN;

        PendingFall(Tracked entity, int eventIndex, long damageMs, double peak) {
            this.entity = entity;
            this.eventIndex = eventIndex;
            this.damageMs = damageMs;
            this.peak = peak;
        }
    }
}
