package io.github.schematiclibrary.files;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/** Durable small-file writes shared by the settings, history and schematic stores. */
final class AtomicFiles {
    private AtomicFiles() { }

    // A substitution character in a journal path could redirect a restore.
    static String readUtf8(Path file) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(Files.readAllBytes(file))).toString();
    }

    /**
     * Write bytes to a temporary file in the directory, force them to disk and move the file to its name.
     * A replacing move is atomic where the filesystem supports it; without replace an existing target
     * fails with FileAlreadyExistsException. The temporary file never remains.
     */
    static void write(Path directory, String name, String temporaryPrefix, byte[] bytes, boolean replace)
            throws IOException {
        Files.createDirectories(directory);
        Path target = directory.resolve(name);
        if (!replace && Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(target.toString());
        Path temporary = Files.createTempFile(directory, temporaryPrefix, ".tmp");
        try {
            writeFully(temporary, bytes);
            if (!replace) Files.move(temporary, target);
            else try {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException failure) {
            try { Files.deleteIfExists(temporary); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    /** Write all bytes to an existing file and force them to disk. */
    static void writeFully(Path path, byte[] bytes) throws IOException {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) channel.write(buffer);
            channel.force(true);
        }
    }
}
