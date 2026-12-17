package com.atsukimc.anticrash.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.atsukimc.anticrash.util.AtomicFiles;
import org.junit.jupiter.api.Test;

//? if >=26.1 {
import java.util.List;

//?}

class WorldStateIntegrityTest {
    @Test
    void oneTickOfDriftBlocksResumeEvenIfTheDayPhaseIsUnchanged() {
        var expected = end(100, 42, -31, 62, 170);
        assertDoesNotThrow(
                () -> WorldStateIntegrity.verifyLevel(expected, end(100, 42, -31, 62, 170)));
        assertThrows(
                WorldStateIntegrity.Mismatch.class,
                () -> WorldStateIntegrity.verifyLevel(expected, end(101, 42, -31, 62, 170)));
        assertThrows(
                WorldStateIntegrity.Mismatch.class,
                () -> WorldStateIntegrity.verifyLevel(expected, end(100, 43, -31, 62, 170)));
        assertThrows(
                WorldStateIntegrity.Mismatch.class,
                () -> WorldStateIntegrity.verifyLevel(expected, null));
    }

    @Test
    void oldPortalEvidenceIsOptionalButNewCoordinatesArePartOfTheDigest() {
        var old = new RuntimeCapsule();
        old.worlds.add(end(200, 11, (int[]) null));
        var current = new RuntimeCapsule();
        current.worlds.add(end(200, 11, -234, 61, 33));
        assertEquals(
                RuntimeFingerprint.worldLines(old), RuntimeFingerprint.worldLines(current, old));
        var expected = RuntimeFingerprint.worldLines(current);
        current.worlds.get(0).endExitPortal[0]++;
        assertNotEquals(expected, RuntimeFingerprint.worldLines(current));
    }

    @Test
    void malformedOrMisplacedExitDataDoesNotRepresentAValidPortal() {
        assertFalse(end(1, 1, 1, 2).validExitPortal());
        var misplaced = end(1, 1, -1, 72, 1);
        //? if <=1.21.11 {
        /*misplaced.dimension = "minecraft:overworld";
        *///?} else {
        misplaced.dimension = "invalid id";
        //?}
        assertFalse(misplaced.validExitPortal());
        misplaced.endExitPortal = null;
        assertTrue(misplaced.validExitPortal());
    }

    @Test
    void aMissingExitIsDifferentFromTheOriginOrAnOlderCapsule() throws Exception {
        var origin = end(0, 0, 0, 0, 0);
        var absent = end(0, 0);
        var legacy = end(0, 0, (int[]) null);
        for (var world : new RuntimeCapsule.WorldRuntime[] {origin, absent, legacy}) {
            var restored =
                    AtomicFiles.GSON.fromJson(
                            AtomicFiles.GSON.toJson(world), RuntimeCapsule.WorldRuntime.class);
            assertArrayEquals(world.endExitPortal, restored.endExitPortal);
        }
        assertThrows(
                WorldStateIntegrity.Mismatch.class,
                () -> WorldStateIntegrity.verifyLevel(origin, absent));
        assertThrows(
                WorldStateIntegrity.Mismatch.class,
                () -> WorldStateIntegrity.verifyLevel(absent, legacy));
        // A checkpoint without a portal observation provides no evidence about the location.
        WorldStateIntegrity.verifyLevel(legacy, origin);
    }

    //? if >=26.1 {
    @Test
    void eachNamedClockMustMatchItsOwnFractionalPhaseRateAndPause() throws Exception {
        var day = new ClockSnapshot("minecraft:overworld", 21000, 0.125f, 1, false);
        var slow = new ClockSnapshot("mod:slow", 20, 0.5f, 0.25f, true);
        var expected = List.of(day, slow);
        ClockSnapshot.verify(expected, List.of(slow, day));
        for (var changed :
                List.of(
                        new ClockSnapshot("mod:slow", 21, 0.5f, 0.25f, true),
                        new ClockSnapshot("mod:slow", 20, 0.25f, 0.25f, true),
                        new ClockSnapshot("mod:slow", 20, 0.5f, 1, true),
                        new ClockSnapshot("mod:slow", 20, 0.5f, 0.25f, false),
                        new ClockSnapshot("mod:other", 20, 0.5f, 0.25f, true),
                        day)) {
            assertThrows(
                    WorldStateIntegrity.Mismatch.class,
                    () -> ClockSnapshot.verify(expected, List.of(day, changed)),
                    changed.canonical());
        }
        assertThrows(
                WorldStateIntegrity.Mismatch.class,
                () -> ClockSnapshot.verify(expected, List.of(day)));
    }

    //?}

    private static RuntimeCapsule.WorldRuntime end(long game, long day, int... exit) {
        var world = new RuntimeCapsule.WorldRuntime();
        world.dimension = "minecraft:the_end";
        world.gameTime = game;
        world.timeOfDay = day;
        world.endExitPortal = exit;
        return world;
    }
}
