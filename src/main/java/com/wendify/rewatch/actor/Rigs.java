package com.wendify.rewatch.actor;

import com.wendify.rewatch.timeline.Pose;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.QuadrupedModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.world.entity.LivingEntity;

/**
 * Applies bone poses to a model: turns "bone name to rotation" into {@code ModelPart} angle writes, right after the
 * game's own {@code setupAnim}, and puts every touched part back afterwards (models are shared by every entity of a
 * type, so the next one must start from vanilla).
 *
 * <p>Bone names per model kind:
 * <ul>
 *   <li>{@link HumanoidModel} (players, zombies, skeletons, piglins, armour stands...): {@code head, body, right_arm,
 *       left_arm, right_leg, left_leg}, plus any extra parts a subclass declares (piglin ears). The outer layers
 *       (hat, sleeves, trousers, jacket) are re-copied from their limbs after posing, as vanilla does.</li>
 *   <li>{@link HierarchicalModel} (warden, wither, iron golem, allay, villager, guardian...): every named part under
 *       {@code root()}, by its own name ({@code right_head}), or by its path from the root
 *       ({@code body/head}) where the name occurs more than once in the tree.</li>
 *   <li>{@link QuadrupedModel} (cow, pig, sheep, polar bear, panda...): {@code head, body, right_hind_leg,
 *       left_hind_leg, right_front_leg, left_front_leg}, plus any extra parts.</li>
 *   <li>Other {@code ModelPart}-based models (wolf, chicken, horse, fox, bee...): their {@code ModelPart} fields,
 *       named by field name in snake case, and the named children under them.</li>
 * </ul>
 * Anything else (models not built on {@code ModelPart}) has no bones; {@link #apply} is then a no-op.
 */
public final class Rigs {
    /** The six parts humanoid limb clips are written for. */
    public static final List<String> BIPED = List.of("head", "body", "right_arm", "left_arm", "right_leg", "left_leg");

    /** PlayerModel / HumanoidModel layer parts: copied from their limbs, never posed on their own. */
    private static final Set<String> LAYER_FIELDS = Set.of("hat", "leftSleeve", "rightSleeve", "leftPants",
            "rightPants", "jacket", "cloak", "ear");

    /** Per model instance (models are made once per renderer; resource reloads make new ones, the old ones drop). */
    private static final Map<EntityModel<?>, Rig> RIGS = new WeakHashMap<>();
    /** Per model class: its own {@code ModelPart} fields, beyond the ones named by hand. */
    private static final Map<Class<?>, List<Field>> FIELDS = new HashMap<>();

    private static final List<ModelPart> touched = new ArrayList<>();
    private static final List<PartPose> saved = new ArrayList<>();
    /** If {@link #restore} is somehow never called, do not grow forever. */
    private static final int TOUCH_LIMIT = 4096;

    private Rigs() {
    }

    // ------------------------------------------------------------------ public API

    /**
     * Pose the model's parts. OVERRIDE blends each Euler component from the game's angle to the key's by weight;
     * ADDITIVE adds the key's angle times weight. Bones the model does not have are skipped.
     */
    public static void apply(LivingEntity entity, EntityModel<?> model, Map<String, Pose.Bone> bones) {
        if (bones == null || bones.isEmpty() || model == null) {
            return;
        }
        Rig rig = rig(model);
        if (rig.parts.isEmpty()) {
            return;
        }
        if (touched.size() > TOUCH_LIMIT) {
            restore();
        }
        boolean any = false;
        for (Map.Entry<String, Pose.Bone> e : bones.entrySet()) {
            Pose.Bone b = e.getValue();
            if (b == null || b.weight() <= 0) {
                continue;
            }
            ModelPart part = rig.parts.get(e.getKey());
            if (part == null) {
                continue;
            }
            remember(part);
            part.xRot = RigMath.blend(part.xRot, b.x(), b.mode(), b.weight());
            part.yRot = RigMath.blend(part.yRot, b.y(), b.mode(), b.weight());
            part.zRot = RigMath.blend(part.zRot, b.z(), b.mode(), b.weight());
            any = true;
        }
        if (any && model instanceof HumanoidModel<?> h) {
            copy(h.hat, h.head);
            if (model instanceof PlayerModel<?> pm) {
                copy(pm.leftSleeve, h.leftArm);
                copy(pm.rightSleeve, h.rightArm);
                copy(pm.leftPants, h.leftLeg);
                copy(pm.rightPants, h.rightLeg);
                copy(pm.jacket, h.body);
            }
        }
    }

    /** Put every touched part back, newest first, so the next entity sharing the model starts from vanilla. */
    public static void restore() {
        for (int i = touched.size() - 1; i >= 0; i--) {
            touched.get(i).loadPose(saved.get(i));
        }
        touched.clear();
        saved.clear();
    }

    /** The bone names this model supports, in display order (empty for models with no rig). */
    public static List<String> bones(EntityModel<?> model) {
        return model == null ? List.of() : rig(model).names;
    }

    /** The model's posable parts by bone name, in display order (empty for models with no rig). Do not modify. */
    public static Map<String, ModelPart> parts(EntityModel<?> model) {
        return model == null ? Map.of() : rig(model).parts;
    }

    /** Whether humanoid limb clips apply: the model has head, body, both arms and both legs. */
    public static boolean biped(EntityModel<?> model) {
        return model != null && rig(model).biped;
    }

    // ------------------------------------------------------------------ internals

    private static void remember(ModelPart part) {
        touched.add(part);
        saved.add(part.storePose());
    }

    private static void copy(ModelPart to, ModelPart from) {
        remember(to);
        to.copyFrom(from);
    }

    private static Rig rig(EntityModel<?> model) {
        Rig r = RIGS.get(model);
        if (r == null) {
            r = build(model);
            RIGS.put(model, r);
        }
        return r;
    }

    private static Rig build(EntityModel<?> model) {
        Builder b = new Builder();
        try {
            if (model instanceof HumanoidModel<?> h) {
                b.top("head", h.head);
                b.top("body", h.body);
                b.top("right_arm", h.rightArm);
                b.top("left_arm", h.leftArm);
                b.top("right_leg", h.rightLeg);
                b.top("left_leg", h.leftLeg);
                // Layers are synced from their limbs: keep them out of the bone list.
                b.skip(h.hat);
                if (model instanceof PlayerModel<?> pm) {
                    b.skip(pm.leftSleeve);
                    b.skip(pm.rightSleeve);
                    b.skip(pm.leftPants);
                    b.skip(pm.rightPants);
                    b.skip(pm.jacket);
                }
                extras(b, model, HumanoidModel.class);
            } else if (model instanceof HierarchicalModel<?> hm) {
                ModelPart root = hm.root();
                if (root != null) {
                    b.skip(root);
                    b.tree(root, "");
                }
            } else if (model instanceof QuadrupedModel<?> q) {
                b.top("head", q.head);
                b.top("body", q.body);
                b.top("right_hind_leg", q.rightHindLeg);
                b.top("left_hind_leg", q.leftHindLeg);
                b.top("right_front_leg", q.rightFrontLeg);
                b.top("left_front_leg", q.leftFrontLeg);
                extras(b, model, QuadrupedModel.class);
            } else {
                extras(b, model, EntityModel.class);
            }
        } catch (RuntimeException | LinkageError ex) {
            // A modded model we cannot read: no bones rather than a crash every frame.
            return new Rig(Map.of(), List.of());
        }
        return b.finish();
    }

    /** {@code ModelPart} fields declared below {@code stop} in the model's class chain, read once per model. */
    private static void extras(Builder b, EntityModel<?> model, Class<?> stop) {
        for (Field f : fields(model.getClass(), stop)) {
            try {
                Object v = f.get(model);
                if (v instanceof ModelPart p) {
                    b.top(RigMath.snake(f.getName()), p);
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // skip the one field
            }
        }
        b.walkTops();
    }

    private static List<Field> fields(Class<?> cls, Class<?> stop) {
        List<Field> list = FIELDS.get(cls);
        if (list != null) {
            return list;
        }
        List<Class<?>> chain = new ArrayList<>();
        for (Class<?> c = cls; c != null && c != stop && c != Object.class; c = c.getSuperclass()) {
            if (c == PlayerModel.class) {
                continue; // its extra parts are layers (sleeves, cloak, ear)
            }
            chain.add(c);
        }
        Collections.reverse(chain); // base class parts first: they are usually head and body
        list = new ArrayList<>();
        for (Class<?> c : chain) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != ModelPart.class
                        || LAYER_FIELDS.contains(f.getName())) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    list.add(f);
                } catch (RuntimeException ignored) {
                    // not accessible here: leave it to the game
                }
            }
        }
        list = List.copyOf(list);
        FIELDS.put(cls, list);
        return list;
    }

    /** A model's resolved rig: bone name to part, and the names in display order. */
    private record Rig(Map<String, ModelPart> parts, List<String> names, boolean biped) {
        Rig(Map<String, ModelPart> parts, List<String> names) {
            this(parts, names, names.containsAll(BIPED));
        }
    }

    /** Collects parts once per model: no duplicates, children by name (or by path where a name repeats). */
    private static final class Builder {
        private final Map<String, ModelPart> parts = new LinkedHashMap<>();
        private final Map<ModelPart, String> seen = new IdentityHashMap<>();
        private final List<ModelPart> tops = new ArrayList<>();

        void skip(ModelPart p) {
            if (p != null) {
                seen.putIfAbsent(p, "");
            }
        }

        void top(String name, ModelPart p) {
            if (p == null || seen.containsKey(p) || parts.containsKey(name)) {
                return;
            }
            seen.put(p, name);
            parts.put(name, p);
            tops.add(p);
        }

        /** Walk the children of every top-level part collected so far. */
        void walkTops() {
            for (ModelPart p : List.copyOf(tops)) {
                tree(p, seen.get(p));
            }
        }

        /** Every named descendant of {@code parent}; {@code path} is the parent's own path ("" for a root). */
        void tree(ModelPart parent, String path) {
            Map<String, Integer> counts = new HashMap<>();
            count(parent, counts, Collections.newSetFromMap(new IdentityHashMap<>()));
            add(parent, path, counts);
        }

        private void count(ModelPart p, Map<String, Integer> counts, Set<ModelPart> visited) {
            if (!visited.add(p)) {
                return;
            }
            for (Map.Entry<String, ModelPart> e : p.children.entrySet()) {
                counts.merge(e.getKey(), 1, Integer::sum);
                count(e.getValue(), counts, visited);
            }
        }

        private void add(ModelPart parent, String path, Map<String, Integer> counts) {
            for (Map.Entry<String, ModelPart> e : parent.children.entrySet()) {
                ModelPart child = e.getValue();
                String full = path.isEmpty() ? e.getKey() : path + "/" + e.getKey();
                if (seen.containsKey(child)) {
                    continue;
                }
                String name = counts.getOrDefault(e.getKey(), 1) == 1 && !parts.containsKey(e.getKey())
                        ? e.getKey() : full;
                seen.put(child, name);
                if (!parts.containsKey(name)) {
                    parts.put(name, child);
                }
                add(child, full, counts);
            }
        }

        Rig finish() {
            Map<String, ModelPart> m = Collections.unmodifiableMap(new LinkedHashMap<>(parts));
            return new Rig(m, List.copyOf(parts.keySet()));
        }
    }
}
