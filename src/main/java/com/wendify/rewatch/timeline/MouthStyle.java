package com.wendify.rewatch.timeline;

/** How an actor's pixel mouth is drawn. */
public enum MouthStyle {
    /** Half-pixel detail, on the face. */
    FINE,
    /** On the skin's own pixel grid, like painted skin pixels. */
    CHUNKY,
    /** Half-pixel detail over the hat layer (for masks and beards). */
    OVER_HAT;

    public String id() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }

    public static MouthStyle byId(String id) {
        for (MouthStyle s : values()) {
            if (s.id().equals(id)) {
                return s;
            }
        }
        return FINE;
    }

    public boolean halfPixels() {
        return this != CHUNKY;
    }
}
