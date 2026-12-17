package com.atsukimc.anticrash.snapshot;

import com.atsukimc.anticrash.runtime.RuntimeCapsule;
import com.atsukimc.anticrash.runtime.VersionNbt;
import com.atsukimc.anticrash.runtime.WorldStateIntegrity;
import com.atsukimc.anticrash.util.AtomicFiles;

//? if >=26.1 {
import com.atsukimc.anticrash.runtime.ClockSnapshot;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.clock.ClockState;
import net.minecraft.world.level.dimension.end.EnderDragonFight;
//?}
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * A completed Vanilla save future can still mean the write failed and was logged.
 * Inspect detached files before READY, and the staged copy before replacing the live world.
 * The pre-world read skips the large chunk, entity and tick lists in the capsule.
 */
public final class SavedWorldState {
    private static final long MAX_NBT_BYTES = 64L * 1024L * 1024L;

    // Field names mirror the subset of RuntimeCapsule read by Gson at startup.
    private int formatVersion;
    private List<RuntimeCapsule.WorldRuntime> worlds;
    //? if >=26.1 {
    private List<ClockSnapshot> clockStates;

    //?}

    private SavedWorldState() {}

    public static void verify(Path root, RuntimeCapsule capsule) throws IOException {
        var state = new SavedWorldState();
        state.formatVersion = capsule.formatVersion;
        state.worlds = capsule.worlds;
        //? if >=26.1 {
        state.clockStates = capsule.clockStates;
        //?}
        state.verifyFiles(root, false);
    }

    public static void verifyStaged(Path checkpoint, Path stagedWorld, CheckpointManifest manifest)
            throws IOException {
        if (manifest.runtimeCapsuleVersion < 6) return;
        try {
            var state =
                    AtomicFiles.readJson(
                            checkpoint.resolve("runtime-capsule.json"),
                            SavedWorldState.class,
                            RuntimeCapsule.MAX_JSON_BYTES);
            if (state == null
                    || state.formatVersion != manifest.runtimeCapsuleVersion
                    || state.worlds == null
                    || state.worlds.size() != manifest.dimensions.size()) {
                throw new IOException("Missing or inconsistent world state in runtime capsule");
            }
            var remaining = new HashSet<>(manifest.dimensions);
            for (var world : state.worlds) {
                if (world == null
                        || !remaining.remove(world.dimension)
                        || !world.validExitPortal()) {
                    throw new IOException("Invalid world data in runtime capsule");
                }
                if ("minecraft:overworld".equals(world.dimension)) {
                    WorldStateIntegrity.verifyTime(
                            "Manifest game time", manifest.worldGameTime, world.gameTime);
                }
            }
            state.verifyFiles(stagedWorld, manifest.formatVersion < 5);
        } catch (RuntimeException malformed) {
            throw new IOException("Invalid saved world state", malformed);
        }
    }

    private void verifyFiles(Path root, boolean allowLegacyClockDefaults) throws IOException {
        CompoundTag data = readData(root, "level.dat", "Data");
        boolean foundOverworld = false;
        for (var world : worlds) {
            if ("minecraft:overworld".equals(world.dimension)) {
                foundOverworld = true;
                verifyLong(data, "Time", world.gameTime);
                //? if <=1.21.11 {
                /*verifyLong(data, "DayTime", world.timeOfDay);
                *///?}
            }
            if (world.endExitPortal != null) {
                //? if <=1.21.11 {
                /*CompoundTag fight = compound(data, "DragonFight");
                *///?} else {
                Path directory = WorldLocator.dimensionRoot(root, world.dimension).resolve("data");
                Path file = EnderDragonFight.TYPE.id().withSuffix(".dat").resolveAgainst(directory);
                CompoundTag fight =
                        readData(root, root.relativize(file).toString().replace('\\', '/'), "data");
                //?}
                try {
                    WorldStateIntegrity.verifyExit(
                            world.dimension,
                            world.endExitPortal,
                            WorldStateIntegrity.readExit(fight));
                } catch (IllegalArgumentException malformed) {
                    throw new IOException("Invalid saved End exit portal", malformed);
                }
            }
        }
        if (!foundOverworld) throw new IOException("Missing overworld at checkpoint cut");
        //? if >=26.1 {
        if (formatVersion >= 8) verifyClocks(root, allowLegacyClockDefaults);
        //?}
    }

    //? if >=26.1 {
    private void verifyClocks(Path root, boolean allowLegacyDefaults) throws IOException {
        if (clockStates == null) throw new IOException("Missing checkpoint world clocks");
        String file = "data/minecraft/world_clocks.dat";
        boolean neverWritten =
                allowLegacyDefaults
                        && Files.notExists(
                                ChecksumPaths.safeRelative(root, file), LinkOption.NOFOLLOW_LINKS);
        CompoundTag data = neverWritten ? new CompoundTag() : readData(root, file, "data");
        var seen = new HashSet<String>();
        for (ClockSnapshot expected : clockStates) {
            if (expected == null || !seen.add(expected.id()))
                throw new IOException("Missing or duplicate checkpoint world clock");
            if (data.get(expected.id()) == null) {
                // ServerClockManager.init creates every registry entry before loading its map.
                // With advance_time off, pre-v5 saves can omit a never-modified clock. We still
                // compare the complete live registry after load, before the first game tick.
                if (allowLegacyDefaults && expected.isVanillaInitialState()) continue;
                throw new IOException("Missing saved world clock " + expected.id());
            }
            var state =
                    ClockState.CODEC
                            .parse(NbtOps.INSTANCE, compound(data, expected.id()))
                            .result()
                            .orElseThrow(() ->
                                    new IOException("Malformed world clock " + expected.id()));
            ClockSnapshot actual = ClockSnapshot.from(expected.id(), state);
            if (!expected.equals(actual)) {
                throw new WorldStateIntegrity.Mismatch(
                        "Saved world clock expected "
                                + expected.canonical()
                                + ", found "
                                + actual.canonical());
            }
        }
        if (!seen.containsAll(data.keySet())) throw new IOException("Unexpected saved world clock");
    }

    //?}

    private static void verifyLong(CompoundTag data, String key, long expected) throws IOException {
        if (!VersionNbt.contains(data, key, Tag.TAG_LONG))
            throw new IOException("Missing level.dat " + key);
        WorldStateIntegrity.verifyTime("level.dat " + key, expected, VersionNbt.getLong(data, key));
    }

    private static CompoundTag compound(CompoundTag parent, String key) throws IOException {
        if (parent.get(key) instanceof CompoundTag value) return value;
        throw new IOException("Missing world data compound " + key);
    }

    private static CompoundTag readData(Path root, String name, String key) throws IOException {
        Path path = ChecksumPaths.safeRelative(root, name);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Missing saved " + name);
        try (var raw = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS);
                var input =
                        new DataInputStream(new BufferedInputStream(new GZIPInputStream(raw)))) {
            //? if <=1.20.1 {
            /*var budget = new NbtAccounter(MAX_NBT_BYTES);
            *///?} else {
            var budget = NbtAccounter.create(MAX_NBT_BYTES);
            //?}
            var data = compound(NbtIo.read(input, budget), key);
            // Reading through the trailer checks gzip integrity even after the NBT root ends.
            if (input.read() != -1) throw new IOException("Trailing saved data in " + name);
            return data;
        } catch (RuntimeException invalid) {
            throw new IOException("Malformed or oversized saved world data in " + name, invalid);
        }
    }
}
