package com.wendify.rewatch.timeline;

import org.jetbrains.annotations.Nullable;

/** Keys on an actor's later lanes (move, mouth, look), looked up and removed by id. */
public final class ActorKeys {
    private ActorKeys() {
    }

    @Nullable
    public static TrackKey<?> extraKey(Actor a, int keyId) {
        return null;
    }

    public static void removeExtra(Actor a, int keyId) {
    }
}
