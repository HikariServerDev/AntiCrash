package com.atsukimc.anticrash.snapshot;

import java.util.List;

public final class SnapshotFilters {
    private SnapshotFilters() {}

    // Keep pre-upgrade player directories outside the world payload as well.
    //? if >=26.1 {
    static final boolean NESTED_PLAYERS = true;
    //?} else {
    /*static final boolean NESTED_PLAYERS = false;
    *///?}
    public static final List<String> LIVE_ROOTS =
            NESTED_PLAYERS
                    ? List.of("playerdata", "stats", "advancements", "session.lock", "players")
                    : List.of("playerdata", "stats", "advancements", "session.lock");

    /** These files stay with the live world unless a separate player snapshot opts in. */
    public static boolean excluded(String relative) {
        String path = relative.replace('\\', '/');
        int slash = path.indexOf('/');
        return LIVE_ROOTS.contains(slash < 0 ? path : path.substring(0, slash));
    }

    /** Old 26.x manifests included players/ in their checksums. Verify them, but never stage them by default. */
    public static boolean legacyPlayerFile(CheckpointManifest manifest, String relative) {
        return relative.startsWith("players/") && legacyPlayerLayout(manifest);
    }

    static boolean legacyPlayerLayout(CheckpointManifest manifest) {
        return NESTED_PLAYERS && manifest != null && manifest.formatVersion < 5;
    }
}
