# Pack-maker guide: adding crops and mutations

Cog & Cultivar is data-driven: every plant, soil, mutation, weed, fertilizer, soil conditioner and crop influence is a datapack
JSON file. The mod ships two tools so you don't have to write those by hand from scratch.

## 1. Export what's in your pack

In game, as an operator (works on dedicated servers too):

```
/cultivar export            # 200 loot rolls per crop
/cultivar export 1000       # more rolls = more accurate yield ranges
```

This writes `cultivar_export/` in the server folder (or the game folder in singleplayer):

- `crops.json`: every crop-like block from every mod. For each one it records the seed item and max age, the soils it
  accepts (tested with the block's own placement rule), and yields sampled from its loot table at full growth. Stems
  report their fruit. It also says whether an existing Cultivar plant already covers it. The file includes the
  current Cultivar plants, mutations and soils too.
- `cultivar_scaffold.py`: the scaffold script that matches this mod version (Python 3.9+, no packages needed).

## 2. Scaffold a datapack

```fish
cd cultivar_export
python3 cultivar_scaffold.py scaffold crops.json \
    --assets ~/.minecraft/resourcepacks/MyPack.zip \
    --assets ~/.minecraft/mods \
    --assets ~/.minecraft/versions/1.21.1/1.21.1.jar
```

This writes `cultivar_scaffold/`, a complete datapack containing:

- `data/<mod>/cultivar/plant/<crop>.json` for every crop Cultivar doesn't cover yet:
  - **Stages, seeds and products** come from the export.
  - **Growth requirements** use a preset picked from the soils the crop accepts (farmland, nether, dark, arid or
    wild).
  - **Render textures** are read from the crop's blockstate and models in the `--assets` sources. These are searched
    in the order you pass them, so list resource packs first. Crops whose vanilla model isn't a crop shape are
    flagged; give them a `render.models` entry (see `assets/cultivar/models/crop/` in the mod jar for examples).
- `mutation_plan.csv` with one row per new plant.

Useful flags: `--mod farmersdelight` (only one mod, repeatable), `--include-covered`, `--overwrite-plan`.

## 3. Design the tree

Open `mutation_plan.csv` in any spreadsheet and fill in `parent_a`, `parent_b` and `chance` for each child.
Habitat columns are optional:

| Column | Values |
|---|---|
| `light_min` / `light_max` | 0 to 15 |
| `humidity` | arid, dry, damp, wet, watery, flooded |
| `acidity` | highly_acidic, acidic, slightly_acidic, neutral, slightly_alkaline, alkaline, highly_alkaline |
| `nutrients` | none, very_low, low, medium, high, very_high |
| `comparison` | equal (default), at_least, at_most (applies to humidity/acidity/nutrients) |

The same parent pair may produce different children in different habitats (a "fork"). Add a row per child and
give each its own habitat. For a second route to the same child, add a `variant` column with a short suffix.

Then build the JSON:

```fish
python3 cultivar_scaffold.py mutations cultivar_scaffold/mutation_plan.csv
```

## 4. Check it

```fish
python3 cultivar_scaffold.py check crops.json --pack cultivar_scaffold
```

The check reports:

- mutations that name unknown plants
- crosses that can't be bred on plain trellises at base stats (warning only): the parents and the grafting frame
  sit side by side and share light, so a dark-only and a bright-only parent never work together. Each plant has
  its own soil, which heat, water and a Bell Cloche can shift
- forks where a child has no habitat conditions
- the roots of your tree (plants players must find rather than breed)
- crops that still have no plant

## Optional mods

Generated plant and mutation files for modded crops carry `neoforge:conditions` (`neoforge:mod_loaded`), so one
datapack works whether or not those mods are installed. Cog & Cultivar's own Farmer's Delight data does the same.

## 5. Install

Copy `cultivar_scaffold/` into `<world>/datapacks/` (or a global-datapack mod's folder). With KubeJS, copy the
contents of `cultivar_scaffold/data/` into `kubejs/data/` instead; that loads for every world and needs no
`pack.mcmeta`.

Then leave and rejoin the world (or restart the server). Plants, mutations, soils, weeds, fertilizers and soil conditioners are
datapack registries, which Minecraft reads when a world loads; `/reload` does not refresh them.
Everything is plain JSON, so keep editing it by hand from here. Field reference: `docs/design-spec.md` §2 and the
shipped files under `data/minecraft/cultivar/` in the mod jar.

## Soil conditioners

Any item can amend soil. Add `data/<ns>/cultivar/soil_conditioner/<id>.json`:

```json
{ "items": "#c:dusts/ash", "acidity": -1, "humidity": -1 }
```

`acidity` (+ is alkaline), `nutrients` (+ is richer) and `humidity` (+ is wetter) are steps per use, -3 to 3. Each
property's total on a block is capped by the server config `soil.conditionerMaxSteps` (default 2). JEI lists the
item's effect and counts soils it can bring into range on each plant's Growing page.

## Tips

- **Habitat conditions** on mutations use tolerance 0, so a high Strength stat never widens them. Players have to
  build the habitat.
- **Farmland** reads its own moisture: moist farmland is its base humidity (wet) even right beside water, dry
  farmland one step drier. Water beside other soils counts as below.
- **JEI's Growing page** shows every plant's requirements and which soils fit, as-is or with water/cloche/heat,
  worked out from your data. Plants with a seed item always show; breed-only plants once the player knows them.
- **Water** beside a soil block makes it one humidity step wetter, a Bell Cloche one more, and a lit heat source
  beside or under it one step drier (add blocks to `#cultivar:soil_heaters`). Steps add up. With no water or heat,
  dry farmland reads one step drier. Mud is flooded; coarse dirt is dry.
- **Resource crops** are ordinary plants: copy one of `data/cultivar/cultivar/plant/ferrous_bloom.json`, point its product
  at your metal's crushed ore (or nugget) and add a mutation. Give it a `chance` below 1 to keep yields modest.
- **Metals and gems need natural growth:** products in the item tag `#cultivar:natural_growth_only` (diamonds, emeralds,
  ingots, nuggets, raw and crushed ores) drop only for the share of a growth the plant did itself. Stages from bone meal,
  seed meal, a Trial Bed, a cutting's head start, or a second sprinkler on the same crop don't count. Breeding, seeds and
  every other product stay as fast as you can make them. Add your own valuable products to the tag, or set
  `growth.fertilizedOres = true` to switch the rule off.
- **Knowledge** belongs to each player and is filled from Botanical Ledgers. JEI's Crossbreeding category
  shows a cross once the player knows both parents (`genetics.showReachableCrosses`; off = the child too). Op commands, handy for testing or quest rewards:
  `/cultivar knowledge grant <players> all|<plant>`, `/cultivar knowledge revoke <players> all|<plant>`,
  `/cultivar knowledge list <player>`. Set `genetics.revealAllMutations = true` in `cultivar-server.toml` to show
  every cross in JEI and the Ledger.
- **Preferences or needs:** add `"slows": true` to a soil requirement (humidity, acidity, nutrients) and a plant still
  grows where it isn't met, at `growth.wrongSoilSpeed` (default 0.5). Without it the plant won't grow there at all.
  The vanilla and Delight crops use preferences; the mod's own crops have hard needs.
- **Lucky weeds** (`data/<ns>/cultivar/weed/*.json`) turn up beside crops and on empty trellises, on farmland too. They
  are meant to be rare and worth finding: `spawn_chance` is per random tick (the shipped ones use 0.0005) and
  `rake_products` is what picking a ripe one gives. An optional `habitat` list of growth conditions limits where one
  turns up. `lethal` and `aggressive` weeds still set crops back or spread; none of the shipped ones do.
  Server config: `growth.weedsEnabled`, `growth.weedChance` (1 = as shipped), `planter_bed.weedMultiplier` (0 = none).
- **Seeds from harvests:** with `genetics.handHarvestSeeds` on (the default), a harvest by hand rolls for seeds
  `handSeedRolls` times (3, like vanilla wheat). Each roll succeeds with `seedChance` at Strength 3 (0.5714, vanilla's)
  and rises to certain at Strength 10. Deployers with a Seed Satchel and Planter Beds roll `machineSeedRolls` times (1).
- **Planter Bed stat limit:** `planter_bed.breedMaxStat` (8) is as high as breeding on beds can raise a stat. Higher stats
  bred on grafting frames are kept and copied. 10 removes the limit.
- **Grafting frames:** `frameWaitsForParents` (a frame with one ripe parent waits for a second that is still growing),
  `takeSeedlings` (right-click a seedling for its seed; the frame stays) and `knownParentsKnownChild` (offspring of assayed
  parents show their stats, new species excepted) are all on by default. So is `swapBetterSeeds`: right-click a crop on a
  trellis with a better seed of its species to replace it.
- **Stat drops:** `maxStatDrop` (1) is how far below the weaker parent a child's stat can fall. 10 lets hidden low values
  surface in full. `assayShowsHidden` (on) lets assayed seeds show those hidden values.
- **Breed-mode speed:** `planter_bed.breedSpeedCurve` (0.5) sets how much RPM above 32 speeds up Planter Beds in Breed
  mode. 1 gives the full speed; the other modes always get it.
- **Advancements and quests** can use the `cultivar:learned_plant` trigger: optional `plant` (that species was
  learned), `bred: true` (any bred species), `complete: true` (every species known).
- **Seed colours** are automatic: each species' seed is tinted from its first product's sprite. Set
  `"seed_color": "#RRGGBB"` on a plant to choose it yourself.
- **Overriding art:** a resource pack can re-skin any crop by overriding the textures it names, or the
  `cultivar:crop/...` model.
