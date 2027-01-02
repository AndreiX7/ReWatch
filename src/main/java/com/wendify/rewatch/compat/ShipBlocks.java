package com.wendify.rewatch.compat;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.render.PendingLand;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.jetbrains.annotations.Nullable;

/**
 * Whether flying ships still have blocks to draw. Sable builds them in the background like the game builds land, but
 * with a builder of its own when Sodium draws the land, which nothing else tells about: in a video a ship would appear
 * a few frames late, or bit by bit. Everything of Sable is looked up by name; if it has changed nothing is waited for.
 */
public final class ShipBlocks {
    private static final String RENDER = "dev.ryanhcode.sable.sublevel.render.";
    @Nullable
    private static final Access ACCESS = find();
    private static boolean failed;

    private ShipBlocks() {
    }

    private static final class Access {
        final Class<?> ownBuilder, inPieces;
        final Method drawer, drawn;
        final Field builder, changed;

        Access() throws ReflectiveOperationException {
            ClassLoader loader = ShipBlocks.class.getClassLoader();
            drawer = Class.forName(RENDER + "SubLevelRenderer", false, loader).getMethod("getDispatcher");
            ownBuilder = Class.forName(RENDER + "dispatcher.ReachAroundSubLevelRenderDispatcher", false, loader);
            builder = ownBuilder.getDeclaredField("sectionRenderDispatcher");
            builder.setAccessible(true);
            drawn = Class.forName("dev.ryanhcode.sable.sublevel.ClientSubLevel", false, loader).getMethod("getRenderData");
            inPieces = Class.forName(RENDER + "vanilla.VanillaChunkedSubLevelRenderData", false, loader);
            changed = inPieces.getDeclaredField("dirtyRenderSections");
            changed.setAccessible(true);
        }
    }

    @Nullable
    private static Access find() {
        if (!Ships.present()) {
            return null;
        }
        try {
            return new Access();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            ReWatch.LOGGER.warn("Videos will not wait for the blocks of flying ships", e);
            return null;
        }
    }

    /** After a frame: whether it may lack blocks of a ship that are on their way. */
    public static boolean pending(ClientLevel level) {
        if (ACCESS == null || failed) {
            return false;
        }
        try {
            boolean pending = false;
            Object drawer = ACCESS.drawer.invoke(null);
            if (ACCESS.ownBuilder.isInstance(drawer) && ACCESS.builder.get(drawer) instanceof SectionRenderDispatcher own) {
                // Asked every time: it answers for the time since it was last asked.
                pending = ((PendingLand) own).rewatch$pending() | !own.isQueueEmpty();
            }
            for (Object ship : Ships.in(level)) {
                Object blocks = ACCESS.drawn.invoke(ship);
                pending |= ACCESS.inPieces.isInstance(blocks) && !((List<?>) ACCESS.changed.get(blocks)).isEmpty();
            }
            return pending;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed = true;
            ReWatch.LOGGER.warn("Flying ships: could not ask whether their blocks are ready", e);
            return false;
        }
    }
}
