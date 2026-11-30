package com.wendify.rewatch.compat;

import com.google.common.io.BaseEncoding;
import com.google.common.primitives.Longs;
import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.format.RecordingMeta;
import com.wendify.rewatch.replay.ReplaySession;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.CommonPlayerSpawnInfo;
import net.minecraft.world.level.dimension.DimensionType;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * Distant Horizons draws far-away terrain from its own database. In a replay it opens a separate, empty one (in
 * {@code Distant_Horizons_server_data/REPLAY/<level id>}), so a replay shows nothing past the recorded render
 * distance. Just before the replay's world loads, this copies in the terrain Distant Horizons already built for the
 * recorded world, so replays and videos show the same horizon as the game did.
 *
 * <p>Only files are touched (no Distant Horizons code is called), and only when Distant Horizons is installed. The
 * copy is made only when the world's own data is newer than the replay's, so replaying again or seeking costs nothing.
 */
public final class DistantHorizonsSupport {
    private static final String DATA = "DistantHorizons.sqlite";
    private static final String[] SIDE_FILES = {"-wal", "-shm"};

    private static ReplaySession clockSession;
    private static long clockBase;

    private DistantHorizonsSupport() {
    }

    /**
     * The time Distant Horizons' clouds move by. They normally follow the computer's clock, so in a replay they would
     * keep drifting while paused and drift differently in every export. In a replay they follow the replay's own
     * time instead: still when paused, faster when fast-forwarding, and the same in every export.
     */
    public static long cloudClockMs(long realMs) {
        ReplaySession session = ReplaySession.current();
        if (session == null || !session.isLoaded()) {
            clockSession = null;
            return realMs;
        }
        if (clockSession != session) {
            // Starting from the real time keeps the first step small.
            clockSession = session;
            clockBase = realMs;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean frozen = mc.level == null || !mc.level.tickRateManager().runsNormally();
        float partial = frozen ? 0f : mc.getTimer().getGameTimeDeltaPartialTick(false);
        return clockBase + (long) (session.timeMs() + partial * ReplaySession.TICK_MS);
    }

    public static boolean installed() {
        return ModList.get() != null && ModList.get().isLoaded("distanthorizons");
    }

    /**
     * Distant Horizons' name for a level's folder: the first 13 characters of the hashed seed in base32hex, then the
     * dimension, with ':' written as "@@".
     */
    static String levelFolder(long hashedSeed, String dimension) {
        String seed = BaseEncoding.base32Hex().encode(Longs.toByteArray(hashedSeed)).substring(0, 13).toLowerCase(Locale.ROOT);
        return (seed + "@" + dimension).replace(":", "@@");
    }

    /** Called when the replay is about to load (or change to) a dimension. */
    public static void prepare(RecordingMeta meta, CommonPlayerSpawnInfo spawn) {
        if (!installed()) {
            return;
        }
        try {
            Path game = Minecraft.getInstance().gameDirectory.toPath();
            String folder = levelFolder(spawn.seed(), spawn.dimension().location().toString());
            Path source = source(game, meta, spawn, folder);
            if (source == null) {
                return;
            }
            Path target = game.resolve("Distant_Horizons_server_data").resolve("REPLAY").resolve(folder).resolve(DATA);
            if (Files.exists(target) && !newer(source, target)) {
                return;
            }
            Files.createDirectories(target.getParent());
            for (String side : SIDE_FILES) {
                Files.deleteIfExists(target.resolveSibling(DATA + side));
            }
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            Path wal = source.resolveSibling(DATA + "-wal");
            if (Files.exists(wal)) {
                Files.copy(wal, target.resolveSibling(DATA + "-wal"), StandardCopyOption.REPLACE_EXISTING);
            }
            ReWatch.LOGGER.info("Copied Distant Horizons terrain for {} from {} ({} MB)", spawn.dimension().location(),
                    source.getParent(), Files.size(source) / (1024 * 1024));
        } catch (IOException | RuntimeException e) {
            // Still open from an earlier visit, or unreadable: the replay simply shows what it recorded.
            ReWatch.LOGGER.warn("Could not prepare Distant Horizons terrain for the replay: {}", e.toString());
        }
    }

    @Nullable
    private static Path source(Path game, RecordingMeta meta, CommonPlayerSpawnInfo spawn, String folder) throws IOException {
        if (meta.singleplayer && meta.saveFolder != null && !meta.saveFolder.isBlank()) {
            // Singleplayer keeps it inside the save, next to each dimension's region files.
            Path root = game.resolve("saves").resolve(meta.saveFolder);
            Path file = DimensionType.getStorageFolder(spawn.dimension(), root).resolve("data").resolve(DATA);
            return Files.isRegularFile(file) ? file : null;
        }
        // On servers it is kept per server; the level folder name is the same, so take the newest match.
        Path servers = game.resolve("Distant_Horizons_server_data");
        if (!Files.isDirectory(servers)) {
            return null;
        }
        Path best = null;
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(servers)) {
            for (Path server : dirs) {
                if (server.getFileName().toString().equals("REPLAY")) {
                    continue;
                }
                Path file = server.resolve(folder).resolve(DATA);
                if (Files.isRegularFile(file) && (best == null || newer(file, best))) {
                    best = file;
                }
            }
        }
        return best;
    }

    private static boolean newer(Path a, Path b) throws IOException {
        FileTime ta = lastChange(a), tb = lastChange(b);
        return ta.compareTo(tb) > 0;
    }

    /** SQLite keeps recent writes in the "-wal" file, so the database's own date can lag behind. */
    private static FileTime lastChange(Path db) throws IOException {
        FileTime t = Files.getLastModifiedTime(db);
        Path wal = db.resolveSibling(DATA + "-wal");
        if (Files.exists(wal)) {
            FileTime w = Files.getLastModifiedTime(wal);
            if (w.compareTo(t) > 0) {
                t = w;
            }
        }
        return t;
    }
}
