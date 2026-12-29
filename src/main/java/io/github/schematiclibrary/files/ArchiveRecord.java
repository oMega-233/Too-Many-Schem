package io.github.schematiclibrary.files;

/** One durable, single-file move. Paths are absolute strings for portable JSON. */
public record ArchiveRecord(
        int schemaVersion,
        String operationId,
        String batchId,
        String originalPath,
        String archivedPath,
        String restorePath,
        Move mode,
        String contentDigest,
        ArchiveStatus status,
        String error,
        String createdAt,
        String updatedAt,
        String schematicName
) {
    /** ArchiveMode remains the user-facing choice of archive destinations only. */
    public enum Move { MOVE_TO_ARCHIVE_FOLDER, APPEND_ARCHIVED_EXTENSION, RENAME }

    /** Old journals and callers that only handle paths have no saved title. */
    public ArchiveRecord(int schemaVersion, String operationId, String batchId, String originalPath, String archivedPath,
                         String restorePath, ArchiveMode mode, String contentDigest, ArchiveStatus status, String error,
                         String createdAt, String updatedAt) {
        this(schemaVersion, operationId, batchId, originalPath, archivedPath, restorePath, Move.valueOf(mode.name()), contentDigest,
            status, error, createdAt, updatedAt, null);
    }

    ArchiveRecord withArchivedPath(String path, String updatedAt) {
        return new ArchiveRecord(schemaVersion, operationId, batchId, originalPath, path,
                restorePath, mode, contentDigest, status, error, createdAt, updatedAt, schematicName);
    }

    ArchiveRecord withState(ArchiveStatus nextStatus, String nextRestorePath, String nextError,
                            String updatedAt) {
        return new ArchiveRecord(schemaVersion, operationId, batchId, originalPath, archivedPath,
                nextRestorePath, mode, contentDigest, nextStatus, nextError, createdAt, updatedAt, schematicName);
    }
}
