package io.github.schematiclibrary.files;

import io.github.schematiclibrary.schematic.SchematicInput;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;

/** Explicitly saves a schematic input's original bytes as a direct file in the selected library. */
public final class SchematicSaver {
    private static final String EXTENSION = ".msch";

    private SchematicSaver() { }

    /**
     * Save the exact input bytes under a cleaned single filename. Existing names are preserved
     * and the new file receives a numbered suffix instead.
     */
    public static SaveResult save(SchematicInput input, Path libraryDirectory,
                                  String suggestedFileName) throws IOException {
        return save(input, libraryDirectory, suggestedFileName, Files::move);
    }

    static SaveResult save(SchematicInput input, Path libraryDirectory, String suggestedFileName,
                           MoveOperation moveOperation) throws IOException {
        return saveBytes(input.rawBytes(), libraryDirectory, suggestedFileName, EXTENSION, moveOperation, ignored -> { });
    }

    static SaveResult saveBytes(byte[] bytes, Path libraryDirectory, String suggestedFileName,
                                String extension, TargetPublisher targetPublisher) throws IOException {
        return saveBytes(bytes, libraryDirectory, suggestedFileName, extension, Files::move, targetPublisher);
    }

    static SaveResult saveBytes(byte[] sourceBytes, Path libraryDirectory, String suggestedFileName,
                                String extension, MoveOperation moveOperation,
                                TargetPublisher targetPublisher) throws IOException {
        if (sourceBytes == null || sourceBytes.length == 0) throw new IllegalArgumentException("schematic input has no bytes to save");
        if (!extension.equals(".msch") && !extension.equals(".txt")) throw new IllegalArgumentException("unsupported schematic extension");
        if (libraryDirectory == null) throw new IllegalArgumentException("library directory is required");
        if (moveOperation == null || targetPublisher == null) throw new IllegalArgumentException("save operation is required");

        Path library = libraryDirectory.toAbsolutePath().normalize();
        if (!Files.isDirectory(library)) throw new IOException("Selected library directory does not exist or is not a directory: " + library);
        String cleanName = cleanFileName(suggestedFileName, extension);
        String baseName = cleanName.substring(0, cleanName.length() - extension.length());
        Path temporary = Files.createTempFile(library, ".schematic-save-", ".tmp");
        boolean published = false;
        Throwable failure = null;
        try {
            AtomicFiles.writeFully(temporary, sourceBytes);
            for (int suffix = 1; ; suffix++) {
                String actualName = baseName + (suffix == 1 ? "" : " (" + suffix + ")") + extension;
                Path destination = library.resolve(actualName);
                if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) continue;
                try {
                    targetPublisher.beforePublish(destination);
                    moveOperation.move(temporary, destination);
                    published = true;
                    return new SaveResult(destination, suggestedFileName, actualName,
                        !Objects.equals(suggestedFileName, actualName));
                } catch (FileAlreadyExistsException collision) {
                    targetPublisher.collision(destination);
                }
            }
        } catch (IOException error) {
            IOException contextual = new IOException("Could not save schematic in " + library + ": " + error.getMessage(), error);
            failure = contextual; throw contextual;
        } catch (RuntimeException | Error error) {
            failure = error; throw error;
        } finally {
            if (!published) {
                try { Files.deleteIfExists(temporary); }
                catch (IOException cleanupError) {
                    if (failure != null) failure.addSuppressed(cleanupError);
                    else throw new IOException("Could not remove incomplete schematic save file: " + temporary, cleanupError);
                }
            }
        }
    }

    static String cleanFileName(String suggestedFileName, String extension) {
        String suggestion = suggestedFileName == null ? "" : suggestedFileName.trim();
        StringBuilder cleaned = new StringBuilder(suggestion.length());
        for (int i = 0; i < suggestion.length(); i++) {
            char character = suggestion.charAt(i);
            if (character < 0x20 || character == 0x7f || "<>:\"/\\|?*".indexOf(character) >= 0) {
                cleaned.append('_');
            } else {
                cleaned.append(character);
            }
        }
        while (cleaned.length() != 0 && (cleaned.charAt(cleaned.length() - 1) == '.'
                || cleaned.charAt(cleaned.length() - 1) == ' ')) {
            cleaned.setLength(cleaned.length() - 1);
        }

        String name = cleaned.toString();
        if (name.toLowerCase(Locale.ROOT).endsWith(extension)) {
            name = name.substring(0, name.length() - extension.length());
        }
        while (!name.isEmpty() && (name.charAt(name.length() - 1) == '.'
                || name.charAt(name.length() - 1) == ' ')) {
            name = name.substring(0, name.length() - 1);
        }
        if (name.isBlank() || name.equals(".") || name.equals("..")) name = "schematic";

        String deviceName = name;
        int firstDot = deviceName.indexOf('.');
        if (firstDot >= 0) deviceName = deviceName.substring(0, firstDot);
        String reserved = deviceName.toUpperCase(Locale.ROOT);
        if (reserved.equals("CON") || reserved.equals("PRN") || reserved.equals("AUX")
                || reserved.equals("NUL") || reserved.matches("COM[1-9]") || reserved.matches("LPT[1-9]")) {
            name = "_" + name;
        }
        return name + extension;
    }

    public record SaveResult(Path path, String suggestedFileName, String savedFileName, boolean renamed) { }

    @FunctionalInterface
    interface MoveOperation {
        void move(Path source, Path destination) throws IOException;
    }

    /** Told about each destination before the move, and again when that destination was taken meanwhile. */
    @FunctionalInterface
    interface TargetPublisher {
        void beforePublish(Path destination) throws IOException;
        default void collision(Path destination) throws IOException { }
    }
}
