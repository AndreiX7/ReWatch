package com.wendify.rewatch.timeline;

/**
 * Pixel mouth shapes, as tiny tables: L = lip, D = inside, T = teeth, '.' = nothing. Two sizes: on the skin's own
 * pixel grid (4 wide) and on a half-pixel grid (8 wide), the same choice the web POC shows.
 */
public enum MouthShape {
    CLOSED(new String[] {"LLLL"},
            new String[] {"LLLLLLLL"}),
    HALF(new String[] {"LDDL"},
            new String[] {"LLLLLLLL", "LDDDDDDL", ".LLLLLL."}),
    OPEN(new String[] {"LTTL", "LDDL"},
            new String[] {"LTTTTTTL", "LDDDDDDL", "LDDDDDDL", ".LLLLLL."}),
    ROUND(new String[] {".DD.", ".DD."},
            new String[] {"..LLLL..", ".LDDDDL.", ".LDDDDL.", "..LLLL.."}),
    SMILE(new String[] {"L..L", ".LL."},
            new String[] {"L......L", "LL....LL", ".LLLLLL."});

    private final String[] skinPixels;
    private final String[] halfPixels;

    MouthShape(String[] skinPixels, String[] halfPixels) {
        this.skinPixels = skinPixels;
        this.halfPixels = halfPixels;
    }

    public String[] rows(boolean half) {
        return half ? halfPixels : skinPixels;
    }

    /** How far a real jaw opens for this shape, in radians. */
    public float jawAngle() {
        return switch (this) {
            case CLOSED, SMILE -> 0f;
            case HALF -> 0.22f;
            case OPEN -> 0.6f;
            case ROUND -> 0.42f;
        };
    }
}
