# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## 0.0.2

### Added

- Energized texture, model, and crafting recipe for Plug Slate (`plug_slate`).
- Stratified Truth Crystal ruin chest drops by dimension/tier and added clickable Tianwen (`hex_ponder`) prerequisite guide links to `OpCheck` across all 18 built-in riddles.
- Exploration and progression advancements for Desert/End Ruined Circles, Amethyst Pen, Wireless Media Wave, Media Pool, and Vindicator's Ambit Directrix.
- NBT preservation (`copy_nbt`) when breaking `media_pool`, `multi_directrix_p`, and `ambit_anchor`, plus actionbar feedback and duplicate-order warnings on `ambit_anchor`.
- Pure-JVM unit tests for `AmbitPolygonShape`.

### Fixed

- Isolated Forge client-only renderer/tint/reload-listener registrations under `Dist.CLIENT` and declared `ioticblocks` in `fabric.mod.json` and `mods.toml`.
- Replaced `PatternIotaMixin` with MieLib `CastingVMHook` (`SandboxCastingVMWorker`) to remove global double `precheckAction` overhead and guard both `TestCastingEnv` and `PonderCastEnv`.
- Fixed `PlugSlateBlock` crease-axis `many_exits` bug, `ImpetusBranchMixin` broken-impetus cleanup (`@At("RETURN")`), `MergeBuffer` barrier flush for `MultiDirectrixPBlock` and multi-exit nodes, `WaveRepeater` IoticBlocks registration, `WirelessWaveNetwork` BE ownership checks, and `MediaPool` unlimited-impetus handling.
- Fixed `EyeOfTracking` / `EyeOfWaypoint` unbounded flight lifetime, `OpLocate` mishap argument index, Truth Crystal mishap-ignoring verification and hopper filtering, `get_truth_crystal` advancement item predicate, config categories and LAN sync, missing `mineable/pickaxe` tags, and foreign third-party blocks/items in structure NBTs.

## 0.0.1

### Added

- Initial version.
- Migrated and upgraded HexGuide's player notes & Amethyst Pen system:
  - Server-side `NoteLibrary` (`SavedData`), `NoteIota`, `ItemAmethystPen`, `ItemNoteScrap` (with paper-per-page transcription and non-consumptive preview/import), and `note/list`, `note/get`, `note/import`, `note/delete` Hex actions.
  - Dynamic Patchouli `thehexbook` entry injection (`BookContentsBuilderMixin` / `BookEntryMixin`) with per-page fault isolation and macro sanitization.
  - Texture-driven open-book GUI skin engine (`gui_skins/*.json` with `"extends"` inheritance + `512x256` `textures/gui/notes/atlas.png`) powering `NoteLibraryScreen`, `NoteEditorScreen` (visual left-page `NotePageCanvas` for 11 page types, native `GuiSpellcasting` pattern drawing pad via `PatternDrawModal`, visual pickers/modals, Patchouli text formatting toolbar & capacity guides, async save/discard guards), and `NoteScrapPreviewScreen`.
  - Client-local JSON export/import (`/abwnotes export | import | open` and library UI buttons).
- Replaced Tianwen's `world_3d` stage with the 2D side-view stage (`world_2d` / `World2DStageRenderer` + `PaperDollRenderer`), featuring Q-style player-skin & entity paper-dolls, linked left stack panel (`TianwenStageRenderer.shouldShowLeftPanel`), corner mini hex-pattern overlay, updated `tools/tianwen_editor.html` visual grid composer, and two showcase scenes (`basics/raycast_sideview` and `spells/safe_explosion_sideview`).
