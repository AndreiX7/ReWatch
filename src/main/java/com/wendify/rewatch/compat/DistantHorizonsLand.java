package com.wendify.rewatch.compat;

import com.wendify.rewatch.ReWatch;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;

/**
 * Tells whether Distant Horizons still sharpens its far land after the camera moved. It does that on its own timer, a few
 * times a second, so an export asks it to go over its land right after each picture instead of waiting for the timer.
 *
 * <p>Distant Horizons offers nothing for this, so its own classes are read by name. If a version differs, exports go on
 * without waiting for it.
 */
public final class DistantHorizonsLand {
    /** Land without any data never gets ready: Distant Horizons starts on it again and again. */
    private static final int FRUITLESS_TRIES = 2;
    /** Should it never finish, the rest of the export does not wait for it. */
    private static final long LIMIT_MS = 8_000;

    private static final Map<Object, Boolean> LEVELS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, Land> LANDS = Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile boolean broken;
    private static boolean givenUp;
    private static long waitingSince;

    /** What is known about the land of one level. Changed only while Distant Horizons holds its lock on it. */
    private static final class Land {
        final Map<Object, Integer> tries = new WeakHashMap<>();
        List<Object> shown = List.of();
        volatile boolean loading;
        volatile boolean changed;
        volatile int passes;
    }

    private DistantHorizonsLand() {
    }

    /** An export starts: wait for the far land (again). */
    public static void begin() {
        givenUp = false;
        waitingSince = 0;
        for (Land land : List.copyOf(LANDS.values())) {
            synchronized (land) {
                land.tries.clear();
            }
        }
    }

    /** From Distant Horizons' timer: it works on this level (a ClientLevelModule). */
    public static void levelTicked(Object module) {
        if (!broken) {
            LEVELS.put(module, true);
        }
    }

    /** From Distant Horizons, at the end of a pass over the land (a LodQuadTree), while it holds the lock on it. */
    public static void passDone(Object tree) {
        if (broken) {
            return;
        }
        try {
            Land land = LANDS.computeIfAbsent(tree, t -> new Land());
            synchronized (land) {
                note(tree, land);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            fail(e);
        }
    }

    private static void note(Object tree, Land land) throws ReflectiveOperationException {
        for (Object section : (Collection<?>) call(read(tree, "tickNodeHolder"), "getLoadSections")) {
            land.tries.merge(section, 1, Integer::sum);
        }
        boolean loading = false;
        for (Map.Entry<Object, Integer> e : land.tries.entrySet()) {
            if (e.getValue() <= FRUITLESS_TRIES && (boolean) call(e.getKey(), "gpuUploadInProgress")) {
                loading = true;
                break;
            }
        }
        land.tries.keySet().removeIf(DistantHorizonsLand::complete);
        List<Object> shown = new ArrayList<>((Collection<?>) read(tree, "enabledSections"));
        if (!sameSections(shown, land.shown)) {
            land.shown = shown;
            land.changed = true;
        }
        land.loading = loading;
        land.passes++;
    }

    /** After a picture: whether the far land in it was not final yet. */
    public static boolean isPending(long now) {
        if (broken || givenUp || LEVELS.isEmpty()) {
            return false;
        }
        boolean pending = false;
        try {
            for (Object module : List.copyOf(LEVELS.keySet())) {
                Object wrapper = call(read(module, "clientLevel"), "getClientLevelWrapper");
                if (wrapper == null || call(wrapper, "getWrappedMcObject") != Minecraft.getInstance().level) {
                    continue;
                }
                Object state = call(read(module, "ClientRenderStateRef"), "get");
                Land land = state == null ? null : LANDS.get(read(state, "quadtree"));
                if (land == null) {
                    continue;
                }
                int before = land.passes;
                call(module, "clientTick");
                // No pass: its own timer was at work at that moment.
                pending |= land.passes == before || land.loading || land.changed;
                land.changed = false;
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            fail(e);
            return false;
        }
        if (!pending) {
            waitingSince = 0;
        } else if (waitingSince == 0) {
            waitingSince = now;
        } else if (now - waitingSince > LIMIT_MS) {
            givenUp = true;
            ReWatch.LOGGER.warn("Distant Horizons does not finish its far land; this export no longer waits for it");
            return false;
        }
        return pending;
    }

    private static boolean complete(Object section) {
        try {
            return (boolean) call(section, "gpuUploadComplete");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean sameSections(List<Object> a, List<Object> b) {
        if (a.size() != b.size()) {
            return false;
        }
        java.util.Set<Object> set = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        set.addAll(a);
        return set.containsAll(b);
    }

    private static void fail(Exception e) {
        broken = true;
        ReWatch.LOGGER.warn("This version of Distant Horizons works differently; exports do not wait for its far land", e);
    }

    // ------------------------------------------------------------------ its classes, by name

    private static final Map<String, Method> METHODS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<String, Field> FIELDS = new java.util.concurrent.ConcurrentHashMap<>();

    private static Object call(Object on, String name) throws ReflectiveOperationException {
        String key = on.getClass().getName() + '#' + name;
        Method m = METHODS.get(key);
        if (m == null) {
            m = on.getClass().getMethod(name);
            m.setAccessible(true);
            METHODS.put(key, m);
        }
        return m.invoke(on);
    }

    private static Object read(Object on, String name) throws ReflectiveOperationException {
        String key = on.getClass().getName() + '#' + name;
        Field f = FIELDS.get(key);
        if (f == null) {
            f = on.getClass().getDeclaredField(name);
            f.setAccessible(true);
            FIELDS.put(key, f);
        }
        return f.get(on);
    }
}
