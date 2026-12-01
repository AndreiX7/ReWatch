package com.wendify.rewatch.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.ReWatchConfig;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.Grade;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/**
 * The colour grade: applied to the finished picture after depth of field and before the HUD. Shown live while editing
 * (it can be turned off) and always in exported videos. LUTs are .cube files in {@code rewatch/luts}.
 */
public final class ColorGrade {
    private static final Map<String, Loaded> LUTS = new HashMap<>();

    @Nullable
    private static ShaderInstance shader;
    @Nullable
    private static TextureTarget scratch;
    private static Grade.Frame frame = Grade.Frame.NONE;
    private static boolean warned;

    /** A LUT file as a texture: the blue slices side by side, red across and green down each slice. */
    private record Loaded(long modified, @Nullable DynamicTexture texture, int size, @Nullable String error) {
    }

    private ColorGrade() {
    }

    public static void registerShader(RegisterShadersEvent event) throws IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(),
                ResourceLocation.fromNamespaceAndPath(ReWatch.MOD_ID, "grade"), DefaultVertexFormat.POSITION), s -> shader = s);
    }

    /** Sets the grade for the frame about to be drawn. */
    public static void setFrameGrade(@Nullable Grade.Frame f) {
        frame = f == null ? Grade.Frame.NONE : f;
    }

    /** Whether the grade shows while editing (it always shows in exported videos). */
    public static boolean livePreview() {
        return ReWatchConfig.GRADE_PREVIEW.get();
    }

    public static void setLivePreview(boolean on) {
        ReWatchConfig.GRADE_PREVIEW.set(on);
        ReWatchConfig.GRADE_PREVIEW.save();
    }

    // ------------------------------------------------------------------ the LUT folder

    public static Path lutFolder() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("rewatch").resolve("luts").toAbsolutePath().normalize();
    }

    /** The .cube files in the LUT folder, by name. */
    public static List<String> list() {
        Path dir = lutFolder();
        List<String> names = new ArrayList<>();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.list(dir)) {
                files.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".cube") && Files.isRegularFile(p))
                        .forEach(p -> names.add(p.getFileName().toString()));
            } catch (IOException e) {
                ReWatch.LOGGER.warn("Could not list the LUT folder", e);
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    /** Opens the LUT folder in the file browser, making it first if needed. */
    public static void openFolder() {
        Path dir = lutFolder();
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            ReWatch.LOGGER.warn("Could not create the LUT folder", e);
        }
        Util.getPlatform().openFile(dir.toFile());
    }

    /** Why a LUT cannot be used ("missing" when the file is gone), or null when it loads or there is none. */
    @Nullable
    public static String problem(@Nullable String name) {
        if (name == null) {
            return null;
        }
        Loaded l = load(name);
        return l == null ? "missing" : l.error;
    }

    @Nullable
    private static Loaded load(String name) {
        Path dir = lutFolder();
        Path file = dir.resolve(name).normalize();
        if (!file.startsWith(dir) || !Files.isRegularFile(file)) {
            return null;
        }
        long modified;
        try {
            modified = Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            return null;
        }
        Loaded cached = LUTS.get(name);
        if (cached != null && cached.modified == modified) {
            return cached;
        }
        if (cached != null && cached.texture != null) {
            cached.texture.close();
        }
        Loaded loaded;
        try {
            CubeLut lut = CubeLut.read(file);
            loaded = new Loaded(modified, upload(lut), lut.size(), null);
        } catch (IOException | RuntimeException e) {
            ReWatch.LOGGER.warn("Could not read LUT {}: {}", name, e.getMessage());
            loaded = new Loaded(modified, null, 0, e.getMessage() == null ? e.toString() : e.getMessage());
        }
        LUTS.put(name, loaded);
        return loaded;
    }

    private static DynamicTexture upload(CubeLut lut) {
        int n = lut.size();
        NativeImage image = new NativeImage(n * n, n, false);
        for (int b = 0; b < n; b++) {
            for (int g = 0; g < n; g++) {
                for (int r = 0; r < n; r++) {
                    float[] c = lut.at(r, g, b);
                    int abgr = 0xFF000000 | channel(c[2]) << 16 | channel(c[1]) << 8 | channel(c[0]);
                    image.setPixelRGBA(b * n + r, g, abgr);
                }
            }
        }
        DynamicTexture texture = new DynamicTexture(image);
        texture.setFilter(true, false);
        return texture;
    }

    private static int channel(float v) {
        return Math.round(Math.max(0, Math.min(1, v)) * 255);
    }

    // ------------------------------------------------------------------ drawing

    /** At the end of the world pass, after depth of field: grades the picture. */
    public static void afterLevel(RenderLevelStageEvent event) {
        ReplaySession session = ReplaySession.current();
        if (session == null || !session.isLoaded() || shader == null || frame.isNeutral()) {
            return;
        }
        boolean exporting = ExportJob.isRunning();
        if (!exporting && !livePreview()) {
            return;
        }
        try {
            // A 360 degree video is stitched from several views: a vignette on each would leave dark seams.
            draw(exporting && ExportJob.isSpherical());
        } catch (RuntimeException e) {
            if (!warned) {
                warned = true;
                ReWatch.LOGGER.warn("The colour grade could not be drawn", e);
            }
        }
    }

    private static void draw(boolean noVignette) {
        Minecraft mc = Minecraft.getInstance();
        RenderTarget main = mc.getMainRenderTarget();
        int w = main.width, h = main.height;
        if (scratch == null) {
            scratch = new TextureTarget(w, h, false, Minecraft.ON_OSX);
        } else if (scratch.width != w || scratch.height != h) {
            scratch.resize(w, h, Minecraft.ON_OSX);
        }
        ShaderInstance s = shader;
        Grade g = frame.grade();
        s.setSampler("SceneSampler", main.getColorTextureId());
        s.safeGetUniform("Exposure").set((float) Math.pow(2, g.exposure()));
        float[] wb = whiteBalance(g.temperature(), g.tint());
        s.safeGetUniform("WhiteBalance").set(wb[0], wb[1], wb[2]);
        double[] lift = g.lift().rgb(), gamma = g.gamma().rgb(), gain = g.gain().rgb();
        s.safeGetUniform("Lift").set((float) (lift[0] * 0.2), (float) (lift[1] * 0.2), (float) (lift[2] * 0.2));
        s.safeGetUniform("Gamma").set(gammaExponent(gamma[0]), gammaExponent(gamma[1]), gammaExponent(gamma[2]));
        s.safeGetUniform("Gain").set(gainFactor(gain[0]), gainFactor(gain[1]), gainFactor(gain[2]));
        s.safeGetUniform("Contrast").set((float) g.contrast());
        s.safeGetUniform("Saturation").set((float) g.saturation());
        s.safeGetUniform("Vignette").set(noVignette ? 0F : (float) g.vignette());
        s.safeGetUniform("Aspect").set(w / (float) Math.max(1, h));
        bindLut(s, "LutA", "LutSizeA", "LutWeightA", frame.lutA(), frame.weightA(), main);
        bindLut(s, "LutB", "LutSizeB", "LutWeightB", frame.lutB(), frame.weightB(), main);

        scratch.bindWrite(true);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableBlend();
        RenderSystem.disableCull();
        RenderSystem.setShader(() -> s);
        BufferBuilder quad = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
        quad.addVertex(0, 0, 0);
        quad.addVertex(1, 0, 0);
        quad.addVertex(1, 1, 0);
        quad.addVertex(0, 1, 0);
        BufferUploader.drawWithShader(quad.buildOrThrow());

        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, scratch.frameBufferId);
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, main.frameBufferId);
        GlStateManager._glBlitFrameBuffer(0, 0, w, h, 0, 0, w, h, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        main.bindWrite(true);
        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
    }

    private static void bindLut(ShaderInstance s, String sampler, String size, String weight, @Nullable String name,
                                double amount, RenderTarget fallback) {
        Loaded l = name == null || amount < 1e-4 ? null : load(name);
        if (l == null || l.texture == null) {
            // Something must be bound; with weight 0 the shader never reads it.
            s.setSampler(sampler, fallback.getColorTextureId());
            s.safeGetUniform(size).set(2F);
            s.safeGetUniform(weight).set(0F);
            return;
        }
        s.setSampler(sampler, l.texture.getId());
        s.safeGetUniform(size).set((float) l.size);
        s.safeGetUniform(weight).set((float) Math.min(1, amount));
    }

    /** Warmer is more red and less blue, magenta is less green; the overall brightness stays the same. */
    public static float[] whiteBalance(double temperature, double tint) {
        double r = 1 + 0.3 * temperature, g = 1 - 0.25 * tint, b = 1 - 0.3 * temperature;
        double luma = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        return new float[] {(float) (r / luma), (float) (g / luma), (float) (b / luma)};
    }

    // ------------------------------------------------------------------ the same maths on the CPU, for swatches

    /** Reference colours for little previews of a look (the shader's LUT step is left out). */
    public static final double[] SKY = {0.47, 0.65, 1.0}, GRASS = {0.36, 0.58, 0.25}, SKIN = {0.86, 0.62, 0.48},
            SHADOW = {0.12, 0.13, 0.16};

    /** A colour as the grade makes it (as in grade.fsh, without LUTs or vignette), each channel 0 to 1. */
    public static double[] apply(Grade g, double[] rgb) {
        float[] wb = whiteBalance(g.temperature(), g.tint());
        double[] lift = g.lift().rgb(), gamma = g.gamma().rgb(), gain = g.gain().rgb();
        double exposure = Math.pow(2, g.exposure());
        double[] c = new double[3];
        for (int i = 0; i < 3; i++) {
            double v = rgb[i] * exposure * wb[i];
            v *= gainFactor(gain[i]);
            v += lift[i] * 0.2 * (1 - v);
            v = Math.pow(Math.max(0, v), gammaExponent(gamma[i]));
            v = (v - 0.45) * g.contrast() + 0.45;
            c[i] = v;
        }
        double l = 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
        for (int i = 0; i < 3; i++) {
            c[i] = Math.max(0, Math.min(1, l + (c[i] - l) * g.saturation()));
        }
        return c;
    }

    /** {@link #apply} as an opaque ARGB colour. */
    public static int swatch(Grade g, double[] rgb) {
        double[] c = apply(g, rgb);
        return 0xFF000000 | (int) Math.round(c[0] * 255) << 16 | (int) Math.round(c[1] * 255) << 8 | (int) Math.round(c[2] * 255);
    }

    private static float gammaExponent(double v) {
        return (float) (1 / Math.max(1 + v * 0.5, 0.05));
    }

    private static float gainFactor(double v) {
        return (float) Math.max(0, 1 + v * 0.5);
    }
}
