package com.wendify.rewatch.compat;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Makes Sodium finish all land in view within the frame while a video renders. Sodium offers this to mods that render
 * videos ("flawless frames"): it looks up the class named in our mods.toml and hands it a switch. Without it, Sodium
 * builds new land in the background and shows it a frame or more later. Nothing here may refer to Sodium or the game:
 * Sodium loads this class while the mods are still being set up.
 */
public final class SodiumLand {
    private static final List<Consumer<Boolean>> SWITCHES = new CopyOnWriteArrayList<>();
    private static volatile boolean pending;

    private SodiumLand() {
    }

    /** Called by Sodium, by this name, when it starts. */
    public static void acceptController(Function<String, Consumer<Boolean>> provider) {
        SWITCHES.add(provider.apply("rewatch"));
    }

    /** Whether Sodium offered its switch. */
    public static boolean isOffered() {
        return !SWITCHES.isEmpty();
    }

    public static void finishWithinFrame(boolean on) {
        SWITCHES.forEach(s -> s.accept(on));
    }

    /** Told after each pass over the land: whether more came into view than the pass could build. */
    public static void setPending(boolean more) {
        pending = more;
    }

    public static boolean isPending() {
        return pending;
    }
}
