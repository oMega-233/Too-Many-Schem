package io.github.schematiclibrary.mod.browse;

import arc.input.KeyCode;
import io.github.schematiclibrary.mod.browse.BlockPicker.Results;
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
    void selectionKeepsThePaletteAtFullSizeEvenWhenTheMenuOverlaps() {
        // At 720p the first filter takes 40 units from the 574-unit result area.
        assertEquals(1f, Results.paletteScale(1f, 574, false));
        assertEquals(1f, Results.paletteScale(1f, 534, true));
    }

    @Test
    void firstFilterPreservesTheScaleOfHeightAndWidthLimitedPalettes() {
        assertEquals(Results.paletteScale(1f, 480, false), Results.paletteScale(1f, 440, true));
        assertEquals(.75f, Results.paletteScale(.75f, 574, false));
        assertEquals(.75f, Results.paletteScale(.75f, 534, true));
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
    void visibleRowsIncludeBothPartialEdgesButNeverDetachedCards() {
        var bound = new Window(7, 39);
        assertEquals(new Window(14, 35), bound.viewport(7, 550, 700, 258));
        assertEquals(new Window(28, 39), bound.viewport(7, 1050, 700, 258));
        assertEquals(new Window(7, 7), bound.viewport(7, 0, 200, 258));
        assertEquals(new Window(39, 39), bound.viewport(7, 9000, 700, 258));
    }

    @Test
    void coldRendersStopAtTheTimeOrCountLimitAndResumeNextFrame() {
        var budget = new CardGrid.ThumbnailBudget();
        assertTrue(budget.admit(50));
        assertTrue(budget.admit(2_000_049));
        assertFalse(budget.admit(2_000_050));
        budget = new CardGrid.ThumbnailBudget();
        for (int i = 0; i < 4; i++) assertTrue(budget.admit(10_000_000 + i));
        assertFalse(budget.admit(10_000_004));
    }

    @Test
    void clampsAfterExclusionResizeAndOverscroll() {
        assertEquals(new Window(0, 0), Window.around(0, 3, 200, 6));
        assertEquals(new Window(0, 5), Window.around(5, 3, 200, 6));
        assertEquals(0, Window.around(500, 4, -5, 6).first());
        assertEquals(new Window(132, 151), Window.around(151, 4, 201, 4));
    }
}
