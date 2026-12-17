package com.atsukimc.anticrash.snapshot;

import com.atsukimc.anticrash.config.AntiCrashConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Explicit opt-in snapshots of the three Vanilla player stores. */
public final class VanillaFileSnapshot {
    private VanillaFileSnapshot() {}

    private enum Store {
        DATA("playerdata", "data"),
        STATS("stats", "stats"),
        ADVANCEMENTS("advancements", "advancements");

        final String legacyName;
        final String path;

        Store(String legacyName, String name) {
            this.legacyName = legacyName;
            this.path = SnapshotFilters.NESTED_PLAYERS ? "players/" + name : legacyName;
        }

        boolean enabled(AntiCrashConfig config) {
            var options = config.playerSnapshot.vanillaFiles;
            return switch (this) {
                case DATA -> options.restorePlayerdata;
                case STATS -> options.restoreStats;
                case ADVANCEMENTS -> options.restoreAdvancements;
            };
        }
    }

    public static void capture(Path world, Path checkpointRoot, AntiCrashConfig config)
            throws IOException {
        for (Store store : Store.values()) {
            if (!store.enabled(config)) continue;
            Path source = ChecksumPaths.safeRelative(world, store.path);
            Path target = ChecksumPaths.safeRelative(checkpointRoot, "vanilla-files/" + store.path);
            if (Files.exists(source, LinkOption.NOFOLLOW_LINKS)) TreeCopy.copy(source, target);
            else Files.createDirectories(target);
        }
    }

    public static void restore(Path checkpointRoot, Path world, AntiCrashConfig config)
            throws IOException {
        restore(checkpointRoot, world, config, null);
    }

    public static void restore(
            Path checkpointRoot,
            Path world,
            AntiCrashConfig config,
            CheckpointManifest verifiedManifest)
            throws IOException {
        for (Store store : Store.values()) {
            if (!store.enabled(config)) continue;
            Path source = ChecksumPaths.safeRelative(checkpointRoot, "vanilla-files/" + store.path);
            if (SnapshotFilters.legacyPlayerLayout(verifiedManifest)) {
                // A legacy opt-in created the old directory even if empty. Its actual 26.x
                // payload was in world/players. Never use the empty marker to wipe live data.
                Path marker =
                        ChecksumPaths.safeRelative(
                                checkpointRoot, "vanilla-files/" + store.legacyName);
                if (!Files.isDirectory(marker, LinkOption.NOFOLLOW_LINKS)
                        || verifiedManifest.worldFiles.stream()
                                .noneMatch(file -> file.path.startsWith(store.path + "/"))) {
                    throw new IOException("Missing legacy opt-in player snapshot: " + store.path);
                }
                source = ChecksumPaths.safeRelative(checkpointRoot, "world/" + store.path);
            }
            if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Enabled Vanilla player snapshot is missing: " + store.path);
            }
            TreeCopy.replaceContents(source, ChecksumPaths.safeRelative(world, store.path));
        }
    }
}
