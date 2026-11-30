package com.wendify.rewatch.record;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;

/** Small PNG previews of the world for the replay browser. */
public final class Thumbnails {
    private Thumbnails() {
    }

    /** Crops the frame to the target's aspect ratio around its centre, scales it down and encodes it as PNG. */
    public static byte[] toPng(NativeImage frame, int width, int height) throws IOException {
        int fw = frame.getWidth(), fh = frame.getHeight();
        double target = width / (double) height;
        int cw = fw, ch = fh;
        if (fw / (double) fh > target) {
            cw = (int) Math.round(fh * target);
        } else {
            ch = (int) Math.round(fw / target);
        }
        try (NativeImage scaled = new NativeImage(width, height, false)) {
            frame.resizeSubRectTo((fw - cw) / 2, (fh - ch) / 2, cw, ch, scaled);
            return scaled.asByteArray();
        }
    }
}
