package com.atsukimc.anticrash.runtime;

import com.atsukimc.anticrash.util.VersionIds;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;

/**
 * Vanilla owns these fields. Verify them before restoring relative delays and again before
 * the first resumed tick. Changing a clock to compensate would shift queued ticks and lose phase.
 */
public final class WorldStateIntegrity {
    private WorldStateIntegrity() {}

    public static final class Mismatch extends IOException {
        public Mismatch(String detail) {
            super(detail);
        }

        private Mismatch(RuntimeException cause) {
            super("Unable to inspect restored world time or End exit portal", cause);
        }
    }

    static RuntimeCapsule.WorldRuntime capture(ServerLevel world) {
        var state = new RuntimeCapsule.WorldRuntime();
        state.dimension = VersionIds.dimension(world);
        state.gameTime = world.getGameTime();
        //? if <=1.21.11 {
        /*state.timeOfDay = world.getDayTime();
        *///?} else {
        state.timeOfDay = world.getDefaultClockTime();
        //?}
        //? if <=1.21.11 {
        /*if ("minecraft:the_end".equals(state.dimension)) state.endExitPortal = captureExit(world);
        *///?} else {
        // 26.x associates a fight with any dimension whose type requests one.
        state.endExitPortal = captureExit(world);
        //?}
        return state;
    }

    private static int[] captureExit(ServerLevel world) {
        //? if <=1.19.4 {
        /*var fight = world.dragonFight();
        return fight == null ? null : readExit(fight.saveData());
        *///?} else if <=1.21.11 {
        /*var fight = world.getDragonFight();
        if (fight == null) return null;
        return fight.saveData()
                .exitPortalLocation()
                .map(WorldStateIntegrity::coordinates)
                .orElseGet(() -> new int[0]);
        *///?} else {
        var fight = world.getDragonFight();
        if (fight == null) return null;
        var ops = world.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var encoded =
                net.minecraft.world.level.dimension.end.EnderDragonFight.CODEC
                        .encodeStart(ops, fight)
                        .getOrThrow();
        return readExit((CompoundTag) encoded);
        //?}
    }

    private static int[] coordinates(BlockPos pos) {
        return new int[] {pos.getX(), pos.getY(), pos.getZ()};
    }

    public static int[] readExit(CompoundTag fight) {
        //? if <=1.21.11 {
        /*var value = fight.get("ExitPortalLocation");
        *///?} else {
        var value = fight.get("exit_portal_location");
        //?}
        if (value == null) return new int[0];
        //? if <=1.19.4 {
        /*if (!(value instanceof CompoundTag pos)
                || !VersionNbt.contains(pos, "X", 3)
                || !VersionNbt.contains(pos, "Y", 3)
                || !VersionNbt.contains(pos, "Z", 3)) {
            throw new IllegalArgumentException("Malformed End exit portal coordinates");
        }
        return new int[] {
            VersionNbt.getInt(pos, "X"), VersionNbt.getInt(pos, "Y"), VersionNbt.getInt(pos, "Z")
        };
        *///?} else {
        return coordinates(
                BlockPos.CODEC
                        .parse(NbtOps.INSTANCE, value)
                        .result()
                        .orElseThrow(() ->
                                new IllegalArgumentException(
                                        "Malformed End exit portal coordinates")));
        //?}
    }

    public static void verifyRestored(MinecraftServer server, RuntimeCapsule expected)
            throws Mismatch {
        if (expected == null || expected.formatVersion < 6) return;
        try {
            var live = new HashMap<String, RuntimeCapsule.WorldRuntime>();
            for (ServerLevel world : server.getAllLevels()) {
                var state = capture(world);
                live.put(state.dimension, state);
            }
            for (var world : expected.worlds) verifyLevel(world, live.get(world.dimension));
            //? if >=26.1 {
            if (expected.formatVersion >= 8) {
                ClockSnapshot.verify(expected.clockStates, ClockSnapshot.capture(server));
            }
            //?}
        } catch (RuntimeException exception) {
            throw new Mismatch(exception);
        }
    }

    static void verifyLevel(
            RuntimeCapsule.WorldRuntime expected, RuntimeCapsule.WorldRuntime actual)
            throws Mismatch {
        if (actual == null) throw new Mismatch("Missing restored dimension " + expected.dimension);
        verifyTime(expected.dimension + " game time", expected.gameTime, actual.gameTime);
        verifyTime(expected.dimension + " day time", expected.timeOfDay, actual.timeOfDay);
        if (expected.endExitPortal != null)
            verifyExit(expected.dimension, expected.endExitPortal, actual.endExitPortal);
    }

    public static void verifyTime(String name, long expected, long actual) throws Mismatch {
        if (expected != actual)
            throw new Mismatch(name + " expected " + expected + ", found " + actual);
    }

    public static void verifyExit(String dimension, int[] expected, int[] actual) throws Mismatch {
        if (!Arrays.equals(expected, actual)) {
            throw new Mismatch(
                    dimension
                            + " End exit portal expected "
                            + Arrays.toString(expected)
                            + ", found "
                            + Arrays.toString(actual));
        }
    }
}
