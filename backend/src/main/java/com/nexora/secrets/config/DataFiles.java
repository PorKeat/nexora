package com.nexora.secrets.config;

import com.nexora.common.config.AppProperties;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * Persistent backend data directory used for UI-managed key-provider settings
 * and generated local secrets (state signing key, optional Vault CA bundle).
 * Files are written atomically with owner-only permissions where supported.
 */
public final class DataFiles {

    private DataFiles() {
    }

    public static Path dataDir(AppProperties properties) {
        String configured = properties.getCrypto().getDataDir();
        String dir = configured == null || configured.isBlank() ? "./data" : configured.trim();
        Path path = Path.of(dir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(path);
            try {
                Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwx------"));
            } catch (UnsupportedOperationException ignored) {
            }
            if (!Files.isWritable(path)) {
                throw new IOException("not writable");
            }
            return path;
        } catch (IOException e) {
            throw new IllegalStateException("Nexora data directory is not writable: " + path);
        }
    }

    public static void writePrivate(Path target, String content) {
        writePrivate(target, content.getBytes(StandardCharsets.UTF_8));
    }

    public static void writePrivate(Path target, byte[] content) {
        Path absolute = target.toAbsolutePath().normalize();
        Path dir = absolute.getParent();
        Path tmp = null;
        try {
            Files.createDirectories(dir);
            tmp = Files.createTempFile(dir, ".nexora-", ".tmp");
            Files.write(tmp, content, StandardOpenOption.TRUNCATE_EXISTING);
            try {
                Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException ignored) {
            }
            try {
                Files.move(tmp, absolute, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, absolute, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Unable to write Nexora data file: " + absolute.getFileName());
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                }
            }
        }
    }
}
