package com.atsukimc.anticrash.runtime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.atsukimc.anticrash.config.AntiCrashConfig;

import org.junit.jupiter.api.Test;

import java.util.List;

class RuntimeCapsuleValidationTest {
    @Test
    void validV6CapsulePassesFormatValidationAndStrictPreflight() {
        RuntimeCapsule capsule = validCapsule();

        assertDoesNotThrow(() -> RuntimeCapsuleManager.validate(capsule));
        assertTrue(
                RuntimeCapsuleManager.strictCaptureBlockers(capsule, new AntiCrashConfig.Strict())
                        .contains("WORLD_RNG"));
    }

    @Test
    void aMissingExactChunkDomainCannotBeAcceptedAsV6() {
        RuntimeCapsule capsule = validCapsule();
        capsule.chunks.get(0).formatVersion = 2;

        assertThrows(IllegalStateException.class, () -> RuntimeCapsuleManager.validate(capsule));
        assertTrue(RuntimeCapsuleManager.strictMissingFields(capsule).contains("CHUNK_DOMAIN"));
    }

    @Test
    void unsupportedRuntimeAndCarpetSwitchesAreCategoryScoped() {
        RuntimeCapsule capsule = validCapsule();
        capsule.unsupportedRuntimeState.add("CARPET_TIME_WARP");
        capsule.carpetCaptureStatus = "INCOMPLETE";

        AntiCrashConfig.Strict strict = new AntiCrashConfig.Strict();
        List<String> defaultBlockers = RuntimeCapsuleManager.strictCaptureBlockers(capsule, strict);
        assertTrue(defaultBlockers.contains("WORLD_RNG"));
        assertTrue(defaultBlockers.contains("CARPET_TIME_WARP"));

        strict.allowUnsupportedRuntimeState = true;
        List<String> runtimeAllowed = RuntimeCapsuleManager.strictCaptureBlockers(capsule, strict);
        assertFalse(runtimeAllowed.contains("WORLD_RNG"));
        assertTrue(runtimeAllowed.contains("CARPET_TIME_WARP"));

        strict.allowUnsupportedCarpetState = true;
        assertTrue(RuntimeCapsuleManager.strictCaptureBlockers(capsule, strict).isEmpty());
    }

    @Test
    void oldCapsulesAreExplicitlyMissingStrictState() {
        RuntimeCapsule capsule = validCapsule();
        capsule.formatVersion = 5;

        assertTrue(
                RuntimeCapsuleManager.strictMissingFields(capsule).contains("RUNTIME_CAPSULE_V6"));
    }

    @Test
    void strictCheckpointPlayerIdentitiesAreValidatedIndependentlyOfPlayerRestorePayload() {
        RuntimeCapsule capsule = validCapsule();
        CheckpointPlayerSnapshot player = new CheckpointPlayerSnapshot();
        player.uuid = "e3f98d24-0db3-4bca-95c7-18b7368706e5";
        player.name = "Builder";
        player.dimension = "minecraft:overworld";
        capsule.checkpointPlayersCaptured = true;
        capsule.checkpointPlayers.add(player);
        capsule.expectedFingerprints.put(
                EquivalenceCategory.PLAYERS,
                RuntimeFingerprint.hashLines(
                        RuntimeFingerprint.checkpointPlayerLines(capsule.checkpointPlayers)));

        AntiCrashConfig.Strict strict = new AntiCrashConfig.Strict();
        strict.players.requireCheckpointPlayers = true;
        assertDoesNotThrow(() -> RuntimeCapsuleManager.validate(capsule));
        assertFalse(
                RuntimeCapsuleManager.strictMissingFields(capsule, strict)
                        .contains("CHECKPOINT_PLAYERS"));
    }

    @Test
    void unmarkedCheckpointPlayerIdentitiesAreRejected() {
        RuntimeCapsule capsule = validCapsule();
        CheckpointPlayerSnapshot player = new CheckpointPlayerSnapshot();
        player.uuid = "e3f98d24-0db3-4bca-95c7-18b7368706e5";
        player.name = "Builder";
        player.dimension = "minecraft:overworld";
        capsule.checkpointPlayers.add(player);

        assertThrows(IllegalStateException.class, () -> RuntimeCapsuleManager.validate(capsule));
    }

    //? if >=26.1 {
    @Test
    void savedClockEvidenceAndIntegrityVerifierUseTheSameFields() {
        var capsule = validCapsule();
        capsule.clockStates =
                List.of(new ClockSnapshot("minecraft:overworld", 43321, 0.125f, 0.5f, true));
        RuntimeCapsuleManager.populateFingerprints(capsule);
        var check = RecoveryEquivalenceReport.checkpointIntegrity(capsule);
        assertEquals(EquivalenceStatus.MATCH, check.status, check.differences.toString());
        assertEquals(
                RuntimeFingerprint.worldLines(capsule),
                RuntimeExtensionSnapshot.diagnosticLines(
                        capsule, EquivalenceCategory.WORLD_RUNTIME));
        capsule.clockStates =
                List.of(new ClockSnapshot("minecraft:overworld", 43321, 0.25f, 0.5f, true));
        assertEquals(
                EquivalenceStatus.MISMATCH,
                RecoveryEquivalenceReport.checkpointIntegrity(capsule).status);
    }

    //?}

    @Test
    void missingDigestForAnyMandatoryCategoryIsNotEquivalent() {
        var capsule = validCapsule();
        assertEquals(
                EquivalenceStatus.MATCH,
                RecoveryEquivalenceReport.checkpointIntegrity(capsule).status);
        for (var key :
                List.of(
                        "CHUNK_DOMAIN",
                        "BLOCK_EVENTS",
                        "SCHEDULED_TICKS",
                        "MOVING_PISTONS",
                        "BLOCK_ENTITY_TICKERS",
                        "ENTITIES",
                        "REDSTONE_RUNTIME",
                        "TICKET_LEDGER",
                        "WORLD_RUNTIME",
                        "WORLD_RNG",
                        "CARPET")) {
            var removed = capsule.expectedFingerprints.remove(key);
            assertNotNull(removed, key);
            var check = RecoveryEquivalenceReport.checkpointIntegrity(capsule);
            assertEquals(EquivalenceStatus.MISMATCH, check.status, key);
            assertEquals(List.of("missing fingerprint " + key), check.differences);
            capsule.expectedFingerprints.put(key, removed);
        }
    }

    private static RuntimeCapsule validCapsule() {
        RuntimeCapsule capsule = new RuntimeCapsule();

        //? if >=26.1 {
        capsule.clockStates = new java.util.ArrayList<>();
        //?}

        capsule.fidelity = "STRICT";
        capsule.carpetCaptureStatus = "NOT_APPLICABLE";
        capsule.unsupportedRuntimeState.add("WORLD_RNG");

        ChunkStateSnapshot chunks = new ChunkStateSnapshot();
        chunks.dimension = "minecraft:overworld";
        capsule.chunks.add(chunks);

        RuntimeCapsule.WorldRuntime world = new RuntimeCapsule.WorldRuntime();
        world.dimension = chunks.dimension;
        capsule.worlds.add(world);

        RuntimeCapsuleManager.populateFingerprints(capsule);
        RuntimeCapsuleManager.populateFakePlayerFingerprint(capsule, List.of());
        return capsule;
    }
}
