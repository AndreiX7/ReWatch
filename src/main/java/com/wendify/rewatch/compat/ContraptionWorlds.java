package com.wendify.rewatch.compat;

import com.google.common.cache.Cache;
import com.wendify.rewatch.ReWatch;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * Create draws each contraption in a small world of its own. Its drawing library Flywheel keeps a list of worlds, from
 * which only the real ones are taken when they are left: the small ones stay, and each holds the world it was in. Every
 * replay with a train would stay in memory that way, until there is none left. This takes them out.
 */
public final class ContraptionWorlds {
    private static boolean failed;

    private ContraptionWorlds() {
    }

    /** The game leaves a world: forgets the contraptions' worlds in it. */
    public static void forget(Object level) {
        if (failed || ModList.get() == null || !ModList.get().isLoaded("flywheel")) {
            return;
        }
        try {
            Class<?> managers = Class.forName("dev.engine_room.flywheel.impl.visualization.VisualizationManagerImpl");
            Field field = managers.getDeclaredField("MANAGERS");
            field.setAccessible(true);
            Object attached = field.get(null);
            Map<?, ?> kept = ((Cache<?, ?>) CreateWheels.get(attached, "cache")).asMap();
            for (Object inner : within(kept.keySet(), level)) {
                kept.remove(inner);
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            failed = true;
            ReWatch.LOGGER.warn("Could not clear Create's contraptions; worlds with some may stay in memory", e);
        }
    }

    /** Those of the worlds that are inside the given one, however deep. */
    static List<Object> within(Collection<?> worlds, Object level) {
        List<Object> found = new ArrayList<>();
        for (Object world : worlds) {
            Object outer = outer(world);
            for (int depth = 0; outer != null && depth < 8; depth++) {
                if (outer == level) {
                    found.add(world);
                    break;
                }
                outer = outer(outer);
            }
        }
        return found;
    }

    /** The world that a world was made for, or null if it stands for itself. */
    @Nullable
    private static Object outer(Object world) {
        try {
            return CreateWheels.get(world, "level");
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }
}
