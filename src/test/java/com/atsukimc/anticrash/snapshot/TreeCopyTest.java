package com.atsukimc.anticrash.snapshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

class TreeCopyTest {
    @TempDir Path temp;

    @Test
    void copiesDirectoryRootWithoutTreatingItAsAnUnsafeChild() throws Exception {
        Path source = temp.resolve("source");
        Path destination = temp.resolve("destination");
        Files.createDirectories(source.resolve("nested"));
        Files.writeString(source.resolve("nested/data.txt"), "payload");

        TreeCopy.copy(source, destination);

        assertEquals("payload", Files.readString(destination.resolve("nested/data.txt")));
    }

    @Test
    void overlappingReplacementCannotDeleteItsOwnSource() throws IOException {
        Path directory = Files.createDirectory(temp.resolve("players"));
        Path source = Files.createDirectory(directory.resolve("data"));
        Path file = Files.writeString(source.resolve("p.dat"), "keep");
        assertThrows(IOException.class, () -> TreeCopy.replaceContents(source, directory));
        assertEquals("keep", Files.readString(file));
        assertThrows(
                IOException.class, () -> TreeCopy.replaceContents(source, source.resolve(".")));
        assertThrows(IOException.class, () -> TreeCopy.copy(directory, source));
        assertEquals("keep", Files.readString(file));
    }

    @Test
    void copyRejectsAliasedChildrenAndNestedDestinationLinks() throws IOException {
        Path source = Files.createDirectories(temp.resolve("source/nested"));
        Files.writeString(source.resolve("keep.dat"), "keep");
        Path alias = Files.createSymbolicLink(temp.resolve("alias"), source.getParent());
        assertThrows(
                IOException.class, () -> TreeCopy.copy(source.getParent(), alias.resolve("new")));
        assertFalse(Files.exists(source.getParent().resolve("new")));

        Path outside = Files.createDirectory(temp.resolve("outside"));
        Path target = Files.createDirectory(temp.resolve("destination"));
        Files.createSymbolicLink(target.resolve("nested"), outside);
        assertThrows(IOException.class, () -> TreeCopy.copy(source.getParent(), target));
        assertFalse(Files.exists(outside.resolve("keep.dat")));
    }

    @Test
    void invalidSourceLeavesDestinationIntactAndCleanupOnlyRemovesTheLink() throws IOException {
        Path source = Files.createDirectories(temp.resolve("source/nested"));
        Path destination = Files.createDirectory(temp.resolve("destination"));
        Path file = Files.writeString(destination.resolve("keep.dat"), "keep");
        Files.createSymbolicLink(source.resolve("linked"), destination);
        assertThrows(
                IOException.class, () -> TreeCopy.replaceContents(source.getParent(), destination));
        assertEquals("keep", Files.readString(file));
        SnapshotManager.deleteTree(source.getParent());
        assertFalse(Files.exists(source.getParent()));
        assertEquals("keep", Files.readString(file));
    }

    @Test
    void emptyDirectoriesAndNestedFilesSurviveReplacement() throws IOException {
        Path source = Files.createDirectory(temp.resolve("source"));
        Files.createDirectories(source.resolve("a/b/c"));
        Files.writeString(source.resolve("a/b/f"), "new");
        Path destination = Files.createDirectories(temp.resolve("destination"));
        Files.writeString(destination.resolve("old"), "old");
        TreeCopy.replaceContents(source, destination);
        assertFalse(Files.exists(destination.resolve("old")));
        assertEquals("new", Files.readString(destination.resolve("a/b/f")));
        assertTrue(Files.isDirectory(destination.resolve("a/b/c")));
    }
}
