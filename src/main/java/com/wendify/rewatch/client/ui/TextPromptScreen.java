package com.wendify.rewatch.client.ui;

import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** Asks for one line of text (a new name, a marker label). Enter confirms, Escape cancels. */
public final class TextPromptScreen extends Screen {
    private static final int W = 240, H = 74;

    private final Screen parent;
    private final String initial;
    private final Consumer<String> onDone;
    private StudioField box;
    private int px, py, pw;

    public TextPromptScreen(Screen parent, Component title, String initial, Consumer<String> onDone) {
        super(title);
        this.parent = parent;
        this.initial = initial;
        this.onDone = onDone;
    }

    @Override
    protected void init() {
        pw = Math.min(W, width - 16);
        px = (width - pw) / 2;
        py = (height - H) / 2;
        String value = box == null ? initial : box.getValue();
        box = new StudioField(font, px + 10, py + 24, pw - 20, 18, title);
        box.setMaxLength(120);
        box.setValue(value);
        addRenderableWidget(box);
        setInitialFocus(box);
        int bw = (pw - 24) / 2;
        addRenderableWidget(new StudioButton(px + 10, py + H - 26, bw, 16, CommonComponents.GUI_CANCEL, null,
                StudioButton.Style.NORMAL, b -> onClose()));
        addRenderableWidget(new StudioButton(px + pw - 10 - bw, py + H - 26, bw, 16, CommonComponents.GUI_DONE, "check",
                StudioButton.Style.ACCENT, b -> confirm()));
    }

    private void confirm() {
        String value = box.getValue().trim();
        if (!value.isEmpty()) {
            onDone.accept(value);
        } else {
            onClose();
        }
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            confirm();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        Theme.roundedBox(g, px, py, pw, H, Theme.PANEL | 0xFF000000, Theme.PANEL_BORDER);
        Icons.draw(g, "edit", px + 9, py + 6, 12, Theme.ACCENT);
        g.drawString(font, title, px + 25, py + 8, Theme.TEXT, false);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
