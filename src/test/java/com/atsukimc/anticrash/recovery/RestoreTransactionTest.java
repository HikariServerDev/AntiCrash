package com.atsukimc.anticrash.recovery;

import static org.junit.jupiter.api.Assertions.*;

import com.atsukimc.anticrash.config.AntiCrashConfig;
import com.atsukimc.anticrash.logging.AntiCrashLogger;
import com.atsukimc.anticrash.snapshot.CheckpointStore;
import com.atsukimc.anticrash.util.AtomicFiles;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

class RestoreTransactionTest {
    @TempDir Path temp;
    private Path work, backup, stage, live, marker;
    private CheckpointStore store;
    private AntiCrashConfig config;
    private AntiCrashLogger logger;

    @BeforeEach
    void prepare() throws IOException {
        config = new AntiCrashConfig();
        config.logging.console = false;
        logger = new AntiCrashLogger(temp.resolve("logs"), config.logging);
        store = new CheckpointStore(temp.resolve("checkpoints"), config, logger);
        work = Files.createDirectories(temp.resolve("internal/restore-work"));
        backup = work.resolve(".live-backup-" + UUID.randomUUID());
        stage = work.resolve("cp-000001-" + UUID.randomUUID());
        live = temp.resolve("world");
        marker = work.resolve("restore-transaction.json");
    }

    private void boot() throws IOException {
        new WorldRestorer(store, config, logger, temp.resolve("internal"), live);
    }

    private void writeMarker(String state) throws IOException {
        AtomicFiles.writeJson(
                marker,
                Map.of(
                        "livePath",
                        live.toString(),
                        "backupPath",
                        backup.toString(),
                        "stagePath",
                        stage.toString(),
                        "status",
                        state,
                        "sourceId",
                        "cp-000001"));
    }

    private void world(Path directory, String value) throws IOException {
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("level.dat"), value);
    }

    @Test
    void startupCleansOwnedStagesOnly() throws IOException {
        world(backup, "only-backup");
        world(work.resolve("notes"), "unmanaged");
        world(stage.resolve("world"), "unfinished");
        boot();
        assertFalse(Files.exists(stage));
        assertEquals("only-backup", Files.readString(backup.resolve("level.dat")));
        assertTrue(Files.exists(work.resolve("notes/level.dat")));
    }

    @Test
    void interruptedFirstRenameRecoversOldWorld() throws IOException {
        world(backup, "old");
        world(stage.resolve("world"), "candidate");
        writeMarker("PREPARED");
        boot();
        assertEquals("old", Files.readString(live.resolve("level.dat")));
        assertFalse(Files.exists(marker));
        assertFalse(Files.exists(stage));
    }

    @Test
    void interruptedSecondRenameKeepsInstalledWorld() throws IOException {
        world(backup, "old");
        world(live, "new");
        Files.createDirectory(stage);
        writeMarker("COMMITTING");
        boot();
        assertEquals("new", Files.readString(live.resolve("level.dat")));
        assertFalse(Files.exists(backup));
        assertFalse(Files.exists(marker));
    }

    @Test
    void firstInstallCanFinishFromAnIntactStage() throws IOException {
        world(stage.resolve("world"), "candidate");
        writeMarker("COMMITTING");
        boot();
        assertEquals("candidate", Files.readString(live.resolve("level.dat")));
        assertFalse(Files.exists(marker));
    }

    @Test
    void ambiguousExchangeDoesNotDestroyEitherWorld() throws IOException {
        world(backup, "old");
        world(stage.resolve("world"), "candidate");
        world(live, "unexpected");
        writeMarker("COMMITTING");
        assertThrows(IOException.class, this::boot);
        assertEquals("old", Files.readString(backup.resolve("level.dat")));
        assertEquals("unexpected", Files.readString(live.resolve("level.dat")));
        assertTrue(Files.exists(marker));
    }

    @Test
    void transactionCannotDeleteAnUnrelatedSubdirectoryOrFollowAnAncestorLink() throws IOException {
        world(live, "current");
        Path outside = Files.createDirectory(temp.resolve("other"));
        Path original = outside.resolve(backup.getFileName());
        world(original, "keep");
        Files.createSymbolicLink(work.resolve("link"), outside);
        backup = work.resolve("link").resolve(backup.getFileName());
        writeMarker("COMPLETE");
        assertThrows(IOException.class, this::boot);
        assertEquals("keep", Files.readString(original.resolve("level.dat")));
        assertTrue(Files.exists(marker));
    }

    @Test
    void inconsistentMarkerIsRejectedBeforeCleanup() throws IOException {
        world(backup, "old");
        world(live, "new");
        writeMarker("UNKNOWN");
        assertThrows(IOException.class, this::boot);
        assertTrue(Files.exists(backup));
        assertTrue(Files.exists(marker));
    }
}
