package com.wendify.rewatch.actor;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.blaze3d.platform.NativeImage;
import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.timeline.PuppetSpec;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.PlayerModelPart;
import org.jetbrains.annotations.Nullable;

/**
 * A player that exists only in the replay. No tab-list entry is needed: the skin comes from the puppet's spec (a PNG
 * in the recording's asset folder, or a textures property loaded by the game's skin manager), and every skin layer
 * except the cape is shown. Its ticks are cancelled; {@link PuppetDirector} places it every frame.
 */
public class PuppetPlayer extends RemotePlayer {
    /** Loaded PNG skins by absolute path (empty: could not be loaded, do not retry every frame). */
    private static final Map<Path, Optional<ResourceLocation>> FILE_TEXTURES = new HashMap<>();
    private static int nextTexture;

    @Nullable
    private PuppetSpec.Skin skin;
    @Nullable
    private PuppetSpec.Skin loadingFor;
    @Nullable
    private CompletableFuture<PlayerSkin> loading;

    public PuppetPlayer(ClientLevel level, GameProfile profile) {
        super(level, profile);
    }

    public void setPuppetSkin(@Nullable PuppetSpec.Skin skin) {
        this.skin = skin;
    }

    @Nullable
    public PuppetSpec.Skin puppetSkin() {
        return skin;
    }

    @Override
    public PlayerSkin getSkin() {
        PuppetSpec.Skin s = skin;
        if (s == null) {
            return DefaultPlayerSkin.get(getUUID());
        }
        // A copied player with no textures (offline) wears the default skin its own id picks: keep that one.
        PlayerSkin fallback = DefaultPlayerSkin.get(getUUID());
        if (s.profileId() != null) {
            try {
                fallback = DefaultPlayerSkin.get(UUID.fromString(s.profileId()));
            } catch (IllegalArgumentException ignored) {
                // not a UUID: keep this puppet's own default
            }
        }
        PlayerSkin.Model model = s.slim() ? PlayerSkin.Model.SLIM : PlayerSkin.Model.WIDE;
        if (s.file() != null) {
            ResourceLocation tex = fileTexture(s.file());
            if (tex != null) {
                return new PlayerSkin(tex, null, null, null, model, false);
            }
        } else if (s.textures() != null) {
            PlayerSkin loaded = texturesSkin(s);
            if (loaded != null) {
                return new PlayerSkin(loaded.texture(), loaded.textureUrl(), null, loaded.elytraTexture(), model, loaded.secure());
            }
        }
        return new PlayerSkin(fallback.texture(), null, null, null, model, false);
    }

    @Override
    public boolean isModelPartShown(PlayerModelPart part) {
        return part != PlayerModelPart.CAPE;
    }

    @Override
    public boolean isSpectator() {
        return false;
    }

    @Override
    public boolean isCreative() {
        return false;
    }

    /** The skin manager's skin for a textures property: asynchronous, null until it has loaded. */
    @Nullable
    private PlayerSkin texturesSkin(PuppetSpec.Skin s) {
        if (loading == null || !Objects.equals(loadingFor, s)) {
            UUID id = getUUID();
            if (s.profileId() != null) {
                try {
                    id = UUID.fromString(s.profileId());
                } catch (IllegalArgumentException ignored) {
                    // Keep the puppet's own.
                }
            }
            GameProfile profile = new GameProfile(id, s.name() != null ? s.name() : "puppet");
            profile.getProperties().put("textures", new Property("textures", s.textures(), s.signature()));
            loadingFor = s;
            loading = Minecraft.getInstance().getSkinManager().getOrLoad(profile);
        }
        return loading.isDone() && !loading.isCompletedExceptionally() ? loading.getNow(null) : null;
    }

    /** A PNG skin from the recording's asset folder as a texture, loaded once per file. */
    @Nullable
    static ResourceLocation fileTexture(String file) {
        Path path = SkinSources.skinFile(file);
        if (path == null) {
            return null;
        }
        path = path.toAbsolutePath().normalize();
        Optional<ResourceLocation> known = FILE_TEXTURES.get(path);
        if (known != null) {
            return known.orElse(null);
        }
        ResourceLocation loc = null;
        try (InputStream in = Files.newInputStream(path)) {
            NativeImage image = NativeImage.read(in);
            if (image.getWidth() != 64 || image.getHeight() != 64) {
                image.close();
                ReWatch.LOGGER.warn("Puppet skin {} is not 64x64", path);
            } else {
                loc = ResourceLocation.fromNamespaceAndPath(ReWatch.MOD_ID, "puppet_skin/" + (nextTexture++));
                Minecraft.getInstance().getTextureManager().register(loc, new DynamicTexture(image));
            }
        } catch (Exception e) {
            ReWatch.LOGGER.warn("Could not load puppet skin {}: {}", path, e.toString());
        }
        FILE_TEXTURES.put(path, Optional.ofNullable(loc));
        return loc;
    }

    /** Frees the PNG skin textures (a replay closed, or files changed on disk). */
    public static void releaseFileTextures() {
        for (Optional<ResourceLocation> loc : FILE_TEXTURES.values()) {
            loc.ifPresent(l -> Minecraft.getInstance().getTextureManager().release(l));
        }
        FILE_TEXTURES.clear();
    }
}
