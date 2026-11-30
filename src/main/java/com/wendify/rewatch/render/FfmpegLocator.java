package com.wendify.rewatch.render;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.ReWatchConfig;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;

/**
 * Finds FFmpeg (ReWatch never ships it): the path set in the config, then {@code rewatch/ffmpeg} in the game folder,
 * then the PATH and the usual install places of package managers. Also works out which H.264 encoders really work on
 * this machine, by encoding a few black frames with each.
 */
public final class FfmpegLocator {
    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    private static final String EXE = WINDOWS ? "ffmpeg.exe" : "ffmpeg";

    @Nullable
    private static volatile Path cached;
    private static volatile boolean searched;
    @Nullable
    private static volatile CompletableFuture<Set<ExportSettings.Encoder>> encoders;

    private FfmpegLocator() {
    }

    /** Forget what was found, after the user changes the path or installs FFmpeg. */
    public static void reset() {
        cached = null;
        searched = false;
        encoders = null;
    }

    @Nullable
    public static Path find() {
        if (!searched) {
            cached = search();
            searched = true;
            if (cached != null) {
                ReWatch.LOGGER.info("Using FFmpeg at {}", cached);
            }
        }
        return cached;
    }

    private static List<Path> candidates() {
        List<Path> list = new ArrayList<>();
        String configured = ReWatchConfig.FFMPEG_PATH.get().trim();
        if (!configured.isEmpty()) {
            Path p = Path.of(configured);
            list.add(Files.isDirectory(p) ? p.resolve(EXE) : p);
            list.add(p.resolve("bin").resolve(EXE));
        }
        Path own = Minecraft.getInstance().gameDirectory.toPath().resolve("rewatch").resolve("ffmpeg");
        list.add(own.resolve(EXE));
        list.add(own.resolve("bin").resolve(EXE));
        String path = System.getenv("PATH");
        if (path != null) {
            for (String dir : path.split(File.pathSeparator)) {
                if (!dir.isBlank()) {
                    try {
                        list.add(Path.of(dir.trim().replace("\"", "")).resolve(EXE));
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        if (WINDOWS) {
            String local = System.getenv("LOCALAPPDATA");
            if (local != null) {
                Path winget = Path.of(local, "Microsoft", "WinGet");
                list.add(winget.resolve("Links").resolve(EXE));
                // winget's Gyan.FFmpeg package: Packages\Gyan.FFmpeg_*\ffmpeg-*\bin\ffmpeg.exe
                list.addAll(globBin(winget.resolve("Packages"), "Gyan.FFmpeg*"));
            }
            String userProfile = System.getenv("USERPROFILE");
            if (userProfile != null) {
                list.add(Path.of(userProfile, "scoop", "shims", EXE));
            }
            list.add(Path.of("C:\\ProgramData\\chocolatey\\bin", EXE));
            list.add(Path.of("C:\\ffmpeg\\bin", EXE));
        } else {
            list.add(Path.of("/opt/homebrew/bin/ffmpeg"));
            list.add(Path.of("/usr/local/bin/ffmpeg"));
            list.add(Path.of("/usr/bin/ffmpeg"));
            list.add(Path.of("/snap/bin/ffmpeg"));
        }
        return list;
    }

    private static List<Path> globBin(Path dir, String glob) {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (DirectoryStream<Path> packages = Files.newDirectoryStream(dir, glob)) {
            for (Path pkg : packages) {
                try (DirectoryStream<Path> builds = Files.newDirectoryStream(pkg)) {
                    for (Path build : builds) {
                        out.add(build.resolve("bin").resolve(EXE));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    @Nullable
    private static Path search() {
        for (Path p : candidates()) {
            if (Files.isRegularFile(p) && works(p)) {
                return p;
            }
        }
        return null;
    }

    private static boolean works(Path exe) {
        try {
            Process p = new ProcessBuilder(exe.toString(), "-hide_banner", "-version").redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String first = r.readLine();
                while (r.readLine() != null) {
                    // drain
                }
                return p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0 && first != null && first.startsWith("ffmpeg");
            }
        } catch (Exception e) {
            return false;
        }
    }

    /** The first line of {@code ffmpeg -version}, for the export screen. */
    @Nullable
    public static String version(Path exe) {
        try {
            Process p = new ProcessBuilder(exe.toString(), "-hide_banner", "-version").redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String first = r.readLine();
                while (r.readLine() != null) {
                    // drain
                }
                p.waitFor(10, TimeUnit.SECONDS);
                if (first == null) {
                    return null;
                }
                // "ffmpeg version 7.1-full_build-www.gyan.dev Copyright ..." -> "7.1-full_build-www.gyan.dev"
                String[] parts = first.split(" ");
                return parts.length >= 3 ? parts[2] : first;
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** Which encoders actually work here (the GPU ones need the right hardware and drivers). Runs in the background. */
    public static CompletableFuture<Set<ExportSettings.Encoder>> availableEncoders() {
        CompletableFuture<Set<ExportSettings.Encoder>> f = encoders;
        if (f == null) {
            f = CompletableFuture.supplyAsync(() -> {
                Set<ExportSettings.Encoder> ok = EnumSet.of(ExportSettings.Encoder.PNG);
                Path exe = find();
                if (exe == null) {
                    return ok;
                }
                ok.add(ExportSettings.Encoder.AUTO);
                for (ExportSettings.Encoder e : List.of(ExportSettings.Encoder.X264, ExportSettings.Encoder.X265,
                        ExportSettings.Encoder.NVENC, ExportSettings.Encoder.AMF, ExportSettings.Encoder.QSV)) {
                    if (testEncode(exe, codecName(e))) {
                        ok.add(e);
                    }
                }
                ReWatch.LOGGER.info("Working video encoders: {}", ok);
                return ok;
            }, Util.backgroundExecutor());
            encoders = f;
        }
        return f;
    }

    static String codecName(ExportSettings.Encoder e) {
        return switch (e) {
            case NVENC -> "h264_nvenc";
            case AMF -> "h264_amf";
            case QSV -> "h264_qsv";
            case X265 -> "libx265";
            default -> "libx264";
        };
    }

    private static boolean testEncode(Path exe, String codec) {
        try {
            Process p = new ProcessBuilder(exe.toString(), "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i",
                    "color=c=black:s=256x256:r=30:d=0.2", "-c:v", codec, "-pix_fmt", "yuv420p", "-f", "null", "-")
                    .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** The best encoder for "Auto": a GPU encoder when one works (much faster), otherwise x264. */
    public static ExportSettings.Encoder resolveAuto(Set<ExportSettings.Encoder> available) {
        for (ExportSettings.Encoder e : List.of(ExportSettings.Encoder.NVENC, ExportSettings.Encoder.AMF,
                ExportSettings.Encoder.QSV, ExportSettings.Encoder.X264)) {
            if (available.contains(e)) {
                return e;
            }
        }
        return ExportSettings.Encoder.PNG;
    }

    public static boolean isWindows() {
        return WINDOWS;
    }
}
