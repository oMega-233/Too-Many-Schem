# Third-party notices

Schematic Library is an independent client mod for [Mindustry](https://github.com/Anuken/Mindustry).

## Distributed in the mod

- **Mindustry** by Anuken and contributors. [GNU GPL v3](LICENSE).
  The block catalog, icon mapping and 540 UI regions were exported from
  [revision b76147e](https://github.com/Anuken/Mindustry/tree/b76147ec5030c5458b19678f387724f3d1c18ba4).
  The catalog includes additional comparison classifications.
  The editor adapts placement and input behavior for a detached schematic.
  The game and Arc classes are supplied by the player's installation.
- **[ProggyClean](https://github.com/bluescan/proggyfonts)** by Tristan Grimmer.
  [MIT license](licenses/ProggyClean-MIT.txt). The mod includes rasterized glyphs
  and metrics from the logic font in Mindustry v160.7.
  [Export details](src/main/resources/mindustry/logic-font/README.md).
- **[Gson 2.13.1](https://github.com/google/gson/tree/gson-parent-2.13.1)**
  by Google and contributors. [Apache License 2.0](licenses/Apache-2.0.txt).
  Its classes are relocated under `io.github.schematiclibrary.internal`
  to avoid conflicts with other mods.

## Repository and build

- The screenshots show the Mindustry 160.9 desktop client with synthetic examples.
- The [Gradle wrapper](https://github.com/gradle/gradle/tree/v8.14.3) is distributed
  under the [Apache License 2.0](licenses/Apache-2.0.txt). See the Gradle NOTICE in
  the repository. Gradle and its ASM libraries are build tools.
- [JUnit Jupiter](https://junit.org/) is used only by the tests.
