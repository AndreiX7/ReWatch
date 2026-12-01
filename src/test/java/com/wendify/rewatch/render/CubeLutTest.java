package com.wendify.rewatch.render;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class CubeLutTest {
    private static List<String> identity(int n) {
        List<String> lines = new ArrayList<>();
        lines.add("# made by hand");
        lines.add("TITLE \"Identity\"");
        lines.add("LUT_3D_SIZE " + n);
        for (int b = 0; b < n; b++) {
            for (int g = 0; g < n; g++) {
                for (int r = 0; r < n; r++) {
                    lines.add(r / (n - 1.0) + " " + g / (n - 1.0) + " " + b / (n - 1.0));
                }
            }
        }
        return lines;
    }

    @Test
    void readsRedFastest() throws IOException {
        CubeLut lut = CubeLut.parse(identity(3));
        assertEquals("Identity", lut.title());
        assertEquals(3, lut.size());
        assertArrayEquals(new float[] {1, 0, 0}, lut.at(2, 0, 0), 1e-6F);
        assertArrayEquals(new float[] {0, 0.5F, 1}, lut.at(0, 1, 2), 1e-6F);
    }

    @Test
    void domainIsRescaled() throws IOException {
        List<String> lines = new ArrayList<>(List.of("LUT_3D_SIZE 2", "DOMAIN_MIN 0 0 0", "DOMAIN_MAX 2 2 2"));
        for (int i = 0; i < 8; i++) {
            lines.add("2 1 0");
        }
        assertArrayEquals(new float[] {1, 0.5F, 0}, CubeLut.parse(lines).at(1, 1, 1), 1e-6F);
    }

    @Test
    void rejectsBrokenFiles() {
        assertThrows(IOException.class, () -> CubeLut.parse(List.of("LUT_1D_SIZE 16")));
        assertThrows(IOException.class, () -> CubeLut.parse(List.of("0 0 0")));
        assertThrows(IOException.class, () -> CubeLut.parse(List.of("LUT_3D_SIZE 2", "0 0 0")));
        assertThrows(IOException.class, () -> CubeLut.parse(List.of("LUT_3D_SIZE 999")));
        assertThrows(IOException.class, () -> CubeLut.parse(List.of("LUT_3D_SIZE 2", "a b c")));
    }
}
