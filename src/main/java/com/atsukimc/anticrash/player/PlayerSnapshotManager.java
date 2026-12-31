package com.atsukimc.anticrash.player;

import com.atsukimc.anticrash.config.AntiCrashConfig;
import com.atsukimc.anticrash.integration.carpet.CarpetIntegration;
import com.atsukimc.anticrash.logging.AntiCrashLogger;
import com.atsukimc.anticrash.runtime.CheckpointPlayerSnapshot;
import com.atsukimc.anticrash.runtime.VersionNbt;
import com.atsukimc.anticrash.runtime.VersionStorage;
import com.atsukimc.anticrash.util.VersionIds;
import com.atsukimc.anticrash.util.VersionLevels;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

//? if <=1.21.4 {
/*import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
*///?}

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

public final class PlayerSnapshotManager {
    private final AntiCrashConfig config;
    private final AntiCrashLogger logger;
    private final Map<UUID, PlayerSnapshotData> snapshots = new HashMap<>();
    private final Set<UUID> restored = new HashSet<>();

    public PlayerSnapshotManager(AntiCrashConfig config, AntiCrashLogger logger) {
        this.config = config;
        this.logger = logger;
    }

    public List<PlayerSnapshotData> capture(MinecraftServer server) throws IOException {
        List<PlayerSnapshotData> result = new ArrayList<>();
        if (!config.playerSnapshot.enabled) return result;

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (CarpetIntegration.isFakePlayer(player)) continue;
            try {
                result.add(captureOne(player));
            } catch (Exception exception) {
                logger.importantKey(
                        "player.snapshot_failed",
                        player.getName().getString(),
                        exception.getMessage());
                if (exception instanceof IOException ioException) throw ioException;
                throw new IOException(
                        "Could not capture player " + player.getName().getString(), exception);
            }
        }
        return result;
    }

    /**
     * Captures only the stable identity needed by STRICT's optional checkpoint-player gate. This
     * deliberately does not depend on {@code player_snapshot.enabled}; selective Player restore and
     * readiness validation are separate policies.
     */
    public List<CheckpointPlayerSnapshot> captureCheckpointPlayers(MinecraftServer server)
            throws IOException {
        List<CheckpointPlayerSnapshot> result = new ArrayList<>();
        try {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (CarpetIntegration.isFakePlayer(player)) continue;
                CheckpointPlayerSnapshot snapshot = new CheckpointPlayerSnapshot();

                snapshot.uuid = player.getStringUUID();

                //? if <=1.21.8 {
                /*snapshot.name = player.getGameProfile().getName();
                *///?} else {
                snapshot.name = player.getGameProfile().name();
                //?}

                snapshot.dimension = VersionIds.dimension(player);

                result.add(snapshot);
            }
        } catch (RuntimeException exception) {
            throw new IOException(
                    "Could not capture STRICT checkpoint player identities", exception);
        }
        result.sort(Comparator.comparing(CheckpointPlayerSnapshot::canonical));
        return List.copyOf(result);
    }

    private PlayerSnapshotData captureOne(ServerPlayer player) throws IOException {
        PlayerSnapshotData data = new PlayerSnapshotData();
        data.recordSelection(config.playerSnapshot);

        data.uuid = player.getStringUUID();

        //? if <=1.21.8 {
        /*data.name = player.getGameProfile().getName();
        *///?} else {
        data.name = player.getGameProfile().name();
        //?}

        if (config.playerSnapshot.dimension) data.dimension = VersionIds.dimension(player);

        if (config.playerSnapshot.position) {
            data.x = player.getX();
            data.y = player.getY();
            data.z = player.getZ();
        }
        if (config.playerSnapshot.rotation) {
            data.yaw = player.getViewYRot(0);

            data.pitch = player.getViewXRot(0);
        }
        //? if <=1.21.4 {
        /*if (config.playerSnapshot.gamemode)
            data.gamemode = player.gameMode.getGameModeForPlayer().getName();
        *///?} else {
        if (config.playerSnapshot.gamemode)
            data.gamemode = player.gameMode.getGameModeForPlayer().getSerializedName();
        //?}

        if (config.playerSnapshot.abilities) {
            CompoundTag abilities = VersionStorage.abilities(player.getAbilities());

            data.abilitiesNbt = NbtCodec.encode(abilities);
        }
        data.inventory =
                InventorySnapshot.capture(
                        player,
                        config.playerSnapshot.inventoryMain,
                        config.playerSnapshot.inventoryArmor,
                        config.playerSnapshot.inventoryOffhand,
                        config.playerSnapshot.selectedHotbarSlot);
        if (config.playerSnapshot.experienceLevel) data.experienceLevel = player.experienceLevel;
        if (config.playerSnapshot.experienceProgress)
            data.experienceProgress = player.experienceProgress;
        if (config.playerSnapshot.experienceTotal) data.experienceTotal = player.totalExperience;
        if (config.playerSnapshot.enderChest)
            data.enderChestNbt = NbtCodec.encode(VersionStorage.enderChest(player));

        if (config.playerSnapshot.health) data.health = player.getHealth();
        if (config.playerSnapshot.absorption) data.absorption = player.getAbsorptionAmount();

        if (config.playerSnapshot.foodLevel) data.foodLevel = player.getFoodData().getFoodLevel();

        if (config.playerSnapshot.foodSaturation)
            data.foodSaturation = player.getFoodData().getSaturationLevel();

        //? if <=1.21.1 {
        /*if (config.playerSnapshot.foodExhaustion)
            data.foodExhaustion = player.getFoodData().getExhaustionLevel();
        *///?} else {
        if (config.playerSnapshot.foodExhaustion)
            data.foodExhaustion =
                    ((com.atsukimc.anticrash.mixin.HungerManagerAccessorMixin) player.getFoodData())
                            .anticrash$getExhaustion();
        //?}

        if (config.playerSnapshot.potionEffects)
            for (MobEffectInstance effect : player.getActiveEffects())
                data.effectsNbt.add(NbtCodec.encode(VersionNbt.effect(effect)));

        if (config.playerSnapshot.velocity) {
            Vec3 velocity = player.getDeltaMovement();

            data.velocityX = velocity.x;
            data.velocityY = velocity.y;
            data.velocityZ = velocity.z;
        }
        if (config.playerSnapshot.fallDistance) data.fallDistance = player.fallDistance;
        if (config.playerSnapshot.fireTicks) data.fireTicks = player.getRemainingFireTicks();

        if (config.playerSnapshot.air) data.air = player.getAirSupply();

        //? if <=1.21.4 {
        /*if (config.playerSnapshot.spawnPoint && player.getRespawnPosition() != null) {
        *///?} else {
        if (config.playerSnapshot.spawnPoint && player.getRespawnConfig() != null) {
        //?}

            //? if >=1.21.5 {
            var respawn = player.getRespawnConfig();
            //?}

            //? if >=1.21.9 {
            var spawn = respawn.respawnData();
            //?}

            data.hasSpawnPoint = true;

            //? if <=1.21.4 {
            /*BlockPos pos = player.getRespawnPosition();
            *///?} else if <=1.21.8 {
            /*BlockPos pos = respawn.pos();
            *///?} else {
            BlockPos pos = spawn.pos();
            //?}

            data.spawnX = pos.getX();
            data.spawnY = pos.getY();
            data.spawnZ = pos.getZ();

            //? if <=1.21.4 {
            /*data.spawnAngle = player.getRespawnAngle();
            *///?} else if <=1.21.8 {
            /*data.spawnAngle = respawn.angle();
            *///?} else {
            data.spawnAngle = spawn.yaw();
            //?}

            //? if <=1.21.4 {
            /*data.spawnForced = player.isRespawnForced();
            *///?}
            //? if >=1.21.9 {
            data.spawnPitch = spawn.pitch();
            //?}

            //? if >=1.21.5 {
            data.spawnForced = respawn.forced();
            //?}

            //? if <=1.21.4 {
            /*ResourceKey<Level> key = player.getRespawnDimension();

            data.spawnDimension = key == null ? VersionIds.dimension(player) : VersionIds.key(key);
            *///?} else if <=1.21.8 {
            /*data.spawnDimension = VersionIds.key(respawn.dimension());
            *///?} else {
            data.spawnDimension = VersionIds.key(spawn.dimension());
            //?}

        }
        return data;
    }

    public void load(List<PlayerSnapshotData> saved) throws IOException {
        Map<UUID, PlayerSnapshotData> validated = new HashMap<>();
        if (saved == null) saved = List.of();
        for (PlayerSnapshotData data : saved) {
            if (data == null || data.formatVersion != 1)
                throw new IOException("Unsupported or empty player snapshot");
            UUID uuid;
            try {
                uuid = UUID.fromString(data.uuid);
            } catch (Exception exception) {
                throw new IOException("Invalid player snapshot UUID", exception);
            }
            if (config.playerSnapshot.enabled)
                validatePayload(data, data.selected(config.playerSnapshot));
            if (validated.putIfAbsent(uuid, data) != null)
                throw new IOException("Duplicate player snapshot UUID: " + uuid);
        }
        // Publish only after every entry passes so malformed late entries cannot leave a partial
        // restore map behind.
        snapshots.clear();
        snapshots.putAll(validated);
        restored.clear();
    }

    private void validatePayload(PlayerSnapshotData data, AntiCrashConfig.PlayerSnapshot fields)
            throws IOException {
        validateFiniteFields(data, fields);
        if (fields.dimension
                && (data.dimension == null
                        || data.dimension.isBlank()
                        || data.dimension.length() > 512)) {
            throw new IOException("Player snapshot dimension is missing or invalid");
        }
        if (fields.gamemode
                && data.gamemode != null
                && !Set.of("survival", "creative", "adventure", "spectator")
                        .contains(data.gamemode)) {
            throw new IOException("Invalid player gamemode: " + data.gamemode);
        }
        if (fields.abilities) {
            if (data.abilitiesNbt == null)
                throw new IOException("Enabled abilities snapshot is missing");
            NbtCodec.decodeCompound(data.abilitiesNbt);
        }
        boolean inventoryEnabled =
                fields.inventoryMain
                        || fields.inventoryArmor
                        || fields.inventoryOffhand
                        || fields.selectedHotbarSlot;
        if (inventoryEnabled) {
            if (data.inventory == null)
                throw new IOException("Enabled inventory snapshot is missing");
            data.inventory.validatePortable(
                    fields.inventoryMain,
                    fields.inventoryArmor,
                    fields.inventoryOffhand,
                    fields.selectedHotbarSlot);
        }
        if (fields.enderChest) {
            if (data.enderChestNbt == null)
                throw new IOException("Enabled Ender Chest snapshot is missing");

            if (!(NbtCodec.decode(data.enderChestNbt) instanceof ListTag)) {
                throw new IOException("Ender Chest snapshot is not an NBT list");
            }
        }
        if (fields.potionEffects) {
            if (data.effectsNbt == null || data.effectsNbt.size() > 1024) {
                throw new IOException("Enabled effect snapshot is missing or too large");
            }
            for (String encoded : data.effectsNbt) {
                Tag decoded = NbtCodec.decode(encoded);

                if (!(decoded instanceof CompoundTag compound)
                        || VersionNbt.effect(compound) == null) {
                    throw new IOException("Potion effect snapshot is invalid");
                }
            }
        }
        if (fields.spawnPoint
                && data.hasSpawnPoint
                && (data.spawnDimension == null
                        || data.spawnDimension.isBlank()
                        || data.spawnDimension.length() > 512)) {
            throw new IOException("Spawn dimension is missing or invalid");
        }
    }

    public boolean restoreOnJoin(ServerPlayer player) {
        if (!config.playerSnapshot.enabled || restored.contains(player.getUUID())) return true;

        PlayerSnapshotData data = snapshots.get(player.getUUID());

        if (data == null) return true;
        var fields = data.selected(config.playerSnapshot);
        try {
            MinecraftServer server = VersionLevels.server(player);
            ServerLevel target = VersionLevels.level(player);

            if (fields.dimension) {
                target = findWorld(server, data.dimension);
                if (target == null)
                    throw new IllegalStateException(
                            "snapshot dimension is unavailable: " + data.dimension);
            }
            validateFiniteFields(data, fields);

            // Decode and resolve every enabled optional payload before changing position,
            // inventory, effects, or any other live state. A malformed late field must not
            // leave a partially restored player.

            Consumer<Abilities> abilities = null;

            if (fields.abilities) {
                if (data.abilitiesNbt == null)
                    throw new IOException("Enabled abilities snapshot is missing");

                abilities = VersionStorage.abilities(NbtCodec.decodeCompound(data.abilitiesNbt));
            }
            boolean inventoryEnabled =
                    fields.inventoryMain
                            || fields.inventoryArmor
                            || fields.inventoryOffhand
                            || fields.selectedHotbarSlot;
            if (inventoryEnabled) {
                if (data.inventory == null)
                    throw new IOException("Enabled inventory snapshot is missing");
                data.inventory.validate(
                        player,
                        fields.inventoryMain,
                        fields.inventoryArmor,
                        fields.inventoryOffhand,
                        fields.selectedHotbarSlot);
            }

            Runnable enderChest = null;

            if (fields.enderChest) {
                if (data.enderChestNbt == null)
                    throw new IOException("Enabled Ender Chest snapshot is missing");

                Tag decoded = NbtCodec.decode(data.enderChestNbt);

                if (!(decoded instanceof ListTag list))
                    throw new IOException("Ender Chest snapshot is not an NBT list");

                enderChest = VersionStorage.enderChest(player, list);
            }

            List<MobEffectInstance> effects = null;

            if (fields.potionEffects) {
                if (data.effectsNbt == null)
                    throw new IOException("Enabled effect snapshot is missing");
                effects = new ArrayList<>(data.effectsNbt.size());
                for (String encoded : data.effectsNbt) {
                    Tag decoded = NbtCodec.decode(encoded);

                    if (!(decoded instanceof CompoundTag compound)) {
                        throw new IOException("Potion effect snapshot is not an NBT compound");
                    }

                    MobEffectInstance effect = VersionNbt.effect(compound);

                    if (effect == null) throw new IOException("Potion effect snapshot is invalid");
                    effects.add(effect);
                }
            }

            ServerLevel spawnWorld = null;

            if (fields.spawnPoint && data.hasSpawnPoint) {
                spawnWorld = findWorld(server, data.spawnDimension);
                if (spawnWorld == null)
                    throw new IOException("Spawn dimension is unavailable: " + data.spawnDimension);
            }
            if (fields.gamemode
                    && data.gamemode != null
                    && !Set.of("survival", "creative", "adventure", "spectator")
                            .contains(data.gamemode)) {
                throw new IOException("Invalid player gamemode: " + data.gamemode);
            }

            if (fields.dimension || fields.position || fields.rotation) {
                double x = fields.position ? data.x : player.getX(),
                        y = fields.position ? data.y : player.getY(),
                        z = fields.position ? data.z : player.getZ();

                float yaw = fields.rotation ? data.yaw : player.getViewYRot(0),
                        pitch = fields.rotation ? data.pitch : player.getViewXRot(0);

                VersionLevels.restorePosition(player, target, x, y, z, yaw, pitch);
            }
            if (fields.gamemode && data.gamemode != null)
                player.setGameMode(
                        GameType.byName(data.gamemode, player.gameMode.getGameModeForPlayer()));

            if (abilities != null) {
                abilities.accept(player.getAbilities());

                player.onUpdateAbilities();
            }
            boolean inventoryChanged =
                    data.inventory != null
                            && data.inventory.restore(
                                    player,
                                    fields.inventoryMain,
                                    fields.inventoryArmor,
                                    fields.inventoryOffhand,
                                    fields.selectedHotbarSlot);
            if (fields.experienceLevel) player.setExperienceLevels(data.experienceLevel);

            if (fields.experienceProgress) player.experienceProgress = data.experienceProgress;
            if (fields.experienceTotal) player.totalExperience = data.experienceTotal;

            if (enderChest != null) enderChest.run();

            if (fields.foodLevel) player.getFoodData().setFoodLevel(data.foodLevel);

            if (fields.foodSaturation) player.getFoodData().setSaturation(data.foodSaturation);

            //? if <=1.21.1 {
            /*if (fields.foodExhaustion) player.getFoodData().setExhaustion(data.foodExhaustion);
            *///?} else {
            if (fields.foodExhaustion)
                ((com.atsukimc.anticrash.mixin.HungerManagerAccessorMixin) player.getFoodData())
                        .anticrash$setExhaustion(data.foodExhaustion);
            //?}

            if (effects != null) {
                player.removeAllEffects();

                for (MobEffectInstance effect : effects) player.addEffect(effect);
            }
            // Applying or removing health/absorption effects changes the legal maximum.
            if (fields.health) player.setHealth(data.health);
            if (fields.absorption) player.setAbsorptionAmount(data.absorption);
            if (fields.velocity)
                player.setDeltaMovement(data.velocityX, data.velocityY, data.velocityZ);

            if (fields.fallDistance) player.fallDistance = data.fallDistance;
            if (fields.fireTicks) player.setRemainingFireTicks(data.fireTicks);

            if (fields.air) player.setAirSupply(data.air);

            //? if <=1.21.4 {
            /*if (spawnWorld != null)
                player.setRespawnPosition(
                        spawnWorld.dimension(),
                        new BlockPos(data.spawnX, data.spawnY, data.spawnZ),
                        data.spawnAngle,
                        data.spawnForced,
                        false);
            *///?} else if <=1.21.8 {
            /*if (spawnWorld != null)
                player.setRespawnPosition(
                        new ServerPlayer.RespawnConfig(
                                spawnWorld.dimension(),
                                new BlockPos(data.spawnX, data.spawnY, data.spawnZ),
                                data.spawnAngle,
                                data.spawnForced),
                        false);
            *///?} else {
            if (spawnWorld != null)
                player.setRespawnPosition(
                        new ServerPlayer.RespawnConfig(
                                net.minecraft.world.level.storage.LevelData.RespawnData.of(
                                        spawnWorld.dimension(),
                                        new BlockPos(data.spawnX, data.spawnY, data.spawnZ),
                                        data.spawnAngle,
                                        data.spawnPitch),
                                data.spawnForced),
                        false);
            //?}

            if (fields.spawnPoint && !data.hasSpawnPoint) {
                //? if <=1.21.4 {
                /*player.setRespawnPosition(Level.OVERWORLD, null, 0.0F, false, false);
                *///?} else {
                player.setRespawnPosition(null, false);
                //?}
            }
            if (inventoryChanged) player.inventoryMenu.sendAllDataToRemote();

            restored.add(player.getUUID());

            logger.normalKey("player.restored", data.name);
            return true;
        } catch (Exception exception) {
            logger.importantKey("player.restore_failed", data.name, exception.getMessage());
            return false;
        }
    }

    private static ServerLevel findWorld(MinecraftServer server, String id) {
        if (id == null) return null;

        for (ServerLevel world : server.getAllLevels())
            if (VersionIds.dimension(world).equals(id)) return world;
        return null;
    }

    private static void validateFiniteFields(
            PlayerSnapshotData data, AntiCrashConfig.PlayerSnapshot fields) throws IOException {
        if (fields.position
                && !(Double.isFinite(data.x)
                        && Double.isFinite(data.y)
                        && Double.isFinite(data.z))) {
            throw new IOException("Player snapshot position is not finite");
        }
        if (fields.rotation && !(Float.isFinite(data.yaw) && Float.isFinite(data.pitch))) {
            throw new IOException("Player snapshot rotation is not finite");
        }
        if (fields.experienceProgress && !Float.isFinite(data.experienceProgress))
            throw new IOException("Experience progress is not finite");
        if (fields.health && !Float.isFinite(data.health))
            throw new IOException("Health is not finite");
        if (fields.absorption && !Float.isFinite(data.absorption))
            throw new IOException("Absorption is not finite");
        if (fields.foodSaturation && !Float.isFinite(data.foodSaturation))
            throw new IOException("Food saturation is not finite");
        if (fields.foodExhaustion && !Float.isFinite(data.foodExhaustion))
            throw new IOException("Food exhaustion is not finite");
        if (fields.velocity
                && !(Double.isFinite(data.velocityX)
                        && Double.isFinite(data.velocityY)
                        && Double.isFinite(data.velocityZ)))
            throw new IOException("Velocity is not finite");

        //? if <=1.21.4 {
        /*if (fields.fallDistance && !Float.isFinite(data.fallDistance))
            throw new IOException("Fall distance is not finite");
        *///?} else {
        if (fields.fallDistance && !Double.isFinite(data.fallDistance))
            throw new IOException("Fall distance is not finite");
        //?}

        //? if <=1.21.8 {
        /*if (fields.spawnPoint && data.hasSpawnPoint && !Float.isFinite(data.spawnAngle))
            throw new IOException("Spawn angle is not finite");
        *///?} else {
        if (fields.spawnPoint
                && data.hasSpawnPoint
                && (!Float.isFinite(data.spawnAngle) || !Float.isFinite(data.spawnPitch)))
            throw new IOException("Spawn angle is not finite");
        //?}
        if (fields.experienceProgress
                && (data.experienceProgress < 0.0F || data.experienceProgress > 1.0F))
            throw new IOException("Experience progress is outside 0..1");
        if (fields.experienceLevel && data.experienceLevel < 0)
            throw new IOException("Experience level is negative");
        if (fields.experienceTotal && data.experienceTotal < 0)
            throw new IOException("Total experience is negative");
    }
}
