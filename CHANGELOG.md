# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## 0.0.5

### Added

- Hand-held pattern and iota import (`NoteHandIotaHelper`) for Player Notes: import pattern(s) from held items (offhand first; supports single PatternIota, ListIota of patterns, Focus, Spellbook, Scroll, Slate, and PackagedHex) via an icon button in both the manual pattern page and the hand-drawn pattern modal, plus tag-only held iota import on Iota Display pages.

### Fixed

- Reworked `PatternDrawModal` referencing Almightly Staff's `HexGridPanel` / `StaffDrawScreen`: added per-frame `driveDrag` fallback (fixing unreliable stroke dragging on Forge, embedded hosts, and click-toggle mode), adjustable grid size (`10..40` via `-`/`+` buttons and scroll wheel), right/middle-click pan with center reset, proper `graphics.flush()` and GL state restoration around `GuiSpellcasting.render`, 4-corner hex lattice coverage, automatic clearing of previous completed strokes on redraw, and ESC stroke-cancel before closing.
- Cleaned up note editor UI copy (changed "起笔序点" to "显示笔顺" / "Stroke Order", replaced "SNBT" button label with "粘贴" / "Paste", and switched toolbar controls to compact icon buttons).

## 0.0.3

### Added

- Advancement-style top-right unlock toast (`PonderUnlockToast` + `MsgPonderUnlockToastS2C`) for Tianwen chapters, supporting single-chapter icon/title display and batched multi-chapter notifications with keybind hint.
- Progression-gated unlocking across Tianwen chapters (`hexcasting:root`, `hexcasting:enlightenment`, and hidden manual chapters), Patchouli `player_notes` entries, and sanitized locked index cards with advancement unlock hints.

### Fixed

- Fixed `PonderSceneLoader` leaking the previous step's `title` onto subsequent action steps across `raycast_sideview` and `safe_explosion_sideview`.
- Fixed `PonderUnlockManager` `item` unlock condition failing on NBT-tagged stacks (such as Focus/Cypher/renamed items) and eliminated redundant per-scene `SavedData` lookups.
- Filtered `/abw tianwen open` command suggestions and Truth Crystal `OpCheck` guide links so locked/hidden chapters are not leaked to non-OP players.
- Fixed `HexPonderScreen` layout desync on `restart()` in mixed-stage scenes, `RenderSystem.disableCull()` state leaks, missing `g.flush()` before pattern rendering, unbounded knowledge-drawer scrolling, top-bar title overlap, screen stack nesting on the Index button, and stale `pendingReturnScreen` after rejected requests.
- Fixed `HexPonderIndexScreen` dropping category tabs on narrow/English viewports (now wraps cleanly), added list scrollbars, and restricted UI triggers to left-click.
- Fixed `World2DStageRenderer` rendering `minecraft:water` grayscale/opaque and `hexcasting:conjured_block` without quads, cached per-step world JSON parsing, smoothed paused-step interpolation, and cached `PonderScryingTrigger` pattern lookups.

## 0.0.2

### Added

- Stratified Truth Crystal ruin chest drops by dimension/tier and added clickable Tianwen (`hex_ponder`) prerequisite guide links to `OpCheck` across all 18 built-in riddles.
- Exploration and progression advancements for Desert/End Ruined Circles, Amethyst Pen, Wireless Media Wave, Media Pool, and Vindicator's Ambit Directrix.
- NBT preservation (`copy_nbt`) when breaking `media_pool`, `multi_directrix_p`, and `ambit_anchor`, plus actionbar feedback and duplicate-order warnings on `ambit_anchor`.
- Pure-JVM unit tests for `AmbitPolygonShape`.

### Fixed

- Isolated Forge client-only renderer/tint/reload-listener registrations under `Dist.CLIENT` and declared `ioticblocks` in `fabric.mod.json` and `mods.toml`.
- Replaced `PatternIotaMixin` with MieLib `CastingVMHook` (`SandboxCastingVMWorker`) to remove global double `precheckAction` overhead and guard both `TestCastingEnv` and `PonderCastEnv`.
- Fixed `ImpetusBranchMixin` broken-impetus cleanup (`@At("RETURN")`), `MergeBuffer` barrier flush for `MultiDirectrixPBlock` and multi-exit nodes, `WaveRepeater` IoticBlocks registration, `WirelessWaveNetwork` BE ownership checks, and `MediaPool` unlimited-impetus handling.
- Fixed `EyeOfTracking` / `EyeOfWaypoint` unbounded flight lifetime, `OpLocate` mishap argument index, Truth Crystal mishap-ignoring verification and hopper filtering, `get_truth_crystal` advancement item predicate, config categories and LAN sync, missing `mineable/pickaxe` tags, and foreign third-party blocks/items in structure NBTs.

### Removed

- Removed Plug Slate (`plug_slate`) block, item, and associated assets/data.

## 0.0.1

### Added

- Initial version.
- Migrated and upgraded HexGuide's player notes & Amethyst Pen system:
  - Server-side `NoteLibrary` (`SavedData`), `NoteIota`, `ItemAmethystPen`, `ItemNoteScrap` (with paper-per-page transcription and non-consumptive preview/import), and `note/list`, `note/get`, `note/import`, `note/delete` Hex actions.
  - Dynamic Patchouli `thehexbook` entry injection (`BookContentsBuilderMixin` / `BookEntryMixin`) with per-page fault isolation and macro sanitization.
  - Texture-driven open-book GUI skin engine (`gui_skins/*.json` with `"extends"` inheritance + `512x256` `textures/gui/notes/atlas.png`) powering `NoteLibraryScreen`, `NoteEditorScreen` (visual left-page `NotePageCanvas` for 11 page types, native `GuiSpellcasting` pattern drawing pad via `PatternDrawModal`, visual pickers/modals, Patchouli text formatting toolbar & capacity guides, async save/discard guards), and `NoteScrapPreviewScreen`.
  - Client-local JSON export/import (`/abwnotes export | import | open` and library UI buttons).
- Replaced Tianwen's `world_3d` stage with the 2D side-view stage (`world_2d` / `World2DStageRenderer` + `PaperDollRenderer`), featuring Q-style player-skin & entity paper-dolls, linked left stack panel (`TianwenStageRenderer.shouldShowLeftPanel`), corner mini hex-pattern overlay, updated `tools/tianwen_editor.html` visual grid composer, and two showcase scenes (`basics/raycast_sideview` and `spells/safe_explosion_sideview`).
