//? if >=26.1 {
package com.atsukimc.anticrash.runtime;

import com.atsukimc.anticrash.util.VersionIds;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.clock.ClockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/**
 * 26.1 semantic clock cut; restoration is owned by the sealed Vanilla SavedData files. Public
 * setTotalTicks/setRate cannot restore fractional phase, so never approximate it.
 */
public record ClockSnapshot(
        String id, long totalTicks, float partialTick, float rate, boolean paused) {
    public ClockSnapshot {
        if (id == null
                || id.isBlank()
                || id.length() > 512
                || !Float.isFinite(partialTick)
                || partialTick < 0
                || partialTick >= 1
                || !Float.isFinite(rate)
                || rate <= 0) throw new IllegalArgumentException("Invalid world clock state");
        VersionIds.parse(id);
    }

    public static ClockSnapshot from(String id, ClockState state) {
        return new ClockSnapshot(
                id, state.totalTicks(), state.partialTick(), state.rate(), state.paused());
    }

    /** Defaults in the 26.1–26.3 ServerClockManager instance constructor. */
    public boolean isVanillaInitialState() {
        return totalTicks == 0 && Float.compare(partialTick, 0f) == 0 && rate == 1f && !paused;
    }

    public static List<ClockSnapshot> capture(MinecraftServer server) {
        List<ClockSnapshot> result = new ArrayList<>();
        server.clockManager()
                .packState()
                .clocks()
                .forEach((clock, state) ->
                        result.add(
                                from(
                                        clock.unwrapKey()
                                                .orElseThrow(() ->
                                                        new IllegalStateException(
                                                                "Unregistered clock"))
                                                .identifier()
                                                .toString(),
                                        state)));
        result.sort(Comparator.comparing(ClockSnapshot::id));
        return result;
    }

    public static void verify(List<ClockSnapshot> expected, List<ClockSnapshot> actual)
            throws WorldStateIntegrity.Mismatch {
        if (expected == null || actual == null || expected.size() != actual.size()) {
            throw new WorldStateIntegrity.Mismatch("Missing or unexpected world clocks");
        }
        var byId = new HashMap<String, ClockSnapshot>();
        for (ClockSnapshot clock : actual) {
            if (byId.put(clock.id, clock) != null)
                throw new WorldStateIntegrity.Mismatch("Duplicate world clock " + clock.id);
        }
        for (ClockSnapshot clock : expected) {
            ClockSnapshot found = byId.remove(clock.id);
            if (!clock.equals(found)) {
                throw new WorldStateIntegrity.Mismatch(
                        "World clock expected "
                                + clock.canonical()
                                + ", found "
                                + (found == null ? "missing" : found.canonical()));
            }
        }
    }

    public String canonical() {
        return "clock="
                + id
                + "|ticks="
                + totalTicks
                + "|partial="
                + Float.toHexString(partialTick)
                + "|rate="
                + Float.toHexString(rate)
                + "|paused="
                + paused;
    }
}
//?}
