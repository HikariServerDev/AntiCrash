package com.atsukimc.anticrash.snapshot.logical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.atsukimc.anticrash.player.NbtCodec;
import com.atsukimc.anticrash.runtime.VersionNbt;
import com.atsukimc.anticrash.snapshot.JavaIncrementalBackend;
import com.atsukimc.anticrash.snapshot.SnapshotFile;
import com.atsukimc.anticrash.snapshot.SnapshotResult;
import com.atsukimc.anticrash.util.VersionChunkPos;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TheEndGatewayBlockEntity;
import net.minecraft.world.level.chunk.storage.RegionFile;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

class LogicalDeltaMaterializerTest {
    @TempDir Path temp;

    @org.junit.jupiter.api.BeforeAll
    static void bootstrapDimensionKeys() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test
    void appliesChangedRegionAndEntityTombstoneWithCopyOnWrite() throws Exception {
        Path live = temp.resolve("live");
        writeRegion(overworld(live), "region", new ChunkPos(0, 0), marker("before"));

        UUID removed = UUID.fromString("00000000-0000-0000-0000-000000000001");

        CompoundTag entities = new CompoundTag();

        ListTag list = new ListTag();

        CompoundTag entity = new CompoundTag();

        //? if <=1.21.4 {
        /*entity.putUUID("UUID", removed);
        *///?} else {
        entity.store("UUID", net.minecraft.core.UUIDUtil.CODEC, removed);
        //?}

        list.add(entity);
        entities.put("Entities", list);
        writeRegion(overworld(live), "entities", new ChunkPos(0, 0), entities);

        Path parentWorld = temp.resolve("parent");
        SnapshotResult parentSnapshot =
                new JavaIncrementalBackend(() -> 1).snapshot(live, parentWorld, null, Map.of());
        Map<String, SnapshotFile> parentFiles = new HashMap<>();
        for (SnapshotFile file : parentSnapshot.files) parentFiles.put(file.path, file);

        LogicalDelta delta = new LogicalDelta();
        delta.exact = true;
        LogicalChunkDelta changed = new LogicalChunkDelta();
        changed.dimension = "minecraft:overworld";

        changed.packedPosition = VersionChunkPos.pack(0, 0);

        changed.payloadBase64 = NbtCodec.encode(marker("after"));
        changed.sha256 = "unused-in-test";
        delta.addChunk(changed);

        delta.addTombstone(
                new LogicalTombstone(
                        "ENTITY_REMOVED",
                        "minecraft:overworld",
                        removed.toString(),
                        1L,
                        "test",
                        VersionChunkPos.pack(0, 0)));

        Path destination = temp.resolve("materialized");
        LogicalDeltaMaterializer.materialize(parentWorld, destination, parentFiles, delta);

        assertEquals(
                "before",
                VersionNbt.getString(
                        readRegion(overworld(parentWorld), "region", new ChunkPos(0, 0)),
                        "marker"));

        assertEquals(
                "after",
                VersionNbt.getString(
                        readRegion(overworld(destination), "region", new ChunkPos(0, 0)),
                        "marker"));

        assertFalse(
                Files.isSameFile(
                        overworld(parentWorld).resolve("region/r.0.0.mca"),
                        overworld(destination).resolve("region/r.0.0.mca")));

        assertEquals(
                0,
                VersionNbt.listOrEmpty(
                                readRegion(overworld(destination), "entities", new ChunkPos(0, 0)),
                                "Entities",
                                10)
                        .size());

        assertEquals(
                1,
                VersionNbt.listOrEmpty(
                                readRegion(overworld(parentWorld), "entities", new ChunkPos(0, 0)),
                                "Entities",
                                10)
                        .size());
    }

    @Test
    void emptyEntityChunkDeletesParentDataAndTombstoneNeverEditsAReplacedChunk() throws Exception {
        Path live = temp.resolve("live2");
        UUID returned = UUID.fromString("00000000-0000-0000-0000-000000000002");
        writeRegion(
                overworld(live), "entities", new ChunkPos(0, 0), entityChunk(UUID.randomUUID()));
        writeRegion(overworld(live), "entities", new ChunkPos(1, 0), entityChunk(returned));

        Path parentWorld = temp.resolve("parent2");
        SnapshotResult parentSnapshot =
                new JavaIncrementalBackend(() -> 1).snapshot(live, parentWorld, null, Map.of());
        Map<String, SnapshotFile> parentFiles = new HashMap<>();
        for (SnapshotFile file : parentSnapshot.files) parentFiles.put(file.path, file);

        LogicalDelta delta = new LogicalDelta();
        delta.exact = true;
        LogicalEntityChunkDelta emptied = new LogicalEntityChunkDelta();
        emptied.dimension = "minecraft:overworld";
        emptied.packedPosition = VersionChunkPos.pack(0, 0);
        emptied.payloadBase64 = NbtCodec.encode(entityChunk());
        delta.addEntityChunk(emptied);
        // The entity left chunk (1,0) and came back before the cut: the replacement list is
        // authoritative and the stale move tombstone must not delete it again.
        LogicalEntityChunkDelta rewritten = new LogicalEntityChunkDelta();
        rewritten.dimension = "minecraft:overworld";
        rewritten.packedPosition = VersionChunkPos.pack(1, 0);
        rewritten.payloadBase64 = NbtCodec.encode(entityChunk(returned));
        delta.addEntityChunk(rewritten);

        delta.addTombstone(
                new LogicalTombstone(
                        "ENTITY_MOVED_FROM",
                        "minecraft:overworld",
                        returned.toString(),
                        1L,
                        "test",
                        VersionChunkPos.pack(1, 0)));

        Path destination = temp.resolve("materialized2");
        LogicalDeltaMaterializer.materialize(parentWorld, destination, parentFiles, delta);

        Path directory = overworld(destination).resolve("entities");

        //? if <=1.20.4 {
        /*try (RegionFile region = new RegionFile(directory.resolve("r.0.0.mca"), directory, false)) {
        *///?} else {
        try (RegionFile region =
                new RegionFile(
                        com.atsukimc.anticrash.snapshot.RegionStorageAdapter.KEY,
                        directory.resolve("r.0.0.mca"),
                        directory,
                        false)) {
        //?}
            assertFalse(region.hasChunk(new ChunkPos(0, 0)));
        }

        assertEquals(
                1,
                VersionNbt.listOrEmpty(
                                readRegion(overworld(destination), "entities", new ChunkPos(1, 0)),
                                "Entities",
                                10)
                        .size());

        assertEquals(
                1,
                VersionNbt.listOrEmpty(
                                readRegion(overworld(parentWorld), "entities", new ChunkPos(0, 0)),
                                "Entities",
                                10)
                        .size());
    }

    private static Path overworld(Path world) {
        //? if <=1.21.11 {
        /*return world;
        *///?} else {
        return world.resolve("dimensions/minecraft/overworld");
        //?}
    }

    @Test
    void endGatewayCoordinatesSurviveDeltaWithoutTouchingParentOrNeighbors() throws Exception {
        Path parent = temp.resolve("parentEnd");
        Path result = temp.resolve("resultEnd");
        //? if <=1.21.11 {
        /*String end = "DIM1";
        *///?} else {
        String end = "dimensions/minecraft/the_end";
        //?}
        ChunkPos chunk = new ChunkPos(-33, 7);
        writeRegion(parent.resolve(end), "region", chunk, marker("old"));
        Path sibling = Path.of(end, "region", "r.-2.0.mca.anticrash-cow");
        Files.writeString(parent.resolve(sibling), "unrelated");
        // Vanilla changed both the tag name and the coordinate encoding across releases.
        BlockPos position = new BlockPos(-521, 80, 116);
        BlockPos exit = new BlockPos(-874, 76, 1132);
        var state = Blocks.END_GATEWAY.defaultBlockState();
        var entity = new TheEndGatewayBlockEntity(position, state);
        entity.setExitPosition(exit, true);
        CompoundTag gateway = saveGateway(entity);
        entity.setExitPosition(exit.above(), true);
        assertNotEquals(
                gateway, saveGateway(entity), "A one-block change must affect the saved exit");
        ListTag blockEntities = new ListTag();
        blockEntities.add(gateway);
        CompoundTag updated = new CompoundTag();
        updated.put("block_entities", blockEntities);
        LogicalChunkDelta changed = new LogicalChunkDelta();
        changed.dimension = "minecraft:the_end";
        changed.packedPosition = VersionChunkPos.pack(chunk);
        changed.payloadBase64 = NbtCodec.encode(updated);
        LogicalDelta delta = new LogicalDelta();
        delta.exact = true;
        delta.addChunk(changed);
        LogicalDeltaMaterializer.materialize(parent, result, Map.of(), delta);
        CompoundTag stored = readRegion(result.resolve(end), "region", chunk);
        assertEquals(updated, stored);
        var payload = VersionNbt.getCompound(VersionNbt.list(stored, "block_entities", 10), 0);
        //? if <=1.20.4 {
        /*var restored = BlockEntity.loadStatic(position, state, payload);
        *///?} else {
        var restored =
                BlockEntity.loadStatic(
                        position, state, payload, net.minecraft.core.RegistryAccess.EMPTY);
        //?}
        assertEquals(
                gateway, saveGateway(assertInstanceOf(TheEndGatewayBlockEntity.class, restored)));
        assertEquals(marker("old"), readRegion(parent.resolve(end), "region", chunk));
        assertEquals("unrelated", Files.readString(result.resolve(sibling)));
    }

    private static CompoundTag saveGateway(TheEndGatewayBlockEntity gateway) {
        //? if <=1.20.4 {
        /*return gateway.saveWithFullMetadata();
        *///?} else {
        return gateway.saveWithFullMetadata(net.minecraft.core.RegistryAccess.EMPTY);
        //?}
    }

    @Test
    void malformedDimensionCannotWriteOutsideItsOwnFolder() throws Exception {
        Path parent = Files.createDirectory(temp.resolve("parentUnsafe"));
        for (String id :
                new String[] {
                    "mod:" + temp.resolve("escape"), "mod:.", "mod:a/../b", "mod:a//b", "mod:"
                }) {
            LogicalDelta delta = new LogicalDelta();
            delta.exact = true;
            LogicalChunkDelta changed = new LogicalChunkDelta();
            changed.dimension = id;
            changed.payloadBase64 = NbtCodec.encode(marker("bad"));
            delta.addChunk(changed);
            Path result = temp.resolve(UUID.randomUUID().toString());
            assertThrows(
                    IOException.class,
                    () -> LogicalDeltaMaterializer.materialize(parent, result, Map.of(), delta),
                    id);
        }
        assertFalse(Files.exists(temp.resolve("escape")));
    }

    private static CompoundTag entityChunk(UUID... uuids) {
        CompoundTag root = new CompoundTag();

        ListTag list = new ListTag();

        for (UUID uuid : uuids) {
            CompoundTag entity = new CompoundTag();

            entity.putString("id", "minecraft:armor_stand");

            //? if <=1.21.4 {
            /*entity.putUUID("UUID", uuid);
            *///?} else {
            entity.store("UUID", net.minecraft.core.UUIDUtil.CODEC, uuid);
            //?}

            list.add(entity);
        }
        root.put("Entities", list);
        return root;
    }

    private static CompoundTag marker(String value) {
        CompoundTag root = new CompoundTag();

        root.putString("marker", value);
        return root;
    }

    private static void writeRegion(
            Path world, String directoryName, ChunkPos pos, CompoundTag root) throws Exception {
        Path directory = world.resolve(directoryName);
        Files.createDirectories(directory);

        Path file =
                directory.resolve(
                        "r."
                                + (VersionChunkPos.x(pos) >> 5)
                                + "."
                                + (VersionChunkPos.z(pos) >> 5)
                                + ".mca");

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

            try (DataOutputStream output = region.getChunkDataOutputStream(pos)) {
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
    }

    private static CompoundTag readRegion(Path world, String directoryName, ChunkPos pos)
            throws Exception {
        Path directory = world.resolve(directoryName);

        Path file =
                directory.resolve(
                        "r."
                                + (VersionChunkPos.x(pos) >> 5)
                                + "."
                                + (VersionChunkPos.z(pos) >> 5)
                                + ".mca");

        //? if <=1.20.4 {
        /*try (RegionFile region = new RegionFile(file, directory, false);
                var input = region.getChunkDataInputStream(pos)) {
        *///?} else {
        try (RegionFile region =
                        new RegionFile(
                                com.atsukimc.anticrash.snapshot.RegionStorageAdapter.KEY,
                                file,
                                directory,
                                false);
                var input = region.getChunkDataInputStream(pos)) {
        //?}

            //? if <=1.20.1 {
            /*return NbtIo.read(input);
            *///?} else {
            return NbtIo.read(input, net.minecraft.nbt.NbtAccounter.create(16 * 1024 * 1024));
            //?}

        }
    }

    @Test
    void tracksExternalChunkThroughGrowthReplacementAndShrink() throws Exception {
        Path parent = Files.createDirectory(temp.resolve("empty"));
        int i = 0;
        for (int size : new int[] {1200000, 1300000, 128}) {
            var tag = new CompoundTag();
            byte[] bytes = new byte[size];
            new java.util.Random(++i).nextBytes(bytes);
            tag.putByteArray("test", bytes);
            var chunk = new LogicalChunkDelta();
            chunk.dimension = "minecraft:overworld";
            chunk.payloadBase64 = NbtCodec.encode(tag);
            var delta = new LogicalDelta();
            delta.exact = true;
            delta.addChunk(chunk);
            Path output = temp.resolve("copy" + i);
            var view = LogicalDeltaMaterializer.materialize(parent, output, Map.of(), delta);
            Path external = overworld(output).resolve("region/c.0.0.mcc");
            assertEquals(size > 1000000, Files.exists(external));
            assertEquals(view.files.size(), view.changedFiles + view.reusedFiles);
            assertEquals(size > 1000000 ? 2 : 1, view.files.size());
            for (var file : view.files)
                assertEquals(
                        com.atsukimc.anticrash.util.Hashing.sha256(output.resolve(file.path)),
                        file.sha256,
                        file.path);
            parent = output;
        }
    }
}
