# Schematic Library quick reference

[简体中文](guide.zh-CN.md) · [Project home](../README.md) · 0.2 · Mindustry 160.9 desktop

Build, select and configure as in Mindustry. Click an image to enlarge it.

[Browse](#schematics) · [Filters and tags](#filters-and-tags) · [Edit](#edit-in-details) · [Duplicates](#find-duplicates) · [Merge](#merge-libraries) · [Recovery](#operation-history)

## Schematics

![Check Messages or Mlog to search inside blocks. Click ⓘ to edit or the double tag to edit tags in bulk. The top right has reset, refresh, clipboard and new schematic buttons.](quick/en/browse.png)

Copy a schematic code and press **Ctrl+V** outside a text field to preview it. Use **Compare** to check for duplicates and **Save** to add it.

## Filters and tags

Click the funnel to open the block panel at bottom right. For blocks and tags, **left-click to include** or **right-click to exclude** (red border).

![Hold a block to enter minimum and maximum counts. Click the double tag, then × to remove a tag from all matches or + to add it to all.](quick/en/filter.png)

Undo a batch tag change in one step. Tag-only edits to a single schematic save immediately and cannot be undone.

## Edit in details

![Undo, redo, save, save a copy or transform at top right. Hover over a bridge to trace it. Click the processor pencil to edit Mlog, then ▶ to refresh the still.](quick/en/edit.png)

Rotate or mirror the selection you’re holding. With empty hands and no selection, you transform the whole layout. To combine layouts, **Ctrl+C** in one and **Ctrl+V** in the other, then click to place.

## Find duplicates

Main menu → **Database → Find duplicates**. Check what to ignore, then click **Compare**. Exact matches depend on your rules.

![Set Processors to Full to compare code. Set Max extra to 0 for exact matches only, or raise it for near matches. Archive left and Archive right act immediately.](quick/en/compare.png)

**Keep right for exact** applies to every exact group after confirmation, including hidden results. For one pair, use **Archive left** or **Archive right**.

## Merge libraries

Main menu → **Database → Merge libraries**. The target is on the left. The incoming library on the right stays read-only.

![Keep exact originals records choices. Keep old skips the incoming file. Keep new archives matching originals at execution. Review Additions before clicking Merge.](quick/en/merge.png)

**Ctrl+Z** undoes a choice. Files change only after you click **Merge** and confirm. Unresolved pairs keep both copies.

## Operation history

Main menu → **Database → Operation history → Recovery**.

![The top line shows what Undo will reverse. Click Restore on a row for one file or Undo at the bottom for the whole operation.](quick/en/history.png)

**Clear history** removes recovery entries. Archived files remain on disk.
