package com.wendify.rewatch.timeline;

import java.util.Map;
import org.jetbrains.annotations.Nullable;

/**
 * What a puppet actor is: an entity that exists only in the replay because the timeline says so.
 *
 * @param type        entity type id ("minecraft:player" for a player puppet, else a mob type such as "minecraft:zombie")
 * @param dimension   the dimension it lives in ("minecraft:overworld"); it is only there while the replay is
 * @param skin        player puppets: how the skin is found (null: the default skin)
 * @param appearance  mobs copied from a recorded entity: its synced data and equipment (base64), else null
 * @param gear        items per equipment slot ("mainhand", "offhand", "head", "chest", "legs", "feet"): item ids
 * @param showName    draw the name tag
 * @param baby        a baby mob (where the type has one)
 * @param gait        how the legs move along the Move lane: a walk or run cycle timed to the ground speed, or none
 *                    (slides)
 */
public record PuppetSpec(String type, String dimension, @Nullable Skin skin, @Nullable String appearance,
                         Map<String, String> gear, boolean showName, boolean baby, Gait gait) {
    public static final String PLAYER = "minecraft:player";

    /** How a puppet moves its legs while it travels along its Move lane. */
    public enum Gait {
        /** Walk when slow, run when fast (blending around 4.3 blocks/s). */
        AUTO,
        /** Always a walk, faster steps as it goes faster. */
        WALK,
        /** Always a run (lean and arm swing), however slow. */
        RUN,
        /** No leg cycle: it slides. */
        NONE;

        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }

        /** The gait for a saved id; unknown or missing ids are AUTO. */
        public static Gait byId(@Nullable String id) {
            for (Gait g : values()) {
                if (g.id().equals(id)) {
                    return g;
                }
            }
            return AUTO;
        }
    }

    public PuppetSpec {
        gear = Map.copyOf(gear);
        if (gait == null) {
            gait = Gait.AUTO;
        }
    }

    /** The old form: walking on is AUTO, off is NONE. */
    public PuppetSpec(String type, String dimension, @Nullable Skin skin, @Nullable String appearance,
                      Map<String, String> gear, boolean showName, boolean baby, boolean walkFromPath) {
        this(type, dimension, skin, appearance, gear, showName, baby, walkFromPath ? Gait.AUTO : Gait.NONE);
    }

    /** Whether the legs move at all along the path (any gait but NONE). */
    public boolean walkFromPath() {
        return gait != Gait.NONE;
    }

    public boolean isPlayer() {
        return PLAYER.equals(type);
    }

    public PuppetSpec withSkin(@Nullable Skin s) {
        return new PuppetSpec(type, dimension, s, appearance, gear, showName, baby, gait);
    }

    public PuppetSpec withGear(Map<String, String> g) {
        return new PuppetSpec(type, dimension, skin, appearance, g, showName, baby, gait);
    }

    public PuppetSpec withShowName(boolean on) {
        return new PuppetSpec(type, dimension, skin, appearance, gear, on, baby, gait);
    }

    public PuppetSpec withBaby(boolean on) {
        return new PuppetSpec(type, dimension, skin, appearance, gear, showName, on, gait);
    }

    /** Walking on keeps the gait (AUTO if it was NONE); off is NONE. */
    public PuppetSpec withWalkFromPath(boolean on) {
        return withGait(on ? (gait == Gait.NONE ? Gait.AUTO : gait) : Gait.NONE);
    }

    public PuppetSpec withGait(Gait g) {
        return new PuppetSpec(type, dimension, skin, appearance, gear, showName, baby, g == null ? Gait.AUTO : g);
    }

    /**
     * A player puppet's skin. Exactly one source is used, in this order: a PNG file in the recording's asset folder,
     * then a signed textures property (copied from a recorded player, or looked up once by player name).
     *
     * @param file      PNG file name inside {@code <recording>.assets/skins/}, or null
     * @param profileId the profile the textures belong to (copied or looked up), or null
     * @param textures  the profile's "textures" property value (base64), or null
     * @param signature its signature, or null
     * @param name      the player name it came from (shown in the panel), or null
     * @param slim      slim (Alex-style) arms
     */
    public record Skin(@Nullable String file, @Nullable String profileId, @Nullable String textures,
                       @Nullable String signature, @Nullable String name, boolean slim) {
    }
}
