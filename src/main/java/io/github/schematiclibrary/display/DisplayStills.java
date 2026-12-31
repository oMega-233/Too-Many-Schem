package io.github.schematiclibrary.display;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Worker-only cache of the first image or deterministic failure. Never persists a running machine or GL resources. */
public final class DisplayStills {
    private static final Pattern CACHE_FILE = Pattern.compile("[0-9a-f]{64}[.]gz");
    private final Path directory;
    private final String version;
    private final int maxEntries, maxBytes;
    final AtomicInteger hits = new AtomicInteger();
    private final LinkedHashMap<Path, Long> sizes = new LinkedHashMap<>(64, .75f, true);
    private boolean indexed;
    private long bytes;

    public DisplayStills(Path directory, String version) {
        this(directory, version, 1024, 64 * 1024 * 1024);
    }

    DisplayStills(Path directory, String version, int maxEntries, int maxBytes) {
        this.directory = directory;
        this.version = "still-2/" + version;
        this.maxEntries = maxEntries;
        this.maxBytes = maxBytes;
    }

    public DisplayPreview evaluate(SchematicInput input) {
        var source = input.schematic().orElseThrow();
        String key = input.rawDigest();
        Path file = directory.resolve(key + ".gz");
        try {
            var preview = read(file, key, source);
            if (preview != null) {
                synchronized (sizes) { sizes.get(file); }
                hits.incrementAndGet();
                return preview;
            }
        } catch (IOException | SecurityException | IllegalArgumentException invalid) {
            // A missing, damaged or incompatible cache entry is a normal miss.
        }
        var preview = LogicDisplayPreview.evaluate(source);
        if (!Thread.currentThread().isInterrupted()) {
            try {
                save(file, key, preview);
            } catch (IOException | SecurityException | DirectoryIteratorException unavailable) {
                // Read-only profiles and filesystem failures must still show the computed image.
            }
        }
        return preview;
    }

    private DisplayPreview read(Path file, String key, MschSchematic source) throws IOException {
        try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
             var in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(stream, 8192)))) {
            if (!in.readUTF().equals(version) || !in.readUTF().equals(key)) return null;
            var status = DisplayPreview.Status.valueOf(in.readUTF());
            boolean animated = in.readBoolean();
            var notes = new ArrayList<String>();
            int noteChars = 0;
            for (int i = in.readUnsignedShort(); i > 0; i--) {
                String note = in.readUTF();
                if ((noteChars += note.length()) > 65536) return null;
                notes.add(note);
            }
            if (status != DisplayPreview.Status.STATIC && status != DisplayPreview.Status.INITIAL_FRAME) {
                return in.read() < 0 ? new DisplayPreview(status, List.of(), notes) : null;
            }
            long tick = in.readLong();
            // The immutable source determines every array size and the screen order.
            var images = new LinkedHashMap<Integer, Pixels>();
            int available = LogicDisplayPreview.Limits.DEFAULT.displayPixels();
            for (var screen : DisplayLayout.build(source)) {
                int count = screen.width() * screen.height();
                if ((available -= count) < 0) return null;
                var data = new int[count];
                var buffer = new byte[count * 4];
                in.readFully(buffer);
                ByteBuffer.wrap(buffer).asIntBuffer().get(data);
                images.put(screen.tileIndex(), new Pixels(screen.width(), screen.height(), data));
            }
            if (in.read() != -1) return null; // Also verify the gzip trailer.
            return new DisplayPreview(status, List.of(new DisplayPreview.Frame(tick, images)), notes, animated);
        }
    }

    private void save(Path file, String key, DisplayPreview preview) throws IOException {
        Files.createDirectories(directory);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return;
        Path temporary = Files.createTempFile(directory, "still-", ".tmp");
        try {
            try (var out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(temporary), 8192))) {
                out.writeUTF(version);
                out.writeUTF(key);
                out.writeUTF(preview.status().name());
                out.writeBoolean(preview.animated());
                out.writeShort(preview.diagnostics().size());
                for (var note : preview.diagnostics()) out.writeUTF(note);
                for (var frame : preview.frames()) {
                    out.writeLong(frame.tick());
                    for (int index : new TreeSet<>(frame.screens().keySet())) {
                        var image = frame.screens().get(index);
                        var buffer = ByteBuffer.allocate(image.width() * image.height() * 4);
                        image.writeTo(buffer);
                        out.write(buffer.array());
                    }
                }
            }
            if (!Thread.currentThread().isInterrupted()) publish(temporary, file);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** Index once, on the first write. Keep the most recently used entries within this session. */
    private void publish(Path temporary, Path file) throws IOException {
        synchronized (sizes) {
            if (!indexed) {
                sizes.clear();
                bytes = 0;
                try (var entries = Files.newDirectoryStream(directory, "*.gz")) {
                    for (Path path : entries) {
                        if (!CACHE_FILE.matcher(path.getFileName().toString()).matches()
                                || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
                        long length = Files.size(path);
                        sizes.put(path, length);
                        bytes += length;
                    }
                }
                indexed = true;
            }
            long size = Files.size(temporary);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            bytes += size - sizes.getOrDefault(file, 0L);
            sizes.put(file, size);
            while (bytes > maxBytes || sizes.size() > maxEntries) {
                var entries = sizes.entrySet().iterator();
                var oldest = entries.next();
                Files.deleteIfExists(oldest.getKey());
                bytes -= oldest.getValue();
                entries.remove();
            }
        }
    }
}
