# Cog & Cultivar

> `main` is the Minecraft 26.1.2 version, see `PORTING_26.1.2.md`. The 1.21.1 version is on the branch `1.21.1`.

A NeoForge 26.1.2 crop-genetics and breeding mod for steampunk/dieselpunk worlds, with deep Create 6 integration. A clean-room reimplementation inspired by AgriCraft's mechanics.

- Design spec: [`docs/design-spec.md`](docs/design-spec.md)
- Palette: [`docs/palette_swatches.png`](docs/palette_swatches.png)

| | |
|---|---|
| Mod id | `cultivar` |
| Minecraft | 26.1.2 |
| NeoForge | 26.1.2.130 |
| Create | Create Reforged 6.0.11 or later |
| Java | 25 |

## For pack makers

Every plant, soil and mutation is datapack JSON. `/cultivar export` dumps every crop in your pack and ships a
scaffold script that drafts plants and mutations for you. See [docs/PACKMAKERS.md](docs/PACKMAKERS.md).

## Art styles

The default textures are kitbashed from vanilla Minecraft. An Excalibur-style set (kitbashed from the Excalibur
resource pack, used with the author's permission) ships inside the jar as a built-in resource pack: turn on
**Cog & Cultivar: Excalibur Style** in Options → Resource Packs, above Excalibur.

Both sets are built by one script from the same designs (`tools/art/gen_*.py`):

```fish
python3 tools/art/build_art.py --excalibur ~/path/to/excalibur/assets/minecraft/textures
```

It defaults to the vanilla 1.21.1 client jar in the Gradle cache (`--vanilla <jar>` to override) and rewrites
`assets/cultivar/textures` (vanilla style) and `resourcepacks/excalibur_style` (only the textures that differ).
Excalibur-derived art (everything under `resourcepacks/excalibur_style`) is not covered by the MIT license.

## Building

Needs the Create Reforged jar: build it in a `create-reforged` checkout beside this one, or pass `-Pcreate_jar=<jar or folder>`.

```fish
./gradlew build          # jar in build/libs/
./gradlew runClient      # dev client
./gradlew runData        # datagen into src/generated/resources
```

**Author:** Kragnoth
