package com.wendify.rewatch.actor;

import net.minecraft.world.entity.Entity;

/**
 * Entity ids for puppets: a block of 16 per puppet from 0x6000_0000 (multipart entities such as the Ender Dragon give
 * their parts the next ids), far above the ids a server hands out and below ReWatch's camera entity.
 */
public final class PuppetIds {
    public static final int BASE = 0x6000_0000;
    public static final int BLOCK = 16;
    /** Blocks available (the camera entity sits at Integer.MAX_VALUE - 7). */
    public static final int BLOCKS = 0x1000_0000 / BLOCK;

    private PuppetIds() {
    }

    public static boolean inRange(int id) {
        return id >= BASE && id < BASE + BLOCKS * BLOCK;
    }

    public static boolean isPuppet(Entity e) {
        return e != null && inRange(e.getId());
    }

    public static int idFor(int block) {
        return BASE + Math.floorMod(block, BLOCKS) * BLOCK;
    }
}
