package com.wendify.rewatch.actor;

import com.wendify.rewatch.actor.EventScanner.Event;
import com.wendify.rewatch.actor.EventScannerCore.Analyser;
import com.wendify.rewatch.actor.EventScannerCore.Signal;
import com.wendify.rewatch.format.PacketRecord;
import com.wendify.rewatch.format.PacketStream;
import com.wendify.rewatch.format.RecordingReader;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import org.jetbrains.annotations.Nullable;

/**
 * Reads a recording's packets and feeds the ones that matter to {@link EventScannerCore} as {@link Signal}s.
 *
 * <p>Packet ids are not hard-coded: the first packet of each id is decoded with the protocol's own codec, and if its
 * class is not one the scanner wants, every later packet with that id is skipped without decoding (chunks, light,
 * sounds, entity data ... are most of a recording). An id whose packet fails to decode three times is skipped too.
 */
final class EventScannerPackets {
    private static final int MAX_ID = 512;
    private static final byte UNKNOWN = 0, WANTED = 1, SKIP = 2;

    private EventScannerPackets() {
    }

    static List<Event> scan(RecordingReader reader, ProtocolInfo<?> protocol, BooleanSupplier cancelled) throws IOException {
        Analyser analyser = new Analyser();
        byte[] state = new byte[MAX_ID];
        byte[] failures = new byte[MAX_ID];
        try (PacketStream.Reader in = reader.openPackets()) {
            PacketRecord record;
            long count = 0;
            while ((record = in.next()) != null) {
                if ((++count & 1023) == 0 && cancelled.getAsBoolean()) {
                    throw new CancellationException();
                }
                if (record.phase() != PacketRecord.PHASE_PLAY) {
                    continue;
                }
                byte[] data = record.data();
                int[] pos = {0};
                int id = readVarInt(data, pos);
                if (id < 0 || id >= MAX_ID || state[id] == SKIP) {
                    continue;
                }
                Packet<?> packet;
                try {
                    packet = decode(protocol, data);
                } catch (Throwable t) {
                    if (++failures[id] >= 3 && state[id] == UNKNOWN) {
                        state[id] = SKIP;
                    }
                    continue;
                }
                if (state[id] == UNKNOWN) {
                    state[id] = wanted(packet) ? WANTED : SKIP;
                    if (state[id] == SKIP) {
                        continue;
                    }
                }
                Signal signal = toSignal(packet, data, pos[0]);
                if (signal != null) {
                    analyser.accept(record.timeMs(), signal);
                }
            }
        }
        return analyser.finish();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Packet<?> decode(ProtocolInfo<?> protocol, byte[] data) {
        ByteBuf buf = Unpooled.wrappedBuffer(data);
        try {
            return (Packet<?>) ((StreamCodec) protocol.codec()).decode(buf);
        } finally {
            buf.release();
        }
    }

    private static boolean wanted(Packet<?> p) {
        return p instanceof ClientboundAddEntityPacket
                || (p instanceof ClientboundMoveEntityPacket move && move.hasPosition())
                || p instanceof ClientboundTeleportEntityPacket
                || p instanceof ClientboundSetEntityMotionPacket
                || p instanceof ClientboundDamageEventPacket
                || p instanceof ClientboundHurtAnimationPacket
                || p instanceof ClientboundEntityEventPacket
                || p instanceof ClientboundRemoveEntitiesPacket
                || p instanceof ClientboundExplodePacket
                || p instanceof ClientboundAnimatePacket
                || p instanceof ClientboundPlayerCombatKillPacket
                || p instanceof ClientboundTakeItemEntityPacket
                || p instanceof ClientboundLoginPacket
                || p instanceof ClientboundRespawnPacket;
    }

    /**
     * The signal for one decoded packet. {@code bodyStart} is where the body begins in the wire bytes, for the two
     * packets that keep their entity id private.
     */
    @Nullable
    static Signal toSignal(Packet<?> packet, byte[] data, int bodyStart) {
        switch (packet) {
            case ClientboundAddEntityPacket p -> {
                return new EventScannerCore.Spawn(p.getId(), p.getUUID(), BuiltInRegistries.ENTITY_TYPE.getKey(p.getType()).toString(),
                        DefaultAttributes.hasSupplier(p.getType()), p.getData(), p.getX(), p.getY(), p.getZ(),
                        p.getXa(), p.getYa(), p.getZa());
            }
            case ClientboundMoveEntityPacket p -> {
                if (!p.hasPosition()) {
                    return null;
                }
                int[] pos = {bodyStart};
                int entityId = readVarInt(data, pos);
                return new EventScannerCore.Move(entityId, p.getXa() / 4096.0, p.getYa() / 4096.0, p.getZa() / 4096.0,
                        p.isOnGround());
            }
            case ClientboundTeleportEntityPacket p -> {
                return new EventScannerCore.Teleport(p.getId(), p.getX(), p.getY(), p.getZ(), p.isOnGround());
            }
            case ClientboundSetEntityMotionPacket p -> {
                return new EventScannerCore.Motion(p.getId(), p.getXa(), p.getYa(), p.getZa());
            }
            case ClientboundDamageEventPacket p -> {
                String type = p.sourceType().unwrapKey().map(k -> k.location().toString()).orElse("unknown");
                return p.sourcePosition()
                        .map(v -> new EventScannerCore.Damage(p.entityId(), type, p.sourceCauseId(), p.sourceDirectId(),
                                true, v.x, v.y, v.z))
                        .orElseGet(() -> new EventScannerCore.Damage(p.entityId(), type, p.sourceCauseId(), p.sourceDirectId()));
            }
            case ClientboundHurtAnimationPacket p -> {
                return new EventScannerCore.HurtAnimation(p.id(), p.yaw());
            }
            case ClientboundEntityEventPacket p -> {
                if (data.length < bodyStart + 4) {
                    return null;
                }
                int entityId = ((data[bodyStart] & 0xFF) << 24) | ((data[bodyStart + 1] & 0xFF) << 16)
                        | ((data[bodyStart + 2] & 0xFF) << 8) | (data[bodyStart + 3] & 0xFF);
                return new EventScannerCore.EntityEvent(entityId, p.getEventId());
            }
            case ClientboundRemoveEntitiesPacket p -> {
                return new EventScannerCore.Remove(p.getEntityIds().toIntArray());
            }
            case ClientboundExplodePacket p -> {
                return new EventScannerCore.Explode(p.getX(), p.getY(), p.getZ(), p.getPower());
            }
            case ClientboundAnimatePacket p -> {
                if (p.getAction() == ClientboundAnimatePacket.SWING_MAIN_HAND) {
                    return new EventScannerCore.Swing(p.getId(), false);
                }
                if (p.getAction() == ClientboundAnimatePacket.SWING_OFF_HAND) {
                    return new EventScannerCore.Swing(p.getId(), true);
                }
                return null;
            }
            case ClientboundPlayerCombatKillPacket p -> {
                return new EventScannerCore.Killed(p.playerId());
            }
            case ClientboundTakeItemEntityPacket p -> {
                return new EventScannerCore.Pickup(p.getItemId(), p.getPlayerId());
            }
            case ClientboundLoginPacket p -> {
                return new EventScannerCore.Reset();
            }
            case ClientboundRespawnPacket p -> {
                return new EventScannerCore.Reset();
            }
            default -> {
                return null;
            }
        }
    }

    /** Reads a VarInt from {@code data} at {@code pos[0]} and advances it; -1 if the bytes run out. */
    static int readVarInt(byte[] data, int[] pos) {
        int value = 0;
        int shift = 0;
        while (pos[0] < data.length && shift <= 28) {
            int b = data[pos[0]++] & 0xFF;
            value |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return value;
            }
            shift += 7;
        }
        return -1;
    }
}
