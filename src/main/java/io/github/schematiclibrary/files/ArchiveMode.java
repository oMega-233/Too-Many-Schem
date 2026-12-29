package io.github.schematiclibrary.files;

/** The two ways a library schematic can be archived. */
public enum ArchiveMode {
    /** Move into a sibling {@code _archive} folder, retaining the library-relative path. */
    MOVE_TO_ARCHIVE_FOLDER,
    /** Append {@code .archived} beside the schematic so the game will not recognize it. */
    APPEND_ARCHIVED_EXTENSION
}
