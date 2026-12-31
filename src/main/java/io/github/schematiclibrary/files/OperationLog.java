package io.github.schematiclibrary.files;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Append-only, locale-independent descriptions of file actions, separate from undo history. */
public final class OperationLog {
    /** Message key of the note that read() adds when it skipped malformed lines. */
    public static final String UNREADABLE_LINES_KEY = "logUnreadableLines";

    private final Path path;
    private final Gson gson = new Gson();

    public OperationLog(Path logFile) {
        if (logFile == null) throw new IllegalArgumentException("log file is required");
        path = logFile.toAbsolutePath().normalize();
    }

    public synchronized void append(String messageKey, String... arguments) throws IOException {
        if (messageKey == null || messageKey.isBlank()) throw new IllegalArgumentException("message key is required");
        Entry entry = new Entry(Instant.now().toString(), messageKey, List.of(arguments.clone()));
        Path parent = path.getParent();
        if (parent != null) Files.createDirectories(parent);
        // A crash during an earlier append can leave a line without its newline; start a fresh line.
        String separator = endsWithoutNewline() ? "\n" : "";
        Files.write(path, (separator + gson.toJson(entry) + "\n").getBytes(StandardCharsets.UTF_8),
            StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND, LinkOption.NOFOLLOW_LINKS);
    }

    /**
     * Entries are returned in chronological order so a viewer can append them directly. Malformed
     * lines, such as one cut short by a crash, are skipped and counted in a final
     * {@value #UNREADABLE_LINES_KEY} entry whose argument is the number of skipped lines.
     */
    public synchronized List<Entry> read() throws IOException {
        if (!Files.exists(path)) return List.of();
        List<Entry> result = new ArrayList<>();
        int unreadable = 0;
        // Decoding replaces malformed bytes, so a line cut inside a character is skipped like any other.
        for (String line : new String(Files.readAllBytes(path), StandardCharsets.UTF_8).split("\r\n|\r|\n")) {
            if (line.isBlank()) continue;
            Entry entry = parse(line);
            if (entry == null) unreadable++;
            else result.add(entry);
        }
        if (unreadable > 0)
            result.add(new Entry(Instant.now().toString(), UNREADABLE_LINES_KEY, List.of(Integer.toString(unreadable))));
        return List.copyOf(result);
    }

    private Entry parse(String line) {
        try {
            Entry entry = gson.fromJson(line, Entry.class);
            return entry == null || entry.timestamp() == null || entry.messageKey() == null
                || entry.arguments() == null ? null : entry;
        } catch (RuntimeException error) {
            // Gson reports malformed JSON, and Entry rejecting missing arguments, as runtime failures.
            return null;
        }
    }

    private boolean endsWithoutNewline() throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return false;
        try (SeekableByteChannel channel = Files.newByteChannel(path, StandardOpenOption.READ)) {
            long size = channel.size();
            if (size == 0) return false;
            ByteBuffer last = ByteBuffer.allocate(1);
            channel.position(size - 1);
            return channel.read(last) == 1 && last.get(0) != '\n';
        }
    }

    public record Entry(String timestamp, String messageKey, List<String> arguments) {
        public Entry { arguments = List.copyOf(arguments); }
    }
}
