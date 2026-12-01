package com.wendify.rewatch.client.ui;

import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

/** A yes / no question in the studio style (delete a recording, watch one made with other mods). Escape says no. */
public final class ConfirmPromptScreen extends Screen {
    private final Component body;
    private final Component yes;
    private final boolean danger;
    private final BooleanConsumer onAnswer;
    private List<FormattedCharSequence> lines = List.of();
    private int px, py, pw, ph;

    public ConfirmPromptScreen(Component title, Component body, Component yes, boolean danger, BooleanConsumer onAnswer) {
        super(title);
        this.body = body;
        this.yes = yes;
        this.danger = danger;
        this.onAnswer = onAnswer;
    }

    @Override
    protected void init() {
        pw = Math.min(280, width - 16);
        lines = font.split(body, pw - 20);
        ph = 30 + lines.size() * 10 + 30;
        px = (width - pw) / 2;
        py = (height - ph) / 2;
        int bw = (pw - 24) / 2;
        addRenderableWidget(new StudioButton(px + 10, py + ph - 26, bw, 16, CommonComponents.GUI_CANCEL, null,
                StudioButton.Style.NORMAL, b -> onAnswer.accept(false)));
        addRenderableWidget(new StudioButton(px + pw - 10 - bw, py + ph - 26, bw, 16, yes, danger ? "trash" : "check",
                danger ? StudioButton.Style.DANGER : StudioButton.Style.ACCENT, b -> onAnswer.accept(true)));
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            onAnswer.accept(false);
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        Theme.roundedBox(g, px, py, pw, ph, Theme.PANEL | 0xFF000000, Theme.PANEL_BORDER);
        Icons.draw(g, danger ? "trash" : "help", px + 9, py + 6, 12, danger ? Theme.DANGER : Theme.WARNING);
        g.drawString(font, title, px + 25, py + 8, Theme.TEXT, false);
        for (int i = 0; i < lines.size(); i++) {
            g.drawString(font, lines.get(i), px + 10, py + 26 + i * 10, Theme.TEXT_DIM, false);
        }
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }
}
