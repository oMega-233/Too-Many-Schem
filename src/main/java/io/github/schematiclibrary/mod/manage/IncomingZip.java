package io.github.schematiclibrary.mod.manage;

import io.github.schematiclibrary.files.StoredPaths;
import io.github.schematiclibrary.schematic.LibraryFiles;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.zip.CRC32;
import java.util.zip.ZipFile;

/** A private, short-lived incoming library. Only the existing merge command can publish files. */
final class IncomingZip implements AutoCloseable {
    private static final int MAX_ENTRIES = 10000, MAX_FILE = 8 << 20, MAX_BYTES = 64 << 20;
    private final Path staging;
    final Path root;

    private IncomingZip(Path staging, String leaf) {
        this.staging = staging;
        // Document providers may give us an opaque ID instead of the display name.
        String base = leaf.toLowerCase(Locale.ROOT).endsWith(".zip") ? leaf.substring(0, leaf.length() - 4).trim() : "";
        boolean usable = !base.isBlank() && !base.equals(".") && !base.equals("..") && !base.equalsIgnoreCase("_archive")
            && base.length() <= 80 && base.chars().noneMatch(c -> c < 32 || "/\\:".indexOf(c) >= 0);
        root = staging.resolve(usable ? base : "Imported");
    }

    static IncomingZip open(Path cache, String leaf, InputStream source, ReviewSession.Job job) throws IOException {
        Path staging = null;
        try (source) {
            StoredPaths.requireUnlinked(cache);
            Files.createDirectories(cache);
            staging = Files.createTempDirectory(cache, "review-");
            var library = new IncomingZip(staging, leaf);
            library.extract(source, job);
            return library;
        } catch (IOException | RuntimeException failure) {
            if (staging != null) {
                try { remove(staging); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
    }

    private void extract(InputStream source, ReviewSession.Job job) throws IOException {
        // Read the central directory before accepting any members. A truncated download must
        // never look like a valid, smaller merge. Skip unrelated payloads without inflating them.
        Path archive = Files.createTempFile(staging, "source-", ".zip");
        var buffer = new byte[16384];
        try (var output = Files.newOutputStream(archive)) {
            copy(source, output, buffer, MAX_BYTES, job, null);
        }
        Files.createDirectory(root);
        try (var zip = new ZipFile(archive.toFile())) {
            if (zip.size() > MAX_ENTRIES) throw new IOException("Too many entries in ZIP");
            job.start(ReviewSession.Stage.UNPACKING, zip.size());
            var entries = zip.entries();
            int remaining = MAX_BYTES, count = 0, index = 0;
            while (entries.hasMoreElements()) {
                if (job.cancelled) throw new CancellationException();
                var entry = entries.nextElement();
                job.completed(++index);
                if (entry.isDirectory()) continue;
                String name = entry.getName().replace('\\', '/');
                if (name.startsWith("/") || name.indexOf(':') >= 0 || name.indexOf('\0') >= 0)
                    throw new IOException("Invalid ZIP path");
                Path relative = Paths.get(name);
                if (relative.getNameCount() > 32) throw new IOException("ZIP path too deep");
                for (var segment : relative) if (segment.toString().equals("..")) throw new IOException("Invalid ZIP path");
                Path file = root.resolve(relative).normalize();
                if (!LibraryFiles.contains(root, file)) continue;
                Files.createDirectories(file.getParent());
                var crc = new CRC32();
                try (var input = zip.getInputStream(entry);
                     var output = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW)) {
                    int size = copy(input, output, buffer, Math.min(remaining, MAX_FILE), job, crc);
                    if (size != entry.getSize() || crc.getValue() != entry.getCrc()) throw new IOException("Damaged ZIP entry: " + name);
                    remaining -= size;
                }
                count++;
            }
            if (count == 0) throw new IOException("No .msch or .txt files in ZIP");
        }
        Files.delete(archive);
    }

    private static int copy(InputStream in, OutputStream out, byte[] buffer, int limit,
                            ReviewSession.Job job, CRC32 crc) throws IOException {
        int total = 0;
        for (int n; (n = in.read(buffer)) != -1;) {
            if (job.cancelled) throw new CancellationException();
            if (n > limit - total) throw new IOException("ZIP or schematic exceeds size limit");
            if (crc != null) crc.update(buffer, 0, n);
            out.write(buffer, 0, n);
            total += n;
        }
        return total;
    }

    /** Called once on the disk queue at startup, before any chooser requests. */
    static void cleanup(Path cache) throws IOException {
        if (!Files.isDirectory(cache)) return;
        StoredPaths.requireUnlinked(cache);
        try (var directories = Files.newDirectoryStream(cache, "review-*")) {
            for (var directory : directories) remove(directory);
        }
    }

    @Override public void close() throws IOException { remove(staging); }

    private static void remove(Path directory) throws IOException {
        Files.walkFileTree(directory, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir, IOException failure) throws IOException {
                if (failure != null) throw failure;
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
