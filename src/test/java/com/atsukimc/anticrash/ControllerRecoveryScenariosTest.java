package com.atsukimc.anticrash;

import static org.junit.jupiter.api.Assertions.*;

import com.atsukimc.anticrash.command.AntiCrashCommand;
import com.atsukimc.anticrash.runtime.EquivalenceCategory;
import com.atsukimc.anticrash.runtime.RecoveryEquivalenceReport;
import com.atsukimc.anticrash.config.AntiCrashConfig;
import com.atsukimc.anticrash.core.*;
import com.atsukimc.anticrash.recovery.PreWorldDecisionInput;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

class ControllerRecoveryScenariosTest {
    @TempDir Path temp;

    private AntiCrashController open() {
        return new AntiCrashController(
                temp, temp.resolve("config"), (p, t, a) -> PreWorldDecisionInput.Answer.CONTINUE);
    }

    @Test
    void recoveryStartUsesTheSamePermissionChecksAsDirectStart() {
        var dispatcher =
                new com.mojang.brigadier.CommandDispatcher<
                        net.minecraft.commands.CommandSourceStack>();
        AntiCrashCommand.register(dispatcher, open());
        var root = dispatcher.getRoot().getChild("ac");
        var direct = root.getChild("start");
        var alias = root.getChild("recovery").getChild("start");
        assertSame(direct.getRequirement(), alias.getRequirement());
        assertSame(
                direct.getChild("--force").getRequirement(),
                alias.getChild("--force").getRequirement());
    }

    private static Object get(Object target, String name) throws Exception {
        var f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        var f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static AntiCrashStateMachine states(AntiCrashController c) throws Exception {
        return (AntiCrashStateMachine) get(c, "states");
    }

    @Test
    void acceptsOneStartAndRejectsDuplicateBeforeFirstTick() throws Exception {
        var c = open();
        try {
            states(c).set(AntiCrashState.RECOVERY_FROZEN);
            assertNull(c.startRejectionReason(false));
            assertTrue(c.requestStart(false));
            assertEquals(AntiCrashState.STARTING, states(c).get());
            assertTrue(c.isWorldFrozen());
            assertFalse(c.requestStart(false));
            assertNotNull(c.startRejectionReason(false));
            assertTrue((Boolean) get(c, "pendingStart"));
        } finally {
            c.onShutdownCompleted();
        }
    }

    @Test
    void refusesMissingWorldRuntimeAndStrictMismatchEvenWithForce() throws Exception {
        var c = open();
        try {
            states(c).set(AntiCrashState.RECOVERY_FROZEN);
            set(c, "selectedCheckpointId", "cp-test");
            assertFalse(c.requestStart(false));
            assertTrue(
                    c.startRejectionReason(false).contains("World")
                            || c.startRejectionReason(false).contains("ワールド"));
            set(c, "worldRestored", true);
            assertFalse(c.requestStart(false));
            set(c, "runtimeRestored", true);
            c.config().recovery.fidelity = "STRICT";
            c.config().recovery.allowStartWithFailedValidation = true;
            set(c, "strictBlocked", true);
            assertFalse(c.requestStart(true));
            assertEquals(AntiCrashState.RECOVERY_FROZEN, states(c).get());
        } finally {
            c.onShutdownCompleted();
        }
    }

    @Test
    void failedPersistenceCannotExposeStartingOrPendingStart() throws Exception {
        var c = open();
        try {
            states(c).set(AntiCrashState.RECOVERY_FROZEN);
            Path state = temp.resolve(".anticrash/state/recovery-state.json");
            Files.delete(state);
            Files.createDirectory(state);
            Files.writeString(state.resolve("block"), "preserve");
            assertFalse(c.requestStart(false));
            assertEquals(AntiCrashState.RECOVERY_FAILED, states(c).get());
            assertTrue(c.isWorldFrozen());
            assertFalse((Boolean) get(c, "pendingStart"));
        } finally {
            c.onShutdownCompleted();
        }
    }

    @Test
    void corruptConfigurationFailsClosedAndPreservesEvidence() throws Exception {
        Path file = temp.resolve("config/anticrash.toml");
        Files.createDirectories(file.getParent());
        String bad = "[recovery\n";
        Files.writeString(file, bad);
        var c = open();
        try {
            assertEquals(AntiCrashState.RECOVERY_FAILED, states(c).get());
            assertFalse(c.requestStart(true));
            assertEquals(bad, Files.readString(file));
        } finally {
            c.onShutdownCompleted();
        }
    }

    @Test
    void cleanBootNeverAsksForAutoOrManualWithoutCheckpoint() throws Exception {
        for (String policy : new String[] {"AUTO", "ASK", "MANUAL"}) {
            Path game = temp.resolve(policy);
            AntiCrashConfig config = new AntiCrashConfig();
            config.recovery.policy = policy;
            config.save(game.resolve("config/anticrash.toml"));
            var marker = new InternalStateManager(game, m -> {});
            marker.initializeDirectories();
            marker.beginRun(null);
            marker.markWorldOpened();
            marker.markCleanShutdown("NORMAL_SHUTDOWN");
            AtomicInteger questions = new AtomicInteger();
            var c =
                    new AntiCrashController(
                            game,
                            game.resolve("config"),
                            (p, t, a) -> {
                                questions.incrementAndGet();
                                return PreWorldDecisionInput.Answer.TIMEOUT;
                            });
            try {
                assertFalse(c.isWorldFrozen(), policy);
                assertEquals(0, questions.get(), policy + ": no candidate to ask about");
            } finally {
                c.onShutdownCompleted();
            }
        }
    }

    @TestFactory
    Stream<DynamicTest> exitPolicyAndDecisionMatrixUsesRealBootstrap() {
        List<DynamicTest> tests = new ArrayList<>();
        for (boolean clean : new boolean[] {true, false})
            for (String policy : new String[] {"AUTO", "ASK", "MANUAL"})
                for (var answer : PreWorldDecisionInput.Answer.values()) {
                    String name = (clean ? "CLEAN" : "DIRTY") + "-" + policy + "-" + answer;
                    tests.add(
                            DynamicTest.dynamicTest(
                                    name,
                                    () -> {
                                        Path game = temp.resolve(name);
                                        AntiCrashConfig config = new AntiCrashConfig();
                                        config.recovery.policy = policy;
                                        config.logging.console = false;
                                        config.save(game.resolve("config/anticrash.toml"));
                                        var marker = new InternalStateManager(game, m -> {});
                                        marker.initializeDirectories();
                                        marker.beginRun(null);
                                        marker.markWorldOpened();
                                        if (clean) marker.markCleanShutdown("NORMAL_SHUTDOWN");
                                        Path candidate =
                                                game.resolve(".anticrash/checkpoints/cp-000001");
                                        Files.createDirectories(candidate);
                                        // Discovery can display this candidate. Authentication must
                                        // reject it on Y.
                                        Files.writeString(candidate.resolve("READY"), "unverified");
                                        Files.writeString(
                                                candidate.resolve("manifest.json"),
                                                "{\"checkpointId\":\"cp-000001\",\"utcTimestamp\":\"2026-11-02T00:00:00Z\",\"worldFiles\":[]}");
                                        AtomicInteger questions = new AtomicInteger();
                                        var c =
                                                new AntiCrashController(
                                                        game,
                                                        game.resolve("config"),
                                                        (p, t, a) -> {
                                                            questions.incrementAndGet();
                                                            return answer;
                                                        });
                                        try {
                                            boolean asks =
                                                    policy.equals("ASK")
                                                            || (!clean && policy.equals("MANUAL"));
                                            assertEquals(asks ? 1 : 0, questions.get(), name);
                                            boolean refused =
                                                    !clean && policy.equals("AUTO")
                                                            || asks
                                                                    && answer
                                                                            == PreWorldDecisionInput
                                                                                    .Answer.RESTORE
                                                            || !clean
                                                                    && asks
                                                                    && answer
                                                                            != PreWorldDecisionInput
                                                                                    .Answer
                                                                                    .CONTINUE;
                                            assertEquals(refused, c.isWorldFrozen(), name);
                                            if (refused) {
                                                assertFalse(c.requestStart(false), name);
                                                assertTrue(
                                                        Files.exists(candidate.resolve("READY")),
                                                        "keep corrupt evidence");
                                            }
                                        } finally {
                                            c.onShutdownCompleted();
                                        }
                                    }));
                }
        return tests.stream();
    }

    @Test
    void oneMissingRequiredChunkRefusesStartUntilAllAreReady() throws Exception {
        var c = open();
        try {
            states(c).set(AntiCrashState.RECOVERY_FROZEN);
            set(c, "selectedCheckpointId", "cp-test");
            set(c, "worldRestored", true);
            set(c, "runtimeRestored", true);
            Object chunks = get(c, "chunks");
            set(chunks, "expected", 654);
            set(chunks, "ready", 653);
            assertFalse(c.requestStart(false));
            assertTrue(c.isWorldFrozen());
            set(chunks, "ready", 654);
            assertTrue(c.requestStart(false));
        } finally {
            c.onShutdownCompleted();
        }
    }

    @Test
    void forceNeverOverridesAnIntegrityFailureEvenAfterFileRestore() throws Exception {
        var c = open();
        try {
            set(c, "worldRestored", true);
            c.config().recovery.allowStartWithFailedValidation = true;
            var fail =
                    AntiCrashController.class.getDeclaredMethod(
                            "failRecoverySetup", Exception.class);
            fail.setAccessible(true);
            fail.invoke(c, new java.io.IOException("digest mismatch"));
            assertEquals(AntiCrashState.RECOVERY_FAILED, states(c).get());
            assertFalse(c.requestStart(true));
            assertTrue(c.isWorldFrozen());
        } finally {
            c.onShutdownCompleted();
        }
    }

    @Test
    void strictDiagnosticsDoNotAttachAContractToManualFreeze() throws Exception {
        var c = open();
        try {
            c.config().recovery.fidelity = "STRICT";
            states(c).set(AntiCrashState.RUNNING);
            c.renderEquivalence(false);
            assertTrue(c.freeze());
            c.renderEquivalence(true);
            assertTrue(c.requestStart(false));
        } finally {
            c.onShutdownCompleted();
        }
    }

    @Test
    void missingPlayersCanJoinOnlyAfterBasePreparation() throws Exception {
        var c = open();
        try {
            c.config().recovery.fidelity = "STRICT";
            c.config().recovery.strict.players.requireCheckpointPlayers = true;
            var report = new RecoveryEquivalenceReport("cp-000001", "STRICT");
            report.add(
                    RecoveryEquivalenceReport.compare(
                            EquivalenceCategory.PLAYERS, List.of("a"), List.of(), true));
            report.finalizeResult(false);
            assertTrue(c.needsPlayerAdmission(report));
            states(c).set(AntiCrashState.WAITING_FOR_CHUNKS);
            assertTrue(c.isLoginBlocked());
            states(c).set(AntiCrashState.RECOVERY_FROZEN);
            assertTrue(c.isLoginBlocked());
            set(c, "waitingForPlayers", c.needsPlayerAdmission(report));
            set(c, "strictBlocked", true);
            assertFalse(c.isLoginBlocked());
            assertFalse(c.requestStart(true));
            c.config().recovery.lock.allowLogin = false;
            assertTrue(c.isLoginBlocked());
        } finally {
            c.onShutdownCompleted();
        }
    }

    @Test
    void rawRestoreHonorsManualStartEvenIfLegacyFreezeIsOff() throws Exception {
        var c = open();
        try {
            set(c, "rawWorldRestored", true);
            c.config().recovery.freezeAfterRestore = false;
            c.config().recovery.requireManualStart = true;
            c.onServerStarted(null);
            assertEquals(AntiCrashState.READY_TO_START, states(c).get());
            assertTrue(c.requestStart(false));
        } finally {
            c.onShutdownCompleted();
        }
    }

    @Test
    void automaticStartCannotSkipFakePlayerReadiness() throws Exception {
        var c = open();
        try {
            states(c).set(AntiCrashState.READY_TO_START);
            set(c, "selectedCheckpointId", "cp-000001");
            set(c, "worldRestored", true);
            set(c, "runtimeRestored", true);
            var summary = get(c, "fakePlayerRestore");
            set(summary, "expected", 1);
            c.config().recovery.requireManualStart = false;
            c.requestAutomaticStart();
            assertEquals(AntiCrashState.READY_TO_START, states(c).get());
            set(summary, "ready", 1);
            c.requestAutomaticStart();
            assertEquals(AntiCrashState.STARTING, states(c).get());
        } finally {
            c.onShutdownCompleted();
        }
    }
}
