package com.atsukimc.anticrash.snapshot;

import static org.junit.jupiter.api.Assertions.*;

import com.atsukimc.anticrash.config.AntiCrashConfig;
import com.atsukimc.anticrash.logging.AntiCrashLogger;
import com.atsukimc.anticrash.recovery.WorldRestorer;
import com.atsukimc.anticrash.util.AtomicFiles;
import com.atsukimc.anticrash.util.Hashing;
import com.atsukimc.anticrash.runtime.RuntimeCapsule;
import com.atsukimc.anticrash.runtime.WorldStateIntegrity;

import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.Bootstrap;

//? if >=26.1 {
import com.atsukimc.anticrash.runtime.ClockSnapshot;
import com.mojang.serialization.Lifecycle;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.clock.ClockState;
import net.minecraft.world.clock.PackedClockStates;
import net.minecraft.world.clock.ServerClockManager;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.level.dimension.end.EnderDragonFight;
import net.minecraft.world.level.storage.SavedDataStorage;
import java.util.List;
import java.util.Map;
//?}

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

class SavedWorldStateTest {
    @TempDir Path root;
    private final RuntimeCapsule capsule = new RuntimeCapsule();
    private final CompoundTag data = new CompoundTag();
    private final CompoundTag fight = new CompoundTag();
    private final RuntimeCapsule.WorldRuntime end = new RuntimeCapsule.WorldRuntime();

    @BeforeAll
    static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void setup() throws Exception {
        var overworld = new RuntimeCapsule.WorldRuntime();
        overworld.dimension = "minecraft:overworld";
        overworld.gameTime = 5000000000L;
        overworld.timeOfDay = 24011L;
        end.dimension = "minecraft:the_end";
        end.endExitPortal = new int[] {-217, 73, 112};
        capsule.worlds.add(overworld);
        capsule.worlds.add(end);
        data.putLong("Time", overworld.gameTime);
        //? if <=1.21.11 {
        /*data.putLong("DayTime", overworld.timeOfDay);
        *///?} else {
        var clock = new ClockState(24011L, 0.875f, 0.25f, true);
        capsule.clockStates = List.of(ClockSnapshot.from("minecraft:overworld", clock));
        writeClock(clock);
        //?}
        //? if <=1.19.4 {
        /*fight.put(
                "ExitPortalLocation",
                net.minecraft.nbt.NbtUtils.writeBlockPos(
                        new net.minecraft.core.BlockPos(-217, 73, 112)));
        data.put("DragonFight", fight);
        *///?} else if <=1.21.11 {
        /*fight.putIntArray("ExitPortalLocation", end.endExitPortal);
        var codec = net.minecraft.world.level.dimension.end.EndDragonFight.Data.CODEC;
        var nativeData = codec.parse(NbtOps.INSTANCE, fight).result().orElseThrow();
        assertEquals(
                new net.minecraft.core.BlockPos(-217, 73, 112),
                nativeData.exitPortalLocation().orElseThrow());
        data.put(
                "DragonFight",
                codec.encodeStart(NbtOps.INSTANCE, nativeData).result().orElseThrow());
        *///?} else {
        fight.putIntArray("exit_portal_location", end.endExitPortal);
        write("dimensions/minecraft/the_end/data/minecraft/ender_dragon_fight.dat", "data", fight);
        //?}
        write("level.dat", "Data", data);
    }

    @Test
    void staleButChecksummedWorldNeverReplacesLiveFiles(@TempDir Path work) throws Exception {
        var config = new AntiCrashConfig();
        config.logging.console = false;
        var logger = new AntiCrashLogger(work.resolve("logs"), config.logging);
        var store = new CheckpointStore(work.resolve("checkpoints"), config, logger);
        var restorer = new WorldRestorer(store, config, logger, work.resolve("internal"));
        var live = Files.createDirectory(work.resolve("world"));
        Files.writeString(live.resolve("level.dat"), "keep me");
        end.endExitPortal[0]++;
        Path stale = commitWorld(store, "cp-000001");
        store.verifyForIncrementalReuse(stale);
        var mismatch =
                assertThrows(
                        WorldStateIntegrity.Mismatch.class,
                        () -> restorer.restoreCheckpoint(stale, live));
        assertTrue(mismatch.getMessage().contains("End exit portal"));
        assertEquals("keep me", Files.readString(live.resolve("level.dat")));
        end.endExitPortal[0]--;
        restorer.restoreCheckpoint(commitWorld(store, "cp-000002"), live);
        SavedWorldState.verify(live, capsule);
    }

    private Path commitWorld(CheckpointStore store, String id) throws Exception {
        var temp = store.createTempDirectory();
        var manifest = new CheckpointManifest();
        manifest.checkpointId = id;
        manifest.runtimeCapsuleVersion = capsule.formatVersion;
        manifest.worldGameTime = capsule.worlds.get(0).gameTime;
        manifest.snapshotBackend = "JAVA_INCREMENTAL";
        manifest.utcTimestamp = java.time.Instant.now().toString();
        manifest.fidelity = capsule.fidelity;
        manifest.chunkDomainHash = "0".repeat(64);
        manifest.carpetCaptureStatus = "NOT_APPLICABLE";
        capsule.worlds.forEach(world -> manifest.dimensions.add(world.dimension));
        try (var files = Files.walk(root)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                var relative = root.relativize(file);
                Path target = temp.resolve("world").resolve(relative);
                Files.createDirectories(target.getParent());
                Files.copy(file, target);
                manifest.worldFiles.add(
                        new SnapshotFile(
                                relative.toString().replace('\\', '/'),
                                Files.size(target),
                                Files.getLastModifiedTime(target).toMillis(),
                                Hashing.sha256(target)));
                manifest.totalBytes += Files.size(target);
                manifest.changedFiles++;
            }
        }
        AtomicFiles.writeJson(temp.resolve("runtime-capsule.json"), capsule);
        Files.writeString(temp.resolve("players.json"), "[]");
        Files.writeString(temp.resolve("fakeplayers.json"), "[]");
        return store.commit(temp, manifest);
    }

    @Test
    void staleGameTimeAndMissingOrMistypedTimeAreRejected() throws Exception {
        SavedWorldState.verify(root, capsule);
        data.putLong("Time", 5000000001L);
        write("level.dat", "Data", data);
        assertThrows(
                WorldStateIntegrity.Mismatch.class, () -> SavedWorldState.verify(root, capsule));
        data.putInt("Time", 0);
        capsule.worlds.get(0).gameTime = 0;
        write("level.dat", "Data", data);
        assertThrows(IOException.class, () -> SavedWorldState.verify(root, capsule));
        data.remove("Time");
        write("level.dat", "Data", data);
        assertThrows(IOException.class, () -> SavedWorldState.verify(root, capsule));
    }

    @Test
    void shiftedEndPortalAndUnexpectedPortalFailVerification() throws Exception {
        SavedWorldState.verify(root, capsule);
        end.endExitPortal[1]++;
        assertThrows(
                WorldStateIntegrity.Mismatch.class, () -> SavedWorldState.verify(root, capsule));
        end.endExitPortal = new int[0];
        assertThrows(
                WorldStateIntegrity.Mismatch.class, () -> SavedWorldState.verify(root, capsule));
    }

    @Test
    void damagedGzipTrailerCannotPassAsSavedLevel() throws Exception {
        Path file = root.resolve("level.dat");
        byte[] bytes = Files.readAllBytes(file);
        Files.write(file, Arrays.copyOf(bytes, bytes.length - 1));
        assertThrows(IOException.class, () -> SavedWorldState.verify(root, capsule));
    }

    //? if <=1.21.11 {
    /*@Test
    void dayTimeCanDifferFromGameTimeButMustMatchTheCut() throws Exception {
        data.putLong("DayTime", 24012L);
        write("level.dat", "Data", data);
        assertThrows(
                WorldStateIntegrity.Mismatch.class, () -> SavedWorldState.verify(root, capsule));
    }

    *///?} else {
    @Test
    void matchingWholeTicksCannotHideLostClockPhaseOrMissingSavedData() throws Exception {
        writeClock(new ClockState(24011L, 0, 0.25f, true));
        assertThrows(
                WorldStateIntegrity.Mismatch.class, () -> SavedWorldState.verify(root, capsule));
        Files.delete(root.resolve("data/minecraft/world_clocks.dat"));
        assertThrows(IOException.class, () -> SavedWorldState.verify(root, capsule));
    }

    @Test
    void oldSavesCanOmitOnlyAClockVanillaWouldInitializeIdentically(@TempDir Path checkpoint)
            throws Exception {
        var legacy = new CheckpointManifest();
        legacy.formatVersion = 4;
        legacy.runtimeCapsuleVersion = capsule.formatVersion;
        legacy.worldGameTime = capsule.worlds.get(0).gameTime;
        for (var world : capsule.worlds) legacy.dimensions.add(world.dimension);
        var first = capsule.clockStates.get(0);
        var untouched = new ClockSnapshot("test:frozen", 0L, 0f, 1f, false);
        capsule.clockStates = List.of(first, untouched);
        Path payload = checkpoint.resolve("runtime-capsule.json");
        AtomicFiles.writeJson(payload, capsule);
        SavedWorldState.verifyStaged(checkpoint, root, legacy);
        assertThrows(IOException.class, () -> SavedWorldState.verify(root, capsule));
        legacy.formatVersion = 5;
        assertThrows(
                IOException.class, () -> SavedWorldState.verifyStaged(checkpoint, root, legacy));
        legacy.formatVersion = 4;

        for (ClockSnapshot missing :
                List.of(
                        new ClockSnapshot(untouched.id(), 1L, 0f, 1f, false),
                        new ClockSnapshot(untouched.id(), 0L, 0.25f, 1f, false),
                        new ClockSnapshot(untouched.id(), 0L, 0f, 0.5f, false),
                        new ClockSnapshot(untouched.id(), 0L, 0f, 1f, true))) {
            capsule.clockStates = List.of(first, missing);
            AtomicFiles.writeJson(payload, capsule);
            assertThrows(
                    IOException.class,
                    () -> SavedWorldState.verifyStaged(checkpoint, root, legacy));
        }
        capsule.clockStates = List.of(untouched);
        AtomicFiles.writeJson(payload, capsule);
        assertThrows(
                IOException.class, () -> SavedWorldState.verifyStaged(checkpoint, root, legacy));
        Files.delete(root.resolve("data/minecraft/world_clocks.dat"));
        capsule.worlds.get(0).timeOfDay = 0;
        capsule.clockStates = List.of(new ClockSnapshot(first.id(), 0L, 0f, 1f, false), untouched);
        AtomicFiles.writeJson(payload, capsule);
        SavedWorldState.verifyStaged(checkpoint, root, legacy);
        assertThrows(IOException.class, () -> SavedWorldState.verify(root, capsule));
    }

    @Test
    void customFightUsesItsOwnDimensionAndCannotLeaveTheWorld() throws Exception {
        var other = new RuntimeCapsule.WorldRuntime();
        other.dimension = "test:outer/islands";
        other.endExitPortal = new int[] {143, 99, -570};
        capsule.worlds.add(other);
        var data = new CompoundTag();
        data.putIntArray("exit_portal_location", other.endExitPortal);
        write("dimensions/test/outer/islands/data/minecraft/ender_dragon_fight.dat", "data", data);
        SavedWorldState.verify(root, capsule);
        assertTrue(other.validExitPortal());
        other.endExitPortal[0]--;
        assertThrows(
                WorldStateIntegrity.Mismatch.class, () -> SavedWorldState.verify(root, capsule));
        other.dimension = "test:../escape";
        assertThrows(IOException.class, () -> SavedWorldState.verify(root, capsule));
    }

    @Test
    void readsTheNativeClockMapAndDragonFightStore() throws Exception {
        var registry = new MappedRegistry<WorldClock>(Registries.WORLD_CLOCK, Lifecycle.stable());
        var day =
                registry.register(
                        ResourceKey.create(
                                Registries.WORLD_CLOCK,
                                com.atsukimc.anticrash.util.VersionIds.parse(
                                        "minecraft:overworld")),
                        new WorldClock(),
                        RegistrationInfo.BUILT_IN);
        var access = new RegistryAccess.ImmutableRegistryAccess(List.of(registry.freeze()));
        var ops = access.createSerializationContext(NbtOps.INSTANCE);
        Files.delete(root.resolve("data/minecraft/world_clocks.dat"));
        var packed =
                new PackedClockStates(Map.of(day, new ClockState(24011L, 0.875f, 0.25f, true)));
        var encoded = PackedClockStates.CODEC.encodeStart(ops, packed).getOrThrow();
        Path clockFile =
                ServerClockManager.TYPE
                        .id()
                        .withSuffix(".dat")
                        .resolveAgainst(root.resolve("data"));
        write(root.relativize(clockFile).toString(), "data", (CompoundTag) encoded);
        var encodedFight =
                (CompoundTag)
                        EnderDragonFight.CODEC
                                .encodeStart(ops, EnderDragonFight.createDefault())
                                .getOrThrow();
        encodedFight.putIntArray("exit_portal_location", end.endExitPortal);
        var nativeFight = EnderDragonFight.CODEC.parse(ops, encodedFight).getOrThrow();
        Path dimension =
                net.minecraft.world.level.dimension.DimensionType.getStorageFolder(
                        net.minecraft.world.level.Level.END, root);
        Files.delete(
                root.resolve("dimensions/minecraft/the_end/data/minecraft/ender_dragon_fight.dat"));
        try (var storage =
                new SavedDataStorage(
                        dimension.resolve("data"), DataFixers.getDataFixer(), access)) {
            storage.set(EnderDragonFight.TYPE, nativeFight);
            storage.saveAndJoin();
        }
        SavedWorldState.verify(root, capsule);
    }

    private void writeClock(ClockState clock) throws IOException {
        var clocks = new CompoundTag();
        clocks.put(
                "minecraft:overworld",
                ClockState.CODEC.encodeStart(NbtOps.INSTANCE, clock).getOrThrow());
        write("data/minecraft/world_clocks.dat", "data", clocks);
    }

    //?}

    private void write(String path, String key, CompoundTag value) throws IOException {
        var nbt = new CompoundTag();
        nbt.put(key, value);
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        try (var output = Files.newOutputStream(file)) {
            NbtIo.writeCompressed(nbt, output);
        }
    }
}
