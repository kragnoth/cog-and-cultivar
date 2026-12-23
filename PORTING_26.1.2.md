# Cog & Cultivar on 26.1.2 (branch `mc26.1.2`)

Ported from `main` (1.21.1, Create 6.0.10) with creating-minamalism's modkit (`convert`, `resfix`, rules), then by hand.
The Create side is **Slagworks**: `compat/create`, the machines, goggles, Ponder and recipes use `com.kragnoth.slagworks`
classes and the `slagworks` namespace, and `slagworks` is the required mod. It is built from a checkout next to this one
(`slagworks_dir` in gradle.properties, default `../slagworks`). No Registrate anywhere. Minecraft 26.1.2, NeoForge
26.1.2.130, Java 25.

## Two jars: Slagworks and Create

The same sources also build for **Create** on 26.1.2 (Creating Minimalism, 6.0.11 or later):

| Command | Jar |
|---|---|
| `./gradlew build` | `build/libs/cultivar-slagworks-26.1.2-<version>.jar` |
| `./gradlew build -Pindustry=create` | `build/create/libs/cultivar-create-26.1.2-<version>.jar` |

Write everything against Slagworks. For Create, `build.gradle` copies the sources with the package, mod id and the block ids in
the Ponder structures swapped, and compiles them against the jar named by `create_jar`. `runGameTestServer` and `runClient` take
`-Pindustry=create` too. A pack needs exactly one of the two jars; both are the mod `cultivar`, with the same ids.

## Switched off (1.21.1 code kept in `src/disabled/java`, not compiled)

| Feature | Why | Back on when |
|---|---|---|
| `SceneShooter` (dev screenshot harness) | dev tool, needs the new world-creation API | wanted again |
| Farmer's Delight and add-ons in the dev run | none has a 26.1.2 build on Modrinth yet (2026-12-21) | they do; their Cultivar data is still in, behind its load conditions |

Display Link sources, stress lines on Assayer tooltips and the Chromatic Assayer's recipe are on since 2026-12-21; they
need Slagworks' `main`. Chromatic compound has no survival recipe in
Create 6, so a pack has to add one.

## Changed

- **Storage** is NeoForge's transfer API (`core/transfer`): `SlotInventory` (machine slots, with the old stack-based calls
  for the machine's own logic), `AutomationView` (which slots pipes may fill or empty), `WaterTank`. The Seed Vault's
  `VaultHandler` keeps moves pending until the outermost transaction commits, so slots stay put while a pipe tries things.
- **Saving** uses `ValueInput` / `ValueOutput`. 1.21.1 worlds are not migrated (inventories, tanks and the vault stash
  have a new format).
- **Removal**: machines drop their contents from `destroy()`, the vault from `preRemoveSideEffects`.
- **Rendering**: crops and bed soil are still baked into the chunk (`CropBakedModel`, `PlanterBedBakedModel` are NeoForge
  `DelegateBlockStateModel`s); Assayer, beds and vault labels use extract -> render state -> submit.
- **Item models**: `assets/cultivar/items/*.json`; the seed tint is the `cultivar:seed` tint source, the spade's sprout
  and the satchel's dial are `has_component` conditions.
- **Sounds**: Slagworks lacks Create's spouting sound; the Sprinkler uses a vanilla splash, the Assayer
  Slagworks' `confirm`.
- **Art**: `block/assayer/brass_side` (`tools/art/gen_brass_side.py`) stands in for Create's crafter side texture.
  `tools/art/gen_assayer.py` still reads a 1.21.1 Create jar.
- **Game tests**: 26.1 reads tests from data. Mark a method `@CultivarTest`, list its class in `GameTests`, then run
  `python3 tools/data/gen_game_tests.py`. `/test cultivar` still works in a normal game.
- CI is manual only on this branch: it would need read access to the private Slagworks repo.

## Traps the tools didn't catch

- `getMaxBuildHeight()` -> `getMaxY()` is off by one (`getMaxY` is the last block, not one past it).
- Advancement `background` is now `minecraft:block/x`, not `minecraft:textures/block/x.png`.
- `BLOCKS.register(name, () -> new X(props))` compiles but crashes: use `registerBlock` / `registerItem` (they set the id).
- GUI text colours need an alpha (`0xFF404040`); without one the text is invisible.

## Ponder blocks (Catnip workaround)

Catnip 1.0.52+mc26.1.2 bakes Ponder's blocks without passing the level and position to their models, and without block
tints, so trellises and beds looked empty in scenes and grass was grey. `mixin/client/PonderBlockModelsMixin` fixes both
(for every mod's scenes). It has `require = 0`; when Catnip fixes this upstream, delete it.
