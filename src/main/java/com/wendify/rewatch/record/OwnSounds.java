package com.wendify.rewatch.record;

import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

/**
 * The sounds a player makes themself (footsteps, eating, placing blocks, drawing a bow...) are played by their own
 * game straight away; the server sends them to everyone else but never back to that player. So while recording, each
 * of those is written down as the sound packet other players got, and in playback it is heard like any other sound.
 */
public final class OwnSounds {
    /** True while the game handles a sound packet from the server: that one is recorded already. */
    private static boolean fromServer;

    private OwnSounds() {
    }

    public static void handlingServerSound(boolean handling) {
        fromServer = handling;
    }

    @Nullable
    private static Recorder recorderFor(@Nullable Player player) {
        Minecraft mc = Minecraft.getInstance();
        if (fromServer || player == null || player != mc.player || !mc.isSameThread()) {
            return null;
        }
        Recorder recorder = Recorder.active();
        return recorder != null && mc.getConnection() != null && recorder.isFor(mc.getConnection().getConnection())
                ? recorder : null;
    }

    /** A sound the game plays at a place because this player did something. */
    public static void atPosition(@Nullable Player player, double x, double y, double z, Holder<SoundEvent> sound,
            SoundSource source, float volume, float pitch, long seed) {
        Recorder recorder = recorderFor(player);
        if (recorder != null) {
            recorder.recordOwn(new ClientboundSoundPacket(sound, source, x, y, z, volume, pitch, seed));
        }
    }

    /** A sound that follows an entity, played because this player did something. */
    public static void atEntity(@Nullable Player player, Entity entity, Holder<SoundEvent> sound, SoundSource source,
            float volume, float pitch, long seed) {
        Recorder recorder = recorderFor(player);
        if (recorder != null) {
            recorder.recordOwn(new ClientboundSoundEntityPacket(sound, source, entity, volume, pitch, seed));
        }
    }

    /** A sound the player's own body makes (footsteps, splashes, eating...). */
    public static void ofPlayer(Player player, SoundEvent sound, float volume, float pitch) {
        atPosition(player, player.getX(), player.getY(), player.getZ(), BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound),
                player.getSoundSource(), volume, pitch, java.util.concurrent.ThreadLocalRandom.current().nextLong());
    }
}
