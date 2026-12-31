package io.github.schematiclibrary.files;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Pattern;

/** Path conventions shared by the file stores and earlier Windows records. */
public final class StoredPaths {
    private static final Pattern HISTORY_FILE = Pattern.compile(
        "[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}[.](json|bak)");

    private StoredPaths() { }

    /** Only UUID-named records and edit backups belong to us, even when their contents are damaged. */
    static DirectoryStream<Path> historyFiles(Path directory, boolean includeBackups) throws IOException {
        return Files.newDirectoryStream(directory, path -> {
            String name = path.getFileName().toString();
            return (includeBackups || name.endsWith(".json")) && HISTORY_FILE.matcher(name).matches()
                && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
        });
    }

    /** A parent may have become a link or junction since discovery, including during a restart. */
    public static void requireUnlinked(Path path) throws IOException {
        if (!unlinked(path)) throw new IOException("A symbolic link or junction redirects this path: " + path);
    }

    static boolean unlinked(Path path) throws IOException {
        Path existing = path.toAbsolutePath().normalize();
        while (existing.getParent() != null && Files.notExists(existing, LinkOption.NOFOLLOW_LINKS))
            existing = existing.getParent();
        return existing.toRealPath().equals(existing.toRealPath(LinkOption.NOFOLLOW_LINKS));
    }

    public static Path resolve(String value) {
        if (Paths.get("/").getFileSystem().getSeparator().equals("/")
                && value.matches("^[A-Za-z]:[\\\\/].*")) {
            return Paths.get("/mnt", value.substring(0, 1).toLowerCase(java.util.Locale.ROOT),
                    value.substring(3).replace('\\', '/'));
        }
        if (Paths.get("/").getFileSystem().getSeparator().equals("\\")
                && value.matches("^/mnt/[A-Za-z]/.*")) {
            return Paths.get(value.substring(5, 6).toUpperCase(java.util.Locale.ROOT) + ":/" + value.substring(7));
        }
        return Paths.get(value);
    }
}
