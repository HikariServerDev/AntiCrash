package com.atsukimc.anticrash.recovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.atsukimc.anticrash.config.AntiCrashConfig;
import com.atsukimc.anticrash.logging.AntiCrashLogger;
import com.atsukimc.anticrash.snapshot.CheckpointManifest;
import com.atsukimc.anticrash.snapshot.CheckpointStore;
import com.atsukimc.anticrash.snapshot.JavaIncrementalBackend;
import com.atsukimc.anticrash.snapshot.SnapshotFile;
import com.atsukimc.anticrash.snapshot.VanillaFileSnapshot;
import com.atsukimc.anticrash.util.Hashing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;

class WorldRestorerTest {
    @TempDir Path temp;

    @Test
    void restoresByDirectoryExchangeAndKeepsExcludedLiveFiles() throws Exception {
        AntiCrashConfig config = new AntiCrashConfig();
        config.logging.console = false;
        AntiCrashLogger logger = new AntiCrashLogger(temp.resolve("logs"), config.logging);
        CheckpointStore store = new CheckpointStore(temp.resolve("checkpoints"), config, logger);
        Path checkpoint = createCheckpoint(store, "cp-000001", "checkpoint-world");
        Path live = temp.resolve("world");
        Files.createDirectories(live.resolve("playerdata"));
        Files.writeString(live.resolve("level.dat"), "live-world");
        Files.writeString(live.resolve("obsolete.dat"), "must-be-removed");
        Files.writeString(live.resolve("playerdata/player.dat"), "external-player-data");

        WorldRestorer restorer = new WorldRestorer(store, config, logger, temp.resolve("internal"));
        restorer.restoreCheckpoint(checkpoint, live);

        assertEquals("checkpoint-world", Files.readString(live.resolve("level.dat")));
        assertFalse(Files.exists(live.resolve("obsolete.dat")));
        assertEquals(
                "external-player-data", Files.readString(live.resolve("playerdata/player.dat")));
        assertFalse(Files.exists(temp.resolve("internal/restore-work/restore-transaction.json")));
    }

    @Test
    void onlyExplicitlySelectedPlayerFilesRollBack() throws Exception {
        AntiCrashConfig config = new AntiCrashConfig();
        config.playerSnapshot.vanillaFiles.restoreStats = true;
        Path world = temp.resolve("original");
        Path checkpoint = temp.resolve("captured");
        //? if <=1.21.11 {
        /*String[] playerFiles = {"playerdata/p.dat", "stats/p.json", "advancements/p.json"};
        *///?} else {
        String[] playerFiles = {
            "players/data/p.dat", "players/stats/p.json", "players/advancements/p.json"
        };
        //?}
        for (String path : playerFiles) {
            Files.createDirectories(world.resolve(path).getParent());
            Files.writeString(world.resolve(path), "old");
        }
        var snapshot =
                new JavaIncrementalBackend(() -> 1)
                        .snapshot(world, checkpoint.resolve("world"), null, Map.of());
        assertEquals(0, snapshot.files.size(), "world snapshot must not contain player files");
        VanillaFileSnapshot.capture(world, checkpoint, config);
        for (String path : playerFiles) Files.writeString(world.resolve(path), "latest");
        VanillaFileSnapshot.restore(checkpoint, world, config);
        assertEquals("latest", Files.readString(world.resolve(playerFiles[0])));
        assertEquals("old", Files.readString(world.resolve(playerFiles[1])));
        assertEquals("latest", Files.readString(world.resolve(playerFiles[2])));
    }

    @Test
    void aNewCheckpointProvesWhichPlayerStoresWereSelectedEvenWhenEmpty() throws Exception {
        var config = new AntiCrashConfig();
        config.logging.console = false;
        config.playerSnapshot.vanillaFiles.restoreStats = true;
        config.playerSnapshot.vanillaFiles.restorePlayerdata = true;
        var logger = new AntiCrashLogger(temp.resolve("logs"), config.logging);
        var store = new CheckpointStore(temp.resolve("checkpoints"), config, logger);
        Path world = Files.createDirectory(temp.resolve("world"));
        //? if >=26.1 {
        String inventory = "players/data";
        String stats = "players/stats";
        String advancements = "players/advancements";
        //?} else {
        /*String inventory = "playerdata";
        String stats = "stats";
        String advancements = "advancements";
        *///?}
        Files.createDirectories(world.resolve(inventory));
        Files.writeString(world.resolve(inventory + "/player.dat"), "old-inventory");
        var temporary = store.createTempDirectory();
        VanillaFileSnapshot.capture(world, temporary, config);
        Path checkpoint =
                commitCheckpoint(
                        store,
                        "cp-000001",
                        "saved",
                        false,
                        false,
                        temporary,
                        new CheckpointManifest());
        var restorer = new WorldRestorer(store, config, logger, temp.resolve("internal"));
        Files.createDirectories(world.resolve(stats));
        Files.writeString(world.resolve(stats + "/p.json"), "new");
        Files.writeString(world.resolve(inventory + "/player.dat"), "new-inventory");
        restorer.restoreCheckpoint(checkpoint, world);
        assertEquals("old-inventory", Files.readString(world.resolve(inventory + "/player.dat")));
        assertFalse(Files.exists(world.resolve(stats + "/p.json")));

        // A directory added after READY cannot turn an unselected store into a request to erase it.
        config.playerSnapshot.vanillaFiles.restoreAdvancements = true;
        Files.createDirectories(world.resolve(advancements));
        Files.writeString(world.resolve(advancements + "/p.json"), "keep");
        Files.createDirectories(checkpoint.resolve("vanilla-files/" + advancements));
        assertThrows(IOException.class, () -> restorer.restoreCheckpoint(checkpoint, world));
        assertEquals("keep", Files.readString(world.resolve(advancements + "/p.json")));
        var manifest = store.verifyForIncrementalReuse(checkpoint);
        assertEquals(5, manifest.formatVersion);
        assertTrue(manifest.vanillaFileDigests.containsKey(inventory));
        assertTrue(manifest.vanillaFileDigests.containsKey(stats));
        assertFalse(manifest.vanillaFileDigests.containsKey(advancements));
        Files.writeString(
                checkpoint.resolve("vanilla-files/" + inventory + "/player.dat"), "bad-inventory");
        var copyFailure =
                assertThrows(
                        IOException.class,
                        () ->
                                VanillaFileSnapshot.restore(
                                        checkpoint, temp.resolve("staging"), config, manifest));
        assertTrue(copyFailure.getMessage().contains("Staged player snapshot checksum mismatch"));
        assertEquals("old-inventory", Files.readString(world.resolve(inventory + "/player.dat")));
    }

    //? if >=26.1 {
    @Test
    void legacyWorldPayloadCannotRollBackPlayersOrBringBackDeletedOnes() throws Exception {
        AntiCrashConfig config = new AntiCrashConfig();
        config.logging.console = false;
        AntiCrashLogger logger = new AntiCrashLogger(temp.resolve("logs"), config.logging);
        CheckpointStore store = new CheckpointStore(temp.resolve("checkpoints"), config, logger);
        Path checkpoint = createCheckpoint(store, "cp-000001", "saved", true, false);
        Path live = temp.resolve("world");
        Path inventory = live.resolve("players/data/player.dat");
        Files.createDirectories(inventory.getParent());
        Files.writeString(inventory, "new-inventory");
        WorldRestorer restorer = new WorldRestorer(store, config, logger, temp.resolve("internal"));
        restorer.restoreCheckpoint(checkpoint, live);
        assertEquals("saved", Files.readString(live.resolve("level.dat")));
        assertEquals("new-inventory", Files.readString(inventory));
        Files.delete(inventory);
        restorer.restoreCheckpoint(checkpoint, live);
        assertFalse(Files.exists(inventory));
        config.playerSnapshot.vanillaFiles.restorePlayerdata = true;
        assertThrows(
                IOException.class,
                () -> restorer.restoreCheckpoint(checkpoint, live),
                "no opt-in snapshot exists");
        assertFalse(Files.exists(inventory));
    }

    @Test
    void oldOptInUsesOnlyVerifiedPlayerDataAndPreservesLiveStats() throws Exception {
        AntiCrashConfig config = new AntiCrashConfig();
        config.logging.console = false;
        config.playerSnapshot.vanillaFiles.restorePlayerdata = true;
        AntiCrashLogger logger = new AntiCrashLogger(temp.resolve("logs"), config.logging);
        CheckpointStore store = new CheckpointStore(temp.resolve("checkpoints"), config, logger);
        Path checkpoint = createCheckpoint(store, "cp-000001", "saved", true, true);
        Path live = temp.resolve("world");
        Path stats = live.resolve("players/stats/p.json");
        Files.createDirectories(stats.getParent());
        Files.writeString(stats, "latest");
        WorldRestorer restorer = new WorldRestorer(store, config, logger, temp.resolve("internal"));
        restorer.restoreCheckpoint(checkpoint, live);
        assertEquals("latest", Files.readString(stats));
        assertEquals("old-inventory", Files.readString(live.resolve("players/data/player.dat")));
        var verifiedBeforeCopy = store.verifyForIncrementalReuse(checkpoint);
        Files.writeString(checkpoint.resolve("world/players/data/player.dat"), "bad-inventory");
        assertThrows(
                IOException.class,
                () ->
                        VanillaFileSnapshot.restore(
                                checkpoint, temp.resolve("staged"), config, verifiedBeforeCopy));
        assertThrows(IOException.class, () -> restorer.restoreCheckpoint(checkpoint, live));
        assertEquals("old-inventory", Files.readString(live.resolve("players/data/player.dat")));
    }

    @Test
    void optInNeverFollowsAnIntermediatePlayerSymlink() throws Exception {
        AntiCrashConfig config = new AntiCrashConfig();
        config.playerSnapshot.vanillaFiles.restorePlayerdata = true;
        Path source = Files.createDirectory(temp.resolve("world"));
        Path outside = Files.createDirectories(temp.resolve("outside/data"));
        Files.createSymbolicLink(source.resolve("players"), outside.getParent());
        assertThrows(
                IOException.class,
                () -> VanillaFileSnapshot.capture(source, temp.resolve("cp"), config));
    }

    //?}

    private static Path createCheckpoint(CheckpointStore store, String id, String payload)
            throws Exception {
        return createCheckpoint(store, id, payload, false, false);
    }

    private static Path createCheckpoint(
            CheckpointStore store,
            String id,
            String payload,
            boolean withLegacyPlayers,
            boolean optedIn)
            throws Exception {
        var manifest = new CheckpointManifest();
        manifest.formatVersion = 2;
        return commitCheckpoint(
                store,
                id,
                payload,
                withLegacyPlayers,
                optedIn,
                store.createTempDirectory(),
                manifest);
    }

    private static Path commitCheckpoint(
            CheckpointStore store,
            String id,
            String payload,
            boolean withLegacyPlayers,
            boolean optedIn,
            Path temporary,
            CheckpointManifest manifest)
            throws Exception {
        Path worldFile = temporary.resolve("world/level.dat");
        Files.createDirectories(worldFile.getParent());
        Files.writeString(worldFile, payload);
        Files.writeString(temporary.resolve("runtime-capsule.json"), "{}");
        Files.writeString(temporary.resolve("players.json"), "[]");
        Files.writeString(temporary.resolve("fakeplayers.json"), "[]");

        manifest.runtimeCapsuleVersion = 1;
        manifest.checkpointId = id;
        manifest.snapshotBackend = "JAVA_INCREMENTAL";
        manifest.utcTimestamp = Instant.now().toString();
        manifest.totalBytes = Files.size(worldFile);
        manifest.changedFiles = 1;
        manifest.worldFiles.add(
                new SnapshotFile(
                        "level.dat",
                        Files.size(worldFile),
                        Files.getLastModifiedTime(worldFile).toMillis(),
                        Hashing.sha256(worldFile)));
        if (withLegacyPlayers) {
            manifest.antiCrashVersion = "1.2.0";
            if (optedIn) Files.createDirectories(temporary.resolve("vanilla-files/playerdata"));
            String name = "players/data/player.dat";
            Path inventory = temporary.resolve("world").resolve(name);
            Files.createDirectories(inventory.getParent());
            Files.writeString(inventory, "old-inventory");
            manifest.totalBytes += Files.size(inventory);
            manifest.changedFiles++;
            manifest.worldFiles.add(
                    new SnapshotFile(
                            name,
                            Files.size(inventory),
                            Files.getLastModifiedTime(inventory).toMillis(),
                            Hashing.sha256(inventory)));
        }
        return store.commit(temporary, manifest);
    }
}
