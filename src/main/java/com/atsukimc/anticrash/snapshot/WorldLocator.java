package com.atsukimc.anticrash.snapshot;

import com.atsukimc.anticrash.util.AtomicFiles;
import com.atsukimc.anticrash.util.PathSafety;
import com.atsukimc.anticrash.util.VersionIds;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.dimension.DimensionType;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Properties;

public final class WorldLocator {
    private WorldLocator() {}

    public static Path dimensionRoot(Path world, String dimension) throws IOException {
        var id = dimension == null ? null : VersionIds.tryParse(dimension);
        if (id == null
                || !id.toString().equals(dimension)
                || id.getNamespace().equals(".")
                || id.getNamespace().contains("..")
                || id.getPath().contains("..")) {
            throw new IOException("Unsafe dimension id: " + dimension);
        }
        for (String part : id.getPath().split("/", -1)) {
            if (part.isEmpty() || part.equals(".")) {
                throw new IOException("Unsafe dimension path: " + dimension);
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

    public static Path resolve(Path gameDir) throws IOException {
        String levelName = "world";
        Path properties = gameDir.resolve("server.properties");
        if (Files.exists(properties, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(properties, LinkOption.NOFOLLOW_LINKS)
                    || Files.isSymbolicLink(properties))
                throw new IOException("Unsafe server.properties: " + properties);
            Properties values = new Properties();
            try (StringReader reader =
                    new StringReader(AtomicFiles.readText(properties, 1024L * 1024L))) {
                values.load(reader);
            } catch (IllegalArgumentException malformed) {
                throw new IOException("Malformed server.properties", malformed);
            }
            // An explicit blank or ambiguous name must never redirect recovery to "world".
            levelName = values.getProperty("level-name", levelName);
            if (levelName.isBlank() || !levelName.equals(levelName.strip()))
                throw new IOException("Blank or ambiguous level-name");
        }
        Path root = gameDir.toAbsolutePath().normalize();
        final Path world;
        try {
            Path configured = Path.of(levelName);
            for (Path part : configured) {
                // Normalizing first can hide a symlink followed by ".." and select another world.
                if (part.toString().equals(".."))
                    throw new IOException("Parent traversal in level-name");
            }
            world = root.resolve(configured).normalize();
        } catch (RuntimeException exception) {
            throw new IOException("Invalid level-name", exception);
        }
        if (!world.startsWith(root) || world.equals(root))
            throw new IOException("level-name escapes the server root: " + levelName);
        Path relative = root.relativize(world);
        if (relative.getName(0).toString().equalsIgnoreCase(".anticrash"))
            throw new IOException("World overlaps AntiCrash storage: " + world);
        Path current = root;
        for (Path part : relative) {
            current = current.resolve(part);
            if (Files.isSymbolicLink(current))
                throw new IOException("World path contains a symbolic link: " + current);
        }
        return world;
    }
}
