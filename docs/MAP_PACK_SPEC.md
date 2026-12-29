# Wayfarer Atlas — Map Pack Specification

All adventure-map data lives outside the JAR under `config/wayfarer_atlas/` (global) or `<world>/wayfarer_atlas/` (per-world override, higher priority).

## Directory Layout

```text
config/wayfarer_atlas/
├── client.json                 # Auto-generated client preferences
├── server.json                 # Auto-generated server & multiplayer sync settings
├── legend_layers.json          # Auto-generated Legend & Map Layers Studio state
├── cinematic.json              # Unlock cinematic timing, beam/camera parameters & banner template
├── icons/
│   └── *.png                   # Custom PNG emblems referenced by iconKey (filename without .png)
├── regions/
│   └── *.json                  # Static region polygons, holes, PNG masks & trigger expressions
├── interceptors/
│   └── *.json                  # Declarative server datapack function interceptors
├── pins/
│   └── *.json                  # Data-driven spoiler-safe POI layers & pins
└── codex/
    ├── lore_index.json         # Regions + books & holotext trigger boxes
    ├── collectibles_catalog.json
    ├── advancements_catalog.json
    ├── locations_catalog.json
    ├── deities_catalog.json    # Pantheon / faction devotion entries & offerings
    └── waypoints_catalog.json  # Fast-travel towers / waystones & milestone floors
```

## Dynamic Expression Engine (`TriggerExpressionEngine`)

Usable in `regions/*.json` (`trigger.expr`), `interceptors/*.json` (`conditionExpr`), and `pins/*.json` (`unlockExpr`):

- Operators: `&&`, `||`, `!`, `==`, `!=`, `<`, `<=`, `>`, `>=`, `+`, `-`, `*`, `/`, `%`, `()`
- Built-in Functions:
  - `score(holder, objective)` — Server scoreboard value
  - `advancement(id)` — Vanilla/datapack advancement completion
  - `region_unlocked(regionId)` — Whether a region is already unlocked
  - `in_region(regionId)` — Whether the player is currently inside a region
  - `near(x, y, z, radius)` — Distance check to world coordinates
  - `dimension()` — Current dimension ID string
  - `has_tag(tag)` — Player scoreboard tag check
  - `codex_has_lore(id)`, `codex_has_collectible(id)`, `codex_has_achievement(id)`
  - `codex_deity_level(deityId)`, `codex_waypoints_count()`, `codex_lore_count()`, `codex_collectible_count()`

## Declarative Function Interceptors (`interceptors/*.json`)

```json
{
  "interceptors": [
    {
      "id": "my_tower_first_warp",
      "matchFunction": "mymap:warp_from/{key}",
      "conditionExpr": "score('{key}', 'towers') == 0",
      "cancelOriginal": true,
      "runInstead": "mymap:unlock/{key}",
      "fallbackScoreObjective": "towers",
      "forceLoadDimension": "minecraft:overworld",
      "forceLoadChunkBoxes": [[100, -10, 105, -5]],
      "regionMap": { "tower_a": "region_a" },
      "anchorOverrides": { "tower_a": [120, 80, -45] },
      "fallbackPlayerRegion": true,
      "skipIfRegionUnlocked": true,
      "unlockRegion": true,
      "playCinematic": true,
      "actionbarMessage": "✦ Activated: {region}",
      "chatMessage": "✦ Region '{region}' revealed! Interact again to fast-travel."
    }
  ]
}
```
