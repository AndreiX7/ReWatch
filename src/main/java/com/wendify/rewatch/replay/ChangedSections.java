package com.wendify.rewatch.replay;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;

/**
 * The 16x16x16 sections whose look any block change of the recording has touched so far.
 *
 * <p>A jump swaps the blocks of these sections in one go. Renderers such as Sodium drop the notice of a change for a
 * section whose first mesh is still being built, since they expect that mesh to be up to date. When the jump comes
 * while it is being built it is not, and the section keeps showing the moment that was left (a tower that has already
 * fallen, a wall with a hole). {@link ReplaySession} draws these sections once more when the terrain has settled.
 */
final class ChangedSections {
    private final LongOpenHashSet sections = new LongOpenHashSet();

    void note(Packet<?> packet) {
        if (packet instanceof ClientboundBlockUpdatePacket block) {
            add(block.getPos());
        } else if (packet instanceof ClientboundSectionBlocksUpdatePacket many) {
            many.runUpdates((pos, state) -> add(pos));
        } else if (packet instanceof ClientboundExplodePacket explosion) {
            explosion.getToBlow().forEach(this::add);
        }
    }

    /** The section of a block, and the sections of the blocks around it: their faces and corner shading change too. */
    void add(BlockPos pos) {
        for (int x = -1; x <= 1; x += 2) {
            for (int y = -1; y <= 1; y += 2) {
                for (int z = -1; z <= 1; z += 2) {
                    sections.add(SectionPos.asLong(SectionPos.blockToSectionCoord(pos.getX() + x),
                            SectionPos.blockToSectionCoord(pos.getY() + y), SectionPos.blockToSectionCoord(pos.getZ() + z)));
                }
            }
        }
    }

    LongSet all() {
        return sections;
    }

    void clear() {
        sections.clear();
    }
}
