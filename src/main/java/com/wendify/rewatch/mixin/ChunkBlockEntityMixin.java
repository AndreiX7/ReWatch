package com.wendify.rewatch.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.wendify.rewatch.record.WorldSnapshot;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A snapshot asks every block entity for what a server would send of it. Some mods' block entities can only answer on
 * the server and fail on the client; one of them must not cost the whole snapshot, and with it the recording.
 */
@Mixin(targets = "net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData$BlockEntityInfo")
public abstract class ChunkBlockEntityMixin {
    @WrapOperation(method = "create", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/entity/BlockEntity;getUpdateTag(Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/nbt/CompoundTag;"))
    private static CompoundTag rewatch$withoutFailing(BlockEntity entity, HolderLookup.Provider registries, Operation<CompoundTag> getTag) {
        if (!WorldSnapshot.isCapturing()) {
            return getTag.call(entity, registries);
        }
        try {
            return getTag.call(entity, registries);
        } catch (Exception | LinkageError e) {
            WorldSnapshot.leftOut(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()), entity.getBlockPos(), e);
            return new CompoundTag();
        }
    }
}
