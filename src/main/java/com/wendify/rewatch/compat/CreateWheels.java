package com.wendify.rewatch.compat;

import com.wendify.rewatch.ReWatch;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.phys.Vec3;

/**
 * Create places the four wheels of a train car by the piece of track they stand on. When track behind the train breaks,
 * the piece under the last cars is replaced by a shorter one. Create then no longer finds its way from the wheel's old
 * piece to the new one: the car jumps ahead, waits and jumps again. This puts such a wheel on the new piece, at the same
 * place, so it rolls on.
 */
public final class CreateWheels {
    private static final Map<String, Field> FIELDS = new ConcurrentHashMap<>();
    private static boolean failed;

    private CreateWheels() {
    }

    /**
     * @param carriage the car
     * @param motion   Create's record of where its wheels are rolling to
     */
    public static void keepOnTrack(Object carriage, Object motion) {
        if (failed) {
            return;
        }
        try {
            Object graph = get(get(carriage, "train"), "graph");
            if (graph == null) {
                return;
            }
            Map<?, ?> connections = (Map<?, ?>) get(graph, "connectionsByNode");
            Object bogeys = get(carriage, "bogeys");
            for (String side : new String[] {"first", "second"}) {
                Object bogey = get(bogeys, side);
                if (bogey != null) {
                    Object wheels = get(bogey, "points");
                    keepOnTrack(get(wheels, "first"), connections);
                    keepOnTrack(get(wheels, "second"), connections);
                }
            }
            for (Object goal : (Object[]) get(motion, "pointsToApproach")) {
                keepOnTrack(goal, connections);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            failed = true;
            ReWatch.LOGGER.warn("Could not follow the wheels of a Create train; it may jerk where track breaks", e);
        }
    }

    private static void keepOnTrack(Object wheel, Map<?, ?> connections) throws ReflectiveOperationException {
        Object track = get(wheel, "edge");
        if (track == null || connections.get(get(wheel, "node1")) instanceof Map<?, ?> from
                && from.get(get(wheel, "node2")) == track) {
            return;
        }
        Vec3 start = place(get(wheel, "node1"));
        Vec3 end = place(get(wheel, "node2"));
        boolean curve = get(track, "turn") != null;
        double position = (double) get(wheel, "position");
        for (Map.Entry<?, ?> from : connections.entrySet()) {
            for (Map.Entry<?, ?> to : ((Map<?, ?>) from.getValue()).entrySet()) {
                if (curve != (get(to.getValue(), "turn") != null)) {
                    continue;
                }
                double there = positionOn(start, end, position, place(from.getKey()), place(to.getKey()), curve);
                if (there >= 0) {
                    set(wheel, "node1", from.getKey());
                    set(wheel, "node2", to.getKey());
                    set(wheel, "edge", to.getValue());
                    set(wheel, "position", there);
                    return;
                }
            }
        }
    }

    /**
     * Where a place on one piece of track is on another one.
     *
     * @param position the distance from {@code start}
     * @return the distance from {@code newStart}, or -1 if the place is not on the other piece or that one runs another
     *         way; a curve has to be the same curve
     */
    static double positionOn(Vec3 start, Vec3 end, double position, Vec3 newStart, Vec3 newEnd, boolean curve) {
        if (curve) {
            return start.distanceToSqr(newStart) < 0.01 && end.distanceToSqr(newEnd) < 0.01 ? position : -1;
        }
        Vec3 way = end.subtract(start).normalize();
        Vec3 newWay = newEnd.subtract(newStart);
        double length = newWay.length();
        if (length == 0 || way.dot(newWay) < 0.999 * length) {
            return -1;
        }
        Vec3 place = start.add(way.scale(position));
        double there = place.subtract(newStart).dot(newWay) / length;
        if (there < 0 || there > length || newStart.add(newWay.scale(there / length)).distanceToSqr(place) > 0.01) {
            return -1;
        }
        return there;
    }

    private static Vec3 place(Object node) throws ReflectiveOperationException {
        Object location = get(node, "location");
        return (Vec3) location.getClass().getMethod("getLocation").invoke(location);
    }

    private static Object get(Object owner, String name) throws ReflectiveOperationException {
        return field(owner.getClass(), name).get(owner);
    }

    private static void set(Object owner, String name, Object value) throws ReflectiveOperationException {
        field(owner.getClass(), name).set(owner, value);
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        String key = owner.getName() + '.' + name;
        Field known = FIELDS.get(key);
        if (known != null) {
            return known;
        }
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getName().equals(name)) {
                    field.setAccessible(true);
                    FIELDS.put(key, field);
                    return field;
                }
            }
        }
        throw new NoSuchFieldException(key);
    }
}
