package com.wendify.rewatch.record;

import com.mojang.datafixers.util.Pair;
import com.wendify.rewatch.compat.Ships;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * A server never tells a player about their own body: it is the client that moves it. So while recording, this writes
 * the packets a server would send to <em>other</em> players about the recording player, every tick: appear, move,
 * turn the head, swing an arm, change pose or equipment. In playback the recording player then shows up as a normal
 * player that the camera can watch.
 */
final class SelfPlayerSynth {
    @Nullable
    private ClientLevel lastLevel;
    @Nullable
    private LocalPlayer lastPlayer;
    private double lastX = Double.NaN, lastY, lastZ;
    private float lastYaw, lastPitch;
    private byte lastHead;
    private boolean lastOnGround;
    private byte[] lastData = new byte[0];
    private byte[] lastEquipment = new byte[0];
    private int ticksSinceFullSync;
    private final OwnVehicle vehicle = new OwnVehicle();
    /** The flying ship the player is on, or null. */
    @Nullable
    private Object ship;

    /** From the network thread: whether the server only repeats where the player steered their own vehicle to. */
    boolean isEcho(Packet<?> packet) {
        return vehicle.isEcho(packet);
    }

    /** Forget everything, so the next tick re-sends the player in full (after a respawn or dimension change too). */
    void reset() {
        lastLevel = null;
        lastPlayer = null;
        ship = null;
        vehicle.reset();
    }

    void tick(LocalPlayer player, ClientLevel level, ProtocolInfo<?> protocol, Consumer<byte[]> out) {
        List<Packet<?>> packets = new ArrayList<>();
        boolean full = player != lastPlayer || level != lastLevel;
        if (full) {
            lastPlayer = player;
            lastLevel = level;
            packets.add(WorldSnapshot.addEntity(player));
            // Already riding (a boat, a horse...): the snapshot's passenger list for that vehicle was written before
            // this player existed in the replay, so it lost them. Seat them again now that they do.
            if (player.getVehicle() != null) {
                packets.add(new ClientboundSetPassengersPacket(player.getVehicle()));
            }
            lastData = new byte[0];
            lastEquipment = new byte[0];
            lastX = Double.NaN;
            ticksSinceFullSync = 0;
        }

        vehicle.tick(player, packets::add);
        ship = Ships.shipOf(player, ship);

        // Position and body rotation: every tick something changed, and once a second anyway (as servers do).
        boolean moved = Double.isNaN(lastX) || player.getX() != lastX || player.getY() != lastY || player.getZ() != lastZ
                || player.getYRot() != lastYaw || player.getXRot() != lastPitch || player.onGround() != lastOnGround;
        if (moved || ++ticksSinceFullSync >= 20) {
            if (!player.isPassenger()) {
                packets.add(Ships.teleport(player, Ships.sentPosition(player, ship)));
            } else {
                // The seat sets a rider's position; their body still turns and looks up and down.
                packets.add(new ClientboundMoveEntityPacket.Rot(player.getId(),
                        (byte) Mth.floor(player.getYRot() * 256.0F / 360.0F),
                        (byte) Mth.floor(player.getXRot() * 256.0F / 360.0F), player.onGround()));
            }
            lastX = player.getX();
            lastY = player.getY();
            lastZ = player.getZ();
            lastYaw = player.getYRot();
            lastPitch = player.getXRot();
            lastOnGround = player.onGround();
            ticksSinceFullSync = 0;
        }
        byte head = (byte) Mth.floor(player.getYHeadRot() * 256.0F / 360.0F);
        if (full || head != lastHead) {
            packets.add(new ClientboundRotateHeadPacket(player, head));
            lastHead = head;
        }

        // A new arm swing started this tick.
        if (player.swinging && player.swingTime == 0) {
            packets.add(new ClientboundAnimatePacket(player, player.swingingArm == InteractionHand.OFF_HAND
                    ? ClientboundAnimatePacket.SWING_OFF_HAND : ClientboundAnimatePacket.SWING_MAIN_HAND));
        }

        for (Packet<?> p : packets) {
            out.accept(PacketCodec.encode(protocol, p));
        }

        // Synced data (pose, sneaking, sprinting, elytra, skin layers...) and equipment: only when they change.
        byte[] data = PacketCodec.encode(protocol,
                new ClientboundSetEntityDataPacket(player.getId(), WorldSnapshot.allValues(player.getEntityData())));
        if (!Arrays.equals(data, lastData)) {
            out.accept(data);
            lastData = data;
        }
        List<Pair<EquipmentSlot, ItemStack>> slots = new ArrayList<>();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            slots.add(Pair.of(slot, player.getItemBySlot(slot).copy()));
        }
        byte[] equipment = PacketCodec.encode(protocol, new ClientboundSetEquipmentPacket(player.getId(), slots));
        if (!Arrays.equals(equipment, lastEquipment)) {
            out.accept(equipment);
            lastEquipment = equipment;
        }
    }
}
