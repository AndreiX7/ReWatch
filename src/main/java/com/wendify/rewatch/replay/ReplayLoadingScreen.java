package com.wendify.rewatch.replay;

import com.wendify.rewatch.client.ui.ReplayBrowserScreen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Shown while a replay's world is being set up (registries, then the opening world state). */
public final class ReplayLoadingScreen extends Screen {
    private final ReplaySession session;
    private int ticks;

    public ReplayLoadingScreen(ReplaySession session) {
        super(Component.translatable("rewatch.replay.loading"));
        this.session = session;
    }

    @Override
    protected void init() {
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL,
                b -> session.close(new ReplayBrowserScreen(new TitleScreen()))).bounds(width / 2 - 75, height / 2 + 40, 150, 20).build());
    }

    @Override
    public void tick() {
        ticks++;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, height / 2 - 30, 0xFFFFFF);
        g.drawCenteredString(font, Component.literal(session.meta().name), width / 2, height / 2 - 14, 0xA0A0A0);
        String dots = ".".repeat(1 + (ticks / 5) % 3);
        g.drawCenteredString(font, Component.translatable("rewatch.replay.loading.world").append(dots), width / 2, height / 2 + 6, 0x808080);
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    public static boolean is(Screen screen) {
        return screen instanceof ReplayLoadingScreen;
    }
}
