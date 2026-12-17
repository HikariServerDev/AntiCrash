package com.atsukimc.anticrash.snapshot;

import com.atsukimc.anticrash.config.AntiCrashConfig;
import com.atsukimc.anticrash.util.Hashing;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;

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

    /** Derive the per-store digest from the already sorted checksum lines, without rereading files. */
    static void recordSelection(Path root, CheckpointManifest manifest, List<String> checksums)
            throws IOException {
        if (manifest.formatVersion < 5) return;
        var selected = new LinkedHashMap<String, String>();
        for (Store store : Store.values()) {
            var directory = ChecksumPaths.safeRelative(root, "vanilla-files/" + store.path);
            if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) continue;
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Invalid player store: " + store.path);
            }
            String prefix = "  vanilla-files/" + store.path + "/";
            List<String> entries = new ArrayList<>();
            for (String line : checksums) {
                int separator = line.indexOf(' ');
                if (line.startsWith(prefix, separator)) {
                    entries.add(
                            line.substring(0, separator)
                                    + "  "
                                    + line.substring(separator + prefix.length()));
                }
            }
            selected.put(store.path, Hashing.sha256JoinedLines(entries));
        }
        // Compaction copies a verified manifest. It may not convert a new empty directory
        // into an opt-in for erasing live data or silently change any selected file.
        if (manifest.checksum != null && !manifest.vanillaFileDigests.equals(selected)) {
            throw new IOException("Player snapshots changed during compaction");
        }
        manifest.vanillaFileDigests.putAll(selected);
    }

    static void validateSelection(CheckpointManifest manifest) throws IOException {
        if (manifest.vanillaFileDigests == null
                || manifest.vanillaFileDigests.size() > Store.values().length) {
            throw new IOException("Invalid Vanilla player snapshot selection");
        }
        for (var entry : manifest.vanillaFileDigests.entrySet()) {
            if (Arrays.stream(Store.values()).noneMatch(store -> store.path.equals(entry.getKey()))
                    || entry.getValue() == null
                    || !entry.getValue().matches("[0-9a-f]{64}")) {
                throw new IOException("Unknown or invalid Vanilla player store");
            }
        }
    }

    private static String legacyDigest(CheckpointManifest manifest, Store store)
            throws IOException {
        String prefix = store.path + "/";
        List<String> entries = new ArrayList<>();
        for (var file : manifest.worldFiles) {
            if (file.path.startsWith(prefix)) {
                entries.add(file.sha256 + "  " + file.path.substring(prefix.length()));
            }
        }
        // Old releases created empty placeholders even when the actual store was absent.
        if (entries.isEmpty()) throw new IOException("Missing legacy player files: " + store.path);
        entries.sort(String::compareTo);
        return Hashing.sha256JoinedLines(entries);
    }

    private static String stagedDigest(Path directory) throws IOException {
        var entries = new ArrayList<String>();
        try (var files = Files.walk(directory)) {
            var paths = files.iterator();
            while (paths.hasNext()) {
                Path file = paths.next();
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) continue;
                entries.add(
                        Hashing.sha256(file)
                                + "  "
                                + directory.relativize(file).toString().replace('\\', '/'));
            }
        }
        entries.sort(String::compareTo);
        return Hashing.sha256JoinedLines(entries);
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
            String expected = null;
            if (verifiedManifest != null && verifiedManifest.formatVersion >= 5) {
                expected = verifiedManifest.vanillaFileDigests.get(store.path);
                if (expected == null)
                    throw new IOException("Player store was not captured: " + store.path);
            } else if (SnapshotFilters.legacyPlayerLayout(verifiedManifest)) {
                // A legacy opt-in created the old directory even if empty. Its actual 26.x
                // payload was in world/players. Never use the empty marker to wipe live data.
                Path marker =
                        ChecksumPaths.safeRelative(
                                checkpointRoot, "vanilla-files/" + store.legacyName);
                if (!Files.isDirectory(marker, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Missing legacy opt-in player snapshot: " + store.path);
                }
                expected = legacyDigest(verifiedManifest, store);
                source = ChecksumPaths.safeRelative(checkpointRoot, "world/" + store.path);
            }
            if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Enabled Vanilla player snapshot is missing: " + store.path);
            }
            Path destination = ChecksumPaths.safeRelative(world, store.path);
            TreeCopy.replaceContents(source, destination);
            if (expected != null && !expected.equals(stagedDigest(destination))) {
                throw new IOException("Staged player snapshot checksum mismatch: " + store.path);
            }
        }
    }
}
