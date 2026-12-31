package com.atsukimc.anticrash.player;

import com.atsukimc.anticrash.config.AntiCrashConfig;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.List;

public final class PlayerSnapshotData {
    public int formatVersion = 1;

    // Absent on old checkpoints. Never infer a saved zero from a Java field default.
    public Set<String> capturedFields;
    public String uuid;
    public String name;
    public String dimension;
    public double x, y, z;
    public float yaw, pitch;
    public String gamemode;
    public String abilitiesNbt;
    public InventorySnapshot inventory;
    public int experienceLevel;
    public float experienceProgress;
    public int experienceTotal;
    public String enderChestNbt;
    public float health, absorption;
    public int foodLevel;
    public float foodSaturation, foodExhaustion;
    public final List<String> effectsNbt = new ArrayList<>();
    public double velocityX, velocityY, velocityZ;

    //? if <=1.21.4 {
    /*public float fallDistance;
    *///?} else {
    public double fallDistance;
    //?}

    public int fireTicks, air;
    public boolean hasSpawnPoint;
    public String spawnDimension;
    public int spawnX, spawnY, spawnZ;
    public float spawnAngle;

    //? if >=1.21.9 {
    public float spawnPitch;
    //?}

    public boolean spawnForced;

    void recordSelection(AntiCrashConfig.PlayerSnapshot source) {
        capturedFields = new HashSet<>();
        if (source.dimension) capturedFields.add("dimension");
        if (source.position) capturedFields.add("position");
        if (source.rotation) capturedFields.add("rotation");
        if (source.gamemode) capturedFields.add("gamemode");
        if (source.abilities) capturedFields.add("abilities");
        if (source.inventoryMain) capturedFields.add("inventoryMain");
        if (source.inventoryArmor) capturedFields.add("inventoryArmor");
        if (source.inventoryOffhand) capturedFields.add("inventoryOffhand");
        if (source.selectedHotbarSlot) capturedFields.add("selectedHotbarSlot");
        if (source.experienceLevel) capturedFields.add("experienceLevel");
        if (source.experienceProgress) capturedFields.add("experienceProgress");
        if (source.experienceTotal) capturedFields.add("experienceTotal");
        if (source.enderChest) capturedFields.add("enderChest");
        if (source.health) capturedFields.add("health");
        if (source.absorption) capturedFields.add("absorption");
        if (source.foodLevel) capturedFields.add("foodLevel");
        if (source.foodSaturation) capturedFields.add("foodSaturation");
        if (source.foodExhaustion) capturedFields.add("foodExhaustion");
        if (source.potionEffects) capturedFields.add("potionEffects");
        if (source.velocity) capturedFields.add("velocity");
        if (source.fallDistance) capturedFields.add("fallDistance");
        if (source.fireTicks) capturedFields.add("fireTicks");
        if (source.air) capturedFields.add("air");
        if (source.spawnPoint) capturedFields.add("spawnPoint");
    }

    private boolean captured(String field, boolean legacyEvidence) {
        return capturedFields == null ? legacyEvidence : capturedFields.contains(field);
    }

    /** Intersect capture-time coverage with today's opt-ins, including on late logins. */
    public AntiCrashConfig.PlayerSnapshot selected(AntiCrashConfig.PlayerSnapshot requested) {
        var fields = new AntiCrashConfig.PlayerSnapshot();
        fields.enabled = requested.enabled;
        fields.dimension = requested.dimension && captured("dimension", dimension != null);
        fields.position = requested.position && captured("position", x != 0 || y != 0 || z != 0);
        fields.rotation = requested.rotation && captured("rotation", yaw != 0 || pitch != 0);
        fields.gamemode = requested.gamemode && captured("gamemode", gamemode != null);
        fields.abilities = requested.abilities && captured("abilities", abilitiesNbt != null);
        fields.inventoryMain =
                requested.inventoryMain
                        && captured(
                                "inventoryMain",
                                inventory != null
                                        && inventory.main != null
                                        && !inventory.main.isEmpty());
        fields.inventoryArmor =
                requested.inventoryArmor
                        && captured(
                                "inventoryArmor",
                                inventory != null
                                        && inventory.armor != null
                                        && !inventory.armor.isEmpty());
        fields.inventoryOffhand =
                requested.inventoryOffhand
                        && captured(
                                "inventoryOffhand",
                                inventory != null
                                        && inventory.offhand != null
                                        && !inventory.offhand.isEmpty());
        fields.selectedHotbarSlot =
                requested.selectedHotbarSlot
                        && captured(
                                "selectedHotbarSlot",
                                inventory != null && inventory.selectedSlot != 0);
        fields.experienceLevel =
                requested.experienceLevel && captured("experienceLevel", experienceLevel != 0);
        fields.experienceProgress =
                requested.experienceProgress
                        && captured("experienceProgress", experienceProgress != 0);
        fields.experienceTotal =
                requested.experienceTotal && captured("experienceTotal", experienceTotal != 0);
        fields.enderChest = requested.enderChest && captured("enderChest", enderChestNbt != null);
        fields.health = requested.health && captured("health", health != 0);
        fields.absorption = requested.absorption && captured("absorption", absorption != 0);
        fields.foodLevel = requested.foodLevel && captured("foodLevel", foodLevel != 0);
        fields.foodSaturation =
                requested.foodSaturation && captured("foodSaturation", foodSaturation != 0);
        fields.foodExhaustion =
                requested.foodExhaustion && captured("foodExhaustion", foodExhaustion != 0);
        fields.potionEffects =
                requested.potionEffects
                        && captured("potionEffects", effectsNbt != null && !effectsNbt.isEmpty());
        fields.velocity =
                requested.velocity
                        && captured("velocity", velocityX != 0 || velocityY != 0 || velocityZ != 0);
        fields.fallDistance = requested.fallDistance && captured("fallDistance", fallDistance != 0);
        fields.fireTicks = requested.fireTicks && captured("fireTicks", fireTicks != 0);
        fields.air = requested.air && captured("air", air != 0);
        fields.spawnPoint = requested.spawnPoint && captured("spawnPoint", hasSpawnPoint);
        return fields;
    }
}
