package com.atsukimc.anticrash.network;

import com.atsukimc.anticrash.config.AntiCrashConfig;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecoveryInteractionsTest {
    @Test
    void outsidePickupAndThrowRequireBothPermissions() {
        var lock = new AntiCrashConfig().recovery.lock;
        lock.allowContainerInteraction = true;
        assertFalse(
                RecoveryInteractions.allowClick(
                        lock, RecoveryInteractions.dropsItem(false, true, -999)));
        assertFalse(
                RecoveryInteractions.allowClick(
                        lock, RecoveryInteractions.dropsItem(true, false, 5)));
        assertTrue(
                RecoveryInteractions.allowClick(
                        lock, RecoveryInteractions.dropsItem(false, true, 5)));
        assertTrue(
                RecoveryInteractions.allowClick(
                        lock, RecoveryInteractions.dropsItem(false, false, -999)));
        lock.allowItemDrop = true;
        assertTrue(RecoveryInteractions.allowClick(lock, true));
        lock.allowContainerInteraction = false;
        assertFalse(RecoveryInteractions.allowClick(lock, true));
    }
}
