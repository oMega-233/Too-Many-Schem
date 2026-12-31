# Too Many Schem quick reference

[简体中文](guide.zh-CN.md) · [Project home](../README.md) · 1.1 · Mindustry 160.9 · Desktop and Android 8+

Open **Schematics** on Android or **Database → Schematics** on desktop. You can also open the library during a match. Click an image to enlarge it.

[Android](#android-controls) · [Search](#search) · [Block filters](#block-filters) · [Batch actions](#batch-actions) · [Edit](#edit-in-details) · [Processors](#processors-and-logic-displays) · [Clipboard](#clipboard-preview) · [Duplicates](#find-duplicates) · [Merge](#merge-libraries) · [Recovery](#operation-history)

## Android controls

- **Find** · Tap the magnifier for Messages and Mlog on narrow screens. The menu holds actions that do not fit on the toolbar.
- **Filter** · Tap the funnel at bottom right. Hold it to remember the new state. Tap a block or tag to cycle through include, exclude and clear. Hold a block for quantity limits and **Hide by default**. Hold a tag to toggle its default exclusion.
- **Batch** · Tap individual cards or hold and sweep across several. A normal swipe scrolls.
- **Edit** · Drag to pan and pinch to zoom. Select a block and tap to queue it, or hold and drag for a line. Tap **✓** to apply the plan or **×** to cancel. Save the draft separately.
- **Review** · Turn to landscape for duplicates and merges. Select a ZIP containing `.msch` files or Base64 `.txt` files. Check the preview before merging into this game's library. Open **Schematics → Operation history** to undo.

![Hold and drag to queue a conveyor line. The check mark below the palette applies the plan. The cross at the lower left cancels it.](quick/android-line.png)

The following screenshots show the desktop controls.

## Search

![Search names, descriptions and tags. Check Messages or Mlog to search inside blocks. Reset filters, reload files or create a blank schematic at top right.](quick/en/browse.png)

Try checking **Mlog** and searching for `drawflush` to find schematics that use this drawing instruction.

**Hide by default.** Hold right-click on a tag in either view or a block in the filter panel. A red slash marks a default. Left-click a red frame to lift the exclusion until you reopen the library or reset filters.

Click the pencil and drag tags to reorder them. Click the arrow to expand or collapse once, or hold to remember the new state. Hover over **i** for tips. Click to pin or unpin them.

![Hold right-click to toggle default exclusion. In Edit tags, drag to reorder or click a count to filter.](quick/en/hidden.png)

## Block filters

**1. Pick a block.** The panel starts open at bottom right. Use the funnel at the top to bring it back. The tech tree follows the map until you switch tabs. Your choice lasts for that game. Results must match all active filters.

![Use the funnel to toggle the palette. Left-click to require a block or right-click to exclude it with a red frame.](quick/en/filter.png)

**2. Set a range.** Hover to see the block name. Click to filter and keep the controls open. To adjust a range, click a selected icon or hold a block in the palette. For Titanium Conveyor, drag the two handles or enter 20 and 30. Click **=** for exactly 20.

![Click a selected icon to edit its range. The X in the quantity controls removes that filter.](quick/en/range.png)

## Batch actions

**1. Filter, then click Batch.** Gold borders mark selected cards. All matches start selected, including those offscreen.

![Left-click a tag to include it or right-click to exclude it. Open Batch at the top right.](quick/en/batch.png)

**2. Click or drag across thumbnails.** Start on a selected card to deselect, or an unselected one to select. Press Esc or click Batch again to exit.

![Dragging across the first three leaves 12 selected. Toggle all at the top of the menu or choose an action below.](quick/en/sweep.png)

**3. Configure the action.** In Edit tags, click **×** to remove a tag from the selection or **+** to add it wherever missing.

![Change the tags, then click Preview.](quick/en/tags.png)

Rotation uses the first core, vault or container. Choosing a long side allows mirroring when needed. Erase lets you pick multiple block types and skips layouts that would become empty.

![Choose a storage corner and long side on the left. Pick block types to erase on the right.](quick/en/batch-tools.png)

**4. Review affected schematics.** Rename files shows old and new paths together and numbers conflicting names. Other actions let you switch between Before and After. Filtering the preview only changes what you see.

![Check the count and compare versions. Accept opens a final confirmation with the action and count.](quick/en/batch-preview.png)

Click **Accept**, then confirm to write. Press **Ctrl+Z** in the browser to undo the whole batch. Tag-only edits in single-schematic details still save immediately and cannot be undone.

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

Gold **Rendering…** indicates work in progress. A gray crossed-out eye means no preview is available. Supported drawings show a still on the card. Open cards marked **GIF** to see the animation in details. Click **▶** to refresh the still after editing code or links.

## Clipboard preview

**1. Copy a schematic code.** In Schematics, click the clipboard or press **Ctrl+V** outside a text field.

![The clipboard button is immediately left of the plus at the top right.](quick/en/paste.png)

**2. Edit in Details.** Click the magnifying glass to check for duplicates. Only saving adds the schematic to your library. **Copy code** copies the entire layout, including unsaved changes.

![Save, Compare and Copy code in the clipboard draft.](quick/en/clipboard.png)

## Find duplicates

**1. Main menu → Database → Find duplicates.** Check what to ignore and click **Compare**. Exact matches depend on your rules.

![Set Processors to Full to compare code. Set Max extra to 0 for exact matches only, or raise it for near matches. Archive left and Archive right act immediately.](quick/en/compare.png)

Both tabs show pairs with fewer ignored differences first. The **gray crossed-out eye** counts ignored block and configuration differences and disappears at zero. Gold **`+N`** counts extra blocks. Groups use the first pair shown.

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

Under **Settings → Too Many Schem**, count badge opacity defaults to 80% and changes immediately. Restart to apply feature toggles. Turn off **Archive and operation history** to restore the game’s normal Delete action in the library.
