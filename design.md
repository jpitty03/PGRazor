# PGRazor interface design

PGRazor is a utility that runs on top of a game. It is opened for seconds at a time, often while the
player is walking, often one-handed, and always over a live map. The interface should feel like a
good field instrument: legible in sunlight, calm at night, quick to scan, and completely out of the
way when it is not needed.

This document is the reference for that interface. It covers the design intent, the shared token
system, every component, the settings search, performance rules, responsive behavior, and the code
architecture that keeps all surfaces consistent.

---

## 1. Concept: the field instrument

The old interface borrowed the game's visual language: lime-to-mint gradients, glossy cards, a
sharp italic wordmark, spaced uppercase headings. It looked like a game screen, but PGRazor is not a
game screen. It is a tool, and it competed with the map behind it.

The redesign takes the opposite direction.

- **Quiet surfaces.** One page color, one card color, one hairline. No gradients, glow, bevels or
  drop shadows. The map and the game stay the visually interesting layers; PGRazor is the
  instrument panel on top.
- **One accent for state.** The volt tone marks state: a switch that is on, the current value of a
  setting, a live status dot, the primary action.
- **A color for each feature family.** Moving, catching, keeping, exploring, battling, social,
  automation and the app itself each have one hue. The same hue marks the feature's icon on the
  rails, in the quick menu, in settings and in its dialog, so the user finds a feature by color.
- **Telemetry, not decoration.** Numbers, coordinates, counters and status lines use the platform
  monospace face at a small size. They read like a readout, not like marketing copy.
- **A signature detail.** The status dot — in the settings header, on the floating launcher and on
  every status row — is the one repeated flourish. It is also functional: filled means active,
  faint means idle, amber means waiting, red means a problem.
- **Plain language.** Sentence case everywhere. No uppercase labels, no letter-spaced titles, no
  emoji icons: icons are line drawings from `RailIconPaths`. Short labels, short values. Each setting
  has one line under its name that says what it does.

## 2. Principles

1. **The map is the product.** Every panel is a temporary layer. Nothing may animate for its own
   sake, and opening a panel must not drop frames on the game behind it.
2. **State is visible without opening anything.** The launcher dot, overlay pills, cooldown timer
   and the home telemetry strip answer "is it running?" before the user taps.
3. **One system, no exceptions.** Settings, quick menu, dialogs, overlays, feeds and the map chrome
   draw from the same tokens. A new screen that invents a color is a bug.
4. **Density with air.** Rows are 52 dp tall with 14 dp side padding inside cards. Dense enough for a
   phone, never cramped, never a wall of text.
5. **Reversible, not destructive.** Destructive actions are plainly red and separated from normal
   rows. Backup, account and settings contracts are untouched by visual work.
6. **Cheap by construction.** Static views, guarded setters, no per-tick allocations, no third-party
   UI library. Performance is a design constraint, not a later optimization pass.

## 3. Color

All values live in `Theme` and are selected by `Control.darkTheme()`. There are no other color
sources; `MapTheme` and `FeedTheme` delegate to these.

| Token | Dark | Light | Used for |
| --- | --- | --- | --- |
| `bg` | `#0A0C0F` | `#F4F5F1` | Page backdrop behind cards |
| `surface` | `#12161B` | `#FFFFFF` | Cards, dialogs, menus, pills |
| `raised` | `#1A1F26` | `#F8F9F5` | Fields, flat rows, second surface step |
| `border` | `#262C35` | `#DFE2DA` | Card, field and pill hairlines |
| `ink` | `#F2F4F1` | `#15191E` | Primary text |
| `muted` | `#A3ACB8` | `#5A636E` | Secondary text, captions, explanations |
| `faint` | `#7D8794` | `#606A76` | Micro labels, disabled text |
| `accent` | `#C6F24E` | `#4B6B00` | On-state, current values, live dots |
| `accentFill` | `#C6F24E` | `#4B6B00` | Primary button fill |
| `accentInk` | `#0A0C0F` | `#FFFFFF` | Text on an accent fill |
| `success` | `#6FE3C1` | `#0F7B53` | Passing probe, kept transfers |
| `warn` | `#FFB547` | `#9A5B00` | Cooldown running, waiting states |
| `danger` | `#FF8A7E` | `#B3261E` | Errors, Stop, destructive actions |
| `accentSoft` | accent @ 12% | accent @ 12% | Search jump flash, selected tints |

Feature families (`Theme.hue(Hue)`; `hueSoft` is the same color at low alpha behind an icon):

| Hue | Dark | Light | Features |
| --- | --- | --- | --- |
| `MOVE` | `#6FB4FF` | `#1F5FBF` | Location, walking, routes, favorites |
| `CATCH` | `#FF92C8` | `#A8246B` | Throws, balls, berries, shinies |
| `KEEP` | `#B79CFF` | `#6440C4` | Keep and transfer rules, evolve |
| `EXPLORE` | `#6FE3C1` | `#0B6E58` | PokéStops, eggs, feeds, events |
| `BATTLE` | `#FF8A7E` | `#B3392B` | Raids, gyms, Rocket, Max |
| `SOCIAL` | `#FFB547` | `#8A5200` | Friends, gifts, trades, buddy |
| `APP` | `#A3ACB8` | `#55606D` | Accounts, display, backups |
| `AUTO` | `accent` | `accent` | Autopilot and automations |

Rules:

- A hue says what a feature is about. The accent says that something is on. Never use a hue for state.
- Never place `accent` text on `accentSoft` without checking contrast; values use `accent`, fills use
  `accentFill` with white (dark theme uses a deep accent so white stays readable).
- Status color is always paired with text (`PASS`, `Waiting`, `Mismatch`), never color alone.
- Map tiles keep their own raster colors. Only chrome around them is themed.
- Ripples use `accent` at 20% (`rippleColor`), so touch feedback is visible but quiet.
- The status and navigation bars belong to the game's window, so `SettingsUi.systemBars` flips their
  glyphs with the palette (dark glyphs in light theme) whenever the panel is visible, and hands them
  back to the game's light-on-dark default when it closes.

## 4. Typography

Only two faces ship, both platform-provided: the system sans (regular and `sans-serif-medium`) and
the system monospace. No font asset is loaded, so text rendering has zero startup cost.

| Role | Size | Face | Color |
| --- | --- | --- | --- |
| Screen title | 22 sp | medium | `ink` |
| Section label (page), card head | 16 sp | medium | `muted` / `ink` |
| Row label, button, body | 15 sp | regular | `ink` |
| Caption, helper, status | 13 sp | regular | `muted` |
| Micro label, telemetry key, version | 12 sp | mono | `faint` |
| Telemetry value | 20 sp | mono | `ink` |

- All text is set in **sp** and respects the system font scale; rows and cards grow with it instead
  of clipping. Font padding is off and labels use 1.15–1.2 line spacing, paragraphs 1.35.
- The title keeps the cooldown unit together (`0 / 24 h`) so a narrow screen wraps at the separator,
  not between `24` and `h`.
- `RowButton` renders `"Label: value"` with the value in `accent` + medium, so a page reads as a
  list of current states without a second view per row.
- Titles are sentence case. A dialog title sits left, after its feature icon. No letter-spacing above 0.01 em anywhere.
- `faint` clears 4.5:1 on both themes (`#5f7080` light, `#8b9cab` dark), so captions and telemetry
  keys stay readable outdoors and at small sizes.

## 5. Spacing, shape and elevation

- Spacing scale: 4 / 8 / 12 / 16 / 20 / 24 dp (`SPACE_1`–`SPACE_6`).
- Radii: control 10 dp, field 12 dp, card 14 dp, sheet 20 dp.
- Card padding: 16 dp horizontal, 14–16 dp vertical. Group cards use built-in hairline dividers
  instead of padding between rows.
- Elevation is intentionally flat. Cards are surface steps and hairlines only; floating surfaces
  (the quick menu and dialogs) keep the small platform elevation they need to separate from the
  game behind them.
- One hairline (`SettingsUi.hairline`) is a 1 dp `GradientDrawable` used as a `LinearLayout` divider,
  so a group of ten settings costs no extra views.

## 6. Layout

```
┌──────────────────────────────────────────────┐
│  PGRazor · 0 / 24 h               theme  ×   │  header
│  v0.1.8                                      │
├──────────────────────────────────────────────┤
│  ⌕  Search settings                     ×    │  home search field
├──────────────────────────────────────────────┤
│  ┌────────────────────────────────────────┐  │
│  │ ● Starting                    0.0 km/h │  │  telemetry card
│  │ 37.774900, -122.419400                 │  │
│  └────────────────────────────────────────┘  │
│  While you play                              │  group label
│  ┌────────────────────────────────────────┐  │
│  │ [icon] Move & map                ›     │  │
│  │        On: Spoofing, Joystick           │  │  group card
│  │ [icon] Catch                     ›     │  │
│  │        12 settings, all off             │  │
│  └────────────────────────────────────────┘  │
│  Plays for you                               │
│  ┌────────────────────────────────────────┐  │
│  │ [icon] Automations               ›     │  │
│  └────────────────────────────────────────┘  │
└──────────────────────────────────────────────┘
```

- The settings body is a single `ScrollView`. The header sits above it and never scrolls away.
  The search field is fixed above the home list; a category page trades it for a back action and
  the category name, so the header stays compact and the page gains vertical room.
- Home groups nine pages into three labeled cards: **While you play**, **Plays for you** and
  **PGRazor**. Each page row says in its hue what is on. A page starts with a hero card: its icon,
  its name and one sentence on what it is for.
- Once the home column is at least 560 dp wide, category cards pair into two columns; pairs share
  a row height, and category pages stay single-column for reading order.
- Category pages keep their existing sections and rows, restyled. Collapsible sections remain
  collapsible; the only collapsed-by-default section is **Diagnostics** on Accounts & Backup.
- Dialogs are rounded surface cards on a dimmed backdrop. Every dialog is built on the shared
  themed context (`SettingsUi.dialogContext`, a `DialogWindow`), which does two things for the whole
  app at once: it holds the stock first frame back until the `OnShowListener` has restyled the
  dialog, and it turns the platform scale-in off and fades the decor view in over 150 ms once that
  styled frame is ready. `MapTheme.prepare` turns the platform animation off for dialogs shown
  outside that context, without replacing the window background, so a floating dialog keeps its
  rounded card. Opening a feature therefore neither flashes nor jumps, wherever it is opened from.
  Full-screen dialogs (accounts, logs, backups) reuse the same header, title and card treatment as
  the settings pages.

## 7. Components

| Component | Behavior |
| --- | --- |
| **Header** | PGRazor title with the encounter counter appended when enabled, theme action, close, and the version in mono on a second line. A category page adds a back arrow and replaces the title with the category name. Short landscape windows drop the version line. |
| **Icon tile** | `IconTile`: a line icon in its hue on a soft square (rows), a soft circle (pages, dialog titles) or a solid fill (on or running). |
| **Live card** | `LiveCard`: the running task with its icon, count, progress bar, what it does now and Stop. On the map and in the quick menu. |
| **Task dialog** | `TaskForm`: a short description, then a card with the status and Start/Stop, then the options with icons, pills and explanations. |
| **Search field** | 48 dp tall, raised fill, magnifier glyph, single-line input, clear button that appears only with text. Fixed at the top of the home screen; category pages show back + title instead. |
| **Telemetry card** | Status dot, one-line state, synthetic coordinate readout in mono. Refreshed on the existing 100 ms tick with change-guarded text setters. |
| **Group card** | `LinearLayout` with a hairline divider between flat `RowButton`s. Whole card is one surface. |
| **Row button** | Flat inside a card, raised + bordered outside. Supports `Label: value` accent formatting, 2-line ellipsis, and a 52–56 dp minimum that grows with the font scale. |
| **Switch row** | Icon tile, label with its explanation, switch right. A tap anywhere on the row switches it. Switch has no text of its own; its track and thumb are tinted from `accent`. |
| **Action row** | Same as a row button but performs navigation or an action; trailing chevron drawn at 16 dp. |
| **Pill** | Small floating status readout (cooldown, VGP, berry, counters): surface + border + mono text, 10–12 dp radius. |
| **Quick menu** | Bottom dock: location status, search and settings; quick switches; feature shortcuts with icon tiles; the running tasks; the last hour. It scrolls when the window is short. |
| **Task dialog** | The status card with Start and Stop stays at the top; only the options scroll. |
| **Launcher** | 44 dp disc with the PGRazor mark and a status dot. Tap to open or fold the map rails (the choice is saved), hold for the quick menu, drag to reposition. In a game menu it waits at 70% size in the top left corner. |
| **Map overlays** | Status pill at the top centre. Under the side rail, from the left: cooldown and local time, then counters, then the running task card, then cards. Round tools (gym feeder, Keep All, Routes) at the right edge above the game's buttons. All hide in game menus. |
| **Map rails** | Round 40 dp buttons with 20 dp icons, mounted to the launcher: shortcuts go down, auto modes go to the side. They follow the launcher, turn around near an edge, and shrink to fit. A tap on the launcher slides the buttons out one after another, and back. Hold a button for its menu. A running auto mode has a dark accent fill and a ring that shows its progress. Names beside the buttons are off by default. |
| **Status pill** | 32 dp pill at the top of the map: a dot, walking or standing, speed, cooldown left and the number of running tasks. Tap for the task list, drag to move. Hidden in game menus. |
| **Button height** | 40 dp for dialog and form buttons, 46 dp for list rows (44 on small and 48 on large windows), 34 dp for number buttons. |
| **Joystick** | Transparent instrument disc: a hairline rim, a faint inner travel ring, four short cardinal ticks, and a translucent accent knob with one highlight. 78% opacity idle, full opacity while held. |
| **Dialog** | Surface card, left title with its feature icon, 14 sp body, secondary pill + primary accent fill actions. |
| **Empty / no-results** | Card with a short explanation and a hint about what to try; never a bare blank page. |
| **Toast / inline error** | Plain text in `danger` under the relevant field; no colored banners. |

### Patterns for dialogs and pages

- **Numbers** use `Stepper` (− value +), never a dialog that only takes a number. Hold repeats, a
  tap on the value types it. Show 0 in words ("Off", "No limit") when it has a meaning.
- **On/off** is a full-width row with a pill. A `CheckBox` that fills its row becomes one by itself.
- **Rare options** go in a closed section (`section` on a page, `SettingsUi.fold` in a card). Keep
  the everyday options open. Search opens a closed section by itself.
- **The same choice for many kinds of battle** is one table: a row for each action, a column for
  each kind.
- **Buttons at the end:** "Close" when each change is saved at once; "Save" and "Cancel" when not.
- **Lists first:** a dialog that shows results starts with them. Its options are behind a
  "Filters" button that shows how many are active.
- **Needs sign-in:** the map button has a lock badge, and a tap opens the sign-in dialog.
- **Row names:** search cuts a name at ": ", because the value follows it. Do not use ": " inside a
  name.

## 8. Settings search

Search is the fastest path to any setting and is the only new interaction added by the redesign.

**Location.** A permanent field pinned above the scrolling body on the Settings home. It is visible as
soon as the panel opens and stays fixed while the category list scrolls. Category pages trade it for a
back action and the page title, so the panel never spends more vertical space than it must; clearing or
leaving a page returns to the same field.

**Matching.** `SettingsSearch` is a pure-Java catalogue (no Android imports, host-JVM testable):

- Each indexed setting contributes a name, description, category, group and synonyms.
- Text is normalized once: trimmed, lowercased, accents folded (`Pokémon` → `pokemon`),
  punctuation collapsed. Queries normalize the same way.
- Matching is substring-based and requires **every** query token to appear somewhere in the entry's
  haystack. `fake gps`, `mock location`, `dark`, `light mode`, `performance` and `pokemon` all find
  the right rows.
- Results are ranked: exact name, name prefix, name substring, description, then any other indexed
  text (synonyms, group, category). Ties keep the catalogue order, which follows the page order.
- Names are cleaned for display (`Throw rating: Great` → `Throw rating`) so results read as settings,
  not as current values.

**Interaction.**

- Filtering runs on every keystroke. The catalogue is built once by scanning each page tree after
  construction and tagging group cards; there is no view walk per keystroke.
- While a query is active the home/pages are hidden and a results list is shown. Each result shows
  the setting name, its category and its group.
- The clear button appears with text and resets to the previous view.
- An empty result set shows an explicit no-results card: a short explanation and examples such as
  "auto ball", "cooldown" or "IV", never a blank page.
- Tapping a result opens the owning page, expands any collapsed ancestor section, scrolls the row
  to the top of the body and flashes a 900 ms `accentSoft` wash on the row. No animation, no
  delayed layout, no second tap.
- Search state is presentation only. It never writes a setting or changes a page index.

## 9. Performance

The interface is built for low-end devices and for running over a live game.

- **No UI library.** Everything is platform `View`/`LinearLayout`/`ScrollView` plus small custom
  `View`s for glyphs. No RecyclerView, no ConstraintLayout, no animation library, no image loading.
- **Static construction.** Pages are built once, in Java, and shown/hidden. Navigating back does not
  rebuild a page.
- **Guarded refresh.** The panel refreshes on a 100 ms tick while visible. Every text update goes
  through `set(TextView, String)` or `status(...)`, which compare first; alpha, enabled and color
  changes are likewise compared before applying.
- **No per-tick allocation.** Drawables, colors and formatted strings that depend only on theme or
  state are created when the theme changes, not on each tick. Overlay status pills set their
  background only in `applyTheme()`.
- **No decorative animation.** Every dialog is gated and faded by the shared `DialogWindow`
  context: one held frame plus a 150 ms decor alpha fade in place of the platform scale-in, so a
  feature opens calmly everywhere without per-call-site work. The only other time-based visual is
  the search jump flash (a `setForeground` change and a delayed clear), which costs one drawable.
- **Cheap dividers.** Group cards use `LinearLayout` divider drawables rather than per-row spacer
  views.
- **Monospace and system sans** are platform faces; there is no font parsing at startup.
- **Drawings are simple.** Glyphs are 2–5 lines of `Canvas` drawing on a cached `Paint`, sized in dp.

## 10. Responsive rules

- Four width classes come from the activity configuration, so split-screen and foldables get the
  right one: **COMPACT** under 360 dp (12 dp gutters), **REGULAR** 360–599 (16 dp), **MEDIUM**
  600–839 (20 dp), **EXPANDED** 840+ (24 dp).
- The content column is capped at **620 dp** on phones, **720 dp** at MEDIUM and **960 dp** at
  EXPANDED, then centered (`updateContentWidth()`). Category pages stay single-column.
- Home category cards pair into two columns when the content is at least **560 dp** wide; paired
  cards share a row height.
- Rows wrap to two lines rather than truncating mid-value; switches and chevrons keep a fixed
  trailing position. The session-stats summary moves to two lines, and is omitted on a phone at
  very large font scales where it cannot fit.
- In a short window (height under 480 dp, typically a phone in landscape) the version line and the
  Discord footer are hidden so the scrolling body keeps a usable viewport.
- The quick menu widens with the window class and scrolls inside a viewport capped at 82% of the
  safe height; the walk speed moves under its label at large font scales.
- System bar and IME insets are applied to the panel and dialogs, so the search field and buttons
  stay reachable with the keyboard open.
- Dialog bodies scroll; action rows stay pinned at the bottom of the dialog.
- Verified at 320, 360, 411, 600 and 800 dp, portrait and landscape, in both themes and at font
  scales 1.0, 1.3 and 2.0.

## 11. Architecture

```
Theme             color tokens, feature hues, type and dialog styling
SettingsUi        shapes, RowButton, notes, headings, styleTree, tags
Hue, IconTile, RailIconPaths, Toggle, Hint   feature colors, icon tiles, icon data, pill, explanations
FeatureIcons      which icon and hue stands for which feature (pure Java, host-JVM tested)
SettingRows       gives settings rows their icon, explanation and pill
TaskForm          the shared look of the task dialogs
Stepper, Steps    number rows with - and +; Steps is the pure part (host-JVM tested)
RailOrder         which map buttons show, and their order (pure Java, host-JVM tested)
RunningTasks, TaskProgress, LiveCard   what runs now, its progress, and its card
SettingsSearch    pure-Java catalogue, normalization, ranking (host-JVM tested)
SettingsPanel     shell (header, search, telemetry), home groups, category pages,
                  search index/results/jump, guarded refresh
Pad               overlays, launcher, joystick, quick menu hosting
QuickMenu         the bottom dock
FeedTheme         feed/dialog palette — delegates every color and size to SettingsUi
MapTheme          map chrome and nested dialogs — delegates to SettingsUi
PreviewActivity   standalone preview of the control surface
```

- `Theme` is the single source of truth. A theme switch calls `styleTree` once per open dialog
  and `applyTheme` on persistent components; nothing styles per frame.
- `MapTheme` and `FeedTheme` keep their historical method names so thousands of call sites stay
  untouched, but their bodies are now thin delegations. This is how the whole app changed palette
  without a risky mechanical rewrite.
- `SettingsSearch` is deliberately dependency-free so its matching and ranking are covered by a
  plain JVM test (`pgrazor/test/SettingsSearchTest.java`) with no emulator.
- Visual work never touches `Control` keys, `SettingsBackupRules`, export formats or the public
  runtime API.

## 12. Preserved functionality

- Every setting, page, dialog and overlay that existed before the redesign still exists, with the
  same key, default and persistence behavior.
- `Control` and `SettingsBackupRules` contracts are unchanged; backups and restores remain
  compatible across the redesign.
- The 100 ms refresh cadence, search-free pages' behavior, diagnostics, account sessions, backups,
  feeds, map chrome and the quick menu all keep their original actions.
- The dark/light toggle still applies instantly to every open surface through the same delegation
  path.
- Accessibility: rows keep content descriptions where they had them, switches remain announced as
  switches, touch targets stay at least 48 dp, and status is always expressed in text as well as
  color.
