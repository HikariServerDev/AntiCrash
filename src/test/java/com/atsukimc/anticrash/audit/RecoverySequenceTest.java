package com.atsukimc.anticrash.audit;

import static org.junit.jupiter.api.Assertions.*;
import com.atsukimc.anticrash.AntiCrashController;
import com.atsukimc.anticrash.integration.carpet.CarpetIntegration;
import com.atsukimc.anticrash.player.PlayerSnapshotManager;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import java.io.IOException;
import java.util.List;
import java.util.Arrays;

/** Guard ordering in the actual compiled adapters, including inactive Stonecutter branches. */
class RecoverySequenceTest {
    private static List<MethodNode> methods(Class<?> type) throws IOException {
        try (var input = type.getResourceAsStream(type.getSimpleName() + ".class")) {
            assertNotNull(input);
            var node = new ClassNode();
            new ClassReader(input).accept(node, ClassReader.SKIP_DEBUG);
            return node.methods;
        }
    }

    private static List<String> calls(Class<?> owner, String method) throws IOException {
        return methods(owner).stream()
                .filter(m -> method.equals(m.name))
                .flatMap(m -> Arrays.stream(m.instructions.toArray()))
                .filter(MethodInsnNode.class::isInstance)
                .map(MethodInsnNode.class::cast)
                .map(call -> call.name)
                .toList();
    }

    private static void inOrder(List<String> calls, String... expected) {
        int cursor = 0;
        for (String name : expected) {
            int offset = calls.subList(cursor, calls.size()).indexOf(name);
            assertTrue(offset >= 0, () -> "Missing or misplaced " + name + " in " + calls);
            cursor += offset + 1;
        }
    }

    @Test
    void stateWriteAfterWorldSwapIsOutsideCandidateFallback() throws IOException {
        boolean found = false;
        for (var method : methods(AntiCrashController.class)) {
            if (!method.name.equals("restoreCheckpointBeforeWorld")) continue;
            var instructions = method.instructions;
            for (var insn : instructions) {
                if (!(insn instanceof MethodInsnNode call)
                        || !call.name.equals("updateRecoveryOrThrow")) continue;
                found = true;
                int write = instructions.indexOf(call);
                for (var handler : method.tryCatchBlocks) {
                    if ("java/io/IOException".equals(handler.type))
                        assertFalse(
                                instructions.indexOf(handler.start) <= write
                                        && write < instructions.indexOf(handler.end));
                }
            }
        }
        assertTrue(found);
    }

    @Test
    void shutdownDrainsPreviousWorkerBeforeTakingAnotherCut() throws IOException {
        inOrder(
                calls(AntiCrashController.class, "onShutdownBeginning"),
                "awaitCurrentJob",
                "captureFinal",
                "awaitCurrentJob");
    }

    @Test
    void tickHandoffChecksTheContractAfterWaitingAndAfterRestoringOrder() throws IOException {
        inOrder(
                calls(AntiCrashController.class, "onTickEnd"),
                "awaitPermanentTickets",
                "verifyFirstTickBoundary",
                "restoreRuntimeOrderBeforeFirstTick",
                "verifyFirstTickBoundary",
                "armRelease");
    }

    @Test
    void healthFollowsAttributeChangingEffectsOnBothPaths() throws IOException {
        inOrder(
                calls(PlayerSnapshotManager.class, "restoreOnJoin"),
                "removeAllEffects",
                "addEffect",
                "setHealth");
        inOrder(
                calls(CarpetIntegration.class, "apply"),
                "removeAllEffects",
                "addEffect",
                "setHealth");
    }

    @Test
    void vehicleMountsAreCheckedAfterRestoringAllRiders() throws IOException {
        inOrder(
                calls(CarpetIntegration.class, "restore"),
                "apply",
                "sort",
                "mount",
                "getVehicle",
                "getPassengers");
    }
}
