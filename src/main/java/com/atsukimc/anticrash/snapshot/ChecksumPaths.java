package com.atsukimc.anticrash.snapshot;

import com.atsukimc.anticrash.util.PathSafety;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Path;

/** Both stores use the same bounded checksum lines and canonical, slash-separated paths. */
final class ChecksumPaths {
    private static final int MAX_LINE_LENGTH = 8192;

    private ChecksumPaths() {}

    static String line(String digest, String relative) throws IOException {
        String line = digest + "  " + relative;
        if (line.length() > MAX_LINE_LENGTH || line.indexOf('\n') >= 0 || line.indexOf('\r') >= 0) {
            throw new IOException("Path cannot be represented in the checkpoint checksum list");
        }
        return line;
    }

    static String readChecksumLine(BufferedReader reader) throws IOException {
        StringBuilder line = new StringBuilder(128);
        int character;
        while ((character = reader.read()) != -1) {
            if (character == '\n') break;
            if (character == '\r') {
                if (reader.read() != '\n') throw new IOException("Malformed checksum line ending");
                break;
            }
            line.append((char) character);
            if (line.length() > MAX_LINE_LENGTH) throw new IOException("Oversized checksum line");
        }
        return character == -1 && line.isEmpty() ? null : line.toString();
    }

    static Path safeRelative(Path root, String relative) throws IOException {
        if (relative == null
                || relative.isBlank()
                || relative.equals("READY")
                || relative.equals("checksums.sha256")) {
            throw new IOException("Unsafe checkpoint path: " + relative);
        }
        final Path parsed;
        try {
            parsed = Path.of(relative.replace('\\', '/'));
        } catch (RuntimeException exception) {
            throw new IOException("Unsafe checkpoint path: " + relative, exception);
        }
        if (parsed.isAbsolute()) throw new IOException("Unsafe checkpoint path: " + relative);
        if (!parsed.toString().replace('\\', '/').equals(relative))
            throw new IOException("Non-canonical checkpoint path: " + relative);
        Path current = root;
        PathSafety.rejectSymlink(root);
        for (Path part : parsed) {
            String name = part.toString();
            if (name.equals(".") || name.equals(".."))
                throw new IOException("Unsafe checkpoint path: " + relative);
            current = current.resolve(part);
            PathSafety.rejectSymlink(current);
        }
        return PathSafety.requireChild(root, current);
    }
}
