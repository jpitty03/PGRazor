<p align="center"><img src="pgrazor/branding/pgrazor.svg" width="88" alt="PGRazor logo"></p>
<h1 align="center">PGRazor</h1>
<p align="center">A compact Android interface for location controls and Pokémon GO automation.</p>

PGRazor adds an in-game menu, an independent joystick, encounter controls, and optional automation to Pokémon GO. Settings persist across restarts, with light and dark themes.

The settings panel is grouped into Play, Automation and App cards, with an instant search field at the top. Search matches names, descriptions, categories and common synonyms (for example "fake gps" or "light mode"), and tapping a result opens the page, expands any collapsed section, and scrolls straight to that row.

<p align="center"><img src="website/public/images/main-menu.png" width="320" alt="PGRazor dark-theme main settings menu with feature sections and Discord footer"></p>

## Features and guides

The feature listand how-to guides live on the website, so there is one place to keep them current:

- **[PGRazor website](https://jpitty03.github.io/PGRazor/)**: overview, screenshots, and the cooldown chart.
- **[Feature guides](https://jpitty03.github.io/PGRazor/?guide=all)**: where each feature is in the app and how to use it.
- **[Changelog](CHANGELOG.md)** and [release notes](https://github.com/jpitty03/PGRazor/releases): what each version added.

### Unreleased features

Open the **R menu** and tap **Grid** for icons or **List** for names. Use **Edit** to reorder or hide shortcuts. Both layouts use the same choices.

Open **Feeds → Nearby → Hunt**. Select species and traits, then tap **Start hunt**. To compare against your collection, tap **Read storage** on the game map. **View collection** lists stored species and missing saved targets. The snapshot stays in memory and excludes eggs. Refresh it after catches or transfers. A missing species may have been caught before. Hunt settings and an optional catch goal are saved per profile; catches and encounters since the hunt began are reported separately, with incomplete measurement labelled a lower bound.

Open Automation → PokéStop Tour, choose **Import Discord GPX** and paste the link to a GPX attachment to save its stops as a tour.

[Record an in-game walk](docs/SHARED_ROUTES.md#record-a-walk) from Auto-walk. Mark stops as you go and save either the full path or just the marked stops as a GPX route.

With **Catch & Collect → Berries** on and a priority list selected, **Golden Razz first in raids** is optional for hand throws and Auto Throw. It starts off. If you turn it on and run out, your regular list still applies. Auto-Raid has separate berry controls.

Open Automation → My gym defenders for placement timers, estimated coins and shared battle requests. Auto Gym → Gym list accepts pasted coordinates and shows the distance and estimated cooldown before you walk or teleport. Turn off the distance limit to include gyms outside your area. Backups include saved gym coordinates, but leave out the eight-hour reminder.

From a defender, choose **Share battle request** to review the gym name, exact coordinates, species and report time. The countdown stops at the 50-coin estimate. Earlier payouts can reduce what you receive. The sharing preview hides placement time and duration until you choose to include them. Requests expire 1, 8 or 24 hours after the report. Anyone with the message can forward it.

Paste a request in **Received battle requests** to review it before saving. Reports are unverified. To cancel, find the same request reference under **My cancellation codes** and send its code to the recipients. Each recipient must paste it and tap **Check code** to remove the request. This leaves the original chat message intact. Older requests still expire after 24 hours and have no cancellation code.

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
