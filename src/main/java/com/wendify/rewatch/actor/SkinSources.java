package com.wendify.rewatch.actor;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.properties.Property;
import com.mojang.blaze3d.platform.NativeImage;
import com.wendify.rewatch.format.RecordingFiles;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.PuppetSpec;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.resources.PlayerSkin;
import org.jetbrains.annotations.Nullable;

/** Where a player puppet's skin comes from: a recorded player, a player name (looked up once), or a PNG file. */
public final class SkinSources {
    public static final String SKINS_DIR = "skins";
    public static final String ASSETS_SUFFIX = ".assets";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private static final Map<String, CompletableFuture<PuppetSpec.Skin>> LOOKUPS = new ConcurrentHashMap<>();
    @Nullable
    private static HttpClient client;

    private SkinSources() {
    }

    // ------------------------------------------------------------------ copy a recorded player

    /** The player's skin as recorded: its profile's signed textures property and arm width. */
    public static PuppetSpec.Skin fromPlayer(AbstractClientPlayer p) {
        String value = null, signature = null;
        for (Property prop : p.getGameProfile().getProperties().get("textures")) {
            value = prop.value();
            signature = prop.signature();
            break;
        }
        boolean slim;
        try {
            slim = p.getSkin().model() == PlayerSkin.Model.SLIM;
        } catch (RuntimeException e) {
            slim = false;
        }
        if (value != null) {
            Boolean fromTextures = slimFromTextures(value);
            if (fromTextures != null) {
                slim = fromTextures;
            }
        }
        return new PuppetSpec.Skin(null, p.getUUID().toString(), value, signature, p.getGameProfile().getName(), slim);
    }

    // ------------------------------------------------------------------ look up by name

    /**
     * Looks a player name up on Mojang's public profile service (only ever called when the user presses Look up).
     * One request pair per name per session: the result is cached. Fails with a message fit to show the user.
     */
    public static CompletableFuture<PuppetSpec.Skin> lookUp(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (!NAME.matcher(trimmed).matches()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("\"" + trimmed + "\" is not a valid player name"));
        }
        String key = trimmed.toLowerCase(Locale.ROOT);
        CompletableFuture<PuppetSpec.Skin> f = LOOKUPS.computeIfAbsent(key, k -> CompletableFuture.supplyAsync(() -> fetch(trimmed)));
        // Failures are not kept: the user may be back online on the next try.
        f.whenComplete((s, err) -> {
            if (err != null) {
                LOOKUPS.remove(key, f);
            }
        });
        return f;
    }

    private static synchronized HttpClient client() {
        if (client == null) {
            client = HttpClient.newBuilder().connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NORMAL).build();
        }
        return client;
    }

    private static PuppetSpec.Skin fetch(String name) {
        JsonObject profile = get("https://api.mojang.com/users/profiles/minecraft/" + name, name);
        if (profile == null || !profile.has("id")) {
            throw new CompletionException(new IOException("No player is called " + name));
        }
        String id = profile.get("id").getAsString();
        String realName = profile.has("name") ? profile.get("name").getAsString() : name;
        JsonObject full = get("https://sessionserver.mojang.com/session/minecraft/profile/" + id + "?unsigned=false", name);
        if (full == null || !full.has("properties")) {
            throw new CompletionException(new IOException("No skin found for " + realName));
        }
        String value = null, signature = null;
        for (JsonElement el : full.getAsJsonArray("properties")) {
            JsonObject o = el.getAsJsonObject();
            if ("textures".equals(o.get("name").getAsString())) {
                value = o.get("value").getAsString();
                signature = o.has("signature") ? o.get("signature").getAsString() : null;
            }
        }
        if (value == null) {
            throw new CompletionException(new IOException("No skin found for " + realName));
        }
        Boolean slim = slimFromTextures(value);
        return new PuppetSpec.Skin(null, dashed(id), value, signature, realName, Boolean.TRUE.equals(slim));
    }

    @Nullable
    private static JsonObject get(String url, String name) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).header("User-Agent", "ReWatch")
                .header("Accept", "application/json").GET().build();
        HttpResponse<String> res;
        try {
            res = client().send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(new IOException("Lookup cancelled"));
        } catch (IOException e) {
            throw new CompletionException(new IOException("Could not reach Mojang's profile service (offline?)"));
        }
        int code = res.statusCode();
        if (code == 204 || code == 404) {
            throw new CompletionException(new IOException("No player is called " + name));
        }
        if (code == 429) {
            throw new CompletionException(new IOException("Too many lookups, try again in a minute"));
        }
        if (code != 200) {
            throw new CompletionException(new IOException("Mojang's profile service answered " + code));
        }
        try {
            JsonElement el = JsonParser.parseString(res.body());
            return el.isJsonObject() ? el.getAsJsonObject() : null;
        } catch (RuntimeException e) {
            throw new CompletionException(new IOException("Mojang's profile service sent an unreadable answer"));
        }
    }

    /** Whether the textures property names the slim model; null when it cannot be read or has no skin. */
    @Nullable
    static Boolean slimFromTextures(String value) {
        try {
            JsonObject root = JsonParser.parseString(new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8))
                    .getAsJsonObject();
            JsonObject textures = root.getAsJsonObject("textures");
            if (textures == null || !textures.has("SKIN")) {
                return null;
            }
            JsonObject skin = textures.getAsJsonObject("SKIN");
            JsonObject meta = skin.has("metadata") ? skin.getAsJsonObject("metadata") : null;
            return meta != null && meta.has("model") && "slim".equals(meta.get("model").getAsString());
        } catch (RuntimeException e) {
            return null;
        }
    }

    static String dashed(String id) {
        if (id.length() != 32) {
            return id;
        }
        return id.substring(0, 8) + "-" + id.substring(8, 12) + "-" + id.substring(12, 16) + "-" + id.substring(16, 20) + "-"
                + id.substring(20);
    }

    // ------------------------------------------------------------------ PNG files

    /** The open recording's asset folder, {@code <recording>.assets/} beside the .rwr (it may not exist yet). */
    public static Path assetsDir() {
        ReplaySession session = ReplaySession.current();
        if (session == null) {
            throw new IllegalStateException("No replay is open");
        }
        return assetsDir(session.file());
    }

    public static Path assetsDir(Path rwr) {
        return rwr.resolveSibling(RecordingFiles.baseName(rwr) + ASSETS_SUFFIX);
    }

    /** A skin file's place in the open recording's asset folder, or null when no replay is open. */
    @Nullable
    public static Path skinFile(String file) {
        ReplaySession session = ReplaySession.current();
        return session == null ? null : assetsDir(session.file()).resolve(SKINS_DIR).resolve(file);
    }

    /**
     * Copies a skin PNG (64x64, or legacy 64x32, which is converted) into {@code assetsDir/skins/} and returns the
     * skin naming it. The arm width is guessed from the image (slim skins leave the outer arm column empty).
     */
    public static PuppetSpec.Skin importPng(Path png, Path assetsDir) throws IOException {
        byte[] bytes = Files.readAllBytes(png);
        NativeImage image;
        try (InputStream in = new java.io.ByteArrayInputStream(bytes)) {
            image = NativeImage.read(in);
        } catch (IOException e) {
            throw new IOException("Not a PNG image");
        }
        try {
            int w = image.getWidth(), h = image.getHeight();
            if (w != 64 || (h != 64 && h != 32)) {
                throw new IOException("A skin must be 64x64 or 64x32 pixels, this is " + w + "x" + h);
            }
            String fileName = png.getFileName().toString();
            String base = fileName.toLowerCase(Locale.ROOT).endsWith(".png") ? fileName.substring(0, fileName.length() - 4) : fileName;
            base = RecordingFiles.sanitize(base);
            Path dir = assetsDir.resolve(SKINS_DIR);
            Files.createDirectories(dir);
            boolean slim = false;
            if (h == 32) {
                NativeImage wide = legacyToModern(image);
                image = wide;
                Path target = free(dir, base, null);
                image.writeToFile(target);
                return new PuppetSpec.Skin(target.getFileName().toString(), null, null, null, base, false);
            }
            slim = (image.getPixelRGBA(54, 20) >>> 24) == 0 && (image.getPixelRGBA(55, 31) >>> 24) == 0;
            Path target = free(dir, base, bytes);
            if (!Files.exists(target)) {
                Files.write(target, bytes);
            }
            return new PuppetSpec.Skin(target.getFileName().toString(), null, null, null, base, slim);
        } finally {
            image.close();
        }
    }

    /** {@code base.png}, or {@code base (2).png} ... ; an existing file with the same bytes is reused. */
    private static Path free(Path dir, String base, @Nullable byte[] same) throws IOException {
        for (int i = 1; ; i++) {
            Path p = dir.resolve(i == 1 ? base + ".png" : base + " (" + i + ").png");
            if (!Files.exists(p)) {
                return p;
            }
            if (same != null && Arrays.equals(Files.readAllBytes(p), same)) {
                return p;
            }
        }
    }

    /** A 64x32 skin in the 64x64 layout (left arm and leg mirrored from the right), as the game does for old skins. */
    private static NativeImage legacyToModern(NativeImage old) {
        NativeImage img = new NativeImage(64, 64, true);
        img.copyFrom(old);
        old.close();
        img.fillRect(0, 32, 64, 32, 0);
        img.copyRect(4, 16, 16, 32, 4, 4, true, false);
        img.copyRect(8, 16, 16, 32, 4, 4, true, false);
        img.copyRect(0, 20, 24, 32, 4, 12, true, false);
        img.copyRect(4, 20, 16, 32, 4, 12, true, false);
        img.copyRect(8, 20, 8, 32, 4, 12, true, false);
        img.copyRect(12, 20, 16, 32, 4, 12, true, false);
        img.copyRect(44, 16, -8, 32, 4, 4, true, false);
        img.copyRect(48, 16, -8, 32, 4, 4, true, false);
        img.copyRect(40, 20, 0, 32, 4, 12, true, false);
        img.copyRect(44, 20, -8, 32, 4, 12, true, false);
        img.copyRect(48, 20, -16, 32, 4, 12, true, false);
        img.copyRect(52, 20, -8, 32, 4, 12, true, false);
        return img;
    }
}
