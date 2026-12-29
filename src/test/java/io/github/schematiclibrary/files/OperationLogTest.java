package io.github.schematiclibrary.files;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OperationLogTest {
    @TempDir Path temporaryDirectory;

    @Test
    void truncatedLastLineIsSkippedAndTheNextAppendStartsAFreshLine() throws Exception {
        Path file = temporaryDirectory.resolve("operations.jsonl");
        OperationLog log = new OperationLog(file);
        log.append("logSave", "Plan", "plan.msch");
        String complete = Files.readString(file, StandardCharsets.UTF_8);
        Files.writeString(file, complete + complete.substring(0, complete.length() / 2), StandardCharsets.UTF_8);

        List<OperationLog.Entry> damaged = log.read();
        assertEquals(List.of("logSave", OperationLog.UNREADABLE_LINES_KEY), keys(damaged));
        assertEquals(List.of("1"), damaged.getLast().arguments());

        log.append("logClearUndo");
        assertEquals(List.of("logSave", "logClearUndo", OperationLog.UNREADABLE_LINES_KEY), keys(log.read()));
    }

    private static List<String> keys(List<OperationLog.Entry> entries) {
        return entries.stream().map(OperationLog.Entry::messageKey).toList();
    }
}
