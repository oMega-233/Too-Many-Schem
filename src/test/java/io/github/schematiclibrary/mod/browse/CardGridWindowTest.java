package io.github.schematiclibrary.mod.browse;

import arc.input.KeyCode;
import io.github.schematiclibrary.mod.browse.BlockPicker.Results.Fit;
import io.github.schematiclibrary.mod.browse.BlockPicker.Results.Header;
import io.github.schematiclibrary.mod.browse.CardGrid.Window;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CardGridWindowTest {
    @Test
    void desktopHorizontalWrapKeepsTheColumnAndNeverWrapsAcrossAnEdge() {
        // Seven files in three columns leave the last row with a single card.
        assertEquals(3, CardGrid.navigate(KeyCode.down, 0, 3, 7));
        assertEquals(3, CardGrid.navigate(KeyCode.up, 6, 3, 7));
        assertEquals(5, CardGrid.navigate(KeyCode.down, 5, 3, 7));
        assertEquals(3, CardGrid.navigate(KeyCode.left, 3, 3, 7));
        assertEquals(2, CardGrid.navigate(KeyCode.right, 2, 3, 7));
        assertEquals(6, CardGrid.navigate(KeyCode.right, 6, 3, 7));
        assertEquals(0, CardGrid.navigate(KeyCode.home, 5, 3, 7));
        assertEquals(6, CardGrid.navigate(KeyCode.end, 2, 3, 7));
        assertEquals(-1, CardGrid.navigate(KeyCode.w, 2, 3, 7));
    }

    @Test
    void fitsCardsToTheAvailablePaneWidth() {
        assertEquals(1, CardGrid.columns(0));
        assertEquals(4, CardGrid.columns(1000));
        assertEquals(3, CardGrid.columns(1000 - 314));
        assertEquals(2, CardGrid.columns(655));
        assertEquals(656f, CardGrid.paneWidth(686));
        assertEquals(864f, CardGrid.paneWidth(1000));
    }

    @Test
    void batchUsesFreeSpaceBeforeResizingThePalette() {
        // 1280x800 with the search and tag rows visible.
        var normal = Fit.measure(1, 654, 0, false, Header.IDLE);
        var batch = Fit.measure(1, 654, 208, false, Header.IDLE);
        assertEquals(new Fit(1, 1, 1), normal);
        assertEquals(normal, batch);
        var hover = Fit.measure(1, 654, 208, false, Header.HOVER);
        assertEquals(batch.palette(), hover.palette());
        assertTrue(hover.menu() * 208 + 458 * hover.palette() <= 654);
        assertEquals(normal, Fit.measure(1, 740, 208, true, Header.PINNED));
    }

    @Test
    void pinnedMenuClearsTheSliderAndKeepsColumnsStableAcrossTheFirstFilter() {
        var before = Fit.measure(1, 654, 208, false, Header.PINNED);
        var after = Fit.measure(1, 614, 208, true, Header.PINNED);
        assertEquals(before, after);
        assertEquals(1f, after.normal());
        assertEquals(614f / (504 + 208), after.palette());
        assertEquals(after.palette(), after.menu());
    }

    @Test
    void coversEveryVisibleRowWithoutBuildingTheWholeLibrary() {
        int total = 10_003;
        for (int cols : new int[]{1, 3, 8}) {
            int rows = Math.ceilDiv(total, cols);
            for (int shown : new int[]{1, 3, 5, 9}) {
                for (int top = 0; top <= rows - shown; top++) {
                    var batch = Window.around(total, cols, top, shown);
                    assertEquals(Math.max(0, top - 1) * cols, batch.first());
                    assertEquals(Math.min(total, (top + shown + 1) * cols), batch.end());
                }
            }
        }
    }

    @Test
    void clampsAfterExclusionResizeAndOverscroll() {
        assertEquals(new Window(0, 0), Window.around(0, 3, 200, 6));
        assertEquals(new Window(0, 5), Window.around(5, 3, 200, 6));
        assertEquals(0, Window.around(500, 4, -5, 6).first());
        assertEquals(new Window(132, 151), Window.around(151, 4, 201, 4));
    }
}
