package com.wendify.rewatch.actor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class SkinSourcesTest {
    private static String b64(String json) {
        return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void slimFromTexturesReadsModelMetadata() {
        assertEquals(Boolean.TRUE, SkinSources.slimFromTextures(
                b64("{\"textures\":{\"SKIN\":{\"url\":\"u\",\"metadata\":{\"model\":\"slim\"}}}}")));
        assertEquals(Boolean.FALSE, SkinSources.slimFromTextures(b64("{\"textures\":{\"SKIN\":{\"url\":\"u\"}}}")));
        assertNull(SkinSources.slimFromTextures(b64("{\"textures\":{}}")));
        assertNull(SkinSources.slimFromTextures("not base64 !!"));
    }

    @Test
    void dashesProfileIds() {
        assertEquals("069a79f4-44e9-4726-a5be-fca90e38aaf5", SkinSources.dashed("069a79f444e94726a5befca90e38aaf5"));
        assertEquals("short", SkinSources.dashed("short"));
    }

    @Test
    void assetsDirSitsBesideTheRecording() {
        Path rwr = Path.of("replays", "My day.rwr");
        assertEquals(Path.of("replays", "My day.assets"), SkinSources.assetsDir(rwr));
    }
}
