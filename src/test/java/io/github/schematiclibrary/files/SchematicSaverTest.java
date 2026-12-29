package io.github.schematiclibrary.files;

import io.github.schematiclibrary.schematic.SchematicInput;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchematicSaverTest {
    @TempDir Path temporaryDirectory;

    @Test
    void savesClipboardBytesExactlyUnderOneCleanedFilename() throws Exception {
        Path library = Files.createDirectory(temporaryDirectory.resolve("library"));
        byte[] original = {0, 1, 2, 13, 10, (byte) 0xff};
        SchematicInput clipboardInput = SchematicInput.read(original, null);

        SchematicSaver.SaveResult result = SchematicSaver.save(clipboardInput, library,
                "..\\folder:plan?.msch");

        assertTrue(clipboardInput.source().isEmpty());
        assertEquals(".._folder_plan_.msch", result.savedFileName());
        assertEquals(library.toAbsolutePath(), result.path().getParent());
        assertTrue(result.renamed());
        assertArrayEquals(original, Files.readAllBytes(result.path()));
        try (var entries = Files.list(library)) {
            assertEquals(1, entries.count());
        }
    }

    @Test
    void sameNameIsNumberedAndExistingBytesRemainUntouched() throws Exception {
        Path library = Files.createDirectory(temporaryDirectory.resolve("library"));
        Path existing = library.resolve("layout.msch");
        byte[] existingBytes = {9, 8, 7};
        byte[] savedBytes = {1, 2, 3, 4};
        Files.write(existing, existingBytes);
        SchematicInput input = SchematicInput.read(savedBytes, null);

        SchematicSaver.SaveResult first = SchematicSaver.save(input, library, "layout");
        SchematicSaver.SaveResult second = SchematicSaver.save(input, library, "layout.msch");

        assertEquals("layout (2).msch", first.savedFileName());
        assertEquals("layout (3).msch", second.savedFileName());
        assertTrue(first.renamed());
        assertTrue(second.renamed());
        assertArrayEquals(existingBytes, Files.readAllBytes(existing));
        assertArrayEquals(savedBytes, Files.readAllBytes(first.path()));
        assertArrayEquals(savedBytes, Files.readAllBytes(second.path()));
    }

    @Test
    void failedPublishRemovesTheCompleteTemporaryFile() throws Exception {
        Path library = Files.createDirectory(temporaryDirectory.resolve("library"));
        SchematicInput input = SchematicInput.read(new byte[]{4, 5, 6}, null);

        IOException failure = assertThrows(IOException.class, () -> SchematicSaver.save(input, library, "broken",
                (source, destination) -> { throw new IOException("simulated publish failure"); }));

        assertTrue(failure.getMessage().contains(library.toString()));
        try (var entries = Files.list(library)) {
            assertEquals(0, entries.count());
        }
    }

    @Test
    void destinationTakenDuringPublishIsReportedAndTheNextNameIsUsed() throws Exception {
        Path library = Files.createDirectory(temporaryDirectory.resolve("library"));
        byte[] bytes = {1, 2, 3};
        List<String> events = new ArrayList<>();
        boolean[] raced = {false};

        SchematicSaver.SaveResult result = SchematicSaver.saveBytes(bytes, library, "plan", ".msch",
                (source, destination) -> {
                    if (!raced[0]) {
                        raced[0] = true;
                        throw new FileAlreadyExistsException(destination.toString());
                    }
                    Files.move(source, destination);
                },
                new SchematicSaver.TargetPublisher() {
                    @Override public void beforePublish(Path destination) { events.add("before " + destination.getFileName()); }
                    @Override public void collision(Path destination) { events.add("collision " + destination.getFileName()); }
                });

        assertEquals("plan (2).msch", result.savedFileName());
        assertEquals(List.of("before plan.msch", "collision plan.msch", "before plan (2).msch"), events);
        assertArrayEquals(bytes, Files.readAllBytes(result.path()));
        assertFalse(Files.exists(library.resolve("plan.msch")));
    }

    @Test
    void invalidLibraryPathAndEmptyInputReturnClearFailures() throws Exception {
        Path libraryFile = temporaryDirectory.resolve("library-file");
        Files.writeString(libraryFile, "not a directory");
        SchematicInput input = SchematicInput.read(new byte[]{1}, null);

        IOException invalidDirectory = assertThrows(IOException.class,
                () -> SchematicSaver.save(input, libraryFile, "layout"));
        assertTrue(invalidDirectory.getMessage().contains(libraryFile.toAbsolutePath().toString()));
        assertTrue(invalidDirectory.getMessage().contains("directory"));

        Path validLibrary = Files.createDirectory(temporaryDirectory.resolve("valid-library"));
        SchematicInput emptyInput = SchematicInput.readBase64("%%%invalid%%%");
        IllegalArgumentException noBytes = assertThrows(IllegalArgumentException.class,
                () -> SchematicSaver.save(emptyInput, validLibrary, "layout"));
        assertTrue(noBytes.getMessage().contains("no bytes"));
        try (var entries = Files.list(validLibrary)) {
            assertFalse(entries.findAny().isPresent());
        }
    }
}
