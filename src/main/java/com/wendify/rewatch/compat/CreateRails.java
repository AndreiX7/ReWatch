package com.wendify.rewatch.compat;

import com.wendify.rewatch.ReWatch;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * Create keeps its rail network, signals and trains outside the world and only hears about changes to them, so neither
 * a world snapshot nor emptying the world touches them. After a jump back the rails would still be those of the later
 * moment, and trains on rails that changed in between would stand still.
 */
public final class CreateRails {
    private static final Set<String> MESSAGES = Set.of("sync_rail_graph", "sync_edge_group", "add_train", "remove_train",
            "s_configure_train");

    private CreateRails() {
    }

    /** Whether a packet changes Create's rail network, signals or trains. */
    public static boolean changedBy(@Nullable Packet<?> packet) {
        return packet instanceof ClientboundCustomPayloadPacket custom && changedBy(custom.payload().type().id());
    }

    static boolean changedBy(ResourceLocation message) {
        return message.getNamespace().equals("create") && MESSAGES.contains(message.getPath());
    }

    /**
     * A place on the part of a cut-up rail network that keeps its name.
     *
     * @param nodes       the points of the network by their place
     * @param byId        the same points by their number
     * @param connections the points each point is connected to
     * @param renamed     a point of every part that gets a new name
     * @return null if every part gets a new name
     */
    @Nullable
    public static <P, N> P placeInKeptPart(Map<P, N> nodes, Map<Integer, N> byId,
            Map<N, ? extends Map<N, ?>> connections, Set<Integer> renamed) {
        Set<N> reached = new HashSet<>();
        Deque<N> open = new ArrayDeque<>();
        for (Integer id : renamed) {
            N node = byId.get(id);
            if (node != null && reached.add(node)) {
                open.add(node);
            }
        }
        while (!open.isEmpty()) {
            Map<N, ?> next = connections.get(open.remove());
            if (next != null) {
                for (N node : next.keySet()) {
                    if (reached.add(node)) {
                        open.add(node);
                    }
                }
            }
        }
        for (Map.Entry<P, N> entry : nodes.entrySet()) {
            if (!reached.contains(entry.getValue())) {
                return entry.getKey();
            }
        }
        return null;
    }

    /** Forgets every rail, signal and train, as Create does on leaving a server. */
    public static void clear() {
        if (ModList.get() == null || !ModList.get().isLoaded("create")) {
            return;
        }
        try {
            Object railways = Class.forName("com.simibubi.create.CreateClient").getField("RAILWAYS").get(null);
            railways.getClass().getMethod("cleanUp").invoke(railways);
        } catch (ReflectiveOperationException | LinkageError e) {
            ReWatch.LOGGER.warn("Could not reset Create's rail network; trains may stand still after a jump", e);
        }
    }
}
