package com.atsukimc.anticrash.snapshot;

//? if >=1.21.2 {
import com.atsukimc.anticrash.mixin.PersistentDataStorageAccessorMixin;
//?}

import net.minecraft.server.MinecraftServer;

//? if >=1.21.2 {
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;

//?}

/**
 * Vanilla schedules saved-data IO separately from chunk IO. The saved-data future must finish
 * before file revision facts are captured. Calling save/scheduleSave again is insufficient: an
 * empty dirty map returns a completed future even while a previous write is still pending.
 */
public final class PersistentDataFlush {
    private PersistentDataFlush() {}

    /** Include unchanged clocks and dragon-fight state on the first cut and after a failed write. */
    public static void prepare(MinecraftServer server) {
        //? if >=26.1 {
        server.clockManager().setDirty();
        for (var world : server.getAllLevels()) {
            var fight = world.getDragonFight();
            if (fight != null) fight.setDirty();
        }
        //?}
    }

    //? if <=1.21.1 {
    /*/^* These versions complete SavedData writes synchronously in the Vanilla save. ^/
    public static void await(MinecraftServer server) {}
    *///?} else {
    public static void await(MinecraftServer server) throws Exception {
        var writes = new ArrayList<CompletableFuture<?>>();

        //? if >=26.1 {
        writes.add(
                ((PersistentDataStorageAccessorMixin) server.getDataStorage())
                        .anticrash$getPendingWrite());
        //?}

        for (var world : server.getAllLevels())
            writes.add(
                    ((PersistentDataStorageAccessorMixin) world.getDataStorage())
                            .anticrash$getPendingWrite());

        PendingStorageWrites.await(writes, 10000L);
    }
    //?}
}
