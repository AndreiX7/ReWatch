package com.wendify.rewatch.client.ui;

import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** Asks for one line of text (a new name, a marker label). Enter confirms, Escape cancels. */
public final class TextPromptScreen extends Screen {
    private final Screen parent;
    private final String initial;
    private final Consumer<String> onDone;
    private EditBox box;

    public TextPromptScreen(Screen parent, Component title, String initial, Consumer<String> onDone) {
        super(title);
        this.parent = parent;
        this.initial = initial;
        this.onDone = onDone;
    }

    @Override
    protected void init() {
        box = new EditBox(font, width / 2 - 120, height / 2 - 10, 240, 20, title);
        box.setMaxLength(120);
        box.setValue(initial);
        addRenderableWidget(box);
        setInitialFocus(box);
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> confirm()).bounds(width / 2 - 120, height / 2 + 20, 116, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> onClose()).bounds(width / 2 + 4, height / 2 + 20, 116, 20).build());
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
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, height / 2 - 30, 0xFFFFFF);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
