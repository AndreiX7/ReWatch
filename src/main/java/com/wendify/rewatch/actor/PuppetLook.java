package com.wendify.rewatch.actor;

import com.mojang.datafixers.util.Pair;
import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.record.WorldSnapshot;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * A mob's look, copied from a recorded entity onto a puppet: its synced entity data (colours, variants, professions,
 * modded data ...) and its equipment. Captured with {@link WorldSnapshot#entityState}, the same state snapshots
 * restore, and written with the packets' own codecs; stored base64 in the timeline. Registry ids inside are only
 * valid for the recording it was captured in, which is fine: a timeline belongs to one recording.
 *
 * <p>Format: byte version (1), varint count, then per part: byte tag (1 entity data, 2 equipment), varint length,
 * the packet's codec bytes (without a packet id).
 */
public final class PuppetLook {
    private static final int VERSION = 1;
    private static final int DATA = 1;
    private static final int EQUIPMENT = 2;

    private PuppetLook() {
    }

    /** The entity's look as base64, or null when there is nothing to copy (or it could not be encoded). */
    @Nullable
    public static String capture(Entity e) {
        if (e == null) {
            return null;
        }
        List<byte[]> parts = new ArrayList<>();
        List<Integer> tags = new ArrayList<>();
        try {
            for (Packet<?> p : WorldSnapshot.entityState(e)) {
                if (p instanceof ClientboundSetEntityDataPacket data) {
                    tags.add(DATA);
                    parts.add(encode(e, buf -> ClientboundSetEntityDataPacket.STREAM_CODEC.encode(buf, data)));
                } else if (p instanceof ClientboundSetEquipmentPacket eq) {
                    tags.add(EQUIPMENT);
                    parts.add(encode(e, buf -> ClientboundSetEquipmentPacket.STREAM_CODEC.encode(buf, eq)));
                }
            }
        } catch (RuntimeException ex) {
            ReWatch.LOGGER.warn("Could not copy the look of {}", e, ex);
            return null;
        }
        if (parts.isEmpty()) {
            return null;
        }
        RegistryFriendlyByteBuf out = new RegistryFriendlyByteBuf(Unpooled.buffer(256), e.registryAccess());
        try {
            out.writeByte(VERSION);
            out.writeVarInt(parts.size());
            for (int i = 0; i < parts.size(); i++) {
                out.writeByte(tags.get(i));
                out.writeByteArray(parts.get(i));
            }
            byte[] bytes = new byte[out.readableBytes()];
            out.readBytes(bytes);
            return Base64.getEncoder().encodeToString(bytes);
        } finally {
            out.release();
        }
    }

    /** Puts a captured look on a puppet. Values the puppet's type does not have are skipped. */
    public static void apply(Entity puppet, @Nullable String base64) {
        if (puppet == null || base64 == null || base64.isEmpty()) {
            return;
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException ex) {
            ReWatch.LOGGER.warn("Puppet look is not valid base64");
            return;
        }
        RegistryFriendlyByteBuf in = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(bytes), puppet.registryAccess());
        try {
            if (in.readByte() != VERSION) {
                ReWatch.LOGGER.warn("Puppet look has an unknown version");
                return;
            }
            int count = in.readVarInt();
            for (int i = 0; i < count; i++) {
                int tag = in.readByte();
                byte[] part = in.readByteArray();
                try {
                    applyPart(puppet, tag, part);
                } catch (RuntimeException ex) {
                    ReWatch.LOGGER.warn("Could not apply part {} of a puppet look", tag, ex);
                }
            }
        } catch (RuntimeException ex) {
            ReWatch.LOGGER.warn("Puppet look is damaged", ex);
        } finally {
            in.release();
        }
    }

    private static void applyPart(Entity puppet, int tag, byte[] part) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(part), puppet.registryAccess());
        try {
            if (tag == DATA) {
                ClientboundSetEntityDataPacket data = ClientboundSetEntityDataPacket.STREAM_CODEC.decode(buf);
                SynchedEntityData target = puppet.getEntityData();
                for (SynchedEntityData.DataValue<?> v : data.packedItems()) {
                    try {
                        // One at a time: a value the puppet's type lacks (or holds with another serializer) throws.
                        target.assignValues(List.of(v));
                    } catch (RuntimeException ignored) {
                        // Skip it.
                    }
                }
            } else if (tag == EQUIPMENT && puppet instanceof LivingEntity living) {
                ClientboundSetEquipmentPacket eq = ClientboundSetEquipmentPacket.STREAM_CODEC.decode(buf);
                for (Pair<EquipmentSlot, ItemStack> pair : eq.getSlots()) {
                    living.setItemSlot(pair.getFirst(), pair.getSecond());
                }
            }
        } finally {
            buf.release();
        }
    }

    private static byte[] encode(Entity e, java.util.function.Consumer<RegistryFriendlyByteBuf> writer) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(256), e.registryAccess());
        try {
            writer.accept(buf);
            byte[] out = new byte[buf.readableBytes()];
            buf.readBytes(out);
            return out;
        } finally {
            buf.release();
        }
    }
}
