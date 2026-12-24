package com.wendify.rewatch.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.datafixers.util.Pair;
import com.wendify.rewatch.record.PacketCodec;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.Int2FloatMaps;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.BrandPayload;
import net.minecraft.network.protocol.configuration.ClientboundFinishConfigurationPacket;
import net.minecraft.network.protocol.configuration.ClientboundUpdateEnabledFeaturesPacket;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.payload.ModdedNetworkQueryPayload;
import net.neoforged.neoforge.registries.BaseMappedRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Potions with custom effects carry one more field from a NeoForge server; reading must match the recorded server. */
class RecordedServerTest {
    private static RegistryAccess registries;

    @BeforeAll
    static void bootstrap() throws ReflectiveOperationException {
        // The game's registries ask the loader for its mods; outside a running game there are none.
        LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // Done by NeoForge while the game loads: these registries may be sent by number.
        Method setSync = BaseMappedRegistry.class.getDeclaredMethod("setSync", boolean.class);
        setSync.setAccessible(true);
        for (Registry<?> r : List.of(BuiltInRegistries.ITEM, BuiltInRegistries.DATA_COMPONENT_TYPE,
                BuiltInRegistries.MOB_EFFECT, BuiltInRegistries.POTION)) {
            setSync.invoke(r, true);
        }
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    @Test
    void potionsFromAServerWithoutNeoForgeAreRead() {
        roundTrip(ConnectionType.OTHER, playbackType(brand("vanilla")));
    }

    @Test
    void potionsFromAServerWithNeoForgeAreRead() {
        roundTrip(ConnectionType.NEOFORGE, playbackType(query(), brand("neoforge")));
    }

    @Test
    void everyConfigurationPhaseCountsForItself() {
        RecordedServer server = new RecordedServer();
        assertNull(server.note(query()));
        assertEquals(ConnectionType.NEOFORGE, server.note(ClientboundFinishConfigurationPacket.INSTANCE));
        // Behind a proxy the next server can be of another kind.
        assertNull(server.note(brand("Paper")));
        assertEquals(ConnectionType.OTHER, server.note(ClientboundFinishConfigurationPacket.INSTANCE));
        assertNull(server.note(query()));
        assertEquals(ConnectionType.NEOFORGE, server.note(ClientboundFinishConfigurationPacket.INSTANCE));
    }

    /** The type playback reads the play packets with, after these configuration packets. */
    private static ConnectionType playbackType(Packet<?>... configuration) {
        RecordedServer server = new RecordedServer();
        for (Packet<?> p : configuration) {
            // From its recorded bytes, as in a replay.
            assertNull(server.note(decode(ConfigurationProtocols.CLIENTBOUND, PacketCodec.encode(ConfigurationProtocols.CLIENTBOUND, p))));
        }
        assertNull(server.note(new ClientboundUpdateEnabledFeaturesPacket(Set.of())));
        return server.note(ClientboundFinishConfigurationPacket.INSTANCE);
    }

    /** A NeoForge server's first configuration packet: which channels does the client have? */
    private static Packet<?> query() {
        return new ClientboundCustomPayloadPacket(new ModdedNetworkQueryPayload(Map.of()));
    }

    private static Packet<?> brand(String name) {
        return new ClientboundCustomPayloadPacket(new BrandPayload(name));
    }

    private static ProtocolInfo<?> protocol(ConnectionType type) {
        return GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(registries, type));
    }

    /** Recorded from a server of one type, read by playback as another, then through a seek snapshot. */
    private static void roundTrip(ConnectionType recorded, ConnectionType playback) {
        ItemStack potion = potion();
        List<Packet<?>> packets = List.of(
                new ClientboundContainerSetSlotPacket(0, 1, 5, potion),
                new ClientboundSetEquipmentPacket(7, List.of(Pair.of(EquipmentSlot.MAINHAND, potion),
                        Pair.of(EquipmentSlot.OFFHAND, new ItemStack(Items.STICK)))),
                new ClientboundSetEntityDataPacket(8, List.of(
                        new SynchedEntityData.DataValue<>(8, EntityDataSerializers.ITEM_STACK, potion))));
        ProtocolInfo<?> from = protocol(recorded);
        ProtocolInfo<?> to = protocol(playback);
        List<Packet<?>> read = packets.stream().<Packet<?>>map(p -> decode(to, PacketCodec.encode(from, p))).toList();
        check(potion, read);
        check(potion, SnapshotStore.encode(to, read, Int2FloatMaps.EMPTY_MAP, 0, 0, false).decode(to));
    }

    private static void check(ItemStack potion, List<Packet<?>> packets) {
        assertEquals(3, packets.size());
        same(potion, assertInstanceOf(ClientboundContainerSetSlotPacket.class, packets.get(0)).getItem());
        var slots = assertInstanceOf(ClientboundSetEquipmentPacket.class, packets.get(1)).getSlots();
        same(potion, slots.get(0).getSecond());
        assertTrue(slots.get(1).getSecond().is(Items.STICK));
        same(potion, (ItemStack) assertInstanceOf(ClientboundSetEntityDataPacket.class, packets.get(2)).packedItems().get(0).value());
    }

    private static void same(ItemStack expected, ItemStack actual) {
        assertTrue(ItemStack.isSameItemSameComponents(expected, actual), () -> expected.getComponents() + " became " + actual.getComponents());
    }

    private static ItemStack potion() {
        ItemStack stack = new ItemStack(Items.POTION);
        stack.set(DataComponents.POTION_CONTENTS, new PotionContents(Optional.empty(), Optional.of(0x3366FF), List.of(
                new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 1200, 2),
                new MobEffectInstance(MobEffects.JUMP, 600, 1))));
        return stack;
    }

    /** As playback does it: one packet, no check for bytes left over. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Packet<?> decode(ProtocolInfo<?> protocol, byte[] data) {
        ByteBuf buf = Unpooled.wrappedBuffer(data);
        return (Packet<?>) ((StreamCodec) protocol.codec()).decode(buf);
    }
}
