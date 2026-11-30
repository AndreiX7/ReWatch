package com.wendify.rewatch.record;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import com.wendify.rewatch.format.PacketRecord;

/** Packets to and from their wire bytes using a protocol's own codec. */
public final class PacketCodec {
    private PacketCodec() {
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static byte[] encode(ProtocolInfo<?> protocol, Packet<?> packet) {
        ByteBuf buf = Unpooled.buffer(256);
        try {
            ((StreamCodec) protocol.codec()).encode(buf, packet);
            byte[] out = new byte[buf.readableBytes()];
            buf.readBytes(out);
            return out;
        } finally {
            buf.release();
        }
    }

    public static byte phaseOf(ProtocolInfo<?> protocol) {
        return protocol.id() == ConnectionProtocol.CONFIGURATION ? PacketRecord.PHASE_CONFIGURATION : PacketRecord.PHASE_PLAY;
    }
}
