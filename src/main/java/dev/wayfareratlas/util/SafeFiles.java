package dev.wayfareratlas.util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Pure-common filesystem utilities safe across Windows NTFS, Linux ext4/overlayfs, and Android FUSE.
 */
public final class SafeFiles {
    private SafeFiles() {}

    public static void atomicMove(Path tempFile, Path targetFile) throws IOException {
        Path parent = targetFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try {
            Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static void atomicWriteString(Path targetFile, String content) throws IOException {
        Path parent = targetFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = targetFile.resolveSibling(targetFile.getFileName().toString() + ".tmp");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        atomicMove(tmp, targetFile);
    }

    public static void atomicWriteBytes(Path targetFile, byte[] data) throws IOException {
        Path parent = targetFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = targetFile.resolveSibling(targetFile.getFileName().toString() + ".tmp");
        Files.write(tmp, data);
        atomicMove(tmp, targetFile);
    }
}
