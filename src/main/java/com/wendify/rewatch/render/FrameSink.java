package com.wendify.rewatch.render;

import com.wendify.rewatch.ReWatch;
import java.awt.image.BufferedImage;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.jetbrains.annotations.Nullable;

/** Where finished frames go: an FFmpeg process making the video, or numbered PNG files. Frames are RGBA, bottom row first. */
public interface FrameSink {
    void write(byte[] rgba) throws IOException;

    /** Finishes the file, with the soundtrack if there is one (a WAV file); returns what was written. */
    Path finish(@Nullable Path audio) throws IOException;

    /** Stops and removes what was written so far. */
    void abort();

    static FrameSink create(ExportSettings s, ExportSettings.Encoder encoder, Path output, Path ffmpeg) throws IOException {
        if (encoder == ExportSettings.Encoder.PNG) {
            return new Png(output, s.width, s.height);
        }
        return new Ffmpeg(ffmpeg, s, encoder, output);
    }

    /** Pipes raw frames into FFmpeg, which encodes them. */
    final class Ffmpeg implements FrameSink {
        private static final int REPLACE_ATTEMPTS = 120;
        private static final long REPLACE_PAUSE_MS = 250;
        private static final int DELETE_ATTEMPTS = 40;
        private static final long DELETE_PAUSE_MS = 25;

        private final Path exe;
        private final Process process;
        private final OutputStream in;
        private final Path output;
        private final StringBuilder log = new StringBuilder();
        private final Thread logReader;
        private final boolean spherical;

        Ffmpeg(Path exe, ExportSettings s, ExportSettings.Encoder encoder, Path output) throws IOException {
            this.exe = exe;
            this.output = output;
            this.spherical = s.spherical;
            List<String> cmd = new ArrayList<>(List.of(exe.toString(), "-hide_banner", "-loglevel", "warning", "-y",
                    "-f", "rawvideo", "-pix_fmt", "rgba", "-s", s.width + "x" + s.height, "-r", Integer.toString(s.fps),
                    "-i", "-",
                    // OpenGL rows come bottom first; colours are converted with the HD (BT.709) matrix and tagged so.
                    "-vf", "vflip,scale=out_color_matrix=bt709:out_range=tv",
                    "-color_primaries", "bt709", "-color_trc", "bt709", "-colorspace", "bt709"));
            cmd.addAll(codecArgs(s, encoder));
            cmd.addAll(List.of("-pix_fmt", "yuv420p"));
            if (!s.spherical) {
                // A 360° file keeps its index at the end, where the 360° tag can be added without moving the video.
                cmd.addAll(List.of("-movflags", "+faststart"));
            }
            cmd.addAll(List.of("-metadata", "comment=Made with ReWatch", output.toString()));
            ReWatch.LOGGER.info("Starting FFmpeg: {}", String.join(" ", cmd));
            process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            in = new BufferedOutputStream(process.getOutputStream(), 1 << 20);
            logReader = new Thread(() -> {
                try (InputStream err = process.getInputStream()) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = err.read(buf)) > 0) {
                        synchronized (log) {
                            log.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                            if (log.length() > 8000) {
                                log.delete(0, log.length() - 8000);
                            }
                        }
                    }
                } catch (IOException ignored) {
                }
            }, "ReWatch FFmpeg log");
            logReader.setDaemon(true);
            logReader.start();
        }

        static List<String> codecArgs(ExportSettings s, ExportSettings.Encoder encoder) {
            int crf = s.quality.crf;
            int speed = s.quality.speed;
            return switch (encoder) {
                case NVENC -> List.of("-c:v", "h264_nvenc", "-preset", new String[] {"p6", "p5", "p3"}[speed],
                        "-tune", "hq", "-rc", "vbr", "-cq", Integer.toString(crf + 1), "-b:v", "0", "-spatial-aq", "1",
                        "-profile:v", "high");
                case AMF -> List.of("-c:v", "h264_amf", "-quality", new String[] {"quality", "balanced", "speed"}[speed],
                        "-rc", "cqp", "-qp_i", Integer.toString(crf), "-qp_p", Integer.toString(crf + 2),
                        "-qp_b", Integer.toString(crf + 4), "-profile:v", "high");
                case QSV -> List.of("-c:v", "h264_qsv", "-preset", new String[] {"slow", "medium", "fast"}[speed],
                        "-global_quality", Integer.toString(crf + 2), "-profile:v", "high");
                case X265 -> List.of("-c:v", "libx265", "-preset", new String[] {"slow", "medium", "veryfast"}[speed],
                        "-crf", Integer.toString(crf + 5), "-tag:v", "hvc1", "-x265-params", "log-level=error");
                default -> List.of("-c:v", "libx264", "-preset", new String[] {"slow", "medium", "veryfast"}[speed],
                        "-crf", Integer.toString(crf), "-profile:v", "high");
            };
        }

        @Override
        public void write(byte[] rgba) throws IOException {
            if (!process.isAlive()) {
                throw new IOException("FFmpeg stopped: " + lastLog());
            }
            try {
                in.write(rgba);
            } catch (IOException e) {
                throw new IOException("FFmpeg stopped: " + lastLog(), e);
            }
        }

        @Override
        public Path finish(@Nullable Path audio) throws IOException {
            in.close();
            try {
                if (!process.waitFor(10, TimeUnit.MINUTES)) {
                    process.destroyForcibly();
                    throw new IOException("FFmpeg did not finish");
                }
                logReader.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while finishing the video", e);
            }
            if (process.exitValue() != 0) {
                throw new IOException("FFmpeg failed (" + process.exitValue() + "): " + lastLog());
            }
            String warnings = lastLog().trim();
            if (!warnings.isEmpty()) {
                ReWatch.LOGGER.info("FFmpeg said: {}", warnings);
            }
            if (audio != null) {
                addAudio(audio);
            }
            if (spherical) {
                try {
                    SphericalMetadata.inject(output);
                } catch (IOException e) {
                    ReWatch.LOGGER.warn("Could not tag {} as a 360° video", output, e);
                }
            }
            return output;
        }

        /** Puts the soundtrack into the finished video; the picture is copied as it is. */
        private void addAudio(Path audio) throws IOException {
            Path withSound = output.resolveSibling(output.getFileName() + ".sound.mp4");
            List<String> cmd = new ArrayList<>(List.of(exe.toString(), "-hide_banner", "-loglevel", "error", "-y",
                    "-i", output.toString(), "-i", audio.toString(), "-map", "0:v", "-map", "1:a", "-c:v", "copy",
                    "-c:a", "aac", "-b:a", "192k"));
            if (!spherical) {
                cmd.addAll(List.of("-movflags", "+faststart"));
            }
            cmd.addAll(List.of("-metadata", "comment=Made with ReWatch", withSound.toString()));
            Process mux = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String said;
            try (InputStream out = mux.getInputStream()) {
                said = new String(out.readAllBytes(), StandardCharsets.UTF_8).trim();
            }
            try {
                if (!mux.waitFor(10, TimeUnit.MINUTES) || mux.exitValue() != 0) {
                    mux.destroyForcibly();
                    Files.deleteIfExists(withSound);
                    // The video is fine without sound; say why it has none.
                    ReWatch.LOGGER.warn("Could not add the sound to {}: {}", output, said);
                    return;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                Files.deleteIfExists(withSound);
                throw new IOException("Interrupted while adding the sound", e);
            }
            replace(withSound, output);
        }

        /**
         * Another program (a virus scanner, a video player, a preview in Explorer) may have the new video open for a
         * moment, and Windows then refuses to replace it: try again for a while before giving up.
         */
        private static void replace(Path from, Path to) throws IOException {
            for (int attempt = 0; ; attempt++) {
                try {
                    Files.move(from, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    return;
                } catch (java.nio.file.FileSystemException e) {
                    if (attempt >= REPLACE_ATTEMPTS) {
                        throw e;
                    }
                }
                try {
                    Thread.sleep(REPLACE_PAUSE_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted while adding the sound", e);
                }
            }
        }

        @Override
        public void abort() {
            try {
                in.close();
            } catch (IOException ignored) {
            }
            process.destroyForcibly();
            try {
                process.waitFor(5, TimeUnit.SECONDS);
                deleteUnfinished(output);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                ReWatch.LOGGER.warn("Could not delete the unfinished video {}", output, e);
            }
        }

        /** Windows holds the file for a moment (about 20 ms) after FFmpeg has ended: the first try fails there. */
        private static void deleteUnfinished(Path file) throws IOException, InterruptedException {
            for (int attempt = 0; ; attempt++) {
                try {
                    Files.deleteIfExists(file);
                    return;
                } catch (java.nio.file.FileSystemException e) {
                    if (attempt >= DELETE_ATTEMPTS) {
                        throw e;
                    }
                }
                Thread.sleep(DELETE_PAUSE_MS);
            }
        }

        public boolean isAlive() {
            return process.isAlive();
        }

        public String lastLog() {
            synchronized (log) {
                String s = log.toString().trim();
                int nl = s.lastIndexOf('\n', s.length() - 2);
                // The last few lines are the useful ones.
                return s.length() > 600 ? s.substring(Math.max(0, Math.max(nl, s.length() - 600))) : s;
            }
        }
    }

    /** Numbered PNG files in a folder: for editing software, or when FFmpeg is not there. */
    final class Png implements FrameSink {
        private final Path dir;
        private final int width, height;
        private int index;

        Png(Path dir, int width, int height) throws IOException {
            this.dir = dir;
            this.width = width;
            this.height = height;
            Files.createDirectories(dir);
        }

        @Override
        public void write(byte[] rgba) throws IOException {
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            int[] row = new int[width];
            for (int y = 0; y < height; y++) {
                int src = (height - 1 - y) * width * 4;
                for (int x = 0; x < width; x++) {
                    int i = src + x * 4;
                    row[x] = (rgba[i] & 0xFF) << 16 | (rgba[i + 1] & 0xFF) << 8 | (rgba[i + 2] & 0xFF);
                }
                image.setRGB(0, y, width, 1, row, 0, width);
            }
            ImageIO.write(image, "png", dir.resolve(String.format(Locale.ROOT, "frame_%06d.png", index++)).toFile());
        }

        @Override
        public Path finish(@Nullable Path audio) throws IOException {
            if (audio != null) {
                // Editing software lines the sound up with the frames.
                Files.copy(audio, dir.resolve("sound.wav"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            return dir;
        }

        @Override
        public void abort() {
            // Keep what was rendered: a partial image sequence is still useful.
        }
    }
}
