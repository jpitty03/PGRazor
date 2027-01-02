<p align="center"><img src="pgrazor/branding/pgrazor.svg" width="88" alt="PGRazor logo"></p>
<h1 align="center">PGRazor</h1>
<p align="center">A compact Android interface for location controls and Pokémon GO automation.</p>

PGRazor adds an in-game menu, an independent joystick, encounter controls, and optional automation to Pokémon GO. Settings persist across restarts, with light and dark themes and optional Acrylic surfaces with background blur.

The settings panel is grouped into Play, Automation and App cards, with an instant search field at the top. Search matches names, descriptions, categories and common synonyms (for example "fake gps" or "light mode"), and tapping a result opens the page, expands any collapsed section, and scrolls straight to that row.

<p align="center"><img src="website/public/images/main-menu.png" width="320" alt="PGRazor dark-theme main settings menu with feature sections and Discord footer"></p>

## Features and guides

In unreleased builds, turn on **Keep Max Battle Pokémon** under **Auto Transfer → Always keep** to protect catches from Max Battles independently of raid catches. It also keeps new Pokémon when the game doesn’t say where they came from.

Find feature guides, support answers and release notes here.

- **[PGRazor website](https://jpitty03.github.io/PGRazor/)**: overview, screenshots, and the cooldown chart.
- **[Feature guides](https://jpitty03.github.io/PGRazor/?guide=all)**: where each feature is in the app and how to use it.
- **[Support guides and FAQ](docs/knowledge/README.md)** cover setup, automation and troubleshooting for this checkout.
- **[Changelog](CHANGELOG.md)** and [release notes](https://github.com/jpitty03/PGRazor/releases): what each version added.

**Unreleased:** Build World Map routes with up to 500 stops. Turn on the PokéStops layer, tap a stop, and choose **Add to route**.

**Unreleased:** **Discord GPX attachments** — Copy a Discord GPX attachment link into Import Discord GPX in PokéStop Tours. Use a fresh link if it expires.

**Unreleased:** In **Automation → Auto Gym → Gym list**, paste one `lat,lon[,name]` per line. Choose a gym to see the distance and estimated cooldown before walking or teleporting. Settings backups include gym coordinates.

**Unreleased:** In **Auto-walk → Record a walk**, start recording your in-game path. Mark stops from the status overlay or reopen Auto-walk. Finish to review the path, reverse it, or use just the marked stops. After saving or exporting from the map, choose Preview on map → Resume edits to return to the draft, even if you canceled the file picker. Save or export GPX before switching profiles or closing the app. Teleporting or leaving the foreground ends recording.

**Unreleased:** Settings backups include your saved GPX routes. Importing one adds them and replaces routes with the same name. Your other saved routes stay.

**Raid premium catch** is off by default under **Settings → Battles → Raids**. In manually opened raids, throws against legendary, mythical and Ultra Beast bosses get an Excellent rating. With Catch berries & overlay on, it uses Golden Razz first, then regular Razz, regardless of your berry priority. If both run out, it throws without a berry. Auto-Raid keeps its own settings.

**Unreleased:** **Pinap feeding for guaranteed catches** — off by default under **Settings → Berries**; works with **Catch berries & overlay** and feeds Silver Pinap, then Pinap, to Legendary/Mythical/UB research rewards and shiny Legendary/Mythical/UB raid bosses.

**Unreleased:** **Scatterbug Pinap feeding** — off by default under **Settings → Berries**; works with **Catch berries & overlay** and feeds Silver Pinap, then Pinap, to every Scatterbug.

**Unreleased:** **Rocket catches** — On the map or in Nearby, open a Team GO Rocket stop to see which shadow Pokémon you can catch from that grunt or leader, with possible shinies marked. The list comes from [LeekDuck](https://leekduck.com) through [ScrapedDuck](https://github.com/bigfoott/ScrapedDuck).

**Unreleased:** **Shiny minimum IV** — In **Pokémon & Transfer → Always keep**, limit **Keep shiny Pokemon** to shinies at or above an IV you choose, using the whole percent shown in storage. Shinies below it can be auto-transferred unless another keep rule applies. The default 0 keeps every shiny.

**Unreleased:** **Overlay positions** — Use Overlay positions in Settings to move a panel back on screen or reset its placement.

**Unreleased:** In Auto Transfer’s **Custom keep list** or Autopilot’s **Catch only** filter, start with an empty list and tick the species to skip. Clear the search, choose **All Pokemon**, then tap **Invert shown**. With a search or category active, only matching species change.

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
