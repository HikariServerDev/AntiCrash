package com.atsukimc.anticrash.player;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import com.atsukimc.anticrash.config.AntiCrashConfig;
import com.atsukimc.anticrash.util.AtomicFiles;
import java.util.List;
import java.util.UUID;

class PlayerSelectionTest {
    @Test
    void newlyEnabledFieldsAreNotInventedFromDefaults() {
        var c = new AntiCrashConfig();
        var row = new PlayerSnapshotData();
        row.recordSelection(c.playerSnapshot);
        var saved =
                AtomicFiles.GSON.fromJson(AtomicFiles.GSON.toJson(row), PlayerSnapshotData.class);
        c.playerSnapshot.health =
                c.playerSnapshot.experienceTotal =
                        c.playerSnapshot.foodLevel = c.playerSnapshot.potionEffects = true;
        var fields = saved.selected(c.playerSnapshot);
        assertFalse(
                fields.health
                        || fields.experienceTotal
                        || fields.foodLevel
                        || fields.potionEffects);
        assertTrue(fields.position && fields.rotation);
        row.capturedFields = null;
        assertFalse(row.selected(c.playerSnapshot).health);
        row.health = 12;
        assertTrue(row.selected(c.playerSnapshot).health);
    }

    @Test
    void explicitEmptyRespawnAndZeroExperienceSurviveButLegacyAbsenceIsUnknown() {
        var c = new AntiCrashConfig();
        c.playerSnapshot.spawnPoint = c.playerSnapshot.experienceTotal = true;
        var row = new PlayerSnapshotData();
        assertFalse(row.selected(c.playerSnapshot).spawnPoint);
        row.recordSelection(c.playerSnapshot);
        assertTrue(row.selected(c.playerSnapshot).spawnPoint);
        assertTrue(row.selected(c.playerSnapshot).experienceTotal);
        c.playerSnapshot.spawnPoint = false;
        assertFalse(row.selected(c.playerSnapshot).spawnPoint);
    }

    @Test
    void disabledSnapshotDoesNotRequireOptionalPayloadsButStillChecksIdentity() throws Exception {
        var c = new AntiCrashConfig();
        c.playerSnapshot.enabled = false;
        c.playerSnapshot.abilities = true;
        var row = new PlayerSnapshotData();
        row.uuid = UUID.randomUUID().toString();
        var manager = new PlayerSnapshotManager(c, null);
        manager.load(List.of(row));
        assertThrows(java.io.IOException.class, () -> manager.load(List.of(row, row)));
        c.playerSnapshot.enabled = true;
        row.recordSelection(c.playerSnapshot);
        row.dimension = "minecraft:overworld";
        assertThrows(java.io.IOException.class, () -> manager.load(List.of(row)));
    }
}
