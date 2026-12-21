package com.wendify.rewatch;

import com.wendify.rewatch.client.ClientEvents;
import com.wendify.rewatch.client.Keybinds;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ReWatch: record gameplay, fly a cinematic camera through it on a keyframe timeline, export it as video.
 * Entirely client-side: it needs nothing on the server and works on any server.
 */
@Mod(value = ReWatch.MOD_ID, dist = Dist.CLIENT)
public final class ReWatch {
    public static final String MOD_ID = "rewatch";
    public static final Logger LOGGER = LoggerFactory.getLogger("ReWatch");

    public ReWatch(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, ReWatchConfig.SPEC);
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        modBus.addListener(Keybinds::register);
        modBus.addListener(ClientEvents::registerLayers);
        modBus.addListener(net.neoforged.neoforge.client.event.EntityRenderersEvent.AddLayers.class, com.wendify.rewatch.actor.MouthLayer::addLayers);
        modBus.addListener((net.neoforged.neoforge.client.event.RegisterShadersEvent event) -> {
            try {
                com.wendify.rewatch.render.DepthOfField.registerShader(event);
                com.wendify.rewatch.render.ColorGrade.registerShader(event);
            } catch (java.io.IOException e) {
                LOGGER.error("Could not load the depth of field shader", e);
            }
        });
        NeoForge.EVENT_BUS.register(ClientEvents.class);
    }
}
