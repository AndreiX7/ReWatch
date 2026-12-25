package com.wendify.rewatch.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class CreateRailsTest {
    @Test
    void knowsTheMessagesAboutRails() {
        assertTrue(CreateRails.changedBy(ResourceLocation.fromNamespaceAndPath("create", "sync_rail_graph")));
        assertFalse(CreateRails.changedBy(ResourceLocation.fromNamespaceAndPath("create", "s_train_honk")));
        assertFalse(CreateRails.changedBy(ResourceLocation.fromNamespaceAndPath("other", "add_train")));
    }

    /** Points 1-2-3, cut, 4-5, cut, 6. */
    @Test
    void theHalfWithoutANewNameIsFound() {
        Map<String, Integer> nodes = new HashMap<>();
        Map<Integer, Integer> byId = new HashMap<>();
        for (int i = 1; i <= 6; i++) {
            nodes.put("p" + i, i);
            byId.put(i, i);
        }
        Map<Integer, Map<Integer, String>> connections = Map.of(1, Map.of(2, ""), 2, Map.of(1, "", 3, ""), 3, Map.of(2, ""),
                4, Map.of(5, ""), 5, Map.of(4, ""));
        assertEquals("p6", CreateRails.placeInKeptPart(nodes, byId, connections, Set.of(3, 4)));
        assertTrue(Set.of("p4", "p5").contains(CreateRails.placeInKeptPart(nodes, byId, connections, Set.of(1, 6))));
        assertNull(CreateRails.placeInKeptPart(nodes, byId, connections, Set.of(2, 5, 6)));
    }
}
