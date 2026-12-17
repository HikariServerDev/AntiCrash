package com.atsukimc.anticrash.snapshot.logical;

import com.atsukimc.anticrash.player.NbtCodec;
import com.atsukimc.anticrash.runtime.VersionNbt;
import com.atsukimc.anticrash.snapshot.CheckpointWriteGuard;
import com.atsukimc.anticrash.snapshot.FileFacts;
import com.atsukimc.anticrash.snapshot.JavaIncrementalBackend;
import com.atsukimc.anticrash.snapshot.SnapshotFile;
import com.atsukimc.anticrash.snapshot.SnapshotResult;
import com.atsukimc.anticrash.util.AtomicFiles;
import com.atsukimc.anticrash.util.Hashing;
import com.atsukimc.anticrash.util.PathSafety;
import com.atsukimc.anticrash.util.VersionChunkPos;
import com.atsukimc.anticrash.util.VersionIds;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.dimension.DimensionType;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Background-only materializer. It consumes immutable NBT bytes and an already committed parent; it
 * never receives a Minecraft server/world/chunk object. Copy-on-write is mandatory because a parent
 * checkpoint may use hard links internally.
 */
public final class LogicalDeltaMaterializer {
    private LogicalDeltaMaterializer() {}

    public static SnapshotResult materialize(
            Path parentWorld,
            Path destinationWorld,
            Map<String, SnapshotFile> parentFiles,
            LogicalDelta delta)
            throws IOException {
        CheckpointWriteGuard.requireMutable(destinationWorld);
        if (parentWorld == null
                || !Files.isDirectory(parentWorld, LinkOption.NOFOLLOW_LINKS)
                || Files.isSymbolicLink(parentWorld)) {
            throw new IOException("Logical delta parent world is unavailable");
        }
        if (delta == null || !delta.exact)
            throw new IOException(
                    "Logical delta is not exact: "
                            + (delta == null ? "null" : delta.failureReason));
        SnapshotResult view =
                new JavaIncrementalBackend(() -> 1)
                        .snapshot(
                                parentWorld,
                                destinationWorld,
                                parentWorld,
                                parentFiles == null ? Map.of() : parentFiles,
                                Map.of());
        Set<String> changed = new HashSet<>();
        for (LogicalChunkDelta chunk : delta.chunks) {
            if (chunk == null || !"PRESENT".equals(chunk.state)) continue;
            Path file =
                    applyRegionNbt(
                            destinationWorld,
                            chunk.dimension,
                            chunk.packedPosition,
                            "region",
                            chunk.payloadBase64);
            changed.add(relative(destinationWorld, file));
        }
        Set<String> replacedEntityChunks = new HashSet<>();
        for (LogicalEntityChunkDelta chunk : delta.entityChunks) {
            replacedEntityChunks.add(chunk.key());

            CompoundTag root = NbtCodec.decodeCompound(chunk.payloadBase64);

            Path file;

            if (VersionNbt.list(root, "Entities", 10).isEmpty()) {
                // Vanilla deletes an empty entity chunk instead of storing an empty list. Do the
                // same, and never create an entity region only to record that it is empty.
                file =
                        deleteRegionChunk(
                                destinationWorld,
                                chunk.dimension,
                                chunk.packedPosition,
                                "entities");
            } else {
                file =
                        applyRegionNbt(
                                destinationWorld,
                                chunk.dimension,
                                chunk.packedPosition,
                                "entities",
                                chunk.payloadBase64);
            }
            if (file != null) changed.add(relative(destinationWorld, file));
        }
        for (LogicalTombstone tombstone : delta.tombstones) {
            if (tombstone == null
                    || tombstone.dimension == null
                    || tombstone.key == null
                    || tombstone.packedPosition == null
                    || (!"ENTITY_REMOVED".equals(tombstone.kind)
                            && !"ENTITY_MOVED_FROM".equals(tombstone.kind))) continue;
            // A replaced entity chunk already holds the exact list at the cut. Applying a
            // tombstone to it could delete an entity that moved away and came back.
            if (replacedEntityChunks.contains(
                    ChunkMutationTracker.key(tombstone.dimension, tombstone.packedPosition)))
                continue;
            Path file =
                    removeEntity(
                            destinationWorld,
                            tombstone.dimension,
                            tombstone.packedPosition,
                            tombstone.key);
            if (file != null) changed.add(relative(destinationWorld, file));
        }
        String metadata = delta.componentStatus.get("LEVEL_DAT_PAYLOAD");
        if (metadata != null) {
            Path level = destinationWorld.resolve("level.dat");
            copyOnWrite(level);

            CompoundTag root = NbtCodec.decodeCompound(metadata);

            Files.createDirectories(level.getParent());
            try (var output = Files.newOutputStream(level)) {
                NbtIo.writeCompressed(root, output);
            }
            changed.add("level.dat");
        }
        for (String path : changed) refresh(view, destinationWorld, path);
        view.backend = "LOGICAL_DELTA";
        view.changedFiles = changed.size();
        view.reusedFiles = Math.max(0, view.files.size() - changed.size());
        view.totalBytes = 0L;
        for (SnapshotFile file : view.files) view.totalBytes += Math.max(0L, file.size);
        return view;
    }

    private static Path applyRegionNbt(
            Path world, String dimension, long packed, String directoryName, String encoded)
            throws IOException {
        ChunkPos chunk = VersionChunkPos.unpack(packed);

        Path dimensionRoot = dimensionRoot(world, dimension);
        Path directory = dimensionRoot.resolve(directoryName);
        Files.createDirectories(directory);

        Path file =
                directory.resolve(
                        "r."
                                + (VersionChunkPos.x(chunk) >> 5)
                                + "."
                                + (VersionChunkPos.z(chunk) >> 5)
                                + ".mca");

        copyOnWrite(file);
        // 1.18.2 RegionFile takes (regionFilePath, regionDirectory, dsync).  Passing these in
        // the intuitive directory/file order throws "Expected directory" before any delta is
        // applied, so keep the mapped constructor order explicit here.

        //? if <=1.20.4 {
        /*try (RegionFile region = new RegionFile(file, directory, false)) {
        *///?} else {
        try (RegionFile region =
                new RegionFile(
                        com.atsukimc.anticrash.snapshot.RegionStorageAdapter.KEY,
                        file,
                        directory,
                        false)) {
        //?}

            try (DataOutputStream output = region.getChunkDataOutputStream(chunk)) {
                //? if <=1.20.1 {
                /*NbtIo.write(NbtCodec.decodeCompound(encoded), output);
                *///?} else if <=1.20.2 {
                /*NbtIo.writeUnnamedTag(NbtCodec.decodeCompound(encoded), output);
                *///?} else {
                NbtIo.writeUnnamedTagWithFallback(NbtCodec.decodeCompound(encoded), output);
                //?}

            }

            region.flush();
        }
        return file;
    }

    private static Path deleteRegionChunk(
            Path world, String dimension, long packed, String directoryName) throws IOException {
        ChunkPos chunk = VersionChunkPos.unpack(packed);

        Path directory = dimensionRoot(world, dimension).resolve(directoryName);
        Path file =
                directory.resolve(
                        "r."
                                + (VersionChunkPos.x(chunk) >> 5)
                                + "."
                                + (VersionChunkPos.z(chunk) >> 5)
                                + ".mca");

        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(file)) {
            return null;
        }

        //? if <=1.20.4 {
        /*try (RegionFile probe = new RegionFile(file, directory, false)) {
        *///?} else {
        try (RegionFile probe =
                new RegionFile(
                        com.atsukimc.anticrash.snapshot.RegionStorageAdapter.KEY,
                        file,
                        directory,
                        false)) {
        //?}
            if (!probe.hasChunk(chunk)) return null;
        }
        copyOnWrite(file);

        //? if <=1.20.4 {
        /*try (RegionFile region = new RegionFile(file, directory, false)) {
        *///?} else {
        try (RegionFile region =
                new RegionFile(
                        com.atsukimc.anticrash.snapshot.RegionStorageAdapter.KEY,
                        file,
                        directory,
                        false)) {
        //?}
            region.clear(chunk);

            region.flush();
        }
        return file;
    }

    private static Path removeEntity(Path world, String dimension, long packed, String uuidText)
            throws IOException {
        ChunkPos chunk = VersionChunkPos.unpack(packed);

        Path directory = dimensionRoot(world, dimension).resolve("entities");
        Path file =
                directory.resolve(
                        "r."
                                + (VersionChunkPos.x(chunk) >> 5)
                                + "."
                                + (VersionChunkPos.z(chunk) >> 5)
                                + ".mca");

        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(file)) {
            return null;
        }
        copyOnWrite(file);

        //? if <=1.20.4 {
        /*try (RegionFile region = new RegionFile(file, directory, false)) {
        *///?} else {
        try (RegionFile region =
                new RegionFile(
                        com.atsukimc.anticrash.snapshot.RegionStorageAdapter.KEY,
                        file,
                        directory,
                        false)) {
        //?}
            if (!region.hasChunk(chunk)) return file;

            CompoundTag root;

            try (var input = region.getChunkDataInputStream(chunk)) {
                if (input == null) return file;

                //? if <=1.20.1 {
                /*root = NbtIo.read(input);
                *///?} else {
                root = NbtIo.read(input, net.minecraft.nbt.NbtAccounter.create(16 * 1024 * 1024));
                //?}

            }

            if (root == null || !VersionNbt.contains(root, "Entities", 9)) return file;

            ListTag entities = VersionNbt.list(root, "Entities", 10);
            ListTag retained = new ListTag();

            for (int index = 0; index < entities.size(); index++) {
                CompoundTag entity = VersionNbt.getCompound(entities, index);
                if (!matchesUuid(entity, uuidText)) retained.add(entity.copy());
            }
            root.put("Entities", retained);

            try (DataOutputStream output = region.getChunkDataOutputStream(chunk)) {
                //? if <=1.20.1 {
                /*NbtIo.write(root, output);
                *///?} else if <=1.20.2 {
                /*NbtIo.writeUnnamedTag(root, output);
                *///?} else {
                NbtIo.writeUnnamedTagWithFallback(root, output);
                //?}

            }

            region.flush();
        }
        return file;
    }

    private static boolean matchesUuid(CompoundTag entity, String uuidText) {
        //? if <=1.21.4 {
        /*if (uuidText == null || !entity.hasUUID("UUID")) return false;
        *///?} else {
        if (uuidText == null || entity.read("UUID", net.minecraft.core.UUIDUtil.CODEC).isEmpty())
            return false;
        //?}
        try {
            return uuidText.equalsIgnoreCase(VersionNbt.getUUID(entity, "UUID").toString());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static Path dimensionRoot(Path world, String dimension) throws IOException {
        var id = dimension == null ? null : VersionIds.tryParse(dimension);
        if (id == null
                || !id.toString().equals(dimension)
                || id.getNamespace().equals(".")
                || id.getNamespace().contains("..")
                || id.getPath().contains("..")) {
            throw new IOException("Unsafe dimension id in logical delta: " + dimension);
        }
        for (String part : id.getPath().split("/", -1)) {
            if (part.isEmpty() || part.equals(".")) {
                throw new IOException("Unsafe dimension path in logical delta: " + dimension);
            }
        }

        // Vanilla moved the three built-in dimensions under dimensions/minecraft in 26.1.
        // Resolve the same key as the live storage, including custom dimension paths.
        //? if <=1.19.2 {
        /*var registry = net.minecraft.core.Registry.DIMENSION_REGISTRY;
        *///?} else {
        var registry = net.minecraft.core.registries.Registries.DIMENSION;
        //?}
        Path root = DimensionType.getStorageFolder(ResourceKey.create(registry, id), world);
        if (!root.equals(world)) PathSafety.requireChild(world, root);
        return root;
    }

    private static void copyOnWrite(Path file) throws IOException {
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return;
        if (Files.isSymbolicLink(file) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Unsafe logical delta target: " + file);
        }
        Path temporary = Files.createTempFile(file.getParent(), ".anticrash-cow-", ".tmp");
        try {
            Files.copy(
                    file,
                    temporary,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.COPY_ATTRIBUTES);
            AtomicFiles.moveAtomically(temporary, file);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static String relative(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    private static void refresh(SnapshotResult result, Path root, String relative)
            throws IOException {
        Path file = root.resolve(Path.of(relative)).normalize();
        if (!file.startsWith(root.normalize())) {
            throw new IOException("Unsafe logical delta relative path: " + relative);
        }
        FileFacts facts = FileFacts.read(file);
        SnapshotFile replacement =
                new SnapshotFile(
                        relative,
                        facts.size(),
                        facts.modifiedTime(),
                        facts.changeTime(),
                        Hashing.sha256(file));
        for (int index = 0; index < result.files.size(); index++) {
            if (relative.equals(result.files.get(index).path)) {
                result.files.set(index, replacement);
                return;
            }
        }
        result.files.add(replacement);
    }
}
