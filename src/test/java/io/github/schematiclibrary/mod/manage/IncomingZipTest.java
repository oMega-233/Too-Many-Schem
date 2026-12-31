package io.github.schematiclibrary.mod.manage;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.Rules;
import io.github.schematiclibrary.files.ArchiveMode;
import io.github.schematiclibrary.files.LibraryFilesStore;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.LibraryFiles;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class IncomingZipTest {
    @TempDir Path data;

    private Path cache() { return data.resolve("cache/incoming"); }

    private static byte[] schematic(String name) throws IOException {
        return MschSchematic.write(MschSchematic.create(2, 2, Map.of("name", name),
            List.of(MschSchematic.tile(name, 0, 0, null, 0, 0))));
    }

    private static byte[] zip(Map<String, byte[]> contents) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new ZipOutputStream(bytes)) {
            for (var entry : contents.entrySet()) {
                output.putNextEntry(new ZipEntry(entry.getKey()));
                output.write(entry.getValue());
                output.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private void clean() throws IOException {
        try (var contents = Files.list(cache())) { assertEquals(0, contents.count()); }
    }

    @Test void existingComparisonAndMergeUndoWorkAfterStagingIsGone() throws Exception {
        var local = Files.createDirectory(data.resolve("schematics"));
        var first = schematic("copper-wall");
        var other = schematic("router");
        var original = Files.write(local.resolve("original.msch"), first);
        var history = data.resolve("schematic-library");
        var archive = zip(Map.of("同名/原件.msch", first, "图/路由器（1）.txt", Base64.getEncoder().encode(other),
            "_archive/old.msch", other, "图/broken.msch", new byte[3], "preview.png", new byte[7]));
        Path added;
        try (var incoming = IncomingZip.open(cache(), "外部.zip", new ByteArrayInputStream(archive), new ReviewSession.Job())) {
            var review = new ReviewSession(BlockCatalog.loadDefault()).run(new ReviewSession.Job(),
                new ReviewSession.Source(local), new ReviewSession.Source(incoming.root), null, Rules.defaults(), 0);
            assertEquals(1, review.plan().identical().size());
            assertEquals(1, review.plan().unreadable().size());
            assertEquals(1, review.plan().additions().size());
            assertEquals("图/路由器（1）.txt", review.relativePath(review.plan().additions().getFirst()).replace('\\', '/'));
            assertEquals(List.of(original), LibraryFiles.discover(local, () -> true));
            var store = new LibraryFilesStore(history, local);
            added = store.merge(review.plan(), local, ArchiveMode.MOVE_TO_ARCHIVE_FOLDER).changed().getFirst();
            assertEquals(local.resolve("外部/路由器（1）.msch"), added);
            assertArrayEquals(other, Files.readAllBytes(added));
        }
        clean();
        var reopened = new LibraryFilesStore(history, local);
        reopened.reconcile();
        reopened.undo();
        assertFalse(Files.exists(added));
        assertArrayEquals(first, Files.readAllBytes(original));
    }

    @Test void opaqueProviderNameAndInterruptedReviewNeverPublish() throws Exception {
        var bytes = zip(Map.of("图\\one.msch", schematic("router")));
        var incoming = IncomingZip.open(cache(), "primary:149", new ByteArrayInputStream(bytes), new ReviewSession.Job());
        assertEquals("Imported", incoming.root.getFileName().toString());
        assertTrue(Files.isRegularFile(incoming.root.resolve("图/one.msch")));
        var other = Files.write(cache().resolve("unrelated"), new byte[1]);
        IncomingZip.cleanup(cache());
        assertFalse(Files.exists(incoming.root));
        assertTrue(Files.exists(other));
        assertFalse(Files.exists(data.resolve("schematics")));
    }

    @Test void rejectUnsafeDuplicateTruncatedAndOversizeEntriesAndRemovePartialFiles() throws Exception {
        byte[] body = schematic("router");
        var archive = zip(Map.of("one.msch", body));
        for (var bytes : List.of(zip(Map.of("../outside.msch", body)), zip(Map.of("..\\outside.msch", body)),
                zip(Map.of("/absolute.msch", body)), zip(Map.of("C:/outside.msch", body)),
                zip(Map.of("a\\x.msch", body, "a/x.msch", body)), zip(Map.of("only.png", body)),
                zip(Map.of("large.msch", new byte[(8 << 20) + 1])), Arrays.copyOf(archive, archive.length - 12))) {
            assertThrows(IOException.class, () -> IncomingZip.open(cache(), "x.zip",
                new ByteArrayInputStream(bytes), new ReviewSession.Job()));
            clean();
        }
    }

    @Test void cancellationClosesTheStreamAndRemovesStaging() throws Exception {
        var job = new ReviewSession.Job();
        job.cancelled = true;
        var stream = new ByteArrayInputStream(zip(Map.of("x.msch", schematic("router")))) {
            boolean closed;
            @Override public void close() { closed = true; }
        };
        assertThrows(CancellationException.class, () -> IncomingZip.open(cache(), "x.zip", stream, job));
        assertTrue(stream.closed);
        clean();
    }

    @Test void failingProviderCloseDoesNotLeaveAReview() throws Exception {
        var stream = new ByteArrayInputStream(zip(Map.of("x.msch", schematic("router")))) {
            @Override public void close() throws IOException { throw new IOException("provider closed"); }
        };
        assertThrows(IOException.class, () -> IncomingZip.open(cache(), "x.zip", stream, new ReviewSession.Job()));
        clean();
    }
}
