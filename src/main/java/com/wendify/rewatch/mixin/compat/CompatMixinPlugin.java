package com.wendify.rewatch.mixin.compat;

import java.util.List;
import java.util.Set;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Applies each compatibility mixin only when the mod it adapts to is installed. */
public final class CompatMixinPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.contains(".DistantHorizons")) {
            return installed("distanthorizons");
        }
        if (mixinClassName.endsWith(".IrisFarMixin")) {
            return installed("iris") && installed("distanthorizons");
        }
        if (mixinClassName.endsWith(".IrisPreviousViewMixin") || mixinClassName.endsWith("SolidParticlesMixin")) {
            return installed("iris");
        }
        if (mixinClassName.contains(".Create")) {
            return installed("create");
        }
        if (mixinClassName.contains(".Sable")) {
            return installed("sable");
        }
        if (mixinClassName.endsWith(".SodiumLandMixin")) {
            return installed("sodium");
        }
        return true;
    }

    private static boolean installed(String modId) {
        LoadingModList mods = LoadingModList.get();
        return mods != null && mods.getModFileById(modId) != null;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
