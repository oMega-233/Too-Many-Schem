# Too Many Schem

**[中文说明](README.zh-CN.md) · [中文操作速查](docs/guide.zh-CN.md) · [Illustrated quick reference](docs/guide.md)**

Browse, edit and organize Mindustry schematics without leaving the game.
Open a schematic, change a sorter or a processor, and save a copy without finding space on a map.

**Mindustry 160.9 · Desktop and Android 8+ · English and Simplified Chinese**

By **oMega**

![Schematic details with an editable layout, two bridge links and the build palette](screenshots/editor.png)

## Install

Download **too-many-schem.jar** from the [releases page](https://github.com/oMega-233/Too-Many-Schem/releases).
In Mindustry, open **Mods → Import Mod → Import File**, select the JAR and restart the game.
Version 1.1 uses the same JAR on desktop and Android 8+. Servers and other players do not need it.
iOS is unsupported.

## Android controls

Open **Schematics** on the main menu. Tap the lower-right filter button, then tap a block
to cycle through include, exclude and clear. Hold a block to set its range.
In details, pinch to zoom and hold then drag to build a line. Tap **✓** to apply the plan
to the draft, then save. [Touch controls](docs/guide.md#android-controls)

Use landscape for duplicate checks and merges. Pick a ZIP as the incoming library.
The target is always this game's schematic library.

## Desktop controls

Open **Schematics** as usual. Search by name, description or tag. Enable **Messages**
or **Mlog** to look inside message blocks or processor code.
Left-click a block to require it or right-click to exclude it. Hold the left button or
click its selected icon to adjust the count above the palette.
Hold right-click on a tag or block to hide matching schematics by default.
Click the red frame to reveal them until you reopen or reset the library.
Click the pencil and drag tags to reorder them.

![Schematic browser with tags, search scopes, batch actions and block filters](screenshots/browser.png)

Click **Batch** to select every matching schematic. Gold borders mark selected cards.
Click or drag across cards to adjust the selection. Edit tags, rotate core layouts, rename files to match
titles or erase block types. Preview the changes, accept and confirm. **Ctrl+Z**
undoes the whole batch in the browser.

Supported logic displays show a preview in the browser. Open details to view
animated drawings. Previews use a limited evaluator and can miss drawings that
depend on a running world.

## Edit in details

Open the info button on a card. Place or remove blocks, edit messages and processor
text, change links, or rotate and mirror a selection. The layout stays paused.
No map, resources or live buildings are involved.

- **Ctrl+Z / Ctrl+Y** undo or redo a draft change.
- **Ctrl+S** saves changes. **Ctrl+Shift+S** saves a copy.
- Single-schematic tag changes save immediately without an undo step.
- If a block or content mapping cannot be resolved safely, the schematic opens read-only.

## Compare and recover

On the main menu, open **Database** on desktop or **Schematics** on Android.

| Action | What to expect |
| --- | --- |
| Find duplicates | Review exact matches and layouts with extra blocks side by side. Pairs with fewer ignored differences appear first. The crossed-out eye counts ignored differences. Gold `+N` counts extra blocks. |
| Merge libraries | Choose which copies to keep, preview additions, exclusions and archives, then confirm the merge. The incoming folder or ZIP stays unchanged. |
| Operation history | Restore archived files and undo supported saves, batch changes and merges across restarts. |

Choose features under **Settings → Too Many Schem** and restart to apply.

## Build and contribute

Use a **JDK 21** installation. Run `./gradlew build` on Linux or macOS,
or `gradlew.bat build` on Windows. The desktop build is
`build/libs/too-many-schem.jar`.

The build verifies the official [160.9 API download](https://github.com/Anuken/Mindustry/releases/tag/v160.9)
and runs unit tests and a packaged-JAR smoke test. The game is never bundled.
To supply a local game JAR, run `./gradlew build -PgameJar=/path/to/desktop.jar`.

For the **universal release**, install SDK platform 26 and set `ANDROID_HOME`, or pass
`-PandroidJar=/path/to/platforms/android-26/android.jar`. Run `./gradlew build androidMod`.
The extra `build/libs/too-many-schem-dexed.jar` contains both desktop classes and DEX.
The build checks DEX references against API 26. Releases publish this file as `too-many-schem.jar`.
See the [Android touch tests](scripts/android/README.md) for emulator setup.

Issues and pull requests are welcome in English or Chinese. Please include a small
reproduction and avoid sharing private schematics, local paths or unedited logs.
For code changes, include a regression test where practical. For UI changes, show the
result in game and mention the UI scale.

To read both guides offline, install [Python-Markdown](https://python-markdown.github.io/) 3.x and run
`python3 scripts/build-guide.py` with Python 3.10 or later. Open `build/too-many-schem-guide.html`
in a browser. All screenshots are embedded.

## License

Original code is licensed under [GPL-3.0-only](LICENSE).
See [third-party notices](THIRD_PARTY.md) for Mindustry, font and dependency credits.
