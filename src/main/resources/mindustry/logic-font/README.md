# Mindustry logic-font resources

`glyphs/` and `metrics.properties` contain the 16 px logic font used by Mindustry
v8 Build 160.7. They were exported from the official `Anuken/Mindustry`
`v160.7` release (commit `17012d6`) with Arc's FreeType generator. The embedded
`fonts/logic.ttf` SHA-256 is
`527d2a443ce051f93f7e77b855609722b8cb220a9f104b4aa037be5c90b71324`.

The character set is copied from `Fonts.loadFonts()` in that release. The atlas
stores each visible glyph at its original pixel dimensions, with its native
`xoffset` and `yoffset`; the NUL glyph is present in the metrics as invisible.
`advance` is Mindustry DrawI's integer cast of `spaceXadvance`, applied once per
printed character. `lineHeight` is the integer cast of FreeType `lineHeight`,
and `baseline` is `capHeight + ascent`.

These glyphs use ProggyClean by Tristan Grimmer. See the bundled
[MIT license](../../../../../licenses/ProggyClean-MIT.txt).
