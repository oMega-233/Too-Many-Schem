package io.github.schematiclibrary.schematic;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class CatalogTest {
    private static final Set<String> NONSTANDARD_VISIBILITIES = Set.of(
        "hidden", "debugOnly", "sandboxOnly", "editorOnly", "worldProcessorOnly");

    private final BlockCatalog catalog = BlockCatalog.loadDefault();

    @Test
    void resourceCoversThePinnedVanillaV8ContentSet() {
        assertEquals("b76147ec5030c5458b19678f387724f3d1c18ba4", catalog.sourceCommit());
        assertEquals(447, catalog.all().size());
        assertEquals(BlockCatalog.Category.STORAGE, catalog.require("core-shard").category());
        assertEquals(3, catalog.require("core-shard").size());
        assertEquals(BlockCatalog.Category.STORAGE, catalog.require("container").category());
        assertEquals(1, catalog.require("container").centerOffsetX2());
        assertEquals(BlockCatalog.Category.INFORMATION, catalog.require("message").category());
        assertEquals(BlockCatalog.ConfigKind.LOGIC_PROGRAM, catalog.require("micro-processor").configKind());
        assertTrue(catalog.require("micro-processor").sourceClass().endsWith("LogicBlock"));
        assertEquals(BlockCatalog.Category.POWER_STORAGE, catalog.require("power-node").category());
        assertTrue(catalog.require("power-node").sourceClass().endsWith("PowerNode"));
        assertEquals("titanium", catalog.contentNameById(0, 6).orElseThrow());
        assertEquals("cryofluid", catalog.contentNameById(4, 3).orElseThrow());
        assertEquals(BlockCatalog.Category.INFORMATION, catalog.require("canvas").category());
        assertEquals(BlockCatalog.ConfigKind.OTHER, catalog.require("canvas").configKind());
    }

    @Test
    void normalBuildMenuBlocksHaveAnExplicitComparisonCategory() {
        int buildable = 0;
        for (BlockCatalog.Block block : catalog.all()) {
            if (!block.placeablePlayer() || NONSTANDARD_VISIBILITIES.contains(block.buildVisibility())) continue;
            buildable++;
            assertEquals(BlockCatalog.ClassificationStatus.CONFIRMED, block.classificationStatus(), block.name());
            assertFalse(block.category() == BlockCatalog.Category.UNCLASSIFIED, block.name());
        }
        assertEquals(242, buildable);
    }

    @Test
    void bridgeFamiliesExposeTheDataNeededForStaticLinkChecks() {
        BlockCatalog.Block itemBridge = catalog.require("bridge-conveyor");
        assertEquals(BlockCatalog.BridgeFamily.ITEM, itemBridge.bridgeInfo().family());
        assertEquals(BlockCatalog.BridgeLinkMode.EXPLICIT_RELATIVE_POINT, itemBridge.bridgeInfo().linkMode());
        assertTrue(itemBridge.bridgeInfo().sameBlockOnly());
        assertTrue(itemBridge.bridgeInfo().axisAligned());

        BlockCatalog.Block liquidBridge = catalog.require("bridge-conduit");
        assertEquals(BlockCatalog.Category.FLUIDS, liquidBridge.category());
        assertFalse(liquidBridge.hasItems());
        assertTrue(liquidBridge.hasLiquids());

        BlockCatalog.Block ductBridge = catalog.require("duct-bridge");
        assertEquals(BlockCatalog.BridgeFamily.DIRECTIONAL, ductBridge.bridgeInfo().family());
        assertEquals(BlockCatalog.BridgeLinkMode.AUTOMATIC_DIRECTION, ductBridge.bridgeInfo().linkMode());
        assertEquals(4, ductBridge.bridgeInfo().maxRange());

        BlockCatalog.Block massDriver = catalog.require("mass-driver");
        assertEquals(BlockCatalog.BridgeLinkMode.ALWAYS_IGNORED, massDriver.bridgeInfo().linkMode());
    }

    @Test
    void sandboxOnlySpecialBlocksStayVisibleAsUnclassified() {
        BlockCatalog.Block itemSource = catalog.require("item-source");
        assertEquals(BlockCatalog.ClassificationStatus.UNCLASSIFIED, itemSource.classificationStatus());
        assertEquals("sandboxOnly", itemSource.buildVisibility());
        assertNotNull(itemSource.classificationNote());
        assertFalse(itemSource.classificationNote().isBlank());
    }
}
