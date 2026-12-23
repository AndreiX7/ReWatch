package com.wendify.rewatch.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.toml.TomlParser;
import java.io.InputStream;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class SodiumLandTest {
    /** Finds and calls our class the way Sodium does when it starts: the name in mods.toml, then this one method. */
    @Test
    void sodiumFindsTheSwitchTaker() throws Throwable {
        UnmodifiableConfig toml;
        try (InputStream in = SodiumLand.class.getResourceAsStream("/META-INF/neoforge.mods.toml")) {
            toml = new TomlParser().parse(in);
        }
        Object name = ((UnmodifiableConfig) toml.get(List.of("modproperties", "rewatch"))).valueMap().get("frex:flawless_frames_handler");
        Set<String> active = new HashSet<>();
        Function<String, Consumer<Boolean>> provider = who -> on -> {
            if (on) {
                active.add(who);
            } else {
                active.remove(who);
            }
        };
        assertFalse(SodiumLand.isOffered());
        SodiumLand.finishWithinFrame(true); // without Sodium: nothing to switch, no error
        MethodHandles.publicLookup().findStatic(Class.forName((String) name), "acceptController",
                MethodType.methodType(void.class, Function.class)).invoke(provider);
        assertTrue(SodiumLand.isOffered());
        assertTrue(active.isEmpty(), "off until a video renders");
        SodiumLand.finishWithinFrame(true);
        assertEquals(Set.of("rewatch"), active);
        SodiumLand.finishWithinFrame(false);
        assertTrue(active.isEmpty());
    }
}
