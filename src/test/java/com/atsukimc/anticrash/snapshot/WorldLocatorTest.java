package com.atsukimc.anticrash.snapshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

class WorldLocatorTest {
    @TempDir Path temp;

    @Test
    void usesVanillaDefaultOnlyWhenServerPropertiesIsAbsent() throws Exception {
        assertEquals(
                temp.resolve("world").toAbsolutePath().normalize(), WorldLocator.resolve(temp));
    }

    @Test
    void resolvesAConfiguredWorldInsideTheServerRoot() throws Exception {
        Files.writeString(temp.resolve("server.properties"), "level-name=worlds/s1\n");

        assertEquals(
                temp.resolve("worlds/s1").toAbsolutePath().normalize(), WorldLocator.resolve(temp));
    }

    @Test
    void neverFallsBackToAnotherWorldForAnEscapingLevelName() throws Exception {
        Files.writeString(temp.resolve("server.properties"), "level-name=../other-server/world\n");

        assertThrows(IOException.class, () -> WorldLocator.resolve(temp));
    }

    @Test
    void rejectsSymlinkedWorldPathComponents() throws Exception {
        Path outside = temp.resolve("outside");
        Files.createDirectories(outside);
        Files.createSymbolicLink(temp.resolve("linked"), outside);
        Files.writeString(temp.resolve("server.properties"), "level-name=linked/world\n");

        assertThrows(IOException.class, () -> WorldLocator.resolve(temp));
    }

    @Test
    void parentTraversalCannotHideALinkBeforeNormalization() throws Exception {
        Files.createSymbolicLink(
                temp.resolve("linked"), Files.createDirectories(temp.resolve("other/a")));
        Files.writeString(temp.resolve("server.properties"), "level-name=linked/../world\n");
        assertThrows(IOException.class, () -> WorldLocator.resolve(temp));
    }

    @Test
    void rejectsInternalStorageEvenAfterNormalization() throws Exception {
        for (String name : new String[] {".anticrash", "worlds/../.anticrash/checkpoints"}) {
            Files.writeString(temp.resolve("server.properties"), "level-name=" + name);
            assertThrows(IOException.class, () -> WorldLocator.resolve(temp), name);
        }
    }

    @Test
    void malformedPropertiesAndBlankNamesFailClosed() throws Exception {
        for (String name : new String[] {"", "\\uZZZZ"}) {
            Files.writeString(temp.resolve("server.properties"), "level-name=" + name);
            assertThrows(IOException.class, () -> WorldLocator.resolve(temp), name);
        }
    }
}
