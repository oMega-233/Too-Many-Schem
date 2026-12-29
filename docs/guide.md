# Schematic Library quick reference

[简体中文](guide.zh-CN.md) · [Project home](../README.md) · 0.2 · Mindustry 160.9 desktop

Open **Database → Schematics** from the main menu or use Schematics in a match. Building, selection and configuration use the usual game controls. Click an image to enlarge it.

[Search](#search) · [Block filters](#block-filters) · [Batch tags](#batch-tags) · [Edit](#edit-in-details) · [Processors](#processors-and-logic-displays) · [Clipboard](#clipboard-preview) · [Duplicates](#find-duplicates) · [Merge](#merge-libraries) · [Recovery](#operation-history)

## Search

![Search names, descriptions and tags. Check Messages or Mlog to search inside blocks. Reset filters, reload files or create a blank schematic at top right.](quick/en/browse.png)

Try checking **Mlog** and searching for `drawflush` to find schematics that use this drawing instruction.

## Block filters

**1. Pick a block.** The panel starts open at bottom right. Use the funnel at the top to bring it back. Results must match all active filters.

![Left-click a block to require it, right-click to exclude it with a red border, or hold to set a count. Above the blocks you can limit size, search and switch planets.](quick/en/filter.png)

**2. Hold to set a range.** Hold the left mouse button on Titanium Conveyor. Set **At least** to 20 and **At most** to 30. For exactly 20, click **=**.

![Type values or drag the sliders. The count updates to 4 of 14. Clear removes this filter.](quick/en/range.png)

## Batch tags

**1. Filter first, then click the double tag.** Here, 4/14 means the batch covers all four matches, including any offscreen.

![Left-click a tag to include it or right-click to exclude it. Check the count next to search and click the double tag beside the pencil.](quick/en/batch.png)

**2. Edit the whole batch.** The dialog lists every tag used by any match. Click **+** to add a tag wherever missing, or **×** to remove it from the batch.

![The title shows the batch size. Changes apply immediately. The undo arrow reverses one batch action.](quick/en/tags.png)

With history enabled, each batch change takes one step to undo. **Tag-only edits to a single schematic save immediately and cannot be undone.**

## Edit in details

**1. Click ⓘ on the card.** In a match, clicking the card itself picks up the schematic for placement.

![Open details from the top left of a card or start a blank schematic with the plus at top right.](quick/en/details.png)

**2. Edit the large preview.** The layout stays paused. Rotate or mirror the selection you’re holding. With empty hands and no selection, you transform the whole layout.

![Pick blocks at bottom right and hover over bridges to trace them. Undo, redo, save, save a copy or transform at top right. Edit at the bottom changes the name and description.](quick/en/edit.png)

Use **Ctrl+C** to copy a selection or the whole layout. Open another schematic, press **Ctrl+V** and click to place. **Ctrl+S** saves and **Ctrl+Shift+S** saves a copy.

## Processors and logic displays

**1. Click a processor in details.** Click a target inside the circle to change a link, or click empty space to finish. Click the pencil beside the processor to open its code.

![The processor shows its linked display named display1 and a pencil button. The play button at top right refreshes the still.](quick/en/links.png)

**2. Edit Mlog.** Click **OK** to apply the code to the draft, then save in details. Copy takes the selected text or the entire program if nothing is selected.

![Copy, paste, select all and find the next match in the top bar. Edit the text directly and click OK.](quick/en/code.png)

Supported drawings show a still on the card. Open cards marked **GIF** to see the animation in details. Click **▶** to refresh the still after editing code or links.

## Clipboard preview

**1. Copy a schematic code.** In Schematics, click the clipboard or press **Ctrl+V** outside a text field.

![The clipboard button is immediately left of the plus at the top right.](quick/en/paste.png)

**2. Check before saving.** Click **Compare** to see the clipboard on the left and library matches on the right. Click **Save** to add the schematic.

![The clipboard preview offers Back, Compare and Save at the bottom.](quick/en/clipboard.png)

## Find duplicates

**1. Main menu → Database → Find duplicates.** Check what to ignore and click **Compare**. Exact matches depend on your rules.

![Set Processors to Full to compare code. Set Max extra to 0 for exact matches only, or raise it for near matches. Archive left and Archive right act immediately.](quick/en/compare.png)

Messages and processors always use **Full** if information blocks make up more than half of the original schematic or it has at most three other blocks.

**2. Inspect a difference.** **Diff** outlines block and configuration differences in red, even when ignored. Uncheck **Power** and leave **Max extra** at 2. The same pair moves from **Exact** to **Near**.

![The result shows +1. The extra block has a red border. Its name and coordinates appear below.](quick/en/near.png)

Archiving one side takes effect immediately. Confirming **Keep right for exact** acts on **every exact group**, including hidden results.

## Merge libraries

**1. Main menu → Database → Merge libraries.** Choose separate folders. The target is on the left and the incoming library on the right. Each path is relative to its library folder.

![Keep old skips the incoming file. Add directly keeps both. Keep new archives matching originals at execution.](quick/en/merge.png)

**Add directly** resolves this incoming file and keeps both versions, even if you change rules or click **Keep exact originals** later. **Skip** only hides the pair and leaves it unresolved.

**2. Click Preview merge.** **Archive** lists originals to be replaced. Other tabs show incoming files. Identical and unreadable files are skipped. **Files marked Unsupported in the Add tab will still be imported.**

![Switch tabs, open a read-only card or exclude a file. Use Add directly in Excluded to bring it back. Click Merge to review the final counts.](quick/en/preview.png)

Press **Ctrl+Z** to undo a choice. Filters only change the view. Confirm **Merge** to apply the entire plan. **Unresolved pairs keep both copies.**

## Operation history

Main menu → **Database → Operation history → Recovery**. Click **Restore** on a row for one file or **Undo** at the bottom for the whole operation.

![The top line identifies the next undo. Recovery entries are grouped by date, with Undo and Clear history below.](quick/en/history.png)

**Clear history** removes recovery entries. Archived files remain on disk.
