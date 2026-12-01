package com.wendify.rewatch.render;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * A 3D colour lookup table from a .cube file (the format editors and colourists share film looks in). Holds
 * {@code size³} output colours, red changing fastest, then green, then blue, each from 0 to 1.
 */
public record CubeLut(String title, int size, float[] rgb) {
    public static final int MAX_SIZE = 65;

    public static CubeLut read(Path file) throws IOException {
        return parse(Files.readAllLines(file, StandardCharsets.UTF_8));
    }

    public static CubeLut parse(List<String> lines) throws IOException {
        String title = "";
        int size = 0;
        float[] min = {0, 0, 0}, max = {1, 1, 1};
        float[] data = null;
        int n = 0;
        for (String raw : lines) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String upper = line.toUpperCase(Locale.ROOT);
            if (upper.startsWith("TITLE")) {
                title = line.substring(5).strip().replace("\"", "");
            } else if (upper.startsWith("LUT_3D_SIZE")) {
                size = Integer.parseInt(line.substring(11).strip());
                if (size < 2 || size > MAX_SIZE) {
                    throw new IOException("LUT size " + size + " is not supported (2 to " + MAX_SIZE + ")");
                }
                data = new float[size * size * size * 3];
            } else if (upper.startsWith("LUT_1D_SIZE")) {
                throw new IOException("1D LUTs are not supported, only 3D ones");
            } else if (upper.startsWith("DOMAIN_MIN")) {
                min = three(line.substring(10));
            } else if (upper.startsWith("DOMAIN_MAX")) {
                max = three(line.substring(10));
            } else if (Character.isLetter(line.charAt(0))) {
                // Other keywords (LUT_3D_INPUT_RANGE and the like) do not change the table.
                continue;
            } else {
                if (data == null) {
                    throw new IOException("Colour values before LUT_3D_SIZE");
                }
                if (n >= data.length) {
                    throw new IOException("More colour values than LUT_3D_SIZE allows");
                }
                float[] c = three(line);
                for (int i = 0; i < 3; i++) {
                    data[n + i] = (c[i] - min[i]) / Math.max(1e-6F, max[i] - min[i]);
                }
                n += 3;
            }
        }
        if (data == null) {
            throw new IOException("No LUT_3D_SIZE line: not a 3D .cube file");
        }
        if (n != data.length) {
            throw new IOException("Expected " + data.length / 3 + " colours, found " + n / 3);
        }
        return new CubeLut(title, size, data);
    }

    private static float[] three(String s) throws IOException {
        String[] parts = s.strip().split("\\s+");
        if (parts.length < 3) {
            throw new IOException("Expected three numbers: " + s.strip());
        }
        try {
            return new float[] {Float.parseFloat(parts[0]), Float.parseFloat(parts[1]), Float.parseFloat(parts[2])};
        } catch (NumberFormatException e) {
            throw new IOException("Not a number in: " + s.strip());
        }
    }

    /** The output colour at grid point (r, g, b). */
    public float[] at(int r, int g, int b) {
        int i = ((b * size + g) * size + r) * 3;
        return new float[] {rgb[i], rgb[i + 1], rgb[i + 2]};
    }
}
