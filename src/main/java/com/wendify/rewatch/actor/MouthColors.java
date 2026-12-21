package com.wendify.rewatch.actor;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.wendify.rewatch.ReWatch;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import org.lwjgl.opengl.GL11;

/**
 * Mouth colours taken from the entity's own skin, so a skeleton gets grey lips and a player's mouth matches their
 * skin. The face is read once per texture and remembered: lips are the skin's own painted mouth colour when it has
 * one, otherwise a darker shade of the face; the inside is darker still; teeth are off-white tinted toward the
 * face's lightest colour.
 */
public final class MouthColors {
    /** ARGB colours for one skin. */
    public record Palette(int lip, int inside, int teeth) {
    }

    public static final Palette FALLBACK = new Palette(0xFF3A2A26, 0xFF140C0B, 0xFFECE8DC);
    private static final Map<ResourceLocation, Palette> CACHE = new HashMap<>();

    private MouthColors() {
    }

    /** Render thread only (a downloaded player skin is read back from the GPU). */
    public static Palette of(ResourceLocation texture) {
        Palette p = CACHE.get(texture);
        if (p == null) {
            p = read(texture);
            CACHE.put(texture, p);
            ReWatch.LOGGER.debug("Mouth colours for {}: lip {} inside {} teeth {}", texture,
                    Integer.toHexString(p.lip()), Integer.toHexString(p.inside()), Integer.toHexString(p.teeth()));
        }
        return p;
    }

    public static void clear() {
        CACHE.clear();
    }

    private static Palette read(ResourceLocation texture) {
        try (NativeImage image = load(texture)) {
            return image == null ? FALLBACK : fromImage(new ImagePixels(image));
        } catch (Exception e) {
            ReWatch.LOGGER.debug("Could not read {} for mouth colours", texture, e);
            return FALLBACK;
        }
    }

    /** Mob skins come from the game's resources; downloaded player skins only exist on the GPU, so read them back. */
    private static NativeImage load(ResourceLocation texture) throws Exception {
        Minecraft mc = Minecraft.getInstance();
        Optional<Resource> resource = mc.getResourceManager().getResource(texture);
        if (resource.isPresent()) {
            try (InputStream in = resource.get().open()) {
                return NativeImage.read(in);
            }
        }
        AbstractTexture tex = mc.getTextureManager().getTexture(texture, null);
        if (tex == null) {
            return null;
        }
        RenderSystem.assertOnRenderThread();
        GlStateManager._bindTexture(tex.getId());
        int w = GlStateManager._getTexLevelParameter(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
        int h = GlStateManager._getTexLevelParameter(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
        if (w <= 0 || h <= 0) {
            return null;
        }
        NativeImage image = new NativeImage(w, h, false);
        image.downloadTexture(0, false);
        return image;
    }

    /** Pixels as ARGB, for the pure analysis below (which unit tests feed directly). */
    public interface Pixels {
        int width();

        int height();

        int argb(int x, int y);
    }

    private record ImagePixels(NativeImage image) implements Pixels {
        public int width() {
            return image.getWidth();
        }

        public int height() {
            return image.getHeight();
        }

        public int argb(int x, int y) {
            int abgr = image.getPixelRGBA(x, y);
            return (abgr & 0xFF00FF00) | ((abgr & 0xFF) << 16) | ((abgr >> 16) & 0xFF);
        }
    }

    // ------------------------------------------------------------------ analysis (pure)

    /**
     * Reads the 8x8 face of a standard 64-wide skin (front of the head at u 8-16, v 8-16; the hat layer's front at
     * u 40-48 is used where it covers the face, because that is what people see). HD skins scale up.
     */
    public static Palette fromImage(Pixels img) {
        int scale = Math.max(1, img.width() / 64);
        if (img.height() < 16 * scale) {
            return FALLBACK;
        }
        int[][] face = new int[8][8];
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                int base = sample(img, 8 + x, 8 + y, scale);
                int hat = img.width() >= 48 * scale ? sample(img, 40 + x, 8 + y, scale) : 0;
                face[y][x] = alpha(hat) >= 128 ? hat : base;
            }
        }
        // Face colour: the most common colour of the lower face (rows 5-7, plus row 3 for faces with a big mouth).
        Map<Integer, int[]> buckets = new HashMap<>();
        for (int y : new int[] {3, 5, 6, 7}) {
            for (int x = 0; x < 8; x++) {
                int c = face[y][x];
                if (alpha(c) < 128) {
                    continue;
                }
                int key = ((red(c) >> 4) << 8) | ((green(c) >> 4) << 4) | (blue(c) >> 4);
                int[] acc = buckets.computeIfAbsent(key, k -> new int[4]);
                acc[0]++;
                acc[1] += red(c);
                acc[2] += green(c);
                acc[3] += blue(c);
            }
        }
        if (buckets.isEmpty()) {
            return FALLBACK;
        }
        int[] best = buckets.values().stream().max((a, b) -> Integer.compare(a[0], b[0])).orElseThrow();
        int skin = rgb(best[1] / best[0], best[2] / best[0], best[3] / best[0]);

        // Painted mouth: clearly darker pixels in the mouth rows (5-7), middle six columns.
        double skinLum = luminance(skin);
        int n = 0, r = 0, g = 0, b = 0;
        for (int y = 5; y < 8; y++) {
            for (int x = 1; x < 7; x++) {
                int c = face[y][x];
                if (alpha(c) < 128) {
                    continue;
                }
                if (luminance(c) < skinLum * 0.78 && distance(c, skin) > 40) {
                    n++;
                    r += red(c);
                    g += green(c);
                    b += blue(c);
                }
            }
        }
        int lip = n >= 2 ? rgb(r / n, g / n, b / n) : scaleColor(skin, 0.58);
        int inside = scaleColor(lip, 0.4);

        // Teeth: off-white, pulled toward the face's lightest colour.
        int lightest = skin;
        for (int[] row : face) {
            for (int c : row) {
                if (alpha(c) >= 128 && luminance(c) > luminance(lightest)) {
                    lightest = c;
                }
            }
        }
        int teeth = mix(0xFFECE8DC, lightest, 0.4);
        return new Palette(lip, inside, teeth);
    }

    private static int sample(Pixels img, int u, int v, int scale) {
        return img.argb(u * scale + scale / 2, v * scale + scale / 2);
    }

    private static int alpha(int c) {
        return c >>> 24;
    }

    private static int red(int c) {
        return (c >> 16) & 0xFF;
    }

    private static int green(int c) {
        return (c >> 8) & 0xFF;
    }

    private static int blue(int c) {
        return c & 0xFF;
    }

    private static int rgb(int r, int g, int b) {
        return 0xFF000000 | (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    private static double luminance(int c) {
        return 0.2126 * red(c) + 0.7152 * green(c) + 0.0722 * blue(c);
    }

    private static double distance(int a, int b) {
        int dr = red(a) - red(b), dg = green(a) - green(b), db = blue(a) - blue(b);
        return Math.sqrt(dr * dr + dg * dg + db * db);
    }

    private static int scaleColor(int c, double f) {
        return rgb((int) (red(c) * f), (int) (green(c) * f), (int) (blue(c) * f));
    }

    private static int mix(int a, int b, double t) {
        return rgb((int) (red(a) + (red(b) - red(a)) * t), (int) (green(a) + (green(b) - green(a)) * t),
                (int) (blue(a) + (blue(b) - blue(a)) * t));
    }
}
