package io.github.schematiclibrary.schematic;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class LibraryFilesTest {
    @TempDir Path temporary;

    @Test void discoversSupportedFilesRecursivelyAndSortsByRelativePath() throws Exception {
        Path nested = Files.createDirectories(temporary.resolve("z-folder/deeper"));
        Files.writeString(temporary.resolve("b.TXT"), "base64");
        Files.writeString(nested.resolve("c.msch"), "schematic");
        Files.writeString(temporary.resolve("a.msch.archived"), "archived");
        Files.writeString(temporary.resolve("notes.md"), "not a schematic");
        Files.writeString(Files.createDirectories(temporary.resolve("nested/_ArChIvE")).resolve("hidden.txt"), "hidden");

        assertEquals(List.of(temporary.resolve("b.TXT"), nested.resolve("c.msch")),
            LibraryFiles.discover(temporary, () -> true));
    }

    @Test void foldedRelativePathsKeepTheirOriginalCaseAsTieBreaker() {
        var lower = temporary.resolve("unit/a.msch");
        var upper = temporary.resolve("Unit/A.msch");
        var other = temporary.resolve("unit/B.msch");
        assertEquals(List.of(upper, lower, other),
            LibraryFiles.ordered(temporary, List.of(other, lower, upper)));
    }

    @Test void containsOnlyAcceptsSupportedNonArchivedPathsInsideTheRoot() throws Exception {
        Path nested = Files.createDirectories(temporary.resolve("subfolder"));
        Path archived = Files.createDirectories(temporary.resolve("_archive"));

        assertTrue(LibraryFiles.contains(temporary, nested.resolve("blueprint.msch")));
        assertFalse(LibraryFiles.contains(temporary, nested.resolve("blueprint.msch.archived")));
        assertFalse(LibraryFiles.contains(temporary, archived.resolve("blueprint.msch")));
        assertFalse(LibraryFiles.contains(temporary, temporary.resolve("notes.md")));
        assertFalse(LibraryFiles.contains(temporary, temporary.getParent().resolve("outside.msch")));
    }

    @Test void overlappingLibraryRootsAreDetectedByResolvedPath() throws Exception {
        Path parent = Files.createDirectory(temporary.resolve("parent"));
        Path child = Files.createDirectory(parent.resolve("child"));

        assertTrue(LibraryFiles.rootsOverlap(parent, child));
        assertTrue(LibraryFiles.rootsOverlap(child, child));
        assertFalse(LibraryFiles.rootsOverlap(parent, Files.createDirectory(temporary.resolve("sibling"))));
    }

    @Test void traversalChecksCancellationWhileWalking() throws Exception {
        Files.createDirectories(temporary.resolve("one/two"));
        AtomicInteger checks = new AtomicInteger();

        assertThrows(CancellationException.class,
            () -> LibraryFiles.discover(temporary, () -> checks.incrementAndGet() < 3));
        assertTrue(checks.get() >= 3);
    }
}
