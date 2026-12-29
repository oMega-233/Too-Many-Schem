package io.github.schematiclibrary.schematic;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/** Shared discovery and path rules for original and incoming schematic libraries. */
public final class LibraryFiles {
    private LibraryFiles() { }

    public static List<Path> discover(Path directory, BooleanSupplier current) throws IOException {
        return discover(directory, current, (file, attrs) -> {});
    }

    /** Expose attributes from the existing walk without issuing a second stat for every file. */
    public static List<Path> discover(Path directory, BooleanSupplier current,
                                      BiConsumer<Path, BasicFileAttributes> observe) throws IOException {
        Path root = directory.toAbsolutePath().normalize();
        List<Path> files = new ArrayList<>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                checkCurrent(current);
                return isArchiveDirectory(dir) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                checkCurrent(current);
                if (attrs.isRegularFile() && SchematicInput.isSupportedFile(file)) {
                    files.add(file);
                    observe.accept(file, attrs);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        files.sort(order(root));
        return List.copyOf(files);
    }

    /** True for a supported schematic path inside the library, excluding archive folders. */
    public static boolean contains(Path directory, Path file) {
        Path root = directory.toAbsolutePath().normalize();
        Path candidate = file.toAbsolutePath().normalize();
        if (candidate.equals(root) || !candidate.startsWith(root) || !SchematicInput.isSupportedFile(candidate)) return false;
        if (isArchiveDirectory(root)) return false;
        Path relative = root.relativize(candidate);
        for (int i = 0; i < relative.getNameCount() - 1; i++) {
            if (isArchiveDirectoryName(relative.getName(i).toString())) return false;
        }
        return true;
    }

    /** Reject nested roots so the incoming library can remain read-only during a merge. */
    public static boolean rootsOverlap(Path first, Path second) throws IOException {
        Path a = first.toRealPath();
        Path b = second.toRealPath();
        return a.startsWith(b) || b.startsWith(a);
    }

    public static Comparator<Path> order(Path directory) {
        Path root = directory.toAbsolutePath().normalize();
        return Comparator.comparing((Path path) -> sortKey(root.relativize(path)))
            .thenComparing(path -> root.relativize(path).toString());
    }

    private static String sortKey(Path relative) {
        return relative.toString().replace('\\', '/').toLowerCase(Locale.ROOT);
    }

    private static boolean isArchiveDirectory(Path path) {
        return path.getFileName() != null && isArchiveDirectoryName(path.getFileName().toString());
    }

    private static boolean isArchiveDirectoryName(String name) {
        return name.equalsIgnoreCase("_archive");
    }

    private static void checkCurrent(BooleanSupplier current) {
        if (Thread.currentThread().isInterrupted() || !current.getAsBoolean()) throw new CancellationException();
    }
}
