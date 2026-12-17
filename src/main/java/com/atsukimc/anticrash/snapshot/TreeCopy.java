package com.atsukimc.anticrash.snapshot;

import com.atsukimc.anticrash.util.AtomicFiles;
import com.atsukimc.anticrash.util.PathSafety;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.FileVisitResult;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

public final class TreeCopy {
    private TreeCopy() {}

    public static void copy(Path source, Path destination) throws IOException {
        CheckpointWriteGuard.requireMutable(destination);
        if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Missing copy source directory: " + source);
        requireSeparateTrees(source, destination);
        Files.createDirectories(destination);
        try (var stream = Files.walk(source)) {
            // Files.walk visits parents first. Copy without buffering the entire world.
            var paths = stream.iterator();
            while (paths.hasNext()) {
                Path input = paths.next();
                // Files.walk includes the source root itself. Its relative path is empty,
                // which is the destination root rather than a child and must not be rejected.
                if (input.equals(source)) continue;
                PathSafety.rejectSymlink(input);
                Path relative = source.relativize(input);
                Path output = PathSafety.requireChild(destination, destination.resolve(relative));
                PathSafety.rejectSymlink(output);
                if (Files.isDirectory(input, LinkOption.NOFOLLOW_LINKS))
                    Files.createDirectories(output);
                else if (Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS)) {
                    Files.copy(
                            input,
                            output,
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.COPY_ATTRIBUTES);
                } else throw new IOException("Unsupported file in copy source: " + input);
            }
        }
    }

    public static void replaceContents(Path source, Path destination) throws IOException {
        CheckpointWriteGuard.requireMutable(destination);
        if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Missing restore source: " + source);
        requireSeparateTrees(source, destination);
        // Validate both trees before the first deletion, even if a bad entry is deep inside.
        validateTree(source);
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
            validateTree(destination);
            visitChildrenFirst(
                    destination,
                    Files::delete,
                    path -> {
                        if (!path.equals(destination)) Files.delete(path);
                    });
        }
        copy(source, destination);
        visitChildrenFirst(destination, AtomicFiles::force, AtomicFiles::forceDirectory);
    }

    private static void requireSeparateTrees(Path source, Path destination) throws IOException {
        PathSafety.rejectSymlink(source);
        PathSafety.rejectSymlink(destination);
        Path from = source.toRealPath();
        // Resolve aliases through existing parent directories before creating any missing ones.
        Path target = destination.toAbsolutePath();
        Path ancestor = target;
        while (ancestor != null && Files.notExists(ancestor, LinkOption.NOFOLLOW_LINKS)) {
            ancestor = ancestor.getParent();
        }
        if (ancestor == null) throw new IOException("Missing destination root: " + destination);
        Path to = ancestor.toRealPath().resolve(ancestor.relativize(target)).normalize();
        if (from.startsWith(to) || to.startsWith(from)) {
            throw new IOException("Overlapping copy source and destination");
        }
    }

    private static void validateTree(Path root) throws IOException {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Expected a directory: " + root);
        try (var stream = Files.walk(root)) {
            var paths = stream.iterator();
            while (paths.hasNext()) {
                Path path = paths.next();
                if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                        && !PathSafety.isRegularFile(path))
                    throw new IOException("Unsupported file in restore tree: " + path);
            }
        }
    }

    @FunctionalInterface
    private interface PathAction {
        void accept(Path path) throws IOException;
    }

    private static void visitChildrenFirst(Path root, PathAction file, PathAction directory)
            throws IOException {
        Files.walkFileTree(
                root,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path path, BasicFileAttributes attributes)
                            throws IOException {
                        if (!attributes.isRegularFile())
                            throw new IOException("Unexpected restore entry: " + path);
                        file.accept(path);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path path, IOException failure)
                            throws IOException {
                        if (failure != null) throw failure;
                        directory.accept(path);
                        return FileVisitResult.CONTINUE;
                    }
                });
    }
}
