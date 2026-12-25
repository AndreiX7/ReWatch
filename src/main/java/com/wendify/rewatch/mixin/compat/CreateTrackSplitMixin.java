package com.wendify.rewatch.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.wendify.rewatch.compat.CreateRails;
import com.wendify.rewatch.replay.ReplaySession;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * When a track is cut in two, the server names the half that becomes a new network, but Create's client leaves the old
 * name to whichever half it comes across first. In the game a wrong guess is noticed within seconds and the server sends
 * the network again. A replay has no server to ask: trains on that track would stand still from then on. So the half
 * without a new name goes first.
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.trains.graph.TrackGraph", remap = false)
public abstract class CreateTrackSplitMixin {
    @Shadow
    Map<Object, Object> nodes;
    @Shadow
    Map<Integer, Object> nodesById;
    @Shadow
    Map<Object, Map<Object, Object>> connectionsByNode;

    @ModifyExpressionValue(method = "findDisconnectedGraphs", require = 0,
            at = @At(value = "INVOKE", target = "Ljava/util/stream/Stream;findFirst()Ljava/util/Optional;"))
    private Optional<Object> rewatch$oldNameFirst(Optional<Object> first, @Local(argsOnly = true) Map<Integer, ?> newNames,
            @Local(ordinal = 1) Set<Object> remaining) {
        if (newNames == null || ReplaySession.current() == null || remaining.size() != nodes.size()) {
            return first;
        }
        Object kept = CreateRails.placeInKeptPart(nodes, nodesById, connectionsByNode, newNames.keySet());
        return kept == null ? first : Optional.of(kept);
    }
}
