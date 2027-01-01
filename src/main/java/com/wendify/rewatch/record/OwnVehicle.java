package com.wendify.rewatch.record;

import io.netty.buffer.Unpooled;
import java.util.function.Consumer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The horse or boat the recording player steers. The client moves it itself and ignores what the server says about it,
 * which is only an echo every few ticks, in uneven steps: replayed, the ride jerks. So while it is steered, its
 * position is written every tick as the client has it, and the echo is left out.
 */
final class OwnVehicle {
    /** Guards everything below: packets arrive on the network thread, ticks on the main thread. */
    private final Object lock = new Object();
    @Nullable
    private Entity steered;
    private int steeredId = -1;
    private long echoes;
    private long echoesAtLastTick;

    /** From the network thread: whether this is the server's echo of the steered vehicle's movement. */
    boolean isEcho(Packet<?> packet) {
        int id;
        if (packet instanceof ClientboundMoveEntityPacket move) {
            id = move.entityId;
        } else if (packet instanceof ClientboundTeleportEntityPacket teleport) {
            id = teleport.getId();
        } else {
            return false;
        }
        synchronized (lock) {
            if (steeredId < 0 || id != steeredId) {
                return false;
            }
            echoes++;
            return true;
        }
    }

    void reset() {
        synchronized (lock) {
            steered = null;
            steeredId = -1;
        }
    }

    void tick(LocalPlayer player, Consumer<Packet<?>> out) {
        Entity now = player.getRootVehicle();
        if (now == player || now.getControllingPassenger() != player) {
            now = null;
        }
        synchronized (lock) {
            if (steered != null && steered != now) {
                if (steered.isRemoved() || steered.level() != player.level()) {
                    steered = null;
                    steeredId = -1;
                } else if (now != null || echoes == echoesAtLastTick) {
                    // The server's next steps count from the last position it sent, so the replay has to be there too.
                    // That position is complete only once nothing that was left out is still waiting to be handled.
                    out.accept(teleport(steered, steered.getPositionCodec().decode(0, 0, 0)));
                    steered = null;
                    steeredId = -1;
                }
            }
            if (steered == null && now != null) {
                steered = now;
                steeredId = now.getId();
            }
            if (steered != null) {
                out.accept(teleport(steered, steered.position()));
            }
            echoesAtLastTick = echoes;
        }
    }

    private static ClientboundTeleportEntityPacket teleport(Entity entity, Vec3 at) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeVarInt(entity.getId());
            buf.writeDouble(at.x);
            buf.writeDouble(at.y);
            buf.writeDouble(at.z);
            buf.writeByte((byte) Mth.floor(entity.getYRot() * 256.0F / 360.0F));
            buf.writeByte((byte) Mth.floor(entity.getXRot() * 256.0F / 360.0F));
            buf.writeBoolean(entity.onGround());
            return ClientboundTeleportEntityPacket.STREAM_CODEC.decode(buf);
        } finally {
            buf.release();
        }
    }
}
