package io.github.schematiclibrary.files;

import java.io.File;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class StoredPathsTest {
    @Test void windowsDrivePathsSupportBothSeparatorsAndUnicode() {
        String expected = File.separatorChar == '/' ? "/mnt/d/蓝图/test.msch" : "D:/蓝图/test.msch";
        assertEquals(Path.of(expected), StoredPaths.resolve("D:\\蓝图\\test.msch"));
        assertEquals(Path.of(expected), StoredPaths.resolve("D:/蓝图/test.msch"));
    }

    @Test void existingLinuxAndRelativePathsRemainUnchanged() {
        for (String value : new String[]{"/home/player/mindustry", "data/test.msch"}) {
            assertEquals(Path.of(value), StoredPaths.resolve(value));
        }
    }

    @Test void wslDrivePathsAlsoWorkWhenTheGuiRunsOnWindows() {
        String expected = File.separatorChar == '/' ? "/mnt/d/蓝图/test.msch" : "D:/蓝图/test.msch";
        assertEquals(Path.of(expected), StoredPaths.resolve("/mnt/d/蓝图/test.msch"));
    }
}
