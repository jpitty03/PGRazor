<p align="center"><img src="pgrazor/branding/pgrazor.svg" width="88" alt="PGRazor logo"></p>
<h1 align="center">PGRazor</h1>
<p align="center">A compact Android interface for location controls and Pokémon GO automation.</p>

PGRazor adds an in-game menu, an independent joystick, encounter controls, and optional automation to Pokémon GO. Settings persist across restarts, with light and dark themes.

The settings panel is grouped into Play, Automation and App cards, with an instant search field at the top. Search matches names, descriptions, categories and common synonyms (for example "fake gps" or "light mode"), and tapping a result opens the page, expands any collapsed section, and scrolls straight to that row.

<p align="center"><img src="website/public/images/main-menu.png" width="320" alt="PGRazor dark-theme main settings menu with feature sections and Discord footer"></p>

## Features and guides

The feature list and how-to guides live on the website, so there is one place to keep them current:

- **[PGRazor website](https://jpitty03.github.io/PGRazor/)**: overview, screenshots, and the cooldown chart.
- **[Feature guides](https://jpitty03.github.io/PGRazor/?guide=all)**: where each feature is in the app and how to use it.
- **[Changelog](CHANGELOG.md)** and [release notes](https://github.com/jpitty03/PGRazor/releases): what each version added.

**Unreleased:**
- In **Automation → Auto Gym → Gym list**, paste one `lat,lon[,name]` per line. Choose a gym to see the distance and estimated cooldown before walking or teleporting. Settings backups include gym coordinates.

### Automation Manager and always-on display (unreleased)

**Set up once. Tap Action to run. Follow the session on AOD.** Open **Automation → Action**, select a preset and turn on **Show Action button on the map**. Tap the label to edit the plan. Tap the icon to start, pause or resume. Autopilot keeps its own switch.

1. **Choose the work.** Add walks, Routes, Rocket battles, gyms, raids, Max Battles or gifts. Order tasks by priority and set per-cycle, session or daily limits where available.
2. **Choose when to run.** Select **On Start** or wait for the rolling spin limit (1,200 by default). Use ANY or ALL for conditions like catch count, time, distance and inventory state. Preview the plan before starting. Estimates exclude trigger waits.
3. **Choose when to stop.** Start with one cycle. For repeating sessions set total cycles and the session time limit to zero. Add breaks as needed. Cooldowns, eligibility and stock limits still apply.
4. **Monitor progress.** Open **Display & Performance → Extreme Power Saving**. Minimal shows session gains and controls. Detailed adds the map, movement trail and gym progress. Tap a gym for a selected battle or a Pokémon to inspect it. Tap the catch total to review session catches.

| When this happens | What you can configure |
| --- | --- |
| Item bag fills | Prioritize catching with surplus balls and pause spins. Reserve Poké, Great and Ultra Balls separately. |
| Balls reach reserve or run out | Walk to refill when there is bag space. End the refill walk when usable balls return. Cleanup follows existing transfer rules. |
| A raid search stalls | Set a search timeout, retries and delay. With zero retries a failed search yields to the next eligible task. An expired timer waits for scanning to resume during travel, cooldown or a raid. |
| A boost is due | Schedule Lucky Eggs, Star Pieces and regular Incense independently. Set an interval in minutes, minimum stock and optional walking requirement. Zero minutes disables that schedule. |
| You want a boost immediately | Use **Item bag → Use now** on AOD for those three items or Daily Adventure Incense. Availability requires fresh inventory and map readings. AOD uses reduced rendering in place of hiding the 3D world. |

**Area Catch** starts a group attempt within 50 m of one selected Pokémon. Shiny Scanner switches to individual checks. Species, shiny-only and background filters can also require individual checks. Area Spin is independent.

**Gym defence** shows earned coins separately from projected returns. A successful empty roster scan shows **No Pokémon defending**. If the roster is unavailable, open **Research → Today** to refresh. Reaching 50 projected coins can skip gym activity when enabled.

**Unreleased:** **Overlay positions** — Use Overlay positions in Settings to move a panel back on screen or reset its placement.

## Install

There are two builds. Each release lists the Pokémon GO version it supports; native features are built for that exact version.

**PGRazor (no root).** One APK for ARM64 Android phones and the MuMu emulator.

1. Open [Releases](https://github.com/jpitty03/PGRazor/releases/latest) and download **PGRazor.apk**, not a source archive.
2. Open the APK on your device and allow installation from your file manager.
3. Launch **Pokémon GO** and tap the small **R** icon for the quick menu. Choose **Settings** for the full controls.

A Play Store install is signed with a different certificate, so PGRazor cannot update it in place; it replaces that copy.

**PGRazor Root (experimental).** For rooted devices using the official game. It installs a Zygisk module through Magisk 27+, KernelSU, or APatch and leaves the game's APK untouched. Download **PGRazor-Root.apk** from the same release and follow [the Root guide](docs/ROOTED.md).

Each release includes a changelog, SHA-256 checksums, and build information. See [installation and builds](docs/BUILDING.md) for details.

## Good to know

These are experimental client modifications. Server outcomes are not guaranteed, the cooldown timer is a local estimate, and nothing here prevents account action by the game's publisher.

## Community

Join the [PGRazor Discord](https://discord.gg/9QqfkDSQX3), also linked from the settings footer. If you enjoy PGRazor, you can support development on [Ko-fi](https://ko-fi.com/pgrazor). Donations are optional.

## Build and contribute

- [Build, signing, release CI, and installation](docs/BUILDING.md)
- [Architecture and compatibility](docs/ARCHITECTURE.md)
- [PGRazor Root](docs/ROOTED.md)
- [Native migration verification and history](docs/NATIVE_MIGRATION.md)
- [Maintainability review and refactoring priorities](docs/MAINTAINABILITY.md)
- [Contributing and checks](CONTRIBUTING.md)
- [Third-party notices](THIRD_PARTY.md)

```powershell
python -B tools/check.py
```

Source CI runs device-free checks and compiles both the Android controls and the Root installer. Its downloadable artifact contains source and tools only, not a playable APK. Playable releases come from the manually triggered **Android release (non-root and rooted)** workflow. Signing keys, original build inputs, and investigation logs are kept out of Git.

## Repository layout

```text
.github/workflows/    Source CI, release, and website workflows
docs/                 Build, architecture, and release notes
pgrazor/src/          Android UI and control bridge
pgrazor/native/       Compiled gameplay runtime and native tests
pgrazor/art/          Compiled Android runtime bridges
pgrazor/zygisk/       PGRazor Root loader
pgrazor/root-installer/  PGRazor Root installer app
pgrazor/test/         Regression tests
pgrazor/vendor/       Pinned dependencies, provenance, and licenses
tools/                Checks, source packaging, release CI setup
website/              React site and feature guides, deployed to GitHub Pages
```

## License

Original PGRazor source is available under the [MIT License](LICENSE). Third-party components retain their own licenses. Pokémon GO and its assets are not covered by this license. PGRazor is an independent project and is not affiliated with the game publisher.
