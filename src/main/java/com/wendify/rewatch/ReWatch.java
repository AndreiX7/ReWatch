package com.wendify.rewatch;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(value = ReWatch.MOD_ID, dist = Dist.CLIENT)
public final class ReWatch {
    public static final String MOD_ID = "rewatch";
    public static final Logger LOGGER = LoggerFactory.getLogger("ReWatch");

    public ReWatch(IEventBus modBus, ModContainer container) {
    }
}
