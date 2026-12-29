package io.github.schematiclibrary.mod.inspect;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.BuildingInspector;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class ReadOnlyConfigTest {
    @Test void linksNameSavedTargetsAcrossFullFootprintsAndKeepMissingEndpoints() throws Exception {
        var bytes = MschSchematic.writeLogicConfig("end", List.of(
            MschSchematic.logicLink("vault1", 5, 3), MschSchematic.logicLink("message1", -3, 0)));
        var processor = MschSchematic.tile("micro-processor", 1, 1, bytes, 14, 0);
        var saved = MschSchematic.create(8, 8, Map.of(), List.of(processor,
            MschSchematic.tile("vault", 5, 5, null, 0, 0)));
        assertEquals(List.of(
            new BuildingInspector.Link("vault1", 5, 3, 6, 4, 1, "vault"),
            new BuildingInspector.Link("message1", -3, 0, -2, 1, -1, "")),
            BuildingInspector.links(saved, BlockCatalog.loadDefault(), processor, MschSchematic.readLogicConfig(bytes)));
    }
}
