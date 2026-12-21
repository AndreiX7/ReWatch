package com.wendify.rewatch.actor;

import com.wendify.rewatch.timeline.Pose;
import java.util.Locale;

/** Pure maths behind {@link Rigs}: blending one part angle, and turning field names into bone names. */
public final class RigMath {
    private static final double TAU = Math.PI * 2;

    private RigMath() {
    }

    /**
     * One Euler component of a part after a bone key is applied.
     *
     * @param game   the game's own angle (radians), as {@code setupAnim} left it
     * @param keyDeg the key's angle in degrees
     * @param mode   override (blend from the game's angle to the key's) or additive (add the key's, scaled)
     * @param weight 0..1 (clamped)
     * @return the new angle in radians
     */
    public static float blend(float game, double keyDeg, Pose.Mode mode, double weight) {
        double w = weight < 0 ? 0 : weight > 1 ? 1 : weight;
        double key = Math.toRadians(keyDeg);
        if (mode == Pose.Mode.ADDITIVE) {
            return (float) (game + key * w);
        }
        if (w >= 1) {
            return (float) key;
        }
        // Take the short way round, so a part never spins a full turn on its way to the key.
        return (float) (game + wrap(key - game) * w);
    }

    /** An angle in radians brought into [-pi, pi). */
    public static double wrap(double a) {
        double r = (a + Math.PI) % TAU;
        if (r < 0) {
            r += TAU;
        }
        return r - Math.PI;
    }

    /** {@code rightHindLeg} becomes {@code right_hind_leg}; names already in snake case are kept. */
    public static String snake(String camel) {
        StringBuilder b = new StringBuilder(camel.length() + 4);
        for (int i = 0; i < camel.length(); i++) {
            char c = camel.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0 && camel.charAt(i - 1) != '_') {
                    b.append('_');
                }
                b.append(Character.toLowerCase(c));
            } else if (Character.isDigit(c) && i > 0 && !Character.isDigit(camel.charAt(i - 1))
                    && camel.charAt(i - 1) != '_') {
                b.append('_').append(c);
            } else {
                b.append(c);
            }
        }
        return b.toString().toLowerCase(Locale.ROOT);
    }
}
