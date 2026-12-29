package io.github.schematiclibrary.schematic;

import io.github.mindustrysim.MschSchematic;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.zip.DeflaterOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class SchematicReadTest {
    @TempDir
    Path temporaryDirectory;

    private final BlockCatalog catalog = BlockCatalog.loadDefault();

    @Test void base64TextPreservesFileBytesAndDecodesUtf8AndWindowsBomEncodings() throws Exception {
        byte[] binary = MschSchematic.write(MschSchematic.create(1, 1, Map.of("name", "[orange]中文 TXT", "unknown-tag", "keep"),
            List.of(MschSchematic.tile("router", 0, 0, null, 0, 0))));
        String code = Base64.getEncoder().encodeToString(binary);
        String wrapped = "\uFEFF  " + code.substring(0, 20) + "\r\n" + code.substring(20) + "\r\n";
        List<byte[]> texts = List.of(wrapped.getBytes(StandardCharsets.UTF_8),
            wrapped.getBytes(StandardCharsets.UTF_16LE), wrapped.getBytes(StandardCharsets.UTF_16BE));
        for (int index = 0; index < texts.size(); index++) {
            byte[] original = texts.get(index);
            Path path = temporaryDirectory.resolve("schematic-" + index + ".TXT");
            Files.write(path, original);
            SchematicInput input = SchematicInput.read(path).assessLegacyConfigs(catalog);
            assertTrue(input.semanticallyComparable(), input.issues().toString());
            assertEquals(path.toAbsolutePath(), input.source().orElseThrow());
            assertArrayEquals(binary, input.rawBytes());
            assertArrayEquals(original, input.sourceBytes());
            assertEquals(code, Base64.getEncoder().encodeToString(input.rawBytes()));
            byte[] mutableCopy = input.sourceBytes(); mutableCopy[0] = 0;
            assertArrayEquals(original, input.sourceBytes());
            assertArrayEquals(original, Files.readAllBytes(path));
        }
    }

    @Test void unreadableTextStillRetainsItsSourceForDisplayAndArchival() throws Exception {
        for (String content : List.of("Not a schematic!", Base64.getEncoder().encodeToString(new byte[]{1, 2, 3}))) {
            Path path = temporaryDirectory.resolve("broken.txt");
            Files.writeString(path, content, StandardCharsets.UTF_8);
            SchematicInput input = SchematicInput.read(path);
            assertFalse(input.structurallyReadable());
            assertEquals(path.toAbsolutePath(), input.source().orElseThrow());
            assertArrayEquals(content.getBytes(StandardCharsets.UTF_8), input.sourceBytes());
            assertTrue(input.issues().getFirst().blocksSemanticComparison());
        }
    }

    @Test void textLegacyAssessmentPreservesTheExactEncodedSource() throws Exception {
        byte[] binary = legacyV0("sorter", 0, Map.of());
        String code = Base64.getEncoder().encodeToString(binary) + "\r\n";
        Path path = temporaryDirectory.resolve("legacy.txt");
        Files.writeString(path, code, StandardCharsets.UTF_8);
        SchematicInput input = SchematicInput.read(path).assessLegacyConfigs(catalog);
        assertEquals(0, input.formatVersion());
        assertTrue(input.semanticallyComparable());
        assertArrayEquals(binary, input.rawBytes());
        assertArrayEquals(code.getBytes(StandardCharsets.UTF_8), input.sourceBytes());
    }

    @Test
    void fileAndBase64InputsKeepTheOriginalBytesAndDecodeTheSameSchematic() throws Exception {
        MschSchematic schematic = MschSchematic.create(2, 2, Map.of("name", "测试 blueprint"),
            List.of(MschSchematic.tile("container", 0, 0, null, 0, 0)));
        byte[] bytes = MschSchematic.write(schematic);
        Path source = temporaryDirectory.resolve("container.msch");
        Files.write(source, bytes);

        SchematicInput fromFile = SchematicInput.read(source);
        SchematicInput fromClipboard = SchematicInput.readBase64(Base64.getEncoder().encodeToString(bytes));

        assertTrue(fromFile.structurallyReadable());
        assertTrue(fromFile.semanticallyComparable());
        assertEquals(1, fromFile.formatVersion());
        assertEquals(source.toAbsolutePath().normalize(), fromFile.source().orElseThrow());
        assertEquals(fromFile.schematic().orElseThrow().width, fromClipboard.schematic().orElseThrow().width);
        assertEquals(fromFile.schematic().orElseThrow().tags, fromClipboard.schematic().orElseThrow().tags);
        assertArrayEquals(bytes, fromFile.rawBytes());
        assertArrayEquals(bytes, fromClipboard.rawBytes());

        byte[] callerCopy = fromFile.rawBytes();
        callerCopy[0] = 'x';
        assertArrayEquals(bytes, fromFile.rawBytes());
    }

    @Test
    void malformedBytesBecomeAnInputIssueInsteadOfEscapingTheLibraryScan() {
        SchematicInput input = SchematicInput.read(new byte[]{'n', 'o'}, null);

        assertFalse(input.structurallyReadable());
        assertFalse(input.semanticallyComparable());
        assertEquals(-1, input.formatVersion());
        assertEquals("schematic-decode-failed", input.issues().get(0).code());
        assertTrue(input.issues().get(0).blocksSemanticComparison());
    }

    @Test
    void legacyIntegerContentUsesThePinnedVanillaTable() throws Exception {
        SchematicInput supported = SchematicInput.read(legacyV0("sorter", 0, Map.of()), null);
        assertEquals(0, supported.formatVersion());
        assertTrue(supported.structurallyReadable());
        assertFalse(supported.semanticallyComparable());
        assertTrue(supported.assessLegacyConfigs(catalog).semanticallyComparable());

        SchematicInput unresolved = SchematicInput.read(legacyV0("sorter", 1000, Map.of()), null)
            .assessLegacyConfigs(catalog);
        assertFalse(unresolved.semanticallyComparable());
        assertTrue(unresolved.issues().stream()
            .anyMatch(issue -> issue.code().equals("legacy-v0-config-unsupported")));

        SchematicInput mapped = SchematicInput.read(legacyV0("sorter", 0,
            Map.of("contentMap", "{\"0\":{\"copper\":0}}")), null)
            .assessLegacyConfigs(catalog);
        assertTrue(mapped.semanticallyComparable(), mapped.issues().toString());
        assertTrue(mapped.issues().isEmpty());
    }

    private static byte[] legacyV0(String block, int config, Map<String, String> tags) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write("msch".getBytes(StandardCharsets.US_ASCII));
        bytes.write(0);
        try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(bytes))) {
            out.writeShort(1);
            out.writeShort(1);
            out.writeByte(tags.size());
            for (Map.Entry<String, String> tag : tags.entrySet()) {
                out.writeUTF(tag.getKey());
                out.writeUTF(tag.getValue());
            }
            out.writeByte(1);
            out.writeUTF(block);
            out.writeInt(1);
            out.writeByte(0);
            out.writeInt(0);
            out.writeInt(config);
            out.writeByte(0);
        }
        return bytes.toByteArray();
    }
}
