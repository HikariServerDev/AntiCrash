package com.atsukimc.anticrash.network;

import com.atsukimc.anticrash.config.AntiCrashConfig;

public final class RecoveryInteractions {
    private RecoveryInteractions() {}

    // AbstractContainerMenu handles pickup and quick-move on the outside slot as cursor drops.
    public static boolean dropsItem(boolean throwAction, boolean pickupOrQuickMove, int slot) {
        return throwAction || (pickupOrQuickMove && slot == -999);
    }

    public static boolean allowClick(AntiCrashConfig.Lock lock, boolean drop) {
        return lock.allowContainerInteraction && (!drop || lock.allowItemDrop);
    }
}
