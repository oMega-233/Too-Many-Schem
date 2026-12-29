# Schematic Library player guide

[简体中文](guide.zh-CN.md) · [Project home](../README.md) · 0.2 · Mindustry 160.9 desktop

**Try a quick edit.** Click **ⓘ** on a schematic card, click a sorter in the large preview and choose a different item. Press **Ctrl+Shift+S** to save a copy. You can do all of this without opening a map.

[Install](#install-and-open) · [Search](#search-and-place) · [Filters](#filter-by-block-and-size) · [Tags](#tag-a-batch) · [Edit](#edit-in-details) · [Logic](#links-and-logic-displays) · [Clipboard](#use-schematic-codes) · [Duplicates](#find-duplicates) · [Merge](#merge-two-libraries) · [Recovery](#undo-and-recover)

## Install and open

1. Download `schematic-library.jar` from the project's **Releases**. In Mindustry, open **Mods → Import Mod → Import File**, select the JAR and restart. Only your desktop client needs the mod. Mobile clients are unsupported.
2. Open **Database → Schematics** from the main menu or use the usual Schematics button in a match. Find duplicates, Merge libraries and Operation history are in the main menu under **Database**.
3. Under **Settings → Schematic Library**, toggle the browser, filters, display previews, editor, comparison tools, history, clipboard actions and save-name retry. Restart to apply changes. If the standalone Schematic Clipboard & Save Retry mod is enabled, it handles the last two features.

> Back up `schematics/` in your game data before your first bulk operation. Keep `schematic-library/` when updating so you retain recovery records. Keep the `_archive/` folder too if you have moved files there.

## Search and place

![The search bar and tags sit above the cards. Block filters are at bottom right.](screenshots/en/browser.png)

- Type a name, description or tag at the top left. Results update as you type. Check **Messages** to search message text or **Mlog** to search processor code. Try searching for `drawflush` with Mlog checked.
- Press **↓** in the search field to move to the cards, use the arrow keys to choose one and press **Enter**. Pressing **Enter** directly in the search field activates the first result.
- From the main menu, clicking a card opens details. In a match, clicking the card picks it up for placement. **Click ⓘ at the top left of a card to inspect or edit it during a match.**
- The funnel toggles the block palette, the eraser clears all filters, and refresh rereads your files. Click **+** on the top bar to start a blank schematic.

## Filter by block and size

Suppose you want layouts with **20 to 30 titanium conveyors**.

1. Search for “Titanium Conveyor” or `titanium-conveyor` in the lower-right palette. The planet tabs change the choices in the palette. Existing filters stay active.
2. **Hold the left mouse button** on the block. Set **At least** to 20 and **At most** to 30 using the fields or sliders. Both endpoints count. Use **=** for exactly the lower value or **∞** to remove the upper limit.
3. Check the condition at the top left and the result count. Here, 4 of 14 schematics match. Click **×** on a condition to remove just that filter.

![The titanium conveyor range is 20 to 30 and four schematics match.](screenshots/en/range.png)

| Goal | What to do |
| --- | --- |
| Require or exclude a block or tag | Left-click to require it, right-click to exclude it. A **red border** means excluded. Left-click an active condition to clear it. |
| Combine conditions | Left-click Production and right-click Unloader to require that tag and exclude unloaders. All conditions must hold. A multi-tile building counts once. |
| Fit an available space | Set maximum width and height. A 12×8 layout fits an 8×12 space by default. Toggle the rotation button to enforce the original orientation. The preview stays as drawn. |

## Tag a batch

Keep the filters above and click the **double-tag icon beside the pencil** in the tag row. **×4** in the title means four results are in scope. This includes cards off screen. The selection stays fixed until you close the window, even if you remove a tag you filtered on.

![The batch editor shows every distinct tag used by the four matching schematics.](screenshots/en/tags.png)

- The list combines **all tags** on these schematics. A tag may belong to just one of them.
- Click **+** to choose or create a tag and fill it in wherever missing. Click **×** beside a tag to remove it from the entire batch. Read-only and unreadable entries are skipped.
- Each addition or removal takes effect immediately. With history enabled, the undo arrow reverses the whole batch for that action.

**Single-schematic tags behave differently.** If tags are your only edit to a writable local MSCH in details, they save immediately without an exit prompt or an undo step. Save a copy first if you want to preserve the original tags.

## Edit in details

Click **ⓘ** and work directly on the large preview. The **Edit** button at the bottom changes details such as the name. Buildings do not produce or transport anything here, and processors cannot control buildings on a map.

![The editor has transform and save controls at top right, a build palette below, and arcs showing the two bridge links.](screenshots/en/editor.png)

| Goal | Default controls |
| --- | --- |
| Look around | With nothing selected, scroll to zoom and drag empty space to pan. Press **Home** to fit. Press **Esc** to restore hidden panels. |
| Build or remove | Pick a block at bottom right. Left-click to place or drag to build a line. Right-click first cancels an active tool. With no tool active, right-drag to remove an area. |
| Sample or rotate | Middle-click to pick a block. Scroll to rotate a held block. Hover a placed block, hold **R** and scroll to turn it. |
| Configure | Click a sorter or unloader to pick an item. Hover a message to read it, then click the block and its pencil to edit. |
| Copy a region | Hold **F** and move the pointer across the area. Release to carry a copy. Left-click to place repeatedly, right-click to cancel. To move the original, choose the selection's move button first. |
| Rotate or mirror | Use the top-right turn and mirror buttons. They transform the copy you are carrying, or the whole schematic when nothing is selected. |
| Combine layouts | **Ctrl+A** selects everything. **Ctrl+C** copies the selection or the whole layout if nothing is selected. Open another schematic, press **Ctrl+V** and left-click to place. |

Selection, sampling and rotation follow your game bindings. **Ctrl+Z / Ctrl+Y** undo or redo draft edits. **Ctrl+S** saves and **Ctrl+Shift+S** saves a copy. Reverting all changes lets you leave without a prompt. Missing blocks or unsafe content mappings can make a layout read-only.

## Links and logic displays

1. Click a bridge, power node, mass driver or processor, then click an eligible target within range to configure the link. Click empty space to leave link mode.
2. Hover a bridge to highlight its chain even with **Hide bridges** on. The chain button at the top right cycles through upstream tracing, downstream tracing and off.
3. Here the circle shows the micro processor's range. The yellow label `display1` identifies the screen referenced by the program. Click the **pencil** beside the processor to open its code.

![The selected processor highlights its range, pencil button and linked display.](screenshots/en/links.png)

Edit Mlog directly in the text area. Copy uses the selection, or the entire program if nothing is selected. Click the arrow beside **Find** for the next match. **OK** applies changes to the draft. Save the schematic when you return to details.

![The Mlog text editor has copy, paste, select all and find controls above the code.](screenshots/en/code.png)

Cards show stills for supported drawings. Open a card marked **GIF** to see animation in details. After editing code or links, click **▶** to render a fresh still. The preview evaluates a limited set of drawing operations. A program that depends on a map, units or live inputs may show nothing.

## Use schematic codes

![Clipboard preview offers Back, Compare and Save.](screenshots/en/clipboard.png)

- **Check before saving.** Copy a schematic code. In Schematics, click the clipboard at the top or press **Ctrl+V** outside a text field. Choose **Compare** to check the target library. The clipboard is on the left and saved matches are on the right. Choose **Save** to add the schematic.
- **Place immediately.** In a match, click the download arrow on the build bar to pick up a clipboard schematic. After selecting an area, the copy icon beside Save puts its code on the system clipboard.
- **Retry a name.** If the game asks to overwrite an existing name when saving a selection, choose Cancel or press Esc. Your previous text stays in the name field.

## Find duplicates

Open **Database → Find duplicates** and check the target at the top. It starts on the game library. Choosing a different folder here leaves your in-match placement library unchanged.

![Silicon and Silicon B have different block counts but match when power nodes are ignored.](screenshots/en/duplicates.png)

1. **Checked means ignored.** Silicon has 50 blocks. Silicon B adds one power node. Power transmission and storage are ignored by default, so the pair is an exact match. Uncheck **Power**, leave **Max extra** at 2 and open **Near** to see the difference.
2. Set **Max extra** to 0 for exact groups only. Values from 1 to 20 also find pairs where one layout contains the entire other layout plus up to that many participating buildings. Moving or replacing a block does not count as adding one.
3. Select a result. Use the **×2** dropdown by a name to switch group members. Drag or scroll to inspect both sides together. **Included only** hides buildings ignored by the rules. Choose **Skip** to set a result aside or **Next** to advance.

Look at **+1** in the result list and the red outline on the right. The line below the pair gives the block name and position.

![With Power unchecked, the extra node is outlined on the right and the pair appears under Near.](screenshots/en/near.png)

**Messages and Processors have independent settings.** **Skip** omits those blocks. **Blocks** keeps their positions and types while ignoring text, programs and processor links. **Full** compares their contents too. Choose **Full** for processors when reviewing logic schematics.

File names, facing on fixed blocks, power links and mass driver targets are always ignored. Rotations and mirror images align automatically. An exact match under your rules can still behave differently in play.

> **Archive left / Archive right** immediately archives that side. **Keep right for exact** asks for confirmation and covers every exact group, including results hidden by search. It keeps the chosen right member in the current group and the second member in each other group. Use a single-side archive for just one pair.

## Merge two libraries

Open **Database → Merge libraries**. The **Target** on the left receives files. The **Incoming** folder on the right stays read-only. Choose separate folders with neither inside the other. You can paste a folder path directly.

![One incoming Silicon Plus matches two originals. Additions opens the pending file list.](screenshots/en/merge.png)

1. The mod automatically skips schematics it can identify as identical. It presents remaining matches under your comparison rules. If you unchecked **Power** earlier, check it again to reproduce the matches shown here. Here, Silicon Plus matches two originals.
2. **Keep old** excludes the incoming file. **Keep new** schedules matching originals for archive when the merge runs. There can be more than one. **Keep exact originals** records a batch choice for undecided exact matches, including hidden results.
3. Open **Additions** and use the usual filters to check what will be added. **Exclude** only changes the plan. You can adjust rules, press **Ctrl+Z** to undo a choice or leave and confirm that you want to discard pending choices.
4. **Files change only after you click Merge and confirm.** Review the added, replaced and unresolved counts. **Unresolved conflicts keep both versions.** New files go into a subfolder of the target named after the incoming folder. The incoming files stay untouched.

## Undo and recover

Open **Database → Operation history → Recovery**. The top line identifies the next operation to undo. To recover just Silicon B in this example, click **Restore** on its row. Click ⓘ for paths and status. Choose another name or folder if the original location is occupied.

![Recovery groups records by date. A single archive has its own Restore button.](screenshots/en/history.png)

| Where you press Ctrl+Z | What it undoes |
| --- | --- |
| Schematic details | One draft edit |
| Merge review | The latest keep or exclude choice |
| Schematics, duplicate review or operation history | The latest recoverable file operation, including a save, batch tag change, archive or completed merge |

Focused text fields take priority. With history enabled, the trash button for a local schematic moves it to a sibling `_archive/` folder or appends `.archived`, depending on your archive setting. **Clear history** removes recovery records. Archived files and the permanent log remain.
