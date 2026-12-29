package io.github.schematiclibrary.files;

/** Durable states for an archive or undo operation. */
public enum ArchiveStatus {
    PREPARED,
    APPLIED,
    UNDO_PREPARED,
    UNDONE,
    FAILED,
    NEEDS_REVIEW
}
