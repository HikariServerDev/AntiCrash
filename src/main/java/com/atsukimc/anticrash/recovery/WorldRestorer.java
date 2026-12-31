package com.atsukimc.anticrash.recovery;

import com.atsukimc.anticrash.config.AntiCrashConfig;
import com.atsukimc.anticrash.logging.AntiCrashLogger;
import com.atsukimc.anticrash.snapshot.CheckpointManifest;
import com.atsukimc.anticrash.snapshot.CheckpointStore;
import com.atsukimc.anticrash.snapshot.SavedWorldState;
import com.atsukimc.anticrash.snapshot.SnapshotFile;
import com.atsukimc.anticrash.snapshot.SnapshotFilters;
import com.atsukimc.anticrash.snapshot.SnapshotManager;
import com.atsukimc.anticrash.snapshot.TreeCopy;
import com.atsukimc.anticrash.snapshot.VanillaFileSnapshot;
import com.atsukimc.anticrash.util.AtomicFiles;
import com.atsukimc.anticrash.util.Hashing;
import com.atsukimc.anticrash.util.PathSafety;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Pre-world-load restore. It never writes a world that Minecraft has opened. */
public final class WorldRestorer {
    private static final long MAX_TRANSACTION_BYTES = 64L * 1024L;
    private static final String UUID_NAME =
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final Pattern STAGE = Pattern.compile("(?:cp-[0-9]{6,18}|raw)-" + UUID_NAME);
    private static final Pattern BACKUP = Pattern.compile("[.]live-backup-" + UUID_NAME);
    private final CheckpointStore store;
    private final AntiCrashConfig config;
    private final AntiCrashLogger logger;
    private final Path workRoot;

    /** The only live-world path a persisted transaction is allowed to name. */
    private final Path expectedLiveWorld;

    public WorldRestorer(
            CheckpointStore store,
            AntiCrashConfig config,
            AntiCrashLogger logger,
            Path internalRoot)
            throws IOException {
        this(store, config, logger, internalRoot, null);
    }

    public WorldRestorer(
            CheckpointStore store,
            AntiCrashConfig config,
            AntiCrashLogger logger,
            Path internalRoot,
            Path expectedLiveWorld)
            throws IOException {
        this.store = store;
        this.config = config;
        this.logger = logger;
        PathSafety.rejectSymlink(internalRoot);
        this.workRoot = internalRoot.resolve("restore-work").toAbsolutePath().normalize();
        this.expectedLiveWorld =
                expectedLiveWorld == null ? null : expectedLiveWorld.toAbsolutePath().normalize();
        if (Files.exists(workRoot, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isDirectory(workRoot, LinkOption.NOFOLLOW_LINKS)
                    || Files.isSymbolicLink(workRoot))
                throw new IOException("Unsafe restore-work directory: " + workRoot);
        } else Files.createDirectories(workRoot);
        recoverInterruptedTransaction();
        discardAbandonedStages();
    }

    /** An unreferenced live backup may be the last intact world. Only clean owned stages. */
    private void discardAbandonedStages() {
        try (var stream = Files.list(workRoot)) {
            for (Path stage : stream.toList()) {
                if (!STAGE.matcher(stage.getFileName().toString()).matches()
                        || !Files.isDirectory(stage, LinkOption.NOFOLLOW_LINKS)) continue;
                SnapshotManager.deleteTree(stage);
                logger.importantKey("restore.abandoned_stage_removed", stage.getFileName());
            }
        } catch (IOException exception) {
            logger.importantKey("restore.abandoned_stage_failed", exception.getMessage());
        }
    }

    public CheckpointManifest restoreCheckpoint(Path checkpoint, Path liveWorld)
            throws IOException {
        validateNewRestore(liveWorld);
        CheckpointManifest manifest = store.verifyForIncrementalReuse(checkpoint);
        if (Files.exists(liveWorld)) validateTree(liveWorld);
        Path stage =
                workRoot.resolve(checkpoint.getFileName().toString() + "-" + UUID.randomUUID())
                        .normalize();
        PathSafety.requireChild(workRoot, stage);
        Files.createDirectory(stage);
        Files.createDirectory(stage.resolve("world"));
        try {
            Set<String> expected = new HashSet<>();
            for (SnapshotFile snapshotFile : manifest.worldFiles) {
                String relative = snapshotFile.path.replace('\\', '/');
                if (SnapshotFilters.legacyPlayerFile(manifest, relative)) continue;
                if (!expected.add(relative) || SnapshotFilters.excluded(relative))
                    throw new IOException("Invalid world file in manifest: " + relative);
                Path source =
                        PathSafety.requireChild(
                                checkpoint.resolve("world"),
                                checkpoint.resolve("world").resolve(relative));
                Path target =
                        PathSafety.requireChild(
                                stage.resolve("world"), stage.resolve("world").resolve(relative));
                if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("Missing snapshot file: " + relative);
                PathSafety.rejectSymlink(source);
                Files.createDirectories(target.getParent());
                Files.copy(source, target, StandardCopyOption.COPY_ATTRIBUTES);
                // Verification and staging are separate I/O passes. Re-hash the staged bytes so
                // media errors or a checkpoint changed during the copy can never reach the live
                // world merely because the earlier store verification succeeded.
                if (Files.size(target) != snapshotFile.size
                        || !Hashing.sha256(target).equalsIgnoreCase(snapshotFile.sha256)) {
                    throw new IOException("Staged snapshot checksum mismatch: " + relative);
                }
            }
            copyExcludedLiveFiles(liveWorld, stage.resolve("world"));
            VanillaFileSnapshot.restore(checkpoint, stage.resolve("world"), config, manifest);
            validateTree(stage.resolve("world"));
            SavedWorldState.verifyStaged(checkpoint, stage.resolve("world"), manifest);
            try {
                commitStagedWorld(
                        stage,
                        stage.resolve("world"),
                        liveWorld,
                        checkpoint.getFileName().toString());
            } catch (IOException failure) {
                throw new WorldCommitFailure(failure);
            }
            logger.importantKey("restore.world_files", checkpoint.getFileName());
        } finally {
            cleanupStage(stage);
        }
        return manifest;
    }

    /** The restore transaction owns recovery once the first live-world move is attempted. */
    public static final class WorldCommitFailure extends IOException {
        public WorldCommitFailure(IOException cause) {
            super("World replacement failed", cause);
        }
    }

    public void restoreCrashRaw(Path raw, Path liveWorld) throws IOException {
        validateNewRestore(liveWorld);
        Path source = PathSafety.requireChild(raw, raw.resolve("world"));
        if (!Files.isDirectory(source)) throw new IOException("Crash-raw world is missing");
        if (Files.exists(liveWorld)) validateTree(liveWorld);
        Path stage = workRoot.resolve("raw-" + UUID.randomUUID()).normalize();
        PathSafety.requireChild(workRoot, stage);
        Files.createDirectory(stage);
        Files.createDirectory(stage.resolve("world"));
        try {
            TreeCopy.copy(source, stage.resolve("world"));
            validateTree(stage.resolve("world"));
            commitStagedWorld(
                    stage, stage.resolve("world"), liveWorld, raw.getFileName().toString());
            logger.importantKey("restore.crashraw", raw.getFileName());
        } finally {
            cleanupStage(stage);
        }
    }

    private void cleanupStage(Path stage) {
        // After PREPARED the transaction owns the stage, including on an I/O failure.
        if (!Files.notExists(transactionFile(), LinkOption.NOFOLLOW_LINKS)) return;
        try {
            SnapshotManager.deleteTree(stage);
        } catch (IOException cleanup) {
            logger.verboseKey("restore.stage_cleanup_failed", cleanup.getMessage());
        }
    }

    /**
     * Copies player data and the session lock that are intentionally outside a normal checkpoint.
     */
    private static void copyExcludedLiveFiles(Path live, Path staged) throws IOException {
        if (!Files.exists(live, LinkOption.NOFOLLOW_LINKS)) return;
        for (String name : SnapshotFilters.LIVE_ROOTS) {
            Path source = live.resolve(name);
            if (!Files.exists(source, LinkOption.NOFOLLOW_LINKS)) continue;
            PathSafety.rejectSymlink(source);
            Path target = PathSafety.requireChild(staged, staged.resolve(name));
            if (Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
                TreeCopy.copy(source, target);
            } else if (Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectories(target.getParent());
                Files.copy(source, target, StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
    }

    /**
     * Commits a fully prepared world with a recoverable directory exchange. If the JVM dies between
     * the two renames, the next AntiCrash initialization restores the old directory or keeps the
     * completely installed new directory; it never treats a half-copied tree as a normal world.
     */
    private void commitStagedWorld(Path stage, Path stagedWorld, Path liveWorld, String sourceId)
            throws IOException {
        validateNewRestore(liveWorld);
        Path backup = workRoot.resolve(".live-backup-" + UUID.randomUUID()).normalize();
        PathSafety.requireChild(workRoot, backup);
        RestoreTransaction transaction =
                new RestoreTransaction(
                        liveWorld.toAbsolutePath().normalize().toString(),
                        backup.toAbsolutePath().normalize().toString(),
                        stage.toAbsolutePath().normalize().toString(),
                        "PREPARED",
                        sourceId);
        writeTransaction(transaction);
        if (directoryExists(liveWorld)) {
            moveDirectoryAtomically(liveWorld, backup);
        }
        writeTransaction(transaction.withStatus("COMMITTING"));
        Files.createDirectories(liveWorld.getParent());
        moveDirectoryAtomically(stagedWorld, liveWorld);
        AtomicFiles.forceDirectory(liveWorld.getParent());
        writeTransaction(transaction.withStatus("COMPLETE"));
        if (Files.exists(backup, LinkOption.NOFOLLOW_LINKS)) SnapshotManager.deleteTree(backup);
        Files.deleteIfExists(transactionFile());
        AtomicFiles.forceDirectory(workRoot);
    }

    private static Path absoluteMarkerPath(String value) throws IOException {
        try {
            Path path = Path.of(value);
            if (!path.isAbsolute() || !path.equals(path.normalize())) {
                throw new IOException("Non-canonical restore transaction path");
            }
            return path;
        } catch (java.nio.file.InvalidPathException invalid) {
            throw new IOException("Invalid restore transaction path", invalid);
        }
    }

    private Path workEntry(String value, Pattern name) throws IOException {
        Path path = absoluteMarkerPath(value);
        if (!workRoot.equals(path.getParent())
                || !name.matcher(path.getFileName().toString()).matches()) {
            throw new IOException("Unexpected restore transaction directory");
        }
        return path;
    }

    private void recoverInterruptedTransaction() throws IOException {
        Path file = transactionFile();
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                || Files.isSymbolicLink(file)
                || Files.size(file) > MAX_TRANSACTION_BYTES) {
            throw new IOException("Unsafe or oversized restore transaction marker");
        }
        RestoreTransaction transaction;
        try {
            transaction =
                    AtomicFiles.readJson(file, RestoreTransaction.class, MAX_TRANSACTION_BYTES);
        } catch (RuntimeException exception) {
            throw new IOException("Malformed restore transaction marker", exception);
        }
        if (transaction == null
                || transaction.livePath == null
                || transaction.backupPath == null
                || transaction.stagePath == null)
            throw new IOException("Incomplete restore transaction marker");
        if (transaction.status == null
                || !Set.of("PREPARED", "COMMITTING", "COMPLETE").contains(transaction.status)
                || expectedLiveWorld == null) {
            throw new IOException("Unverified restore transaction status or live world");
        }
        Path backup = workEntry(transaction.backupPath, BACKUP);
        Path stage = workEntry(transaction.stagePath, STAGE);
        String stageName = stage.getFileName().toString();
        if (transaction.sourceId == null
                || (!stageName.startsWith("raw-")
                        && (!transaction.sourceId.matches("cp-[0-9]{6,18}")
                                || !stageName.startsWith(transaction.sourceId + "-")))) {
            throw new IOException("Restore transaction stage does not match its source");
        }
        Path live = absoluteMarkerPath(transaction.livePath);
        validateLiveWorldPath(live);
        boolean liveExists = directoryExists(live);
        boolean backupExists = directoryExists(backup);
        directoryExists(stage);
        Path stagedWorld = stage.resolve("world");
        boolean stagedWorldExists = directoryExists(stagedWorld);
        if ("COMPLETE".equals(transaction.status) && stagedWorldExists) {
            throw new IOException("Completed restore transaction still has an uninstalled world");
        }
        if (liveExists
                && backupExists
                && (stagedWorldExists || "PREPARED".equals(transaction.status))) {
            throw new IOException(
                    "Ambiguous restore transaction; preserving live world, backup and stage");
        }

        if (!liveExists) {
            // A backup takes priority after the first rename. When installing into a missing
            // world, the intact stage may be the only copy available.
            if (!backupExists && !stagedWorldExists) {
                throw new IOException("Restore transaction has neither live nor backup world");
            }
            Path source = backupExists ? backup : stagedWorld;
            validateTree(source);
            Files.createDirectories(live.getParent());
            moveDirectoryAtomically(source, live);
            AtomicFiles.forceDirectory(live.getParent());
        } else if (backupExists) {
            validateTree(live);
            SnapshotManager.deleteTree(backup);
        }
        SnapshotManager.deleteTree(stage);
        Files.deleteIfExists(file);
        AtomicFiles.forceDirectory(workRoot);
    }

    private static boolean directoryExists(Path path) throws IOException {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return false;
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Unsafe or inaccessible restore directory: " + path);
        }
        return true;
    }

    private Path transactionFile() {
        return workRoot.resolve("restore-transaction.json");
    }

    private void validateNewRestore(Path liveWorld) throws IOException {
        validateLiveWorldPath(liveWorld);
        if (!Files.notExists(transactionFile(), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("A previous restore transaction still needs recovery");
        }
    }

    private void validateLiveWorldPath(Path liveWorld) throws IOException {
        Path normalized = liveWorld.toAbsolutePath().normalize();
        if (expectedLiveWorld != null && !expectedLiveWorld.equals(normalized)) {
            throw new IOException(
                    "Restore transaction names an unexpected live World: " + normalized);
        }
        if (workRoot.startsWith(normalized) || normalized.startsWith(workRoot)) {
            throw new IOException("Live World overlaps restore-work: " + normalized);
        }
    }

    private void writeTransaction(RestoreTransaction transaction) throws IOException {
        AtomicFiles.writeJson(transactionFile(), transaction);
        AtomicFiles.force(transactionFile());
        AtomicFiles.forceDirectory(workRoot);
    }

    private static void moveDirectoryAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            throw new IOException("Atomic world directory exchange is unavailable", exception);
        }
    }

    // The Gson bundled with older Minecraft versions cannot deserialize Java records.
    // Retain the original JSON fields for interrupted restores across upgrades.
    private static final class RestoreTransaction {
        private String livePath;
        private String backupPath;
        private String stagePath;
        private String status;
        private String sourceId;

        private RestoreTransaction() {}

        private RestoreTransaction(
                String livePath,
                String backupPath,
                String stagePath,
                String status,
                String sourceId) {
            this.livePath = livePath;
            this.backupPath = backupPath;
            this.stagePath = stagePath;
            this.status = status;
            this.sourceId = sourceId;
        }

        private RestoreTransaction withStatus(String nextStatus) {
            return new RestoreTransaction(livePath, backupPath, stagePath, nextStatus, sourceId);
        }
    }

    private static void validateTree(Path root) throws IOException {
        PathSafety.rejectSymlink(root);
        try (var stream = Files.walk(root)) {
            var paths = stream.iterator();
            while (paths.hasNext()) PathSafety.rejectSymlink(paths.next());
        }
    }
}
