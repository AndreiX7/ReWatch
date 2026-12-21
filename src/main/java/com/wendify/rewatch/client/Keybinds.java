package com.wendify.rewatch.client;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.KeyMapping;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

/**
 * Every ReWatch key, in its own "ReWatch" category of the Controls screen. Replay keys only do something inside a
 * replay; their defaults avoid the keys a spectator already uses (movement, Space, Shift, Ctrl, E, Q, F, Tab, T, L,
 * number keys).
 */
public final class Keybinds {
    public static final String CATEGORY = "key.categories.rewatch";
    private static final List<KeyMapping> ALL = new ArrayList<>();

    // Recording, anywhere in a world.
    public static final KeyMapping TOGGLE_RECORDING = key("toggle_recording", GLFW.GLFW_KEY_F6, KeyConflictContext.UNIVERSAL);
    public static final KeyMapping ADD_MARKER = key("add_marker", GLFW.GLFW_KEY_F7, KeyConflictContext.UNIVERSAL);

    // Replay.
    public static final KeyMapping PLAY_PAUSE = key("play_pause", GLFW.GLFW_KEY_P, KeyConflictContext.IN_GAME);
    public static final KeyMapping EDIT_MODE = key("edit_mode", GLFW.GLFW_KEY_M, KeyConflictContext.IN_GAME);
    public static final KeyMapping ADD_KEYFRAME = key("add_keyframe", GLFW.GLFW_KEY_K, KeyConflictContext.IN_GAME);
    public static final KeyMapping PREVIEW_PATH = key("preview_path", GLFW.GLFW_KEY_V, KeyConflictContext.IN_GAME);
    public static final KeyMapping STEP_BACK = key("step_back", GLFW.GLFW_KEY_LEFT, KeyConflictContext.IN_GAME);
    public static final KeyMapping STEP_FORWARD = key("step_forward", GLFW.GLFW_KEY_RIGHT, KeyConflictContext.IN_GAME);
    public static final KeyMapping FASTER = key("faster", GLFW.GLFW_KEY_UP, KeyConflictContext.IN_GAME);
    public static final KeyMapping SLOWER = key("slower", GLFW.GLFW_KEY_DOWN, KeyConflictContext.IN_GAME);
    public static final KeyMapping ROLL_LEFT = key("roll_left", GLFW.GLFW_KEY_Z, KeyConflictContext.IN_GAME);
    public static final KeyMapping ROLL_RIGHT = key("roll_right", GLFW.GLFW_KEY_C, KeyConflictContext.IN_GAME);
    public static final KeyMapping FOV_IN = key("fov_in", GLFW.GLFW_KEY_MINUS, KeyConflictContext.IN_GAME);
    public static final KeyMapping FOV_OUT = key("fov_out", GLFW.GLFW_KEY_EQUAL, KeyConflictContext.IN_GAME);
    public static final KeyMapping FOCUS_NEARER = key("focus_nearer", GLFW.GLFW_KEY_COMMA, KeyConflictContext.IN_GAME);
    public static final KeyMapping FOCUS_FARTHER = key("focus_farther", GLFW.GLFW_KEY_PERIOD, KeyConflictContext.IN_GAME);
    public static final KeyMapping FOCUS_HERE = key("focus_here", GLFW.GLFW_KEY_B, KeyConflictContext.IN_GAME);
    public static final KeyMapping RESET_VIEW = key("reset_view", GLFW.GLFW_KEY_R, KeyConflictContext.IN_GAME);
    public static final KeyMapping SET_IN = key("set_in", GLFW.GLFW_KEY_I, KeyConflictContext.IN_GAME);
    public static final KeyMapping SET_OUT = key("set_out", GLFW.GLFW_KEY_O, KeyConflictContext.IN_GAME);
    public static final KeyMapping REPLAY_MARKER = key("replay_marker", GLFW.GLFW_KEY_N, KeyConflictContext.IN_GAME);
    public static final KeyMapping SPECTATE = key("spectate", GLFW.GLFW_KEY_G, KeyConflictContext.IN_GAME);
    public static final KeyMapping EXPORT = key("export", GLFW.GLFW_KEY_X, KeyConflictContext.IN_GAME);

    // Phase 0 spike (debug): pose / mouth on the entity in view. Anywhere, also outside replays.
    public static final KeyMapping DEBUG_POSE = key("debug_pose", GLFW.GLFW_KEY_J, KeyConflictContext.IN_GAME);
    public static final KeyMapping DEBUG_MOUTH = key("debug_mouth", GLFW.GLFW_KEY_U, KeyConflictContext.IN_GAME);

    private Keybinds() {
    }

    private static KeyMapping key(String name, int glfwKey, KeyConflictContext context) {
        KeyMapping k = new KeyMapping("key.rewatch." + name, context, InputConstants.Type.KEYSYM, glfwKey, CATEGORY);
        ALL.add(k);
        return k;
    }

    public static void register(RegisterKeyMappingsEvent event) {
        ALL.forEach(event::register);
    }

    /** Short name of the key bound to a mapping, for hints ("P", "Space"). */
    public static String name(KeyMapping key) {
        return key.getTranslatedKeyMessage().getString();
    }
}
