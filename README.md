# Wayfarer Atlas

**Wayfarer Atlas** (`wayfarer_atlas`) is a map-agnostic, map-mod-decoupled RPG Exploration, Region Reveal, Legend Layer Studio, World Unlock Cinematic, and Chronicle Codex engine for **Minecraft 1.20.1 (Fabric)**.

## Key Features

1. **Map-Mod Decoupled Architecture (`MapBackend` SPI)**
   - Core engine, Chronicle Codex, Star-Map, Declarative Interceptors, Lore Radar, Villager Reroll, and World Unlock Cinematic run cleanly with **zero hard dependency on any map mod**.
   - Includes a self-contained optional **Diorama 0.16+** adapter (`dev.wayfareratlas.backend.diorama.*`) loaded conditionally via `WayfarerMixinPlugin` only when Diorama is installed:
     - Custom exploration radius (circular/square), tiered VRAM LOD pinning (`LOD 2..11`), optional hardware DXT5/S3TC texture compression, automatic hardware safety guard & 1-click Auto-Tune.
     - Multi-threaded radial urgent baking + instant O(1) prebaked tile merge + block-level Hermite smoothstep region border feathering & frontier mist veil.
     - 3D terrain-hugging Dwell Heatmap + Legend & Map Layers Studio (visibility, Z-order, custom folders, category reassignment).
     - 1-click **"Locate on Map"** (`Shift + Right-Click` in Codex) jumping straight to any discovered waypoint/collectible.
2. **100% Data-Driven RPG Map Pack Engine**
   - Zero map-specific data is hardcoded inside the mod JAR. Swap between different RPG/adventure maps purely by replacing files in `config/wayfarer_atlas/` (or per-world `<world>/wayfarer_atlas/`):
     - `regions/*.json` — Static regions (multi-polygons, holes, PNG masks, dynamic trigger expressions).
     - `interceptors/*.json` — Declarative server datapack function interception (conditions, chunk force-loading, replacement functions, region reveals & cinematics).
     - `pins/*.json` — Spoiler-safe custom POI/pin layers with `unlockExpr` expressions.
     - `icons/*.png` — Dynamically loaded custom PNG map emblems (no resource pack required).
     - `cinematic.json` — Customizable light beam, orbital camera sweep, shockwave ring & banner template.
     - `codex/*.json` — 6 data-driven catalogs (`lore_index`, `collectibles_catalog`, `advancements_catalog`, `locations_catalog`, `deities_catalog`, `waypoints_catalog`).
3. **Chronicle Codex & RPG Utilities (Dual-Side Authoritative)**
   - Celestial Star-Map achievement viewer, spoiler-safe Lore Library (books & spatial holotext triggers), Collectibles tracker, Pantheon Devotion tracker, Waypoint Overview, terrain-hugging particle navigation, proximity Lore Radar, and NPC-protected Villager Trade Reroller.
   - Built-in expression functions bridge Codex & Region triggers (`codex_has_lore`, `codex_has_collectible`, `codex_has_achievement`, `codex_deity_level`, `codex_waypoints_count`, `score`, `advancement`, `region_unlocked`, etc.).

## Quick Start: Installing an External Map Pack

Copy the contents of [`docs/presets/example_rpg_pack/`](docs/presets/example_rpg_pack/) into either:
- Global: `<minecraft>/config/wayfarer_atlas/`
- Per-World Override: `<world_save>/wayfarer_atlas/`

Reload live in-game without restarting:
- Server/Common: `/wayfarer_server reload`
- Client Map Pack: `/wayfarer pack reload`

See [`docs/MAP_PACK_SPEC.md`](docs/MAP_PACK_SPEC.md) for the complete JSON schema reference.
