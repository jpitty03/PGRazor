# Changelog

## Unreleased

### New features

- **Auto quick attack** adds an optional fast attack toggle for GO Battle League and manual Team Leader training. Charged attacks and shields remain manual.
- **Invert shown** flips the selection for visible species. Autopilot’s **Catch only** list now fits every species.
- **Keep Meltan** lets you protect Meltan separately from other mythical Pokémon. Existing settings retain their previous protection.

- **Coin Bag module** lets Discord members send postcards for the Coin Bag without a Nintendo Switch. Enable it under **Settings → Modules**, pair once in Pokémon GO, then send a postcard as usual.
- **Settings → Modules** lets Discord members enable Live feeds and download the Auto PvP team analyzer preview on supported builds. Selected modules return after the app confirms access.
- **Discord sign-in** is available at the bottom of Settings. Manage it under **Accounts & Backup**.

### Improvements & fixes

- Auto-Raid skips a gym when live reports disagree about its raid. Other gyms stay eligible and the next consistent scan can use that gym again.
- **Nearby** prefers a matching place ID when several stops or gyms are close together, keeping feed details on the right pin.
- **Scatterbug** gets the Pinap Berry preference previously applied to Spewpa.
- **Field research** uses Autopilot’s ball, throw rating and curveball settings even with a long catch list.

- **Shiny Sniper** groups targets, sources, catching and movement on one screen. You can skip berries with **None** and edit transfer rules or manage modules without leaving the screen.
- **Pokémon & Transfer** adds a level slider with an off position at zero and puts Minimum IV beside Keep shiny Pokémon.
- **Shiny Sniper** defaults to **Hundos only** for third-party feeds. Sign in to a provider and tap **Customize** to set its IV, level and species filters separately.
- Nearby, feed screens and Shiny Sniper reuse matching searches and respect provider refresh intervals. Only your own encounters contribute shared sightings.

### Contributors

- Thanks to [@7sarus](https://github.com/7sarus) for **Auto quick attack** ([#164](https://github.com/jpitty03/PGRazor/pull/164)).
- Thanks to [@luisleineweber](https://github.com/luisleineweber) for **Invert shown** in the species picker ([#138](https://github.com/jpitty03/PGRazor/pull/138)).
- Thanks to [@ParthProLegend](https://github.com/ParthProLegend) for Meltan transfer protection ([#170](https://github.com/jpitty03/PGRazor/pull/170)) and the original Coin Bag implementation ([#175](https://github.com/jpitty03/PGRazor/pull/175)).
- Thanks to [@Uppala-mahesh](https://github.com/Uppala-mahesh) for handling conflicting Auto-Raid reports ([#173](https://github.com/jpitty03/PGRazor/pull/173)) and matching Nearby stops and gyms by place ID ([#171](https://github.com/jpitty03/PGRazor/pull/171)).
- Thanks to [@lostarmadilo](https://github.com/lostarmadilo) for fixing the Scatterbug Pinap preference issue that he caused ([#169](https://github.com/jpitty03/PGRazor/pull/169)).

## v0.3.35

[Full release notes](docs/releases/v0.3.35.md)

### New features

- **PGRazor Root** adds ptrace support for rooted devices without Zygisk or a reboot. Use **Start** for one session or **Auto Injection** for future launches.
- **Nearby and Shiny Sniper** show shared PGRazor Live sightings across IV ranges. Use **Any IV** when searching a nest.
- **Shiny Sniper** can apply your Auto Transfer rules to new catches, including shinies. **Use Auto Transfer settings** is off by default.
- **Auto Transfer** adds **Keep GBL rewards** to protect GO Battle League catches.
- **Export owned Pokémon** adds a CSV with Candy and Candy XL counts.
- **World map** routes support 500 stops. Tap a PokéStop and choose **Add to route**.
- **PokéStop Tours** can import GPX attachment links from Discord.
- **Settings → Berries** has separate Pinap options for guaranteed catches and Scatterbug. Both try Silver Pinap first.
- **Auto Rocket** can skip spins at targeted PokéStops.

### Improvements & fixes

- Removed iPlateau from Feeds and Shiny Sniper to stop automatic requests.
- Auto-Raid attempts to rejoin after the whole party faints and checks for a bonus encounter before counting a loss. Multi-account runs pause if the result stays unclear.
- Adjust walking speed with a slider or enter a value. Set it to zero to pause without losing your route.
- Auto-walk plans the return leg from the first lap to reduce backtracking.
- Buddy Emotion Engine counts both treat hearts when your buddy is excited.
- The root installer shows app and module versions and improves module status and KriZygisk detection.

### Contributors

- Thanks to [Ansar (@ansararif94)](https://github.com/ansararif94) for ptrace support and the new root installer ([#159](https://github.com/jpitty03/PGRazor/pull/159), [#165](https://github.com/jpitty03/PGRazor/pull/165), [#166](https://github.com/jpitty03/PGRazor/pull/166)).
- Thanks to [@Uppala-mahesh](https://github.com/Uppala-mahesh) for Discord GPX imports ([#94](https://github.com/jpitty03/PGRazor/pull/94)).
- Thanks to [@lostarmadilo](https://github.com/lostarmadilo) for the Pinap options ([#156](https://github.com/jpitty03/PGRazor/pull/156)).
- Thanks to [@7sarus](https://github.com/7sarus) for **Keep GBL rewards** ([#167](https://github.com/jpitty03/PGRazor/pull/167)).

## v0.3.34

[Full release notes](docs/releases/v0.3.34.md)

### New features

- **Daily Incense** and **EZ Button Dailies** follow nearby Routes by default and finish the last Route after incense expires. Pick a compass heading for gaps or turn off **Walk nearby Routes** to use it the whole time.
- **Shiny Sniper** lets you choose up to three berries in priority order for matching catches. Put Pinap first for extra Candy.
- **Session stats** tracks your time and gains since opening the app. Reset the session without changing your hourly, daily or weekly totals.
- **EZ Button Dailies** lets you choose how many Team Leader battles to run per account. The default is one.
- **Background battles** are optional for buddy hearts in Dailies and the Buddy Emotion Engine. Dailies also offers fast background training.
- **Accounts** lets you update each imported PTC password or sign in through your browser.
- **Export owned Pokémon** lets you choose a folder and keeps earlier exports.

### Improvements & fixes

- **Buddy Emotion Engine** can top up your buddy when two hunger bars are empty and a treat heart is available.
- **Golden Razzberries** if Discord name is Lost Armadilo, Golden Razzberries will be automatically transferred.
- Buddy care checks feeding progress after a restart and shows the feeding timer separately from mood maintenance.
- Autopilot can catch and spin while Shiny Sniper walks. Teleporting still pauses it.
- Daily Incense requests a Route resume after a Galarian bird encounter.
- Auto Gym and Gym Slotter can place favorites with your defender tag.
- The full-screen World map has smoother panning, Ctrl+wheel zoom on MuMu and a star to save pins. Favorites now holds 200 places, including imports and backups.
- Auto-Raid uses quick and charged attacks and pauses sooner if a battle returns to the same gym without a result.
- Skip cutscenes can bring stalled reward screens back for manual dismissal.
- PTC sign-in submits once per dialog and pauses on recognized errors.
- Background training shows awarded Stardust and items.

## v0.3.33

[Full release notes](docs/releases/v0.3.33.md)

### Improvements & fixes

- **Bulk transfer any Pokémon** now checks the favorite star before allowing selection, including for shiny and Lucky Pokémon.
- **Automation**, **Research** and other tall menus now use the game window to calculate their height. This addresses flashing on some screen sizes.

## v0.3.32

[Full release notes](docs/releases/v0.3.32.md)

### New features

- **PogoMap.fr** is available in Feeds, Nearby and Shiny Sniper. Sign in under Feeds to browse Pokémon in France. Location-only results are skipped when you require an encounter ID.
- **Auto-transfer** lets you set a minimum IV for shiny Pokémon. Leave it at 0 to keep every shiny. Other keep rules still apply below the minimum.
- **Evolve before transferring** can now target **new Pokédex entries only**. Alternate forms share an entry, and Field Research evolutions still follow their own setting.
- **Shiny Sniper** lets you exclude species from any search. Turn on **Exclude a species after catching it** to skip the whole evolution family after a successful catch.
- **Settings scale** under Display & Performance lets you resize menus and dialogs from 70% to 120% without changing the quick menu or map overlays.
- **Export owned Pokémon** includes the current Candy and Candy XL balances for each Pokémon’s family in `pokemon-dump.json`.

### Improvements & fixes

- **Quick menu** keeps Settings pinned at the bottom. Swipe or tap the arrows to see more shortcuts. **Auto (fit screen)** shows as many full rows as fit.
- **Accounts** now supports 500 saved profiles, up from 64. PTC imports tell you when the list is full.
- The **species picker** now uses the full screen so you can scroll through matches even when the keyboard is open.
- Fixed clipped controls on smaller screens and at larger text sizes in Auto-transfer items, Accounts, Auto-walk, Route run, Go to coordinates and Nearby details.

### Contributors

- Thanks to [@EmeKayKup](https://github.com/EmeKayKup) for PogoMap.fr support ([#158](https://github.com/jpitty03/PGRazor/pull/158)).
- Thanks to [@luisleineweber](https://github.com/luisleineweber) for the shiny IV minimum ([#135](https://github.com/jpitty03/PGRazor/pull/135)), Shiny Sniper species exclusions ([#136](https://github.com/jpitty03/PGRazor/pull/136)) and Pokédex-based evolution ([#145](https://github.com/jpitty03/PGRazor/pull/145)).

## v0.3.31

[Full release notes](docs/releases/v0.3.31.md)

### New features

- **Shiny Sniper** adds **Only spawns with an encounter ID**. Turn it on to skip targets that need a map search.
- **iPlateau** joins Feeds with its World map and Hundo Monitor. Sign in with Discord to use the monitor’s 100% IV sightings in Shiny Sniper.
- **Acrylic UI** adds optional translucent menus and dialogs in both themes. Quick Access can also show icons only.
- **Keep Max Battle Pokémon** protects Max Battle catches. Turn it on under Pokémon & Transfer → Always keep.
- **Keep hatched Pokémon** protects new hatches from Auto Transfer and Evolve Before Transfer. Turn it on under Pokémon & Transfer → Always keep.
- **Auto Rocket** lets you choose which Shadow Pokémon to catch. It skips unwanted leads and checks the reward before using a berry or throwing a ball.
- **Map and Nearby** show possible Shadow Pokémon catches at Rocket stops with icons and names.

### Improvements & fixes

- **PokéStop Tour** checks Gyms for stamps and returns to the map before continuing.
- **Catch on map** accepts ordinary taps while Daily Incense watches for Galarian birds.

- **Free Mega Evolution** in EZ Dailies continues past 20 attempts and shows progress. **Include Max Level Megas** is optional and off by default.
- **Autopilot** disables the Ultra Ball CP and level rules while Autoball is on. Catch & Collect and Autopilot both label the catch chance setting **Autoball threshold**.
- **Shiny Sniper** moves on sooner when the game repeatedly says an encounter is closed.
- Dialogs give stacked buttons more room on narrow screens. **In-Game Routes** now scrolls long lists above the action buttons.
- **Friends** can now prune accounts with longer player IDs without stalling the queue.
- **EZ Dailies** can walk to a nearby raid gym for the free pass and continue from there.
- **In-Game Routes** can keep walking while the nearby list refreshes. If active Route updates stop, walking pauses briefly and resumes once the game confirms the same Route and direction.
- More **PGRazor windows** now pick up where you left off after switching apps, including your scroll position, selections and unsaved edits.
- **Quick menu** customization now shows each shortcut’s icon and lets you choose how many rows to display before scrolling. Light Acrylic menus have better contrast.
- **Smart battling** chooses counters for all three slots in Team GO Rocket battles against grunts, leaders and Giovanni.
- **Auto Rocket** runs more smoothly when opening stops and leaving battles.
- Settings backups now restore your **Auto Rocket → Catch only** species selection.
- **Auto-walk** keeps moving along a planned route if the overlay freezes. Nearby routes can skip spun stops and visit lured stops first.
- **Location backgrounds in storage** now follow the Storage IV overlay: they hide when it is off or when Hide overlay is on. The favorite star now sits below the IV line with a dark outline instead of behind it.
- **PokéStop Tour** now saves the Visit only count when you finish or stop a tour. Stamp and spin progress stays separate.
- **Skip cutscenes** now skips Stamp Rally introductions. Auto Gym and Auto Raid wait for the weekly reward button to become available before claiming rewards.
- Turning off **Hide the 3D world** restores the full map, even after you open other screens while the map is hidden.
- **Auto Gym**, **Shiny Sniper**, **Shiny Scanner**, and other automations now check the map controls when **Hide the 3D world** is on.
- **Pokémon storage** refreshes visible IVs when you change the IV format or hide or show the overlay.
- Hold the **Autopilot** button to cycle between catching and spinning, catching only, and spinning only.
- **Settings backups** now include saved GPX routes. Importing replaces routes with matching names and keeps your other routes.
- The new [security policy](SECURITY.md) explains how to report vulnerabilities privately.

### Contributors

- Thanks to [@luisleineweber](https://github.com/luisleineweber) for Keep Max Battle Pokémon ([#140](https://github.com/jpitty03/PGRazor/pull/140)), Rocket catches on Map and Nearby ([#144](https://github.com/jpitty03/PGRazor/pull/144)), Rocket counters for the full lineup ([#137](https://github.com/jpitty03/PGRazor/pull/137)), the Hide the 3D world fix ([#134](https://github.com/jpitty03/PGRazor/pull/134)), the storage IV refresh ([#143](https://github.com/jpitty03/PGRazor/pull/143)) and GPX routes in settings backups ([#139](https://github.com/jpitty03/PGRazor/pull/139)).
- Thanks to [@Archit-barge](https://github.com/Archit-barge) for Acrylic UI ([#118](https://github.com/jpitty03/PGRazor/pull/118)).
- Thanks to [@yijian0905](https://github.com/yijian0905) for the Auto Rocket catch selection ([#120](https://github.com/jpitty03/PGRazor/pull/120)).
- Thanks to [@7sarus](https://github.com/7sarus) for the Autopilot hold-to-cycle modes ([#44](https://github.com/jpitty03/PGRazor/pull/44)).
- Thanks to [@HarryHicks](https://github.com/HarryHicks) for the security policy ([#127](https://github.com/jpitty03/PGRazor/pull/127)).

## v0.3.30

[Full release notes](docs/releases/v0.3.30.md)

### New features

- **Raid premium catch** (Raids, off by default) gives Excellent throws against legendary, mythical and Ultra Beast bosses in manually opened raids. With **Catch berries & overlay** on, it uses Golden Razz first, then regular Razz, regardless of your berry priority. Thanks to @Untangled3761 for [#121](https://github.com/jpitty03/PGRazor/pull/121).

### Improvements & fixes

- **Hide overlay** stays on when you switch apps or lock your phone. Tap with three fingers to show the controls again. Thanks to @luisleineweber for [#143](https://github.com/jpitty03/PGRazor/pull/143).
- **Settings and World map** reopen where you left off after switching apps, including your scroll position, map pin, zoom and unfinished search.
- **Send & Open Gifts** and **EZ Dailies** now use **Add an owned sticker** from Friend gifts. The batch shows how many gifts went out with stickers and keeps sending if you run out.
- **Shiny Sniper** shows each source's search area. With **Min IV** below 100%, LivePokeMap searches up to 5 km around you even when travel is set to **No limit**.
- When **LivePokeMap** limits local results, the feed and Shiny Sniper try a smaller radius on the next refresh, first 4.9 km and then 3 km if needed. Both show the radius in use.
- **PTC account import** shows a three-second countdown between accounts.
- **Tap to walk** waits briefly for a second tap so you can double-tap to teleport without starting a walk. Double taps now use the distance between taps on your screen.

## v0.3.29

[Full release notes](docs/releases/v0.3.29.md)

### New features

- **Shiny Sniper** can walk to each target at your selected speed. Turn on **Walk to each Pokémon** to skip targets you can't reach in time and check each one on arrival. Teleporting remains the default.
- **Auto-catch Galarian birds** is off by default for Daily Incense walks and EZ Button Dailies. Turn it on to use Auto Throw without Autopilot, with the best available standard ball, an Excellent curveball and a Golden Razz or Razz Berry when available.

### Improvements & fixes

- **PokéStop Tour** runs more smoothly during spins and stamp rallies.
- **Coordinates & speed** accepts custom speeds up to 100 km/h.
- **Shiny Sniper** now requires Live map sharing to be on.
- When no defender qualifies at a gym, Auto Gym and Gym Slotter skip that gym for one minute and keep checking others. Logs show each defender’s Pokédex number and whether it was tagged or chosen by lowest CP.
- EZ Button Dailies tracks each account’s progress by the local date at your in-game location. **Reset today's record** clears only that account’s checklist in PGRazor. In-game rewards and limits stay the same.
- Settings backups and log exports now verify the saved file. On Android 10 and newer, the non-root app has separate buttons to save to **Downloads/PGRazor** or choose another location.
- For manual Galarian bird encounters, walking and account switching pause until you return to the map. The walk resumes if there’s time left.
- If the catch screen doesn’t appear after PGRazor tries to open a Galarian bird encounter, it checks for the same bird once more.
- Automations dismiss the Daily Incense summary and the Weekly Challenge progress card so they don’t block encounters on the map.
- **Skip cutscenes** leaves Pokémon Appraisal open until you dismiss it. Thanks to [@7sarus](https://github.com/7sarus) for [#129](https://github.com/jpitty03/PGRazor/pull/129).

## v0.3.28

[Full release notes](docs/releases/v0.3.28.md)

### Improvements & fixes

- Minimal graphics keeps the normal map view distance while hiding the sky and scenery.
- Auto-Raid reuses the saved boss lineup when ScrapedDuck confirms it is unchanged.
- Reopening PoGoCoordinates refreshes the boss, task and reward filter choices.
- PoGoCoordinates leaves missing despawn times unknown and drops those sightings on the next search.
- Live feeds keep server-supplied refresh intervals between 5 seconds and 10 minutes.
- Shiny Sniper stops and asks you to check the game if a submitted catch has no result after three minutes.
- Floating panels stay within reach after resizing or rotating. Use Overlay positions in Settings to reset a moved panel.

### Contributors

- Thanks to [@Uppala-mahesh](https://github.com/Uppala-mahesh) for Auto-Raid lineup caching ([#84](https://github.com/jpitty03/PGRazor/pull/84)), PoGoCoordinates filter and despawn fixes ([#85](https://github.com/jpitty03/PGRazor/pull/85), [#86](https://github.com/jpitty03/PGRazor/pull/86)), live feed refresh limits ([#87](https://github.com/jpitty03/PGRazor/pull/87)), the Shiny Sniper timeout ([#88](https://github.com/jpitty03/PGRazor/pull/88)) and floating panel positioning ([#90](https://github.com/jpitty03/PGRazor/pull/90)).

## v0.3.27

[Full release notes](docs/releases/v0.3.27.md)

### New features

- **Multi-account runs** let Auto-Raid, Auto Gym, Auto Rocket, Auto Max and EZ Button Dailies cycle through saved accounts and return to the first. Enable Sync location and choose whether to wait for cooldowns or skip accounts.
- **Team selection** happens before Auto-Raid and Auto Gym start. For trainers without a team, pick one, ask each time or skip them.
- **PTC import** adds accounts from a CSV with a `username,password` header under Switch account. Optional setup guides new accounts through their first steps.
- **Research** can claim Special, Timed, weekly and pass rewards. You still choose branching rewards.
- **Complete tasks automatically** handles buddy and wild snapshots. Autopilot can use berries, adjust throw ratings and add curveballs for research.
- **Evolve a new catch, then transfer** works for tasks that accept any Pokémon. It requires Auto Transfer, respects keep rules and spends at most 25 candy per evolution.
- **Autopilot** adds a 15-minute to 4-hour timer and a Highest ball limit. Your shiny, IV and legendary Ultra Ball rules still take priority.
- **World map** marks lured PokéStops with coloured rings. Tap a stop to see its lure.
- **Shiny Pokémon** sparkle in storage when storage IVs are on.
- **Hide the 3D world** keeps menus available while the map is hidden.

### Improvements & fixes

- Multi-account Auto-Raid pauses if it can’t confirm an encounter’s outcome.
- Keep costume covers clones and holds catches for review when costume status is unknown.
- Shiny Sniper lets you select multiple LivePokeMap regions.
- Session stats adds a seven-day view. Global settings shares GPX routes across accounts.
- Manual gym spins count toward cooldown. Cooldown history shows catches.
- Research notifications pause the level-up timer. Automations try to dismiss startup news, weekly prompts and raid reminders.
- Minimal graphics hides more scenery. Lure effects stay visible.
- Evolve before transferring keeps its queue when menus open. Gift checks run in parallel.
- Auto-Raid can join a lobby with up to 15 seconds of cooldown left and leaves if the battle would start too early.
- Auto-Raid and Auto Max close the XP screen even with Skip cutscenes off.
- Daily Incense Session starts the incense automatically. EZ Button Dailies also uses the remaining incense time.
- Skip cutscenes advances the professor’s dialogue. Weekly group selection stays manual.
- Settings backups include research picks. Log exports cover the full run.
- Thanks to [@sadiesilverhand](https://github.com/sadiesilverhand) for Auto-Raid cooldown timing ([#112](https://github.com/jpitty03/PGRazor/pull/112)).

## v0.3.26

[Full release notes](docs/releases/v0.3.26.md)

### New features

- **Bulk transfer any Pokémon** (Pokémon & Transfer): The game's storage multi-select can now pick and transfer shiny, lucky, legendary and mythical Pokémon too. Favorites, your buddy, gym defenders and Pokémon the game never lets you transfer (such as Zygarde) stay out, and the game's own warning still asks before legendaries go.
- **Grunt types** (Map, Auto Rocket): Rocket stops on the PGRazor map show the grunt's type, such as Water or Dragon. Auto Rocket can battle only the grunt types you pick from a grid of type icons; picking none battles every grunt.
- **Location backgrounds in storage** (Pokémon & Transfer): Pokémon with a location background show it softly behind them in the storage list. It follows the game's own background setting.
- **Encounter card** (Pokémon & Transfer): The IV line is now a card under the game's nameplate, with your Candy and XL Candy for that Pokémon in the game's own candy art.
- **NEW tags** (Settings): New features are marked with a small "NEW" tag on their row, card and category, so you can see what an update added.
- **Keep research Pokémon** (Pokémon & Transfer): A new Always keep rule stops auto-transfer from sending away Pokémon caught from research encounters. It is off until you tick it.
- **Visit only** (PokéStop Tour): Goes to every stop of a tour without stamping, spinning or catching. When teleporting, it waits for the map to load at each stop before moving on. The tour's saved progress is left as it was.
- **Gym list** (Automation > Auto Gym): Preview each trip and get a reminder for the next gym after eight hours.

### Improvements & fixes

- **Auto transfer:** Hatched Pokémon now follow your transfer rules too, the same as catches. Only Pokémon that hatch while Auto transfer is on are checked; ones already in storage are never touched.
- **Auto Rocket:** Opening the PGRazor panel or a quick-menu item while it waits at a stop no longer ends the run.
- **Smart healing:** No longer tries to heal Pokémon stored in a fusion or held for a trade, which the game refuses.
- **EZ Button Dailies:** Each account now keeps its own "done for today"; switching accounts no longer shows every account as done.
- **Berry priority:** Silver Pinap Berry now shows your real count and is fed when chosen; it used to show 0 and never be used.
- **Autopilot status:** A catch kept by Keep raid Pokémon now says "Kept: raid" instead of "could not be checked".
- **Quick menu:** "Only shinies" is now "Autopilot shinies only", since it only changes what Autopilot catches.
- **Quick catch:** When a Pokémon flees, the encounter closes right after the ball instead of playing the run-away scene, like Auto throw. Raid, Rocket, Max Battle and research reward encounters keep the game's own ending.
- **EZ Button Dailies:** Daily Incense Session is now the last daily, "Daily Incense walk". It uses today's Daily Adventure Incense itself, walks for as long as the incense lasts, and is skipped when there is none left.
- **Menus and dialogs:** One look everywhere: centred titles, rounded cards, side-by-side buttons that are no longer cut off at the bottom, and the Settings toggle. Dialogs open more smoothly.
- **Automation:** Tasks are shown in two columns.

### Contributors

- Thanks to [@dhanush-c-c](https://github.com/dhanush-c-c) for smoother dialogs ([#50](https://github.com/jpitty03/PGRazor/pull/50)).
- Thanks to [@Uppala-mahesh](https://github.com/Uppala-mahesh) for the Gym list ([#78](https://github.com/jpitty03/PGRazor/pull/78)).

## v0.3.25

[Full release notes](docs/releases/v0.3.25.md)

### New features

- **Catch on map: hold to open.** With Catch on map on, press and hold a Pokémon to open its normal encounter instead of catching it on the map. Once the hold counts, the Pokémon grows and your phone vibrates, so you know you can let go. Auto throw leaves that encounter to you.

- **EZ Button Dailies: cycle buddies.** Buddy hearts can now go through every Pokémon with a tag (#buddy unless you change it): each one is swapped in, played with, fed treats and photographed, then the next. Swaps skip the swap screen, use at most 20 of the game's daily buddy swaps, and end with your own buddy back.

### Improvements & fixes

- **Game update:** Supports Pokémon GO 0.441.2.
- **Auto transfer:** Pokémon caught by tapping them on the map now follow your transfer rules instead of Keep all, whose button only shows on the catch screen. Turning off the Keep-all overlay button also turns Keep all off, so it can't stay on unseen.
- **Google sign-in:** A browser sign-in is now kept, so when the game asks you to sign in again, PGRazor renews it in the background instead of opening the browser.
- **Quick spin:** With a full bag, tapping a PokéStop opens it as usual instead of trying a spin that gives nothing.

## v0.3.24

[Full release notes](docs/releases/v0.3.24.md)

### New features

- **Ludicrous catch speed** (Autopilot > Catch speed): Autopilot throws each ball as soon as the server answers the last one, about 4 catches a second in busy areas.

### Improvements & fixes

- **Auto transfer:** Keep costume now also keeps event Pokémon whose outfit is a special form, such as the anniversary and balloon Pikachu.
- **Smart battling:** One set of battle tactics now runs every battle (Team Leader training, Rocket, gyms, raids and Max Battles), using only what fits each. It picks the better charged attack, saves its energy when fast attacks will finish the opponent and fires its strongest attack when about to faint. In Rocket battles and training it baits shields with the cheaper attack and only uses a Protect Shield when it helps; in gyms, raids and Max Battles it only dodges charged attacks that hurt.
- **Account switching:** If an account's saved sign-in turns out to belong to another account, switching to it no longer keeps landing on that other account. PGRazor clears the bad sign-in and asks you to sign in to it once.
- **Friends:** Adding friends from the PGRazor pool is about three times faster, and the status no longer reads "Done: Done:".
- **EZ Button Dailies:** Team Leader training now starts after you've battled a Team Leader yourself, instead of stopping with "The training battle did not start".
- **Mateo gift exchange:** Waits up to 30 seconds for the gift to send instead of 10, so slower phones no longer stop before opening Mateo's gift.

## v0.3.23

[Full release notes](docs/releases/v0.3.23.md)

### New features

- **Keep raid Pokémon** (Pokémon & Transfer > Always keep): Auto-transfer skips Pokémon caught in raids. Off by default.
- **Area catch** (Catch & Collect > Auto throw): With Catch on map on, tapping a Pokémon also catches every wild, lure and incense Pokémon within 15, 30 or 50 m of it, with a ring and a sound. Off by default.
- **Area spin** (Catch & Collect > PokéStops): Tapping a blue PokéStop in range spins it and every other PokéStop in range at once, without opening it, with a ring showing the range. With only Quick spin on, tapping a stop spins just that one, also without opening it. Purple and Team GO Rocket stops open as usual. Off by default.
- **Show rewards** (Catch & Collect > PokéStops): Stops spun by tapping release the game's own item bubbles, and catches on the map show the game's own Stardust and Candy toasts at the top right. On by default.

### Improvements & fixes

- **Autopilot:** VGP+ is now called Autopilot and is the only mode. Plain VGP is gone, so the VGP+ checkbox is gone too, and Autopilot has its own settings page; your ball, berry and throw settings apply whenever the button is on.
- **Settings:** Catching is now **Catch & Collect** and also holds PokéStops, Routes, Items and Boosts.
- **Shiny Sniper:** The on checkbox is now a **Start Shiny Sniper** / **Stop Shiny Sniper** button. With a max distance set, the feed counts show only Pokémon within it ("3 within 10 km").
- **Research auto-delete:** A ticked task that comes back after being deleted, like the Community Day "Catch 5 Pokémon while in a party", is now deleted again instead of staying until the game restarts.
- **Catch on map:** Shows NO BALLS instead of STOPPED when you have no Poké, Great or Ultra Balls left.
- **Account switching:** Waits up to 8 seconds for the old game to close before showing "Couldn't finish switching accounts", which appeared on most switches on some phones.
- **IV display:** League crests and the Background badge no longer disappear partway through a session.

## v0.3.22

[Full release notes](docs/releases/v0.3.22.md)

### Improvements & fixes

- **Cooldown estimate:** Back to the v0.3.20 estimate. v0.3.21 gave up to a minute of cooldown after walking a few steps, which stopped VGP+ and Catch on map.
- **Shiny Sniper:** Waits 2 minutes past the cooldown estimate before catching, as a safety margin. Change it with **Extra wait after cooldown** in Shiny Sniper. It replaces Cooldown extra time, which no longer changes the cooldown shown elsewhere.
- **Quick menu:** Back to its v0.3.20 size.

## v0.3.21

[Full release notes](docs/releases/v0.3.21.md)

### New features

- **Catch non-shiny too** (Shiny Sniper): Catch every match, shiny or not. Pick your species to snipe just those. Zorua can be sniped this way too.
- **Backgrounds only** (Shiny Sniper): Catch only shinies with a location or special background, or any match with one when Catch non-shiny too is on.
- **Nearby Power Spots** (VGP+): Collects Max Particles from Power Spots within 30 m, without opening them.

### Improvements & fixes

- **Stability:** A long Power Spot name (common in Japan) could quietly stop Shiny Sniper, VGP+ and other features until the game was restarted. This should no longer happen.
- **Cooldown estimate:** Uses the next distance up on the chart instead of averaging between rows, which could come out a few minutes short. New **Cooldown extra time** setting adds 1 to 5 minutes to every wait, Shiny Sniper included.
- **Gym cooldown:** Every Pokémon you place in a gym yourself now counts toward the cooldown, not just the first.
- **Hot raids:** Tap a raid to walk or teleport there.
- **Friends:** Auto-accept checks for requests every 5 minutes instead of every 30.
- **Lucky Egg on Ultra and Best Friends:** Should now press Use on the Lucky Egg screen instead of leaving it open, and no longer applies to Great Friends (not yet confirmed on a live level-up).
- **Proximity pocket mode:** Should now black out the screen even if a pop-up appears while it waits, and the log shows what the sensor reads.
- **IV display:** A storage IV line no longer turns all red for no reason.
- **Settings:** Larger, easier-to-read text, and a layout that fits tablets and foldables.

## v0.3.20

[Full release notes](docs/releases/v0.3.20.md)

### New features

- **Feed remote Gyms** (Gym Slotter & Berry Feeder): Also feeds the Gyms you defend elsewhere.
- **Defender tag:** Choose your own tag for gym defenders instead of #Gym. Auto Gym uses it too.

### Improvements & fixes

- **Catch on map:** Much faster. Tap as many Pokémon as you like and they are caught side by side, with a counter for your streak. Stray taps on PokéStops, Gyms or the ground are ignored while catching.
- **Auto-Raid:** Starts again on Pokémon GO 0.441.1 (v0.3.19 stopped with a "type mismatch" error).
- **Auto-Raid:** No longer walks off toward raids that end before your cooldown does. A lost raid should now move on to the next one instead of ending the run (not yet confirmed on a live raid).
- **Settings backup:** Export and import work again (v0.3.19 saved an empty file).
- **Settings:** Trade, EZ Button Dailies and Auto Gym are now under Settings > Automation too, so search finds them.

## v0.3.19

[Full release notes](docs/releases/v0.3.19.md)

### New features

- **Mini window** (quick menu): Puts the game in Android's picture-in-picture window, where PGRazor keeps running. Double-tap the window to go back to full screen. Not available in PGRazor Root.

### Improvements & fixes

- **Game update:** Supports Pokémon GO 0.441.1.
- **Updates:** Tapping an available update now shows what's new in it before it installs ([#59](https://github.com/jpitty03/PGRazor/issues/59)).
- **IV display:** The IV line on a Pokémon's stats screen is now hidden while that screen's menu is open.
- **Catch on map:** Tapping a Pokémon now catches it on the map while a walking Auto Gym, Auto Rocket or Auto Max run travels to its next stop. Before, the tap opened the normal encounter.
- **Auto-Raid:** Raids that can also be entered with Max Particles (Mega Enhanced raids) ended the run with "selected unauthorized or coin pass". Auto-Raid now switches to your allowed raid pass there; this is not yet confirmed on a live raid. Max Particles are still never spent.
- **Auto Gym:** Stop now ends the run at once while it is only waiting for a locked gym or the cooldown ([#67](https://github.com/jpitty03/PGRazor/issues/67)).

## v0.3.18

[Full release notes](docs/releases/v0.3.18.md)

### New features

- **Trade (Experimental)** (Automation): Trades every Pokémon tagged #trade between two of your saved accounts, switching accounts by itself. Each trade needs one tagged Pokémon on each account.

### Improvements & fixes

- **Auto-Raid:** The raid limit, overall and per boss, now goes up to 300 (was 100).
- **Auto Gym:** New options to place your lowest-CP Pokémon when none are tagged #Gym, and to feed berries to your defenders in gyms it comes near.
- **Item cleanup:** An item whose discard was refused or interrupted is tried again after 3 minutes. Before, that item was left alone until the game restarted, so it could pile up past its limit.
- **Shiny Sniper:** Zorua is now skipped. A wild Zorua copies your buddy's look, so with a shiny buddy it showed as shiny and an ordinary one was caught.
- **PokéStop Tour:** Reward Pokémon are now caught while the teleport cooldown is running. Before, the catch waited for the cooldown and the Pokémon was left behind.
- **Routes:** Only Routes that start within 3 km are picked, so the Daily Route no longer walks back to where you were before a teleport.
- **Item cleanup:** Items above their limits are now discarded even after you open a berry or potion menu.
- **Export owned Pokémon:** The export now also lists each Pokémon's Dynamax or Gigantamax state, location background, tags, origin events and showcase entry. A new `pokemon-tags.json` lists your tags.

### Contributors

- Thanks to [@luisleineweber](https://github.com/luisleineweber) for the item cleanup fix ([#61](https://github.com/jpitty03/PGRazor/pull/61)) and the export additions ([#41](https://github.com/jpitty03/PGRazor/pull/41)).
- Thanks to [@dhanush-c-c](https://github.com/dhanush-c-c) for the test fixes ([#66](https://github.com/jpitty03/PGRazor/pull/66)).

## v0.3.17

[Full release notes](docs/releases/v0.3.17.md)

### New features

- **Hot raids** (Feeds): The busiest raids worldwide or near you, with player counts and quick tier filters. They combine the public hot raids feed with raids PGRazor users see while sharing on the live map. Tap a raid to teleport. Needs the Discord sign-in.
- **Import favorites:** Add places from a CSV, TSV, KML or GPX file, or a plain list of coordinates (Favorites or World map library > Import). Header names, column order and folders are recognized.

### Improvements & fixes

- **Shiny Sniper** (was Shundo Sniper): A new Min IV setting (100%, 90%, 80% or any) also hunts shinies below 100% IV.
- **Live map sharing:** Also reports raids on your map and Auto-Raid lobby sizes for Hot raids.
- **Send & Open Gifts:** Skipped friends are named in the log, with the reason.
- **Friends:** Prune no longer stops with "managed call failed", and every friend's details are read before the review.
- **Gym automation:** Places a defender as soon as a gym's team lockout ends, and shows Gym locked or Gym full while it waits.
- **Cooldown:** A defender you place in a gym yourself now counts toward the cooldown.

## v0.3.16

[Full release notes](docs/releases/v0.3.16.md)

### New features

- **Friends:** Bulk add friends by code, or from the PGRazor pool once you share yours. Can auto-accept requests, and prune inactive friends after a review.
- **Auto Gym:** Battles enemy gyms within a set distance of where you start, then places a defender in each one it takes down. It also fills open slots in nearby gyms. It retries a lost round and stops after 3 lost rounds in a row.
- **Block non-shiny** (Catching > Throws): A wild, lure or incense Pokémon you tap on the map is checked first. If it isn't shiny, the encounter stays closed and a crossed-out ✨ appears above it.

### Improvements & fixes

- VGP+ retries a failed PokéStop spin after a few seconds instead of skipping that stop for 5 minutes.
- VGP+ no longer passes PokéStops by while it cleans the item bag, and a spun PokéStop no longer stays blue.
- VGP+ auto off: a catch or encounter limit now pauses only catching, and a PokéStop limit only spinning (each used to turn off all of VGP+). The VGP+ button shows a Poké Ball and a PokéStop, and grays out the one that is paused.
- **Shundo Sniper:** When the map stops loading, the sniper now starts again by itself after 5–10 minutes.
- **Shundo Sniper:** Redesigned on-map card with clearer counts.
- **Proximity pocket mode:** The screen now turns off only after the sensor has been covered for 5 seconds.
- **Auto-Raid:** Set a raid limit for each chosen boss. Auto-Raid skips a boss once it reaches its limit.
- **Auto-Raid:** The boss list opens on the current raid lineup for your chosen tiers, plus bosses arriving in the next 3 days. The lineup is loaded from LeekDuck data each time the list opens.
- **Accounts:** Each account shows its trainer name and level (filled in the next time you play on it). Drag accounts into any order. Rename, Make main and Delete moved to a hamburger menu.

## v0.3.15

[Full release notes](docs/releases/v0.3.15.md)

### New features

- **VGP status overlay:** The status line under the VGP button can now be turned off.
- **Joystick size:** Set the joystick from 32 to 96 dp, or let it follow the UI scale.

### Improvements & fixes

- **Joystick:** Redesigned as a see-through disc that doesn't hide the game.
- **Root installer:** Green/red status rows and a scrollable log box.
- **Shundo Sniper:** Sniping speed is now ~90% faster when a spawn has an encounter id. Falls back to map wait if not.
- **Shundo Sniper access:** Shundo Sniper is now only for members of the PGRazor Discord server to prevent abuse of feeds. Sign in with Discord from its dialog.
- **Shundo Sniper sign-in:** Signing in now shares your Discord name with the PGRazor live map.
- **Shundo Sniper distance limit:** Set a max distance from where the sniper started.
- **Game map tap catch:** Map catches now count toward cooldown, and quick taps after a catch are no longer blocked for ~20 seconds.
- **VGP+ catches and spins at the same time:** Stops are spun during catches, 1 second apart (was 2.5).
- **VGP+ auto off/on triggers:** Separate limits for encounters, catches and stops over 1 hour, 24 hours or 7 days.
- **VGP+ legendaries:** New option to use an Ultra Ball + Golden Razz on legendary, mythical and Ultra Beast Pokémon.
- **Transfer catches:** New quick menu toggle for transfer on catch.
- **Auto-transfer by level:** Keep catches at or above a chosen level.
- **Evolve first candy limit:** Skip evolutions that cost more than a set amount of candy.
- **Settings backup:** Now includes Always Hit, research automation and overlay positions.
- **Research task list:** Tasks keep their description instead of showing an internal name.

### Contributors

- Thanks to [@7sarus](https://github.com/7sarus) for the VGP status overlay switch ([#46](https://github.com/jpitty03/PGRazor/pull/46)), joystick size ([#32](https://github.com/jpitty03/PGRazor/pull/32)) and the Root installer status and log ([#54](https://github.com/jpitty03/PGRazor/pull/54)).
- Thanks to [@dhanush-c-c](https://github.com/dhanush-c-c) for the joystick redesign ([#48](https://github.com/jpitty03/PGRazor/pull/48)).
- Thanks to [@voidfrz](https://github.com/voidfrz) for the VGP+ auto off/on triggers ([#37](https://github.com/jpitty03/PGRazor/pull/37)).

## v0.3.14

[Full release notes](docs/releases/v0.3.14.md)

### Improvements & fixes

- **Location spoofing off:** VGP+ now works on your real location, and the catching, battle, healing and gym features are no longer switched off with it.
- **Accounts:** With global settings on, every account now uses the main account's Favorites.
- **EZ Button Dailies:** Team Leader training waits longer for the battle to load on slower phones, and the Daily Route waits for the map before it starts walking.
- **Battle until defeated:** Better logging and minor improvements.
- **Send & Open Gifts:** Doesn't fail if you've reach the max sent/received gifts.
- **VGP+ standard berry:** Choose up to 3 berries in order, as in Berry priority. VGP+ uses the first one you have in stock. Premium and Candy rules still pick their own berry.

### Contributors

- Thanks to [@luisleineweber](https://github.com/luisleineweber) for the three-berry VGP+ standard berry list ([#27](https://github.com/jpitty03/PGRazor/pull/27)).

## v0.3.13

[Full release notes](docs/releases/v0.3.13.md)

### New features

- **Proximity pocket mode:** A new switch under Settings > Display & Performance > Battery usage. When the proximity sensor is covered (in a pocket or face down), the screen goes black and dims while the game and automation keep running. Uncover the sensor or tap the screen to bring it back.

### Improvements & fixes

- Updated to latest game version (0.441.0)
- **Skip Cutscenes:** Added more skips
- **Quick menu:** Two new entries, Send & Open Gifts and an Only shinies switch for the VGP+ "Catch only shinies" option. Hide either one under Settings > Quick menu entries.
- **VGP+ Catch speed:** Two slower choices, Slow (about 3 s) and Slowest (about 5 s), to spread the daily catch limit over more time.
- **Daily Incense Session:** A 30-minute session option for events that double the Daily Adventure Incense.
- **Hotspots:** Added Ronton on Kiritimati (UTC+14).
- **EZ Button Dailies:** Free Mega Evolution now skips Megas already at Max Level, since evolving them again only restarts their rest timer.
- **EZ Button Dailies:** The Team Leader training battle no longer slows the game to a crawl while it fights.
- **Daily Incense Session:** A single unreadable settings read no longer ends the session with "Incense observer settings unavailable"; it now stops only if the settings stay unreadable for 3 seconds.
- **IV line on the Pokémon details screen:** It is refreshed after a power-up, and its draw order is set every time the screen opens, so it is no longer left behind the 3D model when the screen is opened from the Pokédex.
- **Mateo gift exchange:** The search for Mateo now runs only while you are following a Route and for 3 minutes after it ends, instead of all the time the setting is on.
- **Export owned Pokémon:** `pokemon-dump.json` now also lists each Pokémon's ID, shiny, lucky, purified, form, costume, gender, size, catch and trade time, favorite, and whether it defends a gym. If the game does not provide one of these details, it is written as `null` and the export message names it. The PvPoke CSV is unchanged.

### Contributors

- Thanks to [@voidfrz](https://github.com/voidfrz) for Proximity pocket mode ([#38](https://github.com/jpitty03/PGRazor/pull/38)).
- Thanks to [@luisleineweber](https://github.com/luisleineweber) for the extra owned Pokémon export details ([#39](https://github.com/jpitty03/PGRazor/pull/39)).

## v0.3.12

[Full release notes](docs/releases/v0.3.12.md)

### New features

- **Nearby:** A new entry under Feeds that combines the game's own map with other external feeds in one list, nearest first: wild Pokémon, raids, Team GO Rocket, Max Battles, gyms and PokéStops, with filters for each kind and a minimum IV.
- **Export owned Pokémon:** A new button under Settings > Pokémon & Transfer > Tools saves your Pokémon storage to `pokemon-dump.json` and a PvPoke import file, `pokemon-pvpoke.csv`, in `Download/PGRazor/` on Android 10 and later (the app's own storage folder on older Android).
- **Conceal username:** A new switch under Settings > Display & Performance > Interface replaces your trainer name on game screens with "PGRazor" or a name you choose (letters and digits, up to 24). It only changes what is shown; your account is untouched.

### Improvements & fixes

- **Campfire:** The non-root APK can now be installed alongside Niantic's Campfire app.
- **Idle walking:** Opening Settings or a quick-menu window no longer stops idle walking.
- **Send & Open Gifts:** "Pin postcards for Vivillon medal" and "Open even when item bag is full" are remembered as soon as you tick them, including after a restart. The Vivillon postcard checkbox is also available under Buddy, Eggs & Friends → Friend gifts.
- **Mateo:** With "Pin postcards for Vivillon medal" on, the postcard in Mateo's gift is pinned for the Vivillon medal and then deleted, like friends' gifts. Mateo gift exchanges also run at Gym-ending Routes and during EZ Button Dailies' Daily Route without opening the Gym or PokéStop afterward, Route completion waits for Mateo's exchange and postcard pin/unpin to finish, and Auto-open incoming gifts no longer opens Mateo's gift before his postcard can be pinned.
- **EZ Button Dailies:** Team Leader training automatically falls back to the next available league (Master → Ultra → Great) when a higher league is locked, and Shiny Scanner pauses while EZ Button Dailies runs so it does not interrupt the Daily Route.
- **Joystick:** Quest and reward banners no longer hide the joystick, so it stays on the map while VGP catches and spins in the background.
- **Performance:** PGRazor does much less work on each frame and more performance enhancements.
- **Live map sharing:** Now also reports encountered wild, incense, and lure Pokémon (including Shiny Scanner, VGP+, and Shundo Sniper checks) in addition to catches, and updates the entry when caught.
- **Accounts:** Added a **Sync location across accounts** checkbox under Global settings so every account you switch to shares the main account's spoofed location while keeping each account's own saved location for when it's turned off.
- **Run log:** Saving a log now saves the run you were viewing, even if Android restarts the game while the file picker is open.
- **LivePokeMap refresh pacing:** Shundo Sniper has a new **LivePokeMap refresh** setting (30 seconds to 10 minutes, 5 minutes by default, with slight timing variation). The LivePokeMap screen under Feeds no longer refreshes by itself while its **Global** radius is selected; tap Refresh instead. Shundo Sniper is not affected.
- **Settings backup:** Exporting settings no longer fails with "Invalid radius" when the LivePokeMap feed is set to **Global**.

### Contributors

- Thanks to [@7sarus](https://github.com/7sarus) for the owned Pokémon export ([#34](https://github.com/jpitty03/PGRazor/pull/34)) and Conceal username ([#33](https://github.com/jpitty03/PGRazor/pull/33)).
- Thanks to [@Fixuuu](https://github.com/Fixuuu) for LivePokeMap refresh pacing and the Global radius backup fix ([#17](https://github.com/jpitty03/PGRazor/pull/17)).

## v0.3.11

[Full release notes](docs/releases/v0.3.11.md)

### New features

- **EZ Button Dailies:** A new Automation task under Daily. Tick the dailies you want and tap Start to run them in turn:
  - **Free Shop box:** claimed only when it costs nothing in any currency and has no real-money listing.
  - **Gifts:** Send & Open Gifts.
  - **Buddy hearts:** play, a treat while your buddy is hungry, and a snapshot. A Smeargle photobomb is taken if offered.
  - **Mega:** Mega Evolves every rested Mega that's free right now; the last one stays active.
  - **Raid Pass:** collects the daily pass from the nearest raid without spinning the gym.
  - **Research stamp:** claims one completed field research task for the day's stamp; the rest stay banked.
  - **Team Leader training:** fights a Master League battle with your recommended party, using charged attacks, the charged-attack minigame help and shields.
  - **Daily Route.**

  Dailies already done today are skipped, unless only those are ticked.
- **Catch only backgrounds:** A new VGP+ option that throws only at Pokémon with a location or special background. With Catch only shinies also on, it catches both.
- **Quick menu controls:** Auto throw and Game map tap can be added to the quick menu. They show the current setting and change it without closing the menu.
- **Quick menu order:** Drag the handle next to each entry in Display & Performance → Quick menu entries to put the quick menu in your own order. Reset order brings back the default; Settings stays at the bottom.

### Improvements & fixes

- **World map routes:** A GPX route started from the map or Auto-walk now stays on the map after you close and reopen it, with stops already passed shown in gray, the next stop in green, and the number of stops done and the distance left. Start route on the map offers to walk from the closest stop, walk from the beginning, or teleport to the beginning.
- **Teleport:** Quick menu → Teleport fills in coordinates you've copied to the clipboard.
- **Favorites:** Each saved place now shows its local date, time and UTC offset, like the Hotspots list. This applies in the Quick Menu and on the World map.
- **VGP+ catching rules:** "Shiny: Ultra Ball + Golden Razz" and "IV ≥90%: Ultra Ball + Golden Razz" are now separate options. The rules now use the Pokémon's confirmed encounter data, not the map's cached preview.
- **Auto Rocket:** Leaders whose saved battle party has empty or fainted slots get those slots filled, so the battle can start. Only a "Use your Rocket Radar?" prompt is answered with Use; any other game dialog, such as Pokémon storage full, is cancelled and Auto Rocket stops with the dialog's message.
- **Root module updates:** Most module updates no longer need a reboot. Pokémon GO closes and uses the update when you reopen it; the installer asks for a reboot when one is still needed.

### Contributors

- Thanks to [@luisleineweber](https://github.com/luisleineweber) for local time on favorites ([#29](https://github.com/jpitty03/PGRazor/pull/29)).

## v0.3.10

[Full release notes](docs/releases/v0.3.10.md)

### New features

- **Egg Preview (experimental):** A new switch under Buddy, Eggs & Friends → Eggs. Each egg in your egg list is shown cracked open with the Pokémon it will hatch into, its gender and, from trainer level 30, its IVs. Off by default. Eggs whose hatch can't be worked out keep the normal egg.
- **Vivillon postcards:** Send & Open Gifts has a new "Pin postcards for Vivillon medal" option. It pins each received gift's postcard, which counts toward the Vivillon Collector medal, then deletes that postcard so your Postcard Book doesn't fill up. Gifts you already pinned are left alone, and after the daily opening limit the remaining gifts are still pinned without being opened.

### Improvements & fixes

- **Autowalk:** Opening Settings or a quick-menu window (Autowalk, Teleport, Favorites and others) no longer stops a running Autowalk or walk-to route.
- **Updates:** When Android stops an in-app update before it installs, tapping the update again downloads it to Downloads so you can install it from there.
- **Live feed:** Added infrastructure to support upcoming live feed.

## v0.3.9

[Full release notes](docs/releases/v0.3.9.md)

### New features

- **VGP+ auto off/on triggers:** At the bottom of the VGP+ settings, choose a count (encounters, catches or PokéStops spun) over the last hour or 24 hours. VGP turns off when the count reaches your off value and back on when it falls below your on value. The counts are the same as Session stats.
- **Auto Max:** A new Automation task for Max Battles. It walks or teleports to nearby Power Spots with a battle of the tiers you pick (1- to 5-star, Gigantamax, other special battles), optionally only certain bosses, and joins the lobby. Once your minimum number of trainers is in, it readies up with the game's recommended party. The Dynamax auto attacks fight the battle and Auto throw catches the boss. After a win it can add the lowest-CP Pokémon from your battle party to the Power Spot.
- **Joystick lock:** Hold the centre of the joystick for 1.5 s until it vibrates, then drag in a direction and let go to keep walking that way. Hold the padlock on the knob for half a second to unlock. A normal drag still stops when you let go.
- **PokéStop Tour:** A new Automation task. Import GPX files of PokéStops (several at once), pick one, and it teleports or walks to each location, nearest first. "Stamp PokéStops" stamps the PokéStop there and claims any collection reward; "Catch reward Pokémon" chooses whether that reward's Pokémon is caught or run from. "Spin PokéStops" spins the PokéStop nearest each location, for field research; the tour waits for the cooldown to end before each one and stops when the item bag is full. Progress is saved per location, and a tour is marked complete once every location is visited. Locations missed in an earlier run are retried once on the next run. Tours are listed under a collapsible header, where you can rename, reset or delete them.
- **Lucky Egg on Ultra and Best Friends:** A new option under Skip cutscenes. When you reach Ultra or Best Friends with someone and have a Lucky Egg available, one is used on the level-up screen to double that friendship XP, then the screen closes.

### Improvements & fixes

- **Skip cutscenes:** More cutscenes added.
- **Auto-Raid:** Taps through Giovanni's lines after a raid, even with Skip cutscenes off. They used to leave Auto-Raid waiting on the rewards screen until it stopped.
- **Performance:** PGRazor does less work on every frame and other minor performance enhancements.
- **Settings backup:** Restoring a backup no longer rejects an Auto Rocket battle limit above 100.
- **Encounter counter:** The count next to the PGRazor title now uses the game's own encounter total, the same as Seen in Session stats. It used to miss many VGP+ encounters, which could show it below your catch count. It now includes every kind of encounter (raids, research, lures, Rocket battles) and play on other devices. The Shiny Scanner's daily limit uses the same count.
- **IV panel:** A Pokémon with a location or special background gets a "Background" badge above its IVs, in encounters and on the Pokémon details screen.
- **Timed-out requests:** When the game stops getting answers from the server for a while, features no longer stay paused until you restart or toggle them. VGP+, buddy care and gym automation try again after 1 minute. Item transfer tries an item again after 3 minutes, counting your items fresh first.
- **Cooldown:** Catching a raid boss or a Team GO Rocket Pokémon now counts toward the cooldown estimate. Auto-Raid and Auto Rocket wait for it to clear before their next battle.
- **Automation:**
  - The Automation list is grouped into Catching, Battles, Exploring, and Gyms, Friends & Pokémon. Each task has its own icon and a short description, and shows Running while it runs.
  - Tapping the status overlay of a running automation now opens that automation instead of the Automation list.
- **Auto Rocket:** When the game closes the battle party screen without starting the battle, Auto Rocket now moves on to the next stop. It used to stop the session with a message asking you to heal your Pokémon. It now stops only if this happens at 3 stops in a row.

### Contributors

- Thanks to [@7sarus](https://github.com/7sarus) for the joystick lock ([#10](https://github.com/jpitty03/PGRazor/pull/10)).

## v0.3.8

[Full release notes](docs/releases/v0.3.8.md)

### Improvements & fixes

- **Catch on map:** Tapping a Pokémon catches it on the map again instead of opening the encounter screen (broken by the 0.439.0 game update). The Incense bird guard had the same problem and is fixed too.
- **Auto transfer:** Pokémon caught by Auto throw in the encounter screen now go through your transfer rules. An Auto Rocket session set to keep every catch still keeps them.
- **Auto incubate:** Works again for players with more than 128 incubators. When incubation stops, the log now says which step failed.
- **Auto Rocket:**
  - VGP+ now catches and spins while walking between Rocket stops, and pauses for each battle. It stays off in teleport mode.
  - Leader battles: Auto Rocket answers "Use" on the Rocket Radar prompt.
  - At a stop that was already spun (for example by VGP+ on the way), Auto Rocket closes the PokéStop screen so the grunt can appear.
  - A grunt that shows up late is battled instead of being left open on screen.
  - Maximum battles can now be set up to 999 (was 100).

## v0.3.7

[Full release notes](docs/releases/v0.3.7.md)

### New features

- **Auto Rocket:** A new Automation task that walks to each Team GO Rocket stop nearby, battles the grunt (and leaders, if you choose), catches the shadow Pokémon and moves on to the next. Choose to keep every catch or run them through your transfer rules.
- **Keep shadow, Dynamax and Gigantamax Pokémon:** New keep options in the transfer settings, each on by default.
- **Global settings:** In Switch account, turn on Global settings and mark one account as Main; every account then uses the Main account's settings. Each account's own settings are kept and come back when Global settings is turned off. Location, favorites and routes stay per account. Deleting the main account makes the current account main with the settings in use.
- **Auto Lucky Egg and Auto Star Piece:** Two switches under Go Plus, Stops & Items → Boosts.
- **In-app updates:** When a newer release is out, an update row appears at the top of the settings menu. Tap it to download the right file for your build; the non-root app then installs it, and PGRazor Root saves its installer to Downloads for you to open. You won't need to goto a certain YouTube video and scroll down to the comments to download (lmao) 🤡.

### Improvements & fixes

- **Favorites:** Tap a favorite in the quick menu or on the World map to Teleport, Walk there, Rename or Delete it; the World map also offers Show on map. The World map's Saved places are now called Favorites too.
- **Skip teleport confirmation:** Tick "Don't show this again" on the teleport cooldown dialog, or use the new switch in Location & Map (off by default). Skipped teleports show the cooldown in a short message.
- Added more skip cutscenes, including the weather warning and the daily "Stay Aware of Your Surroundings" screen.
- Updated to latest game version (0.439.0)
- **Catch preview:** The Caught / broke free / fled message after a throw now has its own switch in Catching settings (on by default).
- Fixed a Root startup crash when Vector replaces an ARM64 runtime hook during launch.
- Hide the joystick on game menus, popups, and encounters, and restore it on the map without changing the saved toggle.
- Max Battle catches now go through your transfer rules, whether thrown by hand or by Auto throw.

## v0.3.6

[Full release notes](docs/releases/v0.3.6.md)

### New features

- **Keep-IV cutoff:** Auto-transfer's keep-IV option is now a slider or typed value from 0 to 100%. Pokémon at or above it are kept.
- **Candy quest filter:** PoGoCoordinates quest search can filter by Candy rewards and the Pokémon whose candy is given, such as Eternatus Candy ×25.
- **Session stats:** Settings shows XP, stardust gained, catches, encounters, PokéStops, distance and hatches for the last hour and the last 24 hours.

### Improvements & fixes

- BSOA (Blue Screen of Annoyance) is fixed...hopefully.
- Fixed VGP+ skipping lured, PokéStop, Route and daily-encounter Pokémon; caught Pokémon, incense ones included, now disappear from the map right away.
- Hotspots show each spot's local date and time, with the correct UTC offset all year.
- Fixed gym berry feeding and defender deployment.
- Gym automation shows why a deploy or berry is declined (for example "Gym full") and stops re-reading gyms once berry reserves are reached.
- The gym automation map button is off by default on new installs; existing settings are kept.
- Research automation handles up to 80 claims, deletions and encounter catches every 10 minutes, and says when it pauses at that limit and when it resumes.

## v0.3.5

[Full release notes](docs/releases/v0.3.5.md)

### New features

- **Settings search:** a search field at the top of Settings finds any setting by name, description or common keyword (for example "fake gps" or "light mode"). Tapping a result opens its page and scrolls to it.
- **Grouped settings home:** the category pages are grouped into Play, Automation and App.
- **Exchange gifts with Mateo:** on a Route, PGRazor taps Mateo once you are in range and completes his gift exchange. Pokémon trades are left to you. Find it under Go Plus, Stops & Items → Routes.

### Improvements & fixes

- **Redesigned interface:** settings, the quick menu, overlays, dialogs and the map share one look, with calmer colours and a single accent.
- Settings stay a comfortable width on tablets.
- Status and navigation bar icons follow the light or dark theme.
- Map catches now follow your auto-transfer rules.
- Auto-Raid uses a newly awarded free raid pass instead of stopping when the previous one is spent.
- Routes you walk yourself no longer pause with "your location could not be established".
- The joystick no longer snaps back to the middle while you hold it.

### Contributors

- [@dhanush-c-c](https://github.com/dhanush-c-c): interface redesign and settings search ([#6](https://github.com/jpitty03/PGRazor/pull/6)), ART bridge build fix for Windows ([#5](https://github.com/jpitty03/PGRazor/pull/5)).

## v0.3.4

[Full release notes](docs/releases/v0.3.4.md)

### Improvements & fixes

- Updated to latest game version (0.437.0)
- Gift batch sending skips friends who still have an unopened gift from you, and the pause between gift sends and opens is shorter.
- Auto-Raid closes the "You received a free raid pass" screen itself and keeps the pass.
- When account switching cannot start in a session, the other features keep working on the profile the game started with.

## v0.3.3

[Full release notes](docs/releases/v0.3.3.md)

### New features

- **Shiny Scanner (Experimental):** Automation can check wild Pokémon within 80 m for shinies without catching them. A shiny gets a popup, a phone notification, a ✨ above it on the map and a badge; walking stops and the shiny is held so it can still be caught after it leaves the map. Catch it on the popup opens the encounter, or throws for you once it has left the map. Speed, species and a 24-hour encounter limit are adjustable.
- **VGP+ Catch only shinies:** VGP+ still opens every Pokémon but throws only at shinies and leaves the rest on the map.
- **Encounter counter:** Wild encounters per account over a rolling 24 hours, shown next to the PGRazor title with an optional map badge. It counts encounters made on this device while PGRazor is running.
- **Auto-Raid Stay within:** Limits raids to 1, 2, 5 or 10 km from where the session started, and returns there once when nothing is left in range. No limit is the default.

### Improvements & fixes

- The world map search accepts coordinates and places the destination pin there, ready for Teleport or Walk here.
- The quick menu's Teleport dialog is now "Go to coordinates" and can Walk as well as Teleport.
- Coordinates can be entered with a space as well as a comma.

## v0.3.2

[Full release notes](docs/releases/v0.3.2.md)

### New features

- **UI Updates:** Settings opens on ten categories, each with an icon and a summary of its current values, and each opens its own page with a back button. Display gains a Dark theme switch.
- **VGP+ Catch speed:** Normal, Fast or Fastest shortens the wait before each throw and before the next scan. Normal is the default and keeps the previous timing.
- **Keep costume Pokemon:** Auto-transfer's "Keep event / costume Pokemon" is now two options, so costumes can be kept without keeping every Pokémon caught during an event. Existing settings and backups keep both ticked if the old option was on.

### Improvements & fixes

- The VGP+ status shows why a Pokémon was kept, such as "Kept: IV 90%+", "Kept: shiny" or "Kept: event", instead of "Kept: protected". With Evolve first on it shows "Queued to evolve, then transfer".
- Pokémon lists have a Mighty (GO Wild Area) category covering the GO Wild Area 2026: Global Mighty Pokémon.
- Research auto-catch uses your current VGP+ ball, throw rating and curve settings instead of the defaults.
- Auto-Raid waits for the map to return after leaving a lobby before opening the next gym, taps a gym again if it did not open, and retries raids left for too few players after 3 minutes instead of 10.
- The auto ball rows under Go Plus are renamed "VGP+ auto ball".
- Shundo Sniper throws a Safari Ball at a Mighty shiny while you have any, and goes back to Ultra, Great or Poké Balls if you run out or the game does not accept it.

## v0.3.0

[Full release notes](docs/releases/v0.3.0.md)

### New features

- **Auto Throw:** Throws has a default-off toggle for automatic throws using your throw settings, selected ball and berry, with Always Hit, plus optional Catch on map for tapped wild, lure and incense Pokémon, with a pin above the one being caught. A tap made while VGP+ is busy waits for it, caught Pokémon are removed from the map, and reward Pokémon from Go Pass and research are left for manual throws. Auto-Raid shares the throwing logic and always uses it, even when the toggle is off, with built-in Excellent curveballs.
- **Go Wild November 2026:** Events has separate, default-off Safari Ball preferences for Mighty Pokémon in VGP+ and Auto Ball. Normal ball settings apply when Safari Balls are unavailable or the encounter is ineligible.
- **Auto-Raid:** Automation can find nearby matching raids, travel to them, wait for enough players, battle using your auto-attack settings, and attempt the bonus catch. Run it by going to Automation -> Auto-Raid
- **PGRazor Root (experimental):** A separate installer loads PGRazor into the official game with logs, settings backups, account switching, an on/off switch that takes effect on the next game launch, and an always-available Reboot button. This update needs one reboot to install the new loader; switching afterward needs no reboot, and the choice survives updates.

### Improvements & fixes

- Berry priorities can also be selected in Settings under Catch & summary, using the same preferences as the encounter overlay.
- Quick Catch adds experimental acceleration for Dynamax catch, breakout, and flee animations, with Max-specific speed and cleanup diagnostics.
- Pokémon lists support relevant category filters, including Legendary, Mega-capable, and second- or third-stage evolutions, with selection by name.
- Auto incubate or Skip cutscenes now skips the post-hatch Eggs page by completing the hatch directly. Manually opened Eggs pages remain accessible.
- Hatch outcomes and page-dismissal failure reasons are retained when run logs rotate.
- Rooted startup can resolve Android's loader through its loaded system libraries when the default symbol lookup is unavailable, with more specific failure diagnostics.
- Account restoration waits briefly for the game activity to resume before requesting its restart, avoiding a blocked handoff during sign-in transitions.
- Shundo Sniper waits for account and gameplay readiness before teleporting and shows the blocking reason instead of continuing to display “Checking”.
- Brought the rooted build up to date with v0.2.5 features and Pokémon GO 0.435.2 support, including hook/readiness diagnostics and phone details. Rooted startup logs distinguish waiting for Unity rendering from native library loading.
- Added more cutscene skips, including the "New level unlocks" and other feature-unlock cards. A hidden level-up screen no longer blocks taps for up to 30 seconds.
- Added a startup fallback for phones where features sometimes did not load until the game was restarted. Exported logs now record the reason if it still happens, plus more account and settings details.
- Shundo Sniper: stops and asks you to restart the game when the map stops loading Pokémon, instead of teleporting with no results. It also uses less data and searches the map less often while waiting.
- Run logs keep more history, and PGRazor no longer leaves 5 MB of old files behind each time the game starts.

## v0.2.5

[Full release notes](docs/releases/v0.2.5.md)

### Improvements & fixes

- More useful diagnostics for failed hooks, account readiness waits and VGP+ readiness, with clearer startup failure reasons and background/resume tracking.
- Logs include phone manufacturer/model, Android version
- Reduced repetitive logging and retained key startup diagnostics when logs rotate.

## v0.2.4

[Full release notes](docs/releases/v0.2.4.md)

### New features

- **Local time:** optional draggable clock in General Settings showing the time at your spoofed location.
- **Gym battles:** new "Battle until defeated" toggle to repeat full rounds from the same gym screen, with Smart healing between rounds when enabled for after battle. Uses your existing battle settings; off by default.
- **Evolve before transferring:** evolve new catches once or through all available stages before transferring. Use your current transfer rules or a separate species list; keep protections still apply.
- **Smart battling:** picks counters for the Pokémon you are fighting. It builds your team before gym, raid, and Rocket grunt battles, and swaps to your best counter during gym and Rocket battles. Off by default.

### Improvements & fixes

- Auto incubate dismisses the Eggs page opened after a hatch.
- Adventure Sync prompts are dismissed...hopefully.
- Skip cutscenes fixes
- During Dyndmax battles, Max energy orbs are automatically grabbed.
- Updated to latest game version (0.435.2)
- UI and performance updates

## v0.2.3

[Full release notes](docs/releases/v0.2.3.md)

### New features

- **Battery usage:** lower resolution, 20 FPS cap, or fewer effects (General Settings).
- **Throw variety:** random throw ratings from the ones you pick, under Throws and in VGP+. Off by default.
- **VGP+ catch-only list:** VGP+ catches only the species you choose.
- **Shundo Sniper black screen:** tap Dark on its card; tap the screen to return.

### Improvements & fixes

- Smart healing: new "Always heal fully" item choice.
- Shundo Sniper: starts sooner, moves on faster when its target doesn't appear, and shows missed checks.
- Transfer on catch: new "Keep 0% IV (0/0/0)" option.
- Gym Slotter and Berry Feeder: placing a defender now comes before feeding.
- World map tiles load faster.
- More cutscene skips.

## v0.2.2

[Full release notes](docs/releases/v0.2.2.md)

### New features

- **Skip cutscenes:** Off by default; turn it on under Settings > General Settings.
- **Smart healing:** Heals damaged Pokémon after battles, periodically, or both, choosing the mix of potions (and optionally revives) that wastes the least, so a Pokémon missing 5 HP gets a Potion, not a Max Potion. Choose the HP threshold (below 25%, 50% or 75%, or any HP missing) under Settings > Team Rocket, Gyms, Raids & Dynamax.
- **Shundo Sniper (experimental):** Teleports to 100% IV Pokémon from the PGRazor 100% IV feed (no sign-in needed, you're welcome you greedy bastards), LivePokeMap and PoGoCoordinates, checks each one in the background for shiny and catches only shinies. A shiny found during a cooldown is held until the cooldown ends, then caught. Open it from Automation. Its constant teleporting raises the risk of an account warning or ban, so use an alt account.

### Improvements & fixes

- Team GO Rocket battles: while any Rocket automation option is on, the next Pokémon is picked automatically when one faints.
- Location & overlays is renamed General Settings.
- Team Rocket settings now sit with gyms, raids and Dynamax under Team Rocket, Gyms, Raids & Dynamax.
- World map: PokéStops invaded by Team GO Rocket show darkened with a red R.
- Skip cutscenes also closes the "You're going too fast" warning.
- Teleports and walking could stop moving you on the map until the game was restarted, after the game switched between its location services; your position now keeps updating.
- Research: a selected task whose deletion fails is tried again after 30 seconds and then after 2 minutes, instead of staying in your task list until the game restarts.

## v0.2.1

[Full release notes](docs/releases/v0.2.1.md)

- **Catch chance:** Manual encounters show each ball's chance to catch, from the server's catch rate for that encounter with your berry, throw rating and curveball applied. The server's rate already includes your type medal bonus. Turn it off under Settings > Throws.
- **Auto ball:** Optionally picks the cheapest Poké, Great or Ultra Ball that reaches your target chance when a manual encounter opens and after each escape. A ball you pick by hand is kept until the next escape, and it never uses a Master Ball. Turn it on under Settings > Throws.
- **VGP+ auto ball:** VGP+ can also pick the cheapest Poké, Great or Ultra Ball that reaches your target chance for each throw, using the server's catch rate with your VGP+ berry, throw rating and curveball. It replaces the standard ball; the shiny, IV and CP/level Ultra Ball rules still apply, and it never uses a Master Ball. Turn it on under Virtual Go Plus > VGP+.
- **IV display:** Encounter and Pokémon stats screen IVs show on a light panel like the storage list. On the Pokémon stats screen the panel sits just above the name, in front of the Pokémon. Under Settings > Location & overlays > IV Display, each screen (Encounter, Pokémon stats screen, Pokémon storage list) has one button that cycles Off, Lv · IV · 15/14/12, Lv · IV and Lv · 15/14/12, and the storage list can now show the level too.
- **PvP keep:** Auto-transfer can keep catches with good PvP IVs, with a separate rank for Great League (default top 50), Ultra League (default top 10) and Master League (off by default), counting the Pokémon and anything it evolves into when that species is in PvPoke's top 150 for the league. Set it under Transfer on catch.
- **PvP IV display:** A new PvP format for the encounter, Pokémon stats screen and storage list IVs adds a second row with each league's crest and rank: the IV rank in Great and Ultra League, and the species' PvPoke rank in Master League.
- **PoGoCoordinates feed:** Feeds now asks which service to open: LivePokeMap or PoGoCoordinates. PoGoCoordinates searches Pokémon, raids, quests, weather, Rocket and power spots by IV, level, PvP rank and more, with Discord sign-in for higher result limits or guest use. Each service keeps its own sign-in.
- **VGP incense catches:** Virtual GO Plus and VGP+ now catch Pokémon attracted by your incense, not only wild spawns, with the same VGP+ rules, auto ball and transfer settings.
- **LivePokeMap PvP search:** A new PvP only filter lists just Pokémon ranked within your max rank in the leagues you tick, for example Great League top 50, ignoring the IV, level and size filters. Feed rows show any top-100 Great, Ultra or Little Cup rank.
- LivePokeMap's My Shinies tab and its filter are removed, since LivePokeMap no longer offers My Shinies.
- The quick menu and draggable overlays stay inside the screen, clear of the notch and navigation bar.

## v0.2.0

[Full release notes](docs/releases/v0.2.0.md)

- **Research:** Auto-claims completed field research, auto-deletes the field research tasks you select from a list grouped into Item, Encounter and Event, and can catch waiting field research encounters without the encounter screen, applying your transfer rules. Open it from the quick menu.
- **Hide overlay:** A new quick menu entry makes the game look stock after a confirmation: it hides every PGRazor button, status bar and message, plus the in-game IV text. Tap the screen with three fingers at once to show them again.
- **Storage list IVs:** Shows each Pokémon's IVs under its CP in the Pokémon storage list, as attack/defense/HP, a percentage, or both, colored like the encounter IV overlay. All IV display settings (inventory, encounter and storage list) are now together under Settings > Location & overlays > IV Display.
- **Encounter IVs:** The encounter IV overlay now also shows on field research reward encounters, not only wild spawns.
- **Always Hit:** Now also works when catching after a Max Battle.
- **AR+ throw bonus:** Wild catches now get the AR+ catch bonus.
- **GPX routes:** Starting a GPX route in Autowalk now asks where to begin: from the closest point on the route, from the beginning, or by teleporting to the beginning.
- **Copy coordinates:** The World map has Copy my location and Copy pin location buttons, which center the map on that spot and copy its coordinates. The quick menu Teleport dialog shows your current coordinates with Copy and Favorite buttons; Favorite saves the spot to Favorites under a name you choose.
- Menu options and buttons now look like buttons, with an outline and space between neighbouring buttons.

## v0.1.10

[Full release notes](docs/releases/v0.1.10.md)

- Quick Catch returns to the map faster after a successful catch.
- Added backwards compatibility for older Android versions.

## v0.1.9

[Full release notes](docs/releases/v0.1.9.md)

- Updated compatibility for Pokémon GO 0.435.1.
- Reduced reward-summary flashing during Quick Catch.

## v0.1.8

[Full release notes](docs/releases/v0.1.8.md)

- Group battle checkboxes under Gyms, Raids, and Dynamax, with Gym Slotter & Berry Feeder first inside Gyms. Existing choices are preserved.

- Add Location & overlays > Customize Quick Menu: hide individual menu entries without changing feature settings. Choices are saved per account and included in settings backups; Settings remains accessible.

- Add Automation > Send & Open Gifts: one manually started batch, confirmed progress, Stop, and an option to attempt opening with a full item bag using the game's reward setting. Game eligibility and daily limits still apply.


- Restore automatic gift opening and sending when friend-screen callbacks arrive between native scheduler ticks.

- Reduce VGP+ idle scene scans from up to 10 per second to 1 per second, retaining responsive pending catches and cancellation.

- Preserve the trainer profile's scroll position during background player-stat updates, including VGP+ catches and transfers.

- Make buddy care lighter and usable behind menus: idle checks run once per second, with one scene lookup per evaluation and berry-selection service lookups reduced from up to 5 to 1. Cancellation stays responsive.

- Recover map readiness after a temporary straight-down camera angle instead of permanently stopping camera sampling and leaving VGP or buddy care waiting for the map.

## v0.1.7

[Full release notes](docs/releases/v0.1.7.md)

- Start buddy snapshot sessions with the game's buddy photo context and server-adjusted start time before completing the snapshot. A successful request is reported separately from unverified heart credit.

- Fix map-dependent automation stopping after long sessions; continuous camera updates no longer hit the diagnostic observation limit. Gym overlay now distinguishes map and inventory waits. Session logs rotate at 1 MiB with six recent segments and six diagnostic tails retained.
- Fix gym berry inventory waits: use the game's item-bag feeding operation, remember its cache update across later berry gains, and recover from delayed inventory acknowledgement instead of permanently pausing after five seconds.
- Add an expandable Automation section in Settings and an Automation entry in Quick Menu. Move Mass Evolve there alongside two experimental, manually started tasks.
- Add a Daily Incense session: activate incense in the game, choose a heading from 0 to 359 degrees, then start a straight walk at 10.5 km/h for up to 15 minutes. Stop, manual movement takeover, backgrounding, or lost account/game/location readiness ends the session. Loaded Galarian bird detection blocks VGP and stops the owned walk, attempts the normal encounter tap once, and requests sound/vibration notification. Catch manually; no automatic throw or Master Ball use. No spawn count or timing is guaranteed. Joystick movement releases the idle-walking hold after completion or a bird alert. The live Galarian-bird encounter handoff remains unverified.
- Add a single bounded Remote Gym Feeding batch for gyms with your own deployed defenders. Feed surplus Nanab, then Razz, with optional Pinap and separate reserves; premium berries are excluded. Stop cancels unsent work, server limits still apply, and counters reflect confirmed responses only. No recurring schedule or reward payout is promised. Confirmed accepted feeding and clean Stop behavior on MuMu.
- Add optional Idle walking under Location & overlays. After 3 seconds idle, follow a 10 m-radius circle within 20 m of the starting point, using the selected speed up to 5 km/h. Joystick and routes take priority; speed 0, backgrounding and lost location readiness pause movement. The setting is saved per account and included in backups. Walking distance credit remains game-dependent.
- Expand Gym Slotter, Berry Feeder and VGP+ gym-disc spinning to the 80 m base interaction range, retaining eligibility, cooldown and server-result checks.
- Recover gym discovery after manually viewing a gym. Preserve inventory acknowledgement and timeout safeguards for outstanding actions, and show native pause reasons instead of getting stuck at Starting.
- Show gym-disc activity on VGP+ instead of overwriting the Gym Slotter & Berry Feeder overlay. Gym spinning remains controlled by VGP+.
- Limit the Keep All overlay to manual encounters. VGP and VGP+ continue using the main transfer switch, protection rules and keep list.
- Resume unfinished buddy feeding cycles after selected berries are restocked above reserve. Preserve the remaining feed budget and confirmed cooldowns; existing saved retry timers are not cleared.
- Update the feature guides for gym range and manual encounter transfer controls.
- Note in Settings and the feature guides that Spawn booster can cause lag in busy areas with many nearby Pokémon.
- Reduce overlay work on the game's UI thread: the hidden Settings panel is no longer refreshed every 100 ms, and overlay status text and backgrounds are updated only when they change. Session logs record VGP marker phase changes and periodic positions, spawn-range changes, and event-box results or availability changes plus periodic heartbeats. Idle event-box scan counters do not trigger extra reports.

## v0.1.7-experimental.3

[Full release notes](docs/releases/v0.1.7-experimental.3.md)

- Fix gym deployment-to-feeding transitions latching Paused when a settings, readiness, or gym eligibility check changes before the next request is sent. Recheck unsent work; keep uncertain in-flight outcomes paused. User confirmed recovery across two successful gym deployments on Android.

- Add Auto-spin Gym discs under VGP+, controlled by the VGP overlay, with bag-space checks and per-gym cooldown handling. Gym-disc spinning has been user-verified.

- Gym auto quick/charged attacks now activate Battle on the next-opponent dialog without waiting for the countdown; manual exit and disabled automation cancel continuation.

- Recheck nearby gyms promptly after temporary no-action results instead of excluding them for 60 seconds; keep reserve and retry status visible.

- Add a draggable gym-and-berry overlay that starts/stops the entire Gym Slotter & Berry Feeder while preserving deployment and feeding choices. Active cooldown stops both actions; restart manually after it ends. The master starts off each session. A small status line follows the icon and shows deployment, feeding, and cooldown activity.

- Add Batch evolution: preview a named tag, review candy/item costs and skipped entries, then evolve eligible Pokemon sequentially without opening the cutscene. Include Stop, inventory-confirmed progress, server-reported XP, and optional removal of the selected tag after successful evolution. Preserve other tags and skipped entries; special or ambiguous evolutions are skipped.
- Validate tag-removal request construction during preview and handle replacement Pokemon IDs when confirming evolutions. Evolution and optional tag removal have been user-tested on MuMu.

- Add Walk and Teleport actions to world-map Stop, Gym, and Raid details, including the destination cooldown confirmation.

- Fix Quick Spin losing pending spins during short frame stalls or concurrent settings updates. Continue to revoke automation when settings are disabled or stale.

- Fix buddy care pausing on gift results and carrying a paused state into a newly selected buddy. Wait until the buddy is on the map before opening gifts.
- Add a separate EP overlay visibility setting and compact Clear/Reset controls in the buddy berry-priority picker.

- Consolidate buddy care into the Buddy Emotion Engine dropdown, with ordered berry selection and reserve-aware fallback. Preserve existing berry choices and retire the separate Auto feed buddy control.
- Rename Smart Background Catcher to VGP+ and group its controls under Virtual Go Plus. Gray out dependent settings when their parent is off, while preserving saved choices.

- Keep Buddy Emotion automation independent of location/joystick activation, and show when feeding is blocked by berry reserves, fullness/cooldown, or unavailable game services.

- Add a native Buddy Emotion Engine with automatic snapshots, petting, hunger-based normal-berry feeding, optional gift collection, berry reserves, and a draggable status display using game-reported EP. Preserve recent action history across restarts. Maintenance countdown is an estimate; walking and battles remain manual.

- Fix gym deployment and feeding blocked by an unreliable local closed flag; honor server results and feeding cooldowns, keep placement lockouts separate, and report skipped-gym reasons.

- Fix event collection skipping visible, manually collectable boxes because of an extra local expiry cutoff.

- Add a Gym Slotter & Berry Feeder with separate deployment and feeding switches, Gym-tag priority, optional low-CP fallback, berry reserves, and native request pacing. Deployment and consecutive feeding with Stardust rewards verified on MuMu.

- Add Smart Background Catcher with configurable balls, berries, throw quality, and species priorities. Continue catching while in-game menus are open and consider loaded spawns beyond the standard VGP distance limit, subject to server acceptance.
- Fix Smart Catcher rejecting valid encounter responses with a native VGP error; preserve catch retries and automatic transfer behavior.

- Restore wild-catch cooldown history by preserving native encounter types. Show zero cooldown when no actions are recorded.

- Show the cooldown warning before every user teleport, including coordinates, Favorites, World Map destinations, feeds, hotspots, and in-game map-tap teleport controls.

- Add 14 curated hotspots to the World Map and Quick Menu. Map choices select a waypoint; Quick Menu offers Walk or Teleport, and hotspot teleports show a destination cooldown estimate before confirmation.

- Show a live blue current-location dot on the World Map independently of the red destination pin.

- Add World Map place search for businesses, parks, landmarks, and addresses, biased toward the viewed map area. Selecting a result centers its destination pin; Walk and Teleport remain explicit actions. Search uses Photon/OpenStreetMap and results may be incomplete.

### Using tags for gym defenders and evolution

These controls are included in v0.1.7-experimental.3.

**Gym defenders**

1. In Pokémon GO's Pokémon storage, open **Tags**, create a tag named `Gym`, and apply it to Pokémon you want to deploy. `#Gym` is also recognized, but `Gym` is the simplest name to use.
2. Open **PGRazor Settings → Raids, gyms & Dynamax → Gym Slotter & Berry Feeder**, then enable **Auto-deploy to open Gym slots**.
3. Start the feature with its gym-and-berry overlay icon or **Run Gym Slotter & Berry Feeder**, then stay on the game map near a friendly gym within 40 m with an open slot. VGP does not need to be running. The slotter prefers eligible tagged defenders; favorites, your current buddy, injured or deployed Pokémon, and other ineligible defenders are skipped. It also avoids species already defending that gym.
4. Leave **Allow lowest-CP fallback** off to restrict deployment to your tagged choices. Enable it only if you also want eligible untagged Pokémon considered when none of your tagged defenders can be used. Deployment does not remove the `Gym` tag.

Deployment and berry feeding have separate selection switches; the overlay starts/stops the whole feature without clearing either choice. Feeding does not require tagging the defenders. Enable **Show gym automation overlay** for the draggable gym-and-berry icon. Active cooldown stops both actions; restart manually after it ends. It uses Nanab, then Razz, only above your configured reserves, and respects server refusals and feeding limits.

**Batch evolution**

1. Create a tag such as `Evolve` in Pokémon storage and apply it only to Pokémon you want evolved. You can use another tag name; enter that name in **PGRazor Settings → Batch evolution**.
2. Optionally check **Remove this tag after each confirmed evolution** before previewing. It defaults off. When enabled, it removes only the selected tag from successful evolutions; other tags and skipped or failed entries are preserved.
3. Select **Preview batch** and review the eligible count, candy/item costs, and skip reasons. Favorites, your buddy, deployed Pokémon, eggs, Shadow/purified Pokémon, and conditional or ambiguous evolution branches are skipped.
4. Activate a Lucky Egg yourself if wanted, then choose **Start batch** and confirm. Each selected Pokémon evolves once per batch, even if another evolution is available afterward. **Stop** prevents further requests; an in-flight action may still finish.

If an error appears, check Pokémon storage and the completed count before retrying: the evolution may have succeeded even if tag cleanup failed. The engine does not automatically retry uncertain evolutions.

## v0.1.7-experimental.2

[Full release notes](docs/releases/v0.1.7-experimental.2.md)

- Fix Rocket, Gym, Raid, and Dynamax battle automation observing natural game callbacks.
- Resume VGP after confirmed inventory cleanup; query selected item counts and process large cleanup batches incrementally.
- Allow other boxes to collect after a missing encounter-animation callback while preserving late-screen suppression.

- Keep nearby autowalk's default at 50 stops while allowing counts up to all currently loaded unique PokéStops and Gyms. The displayed maximum follows nearby availability; leaving the count blank selects All.

## v0.1.7-experimental.1

[Full release notes](docs/releases/v0.1.7-experimental.1.md)

- Add an Events screen and a Halloween toggle to open visible boxes and skip encounter screens.
- Rewrite the gameplay runtime in compiled native C++ and Java.
- Fix buddy berry feeding on MuMu and Routes pausing during location updates.
- Stop periodic full inventory scans when auto-discard is disabled. Item settings request counts while visible, and berry controls query only berry stock; unchanged catalogs are no longer republished.
- Fix the native VGP pilot pausing after an unsent request is refused during a routine settings refresh. Restrictive settings still stop requests; uncertain outcomes remain paused.

## v0.1.6

[Full release notes](docs/releases/v0.1.6.md)

- Add Switch account to the Quick Menu and deletion of inactive saved accounts, including their remembered sessions and local profile data.

- Add experimental account profiles under Settings for Google/PTC sign-in, with separate settings, last location, cooldown history, favorites and saved routes. Switching stops automation and restores an encrypted saved session after restarting; each account needs an initial sign-in, with normal sign-in fallback when its session expires.

- Show the PGRazor version beside the theme button in Settings.

- Automatically dismiss Adventure Sync prompts when location spoofing is enabled and Android location permission is denied.

- Add experimental in-game Route walking from the quick menu: discover nearby Routes, choose the shortest total walk, follow the recorded path, and confirm rewards before continuing, with a configurable completion limit and a draggable icon for live path details.

## v0.1.5

[Full release notes](docs/releases/v0.1.5.md)

- Add an Always hit throw option that converts missed ball collisions into hits while preserving normal catch outcomes.
- Preserve the LivePokeMap login form during password-manager autofill and support username/password autofill hints.
- Use one latitude, longitude field for quick-menu teleport, accepting coordinates with or without a space after the comma.

## v0.1.4

[Full release notes](docs/releases/v0.1.4.md)

- Ship one APK for ARM64 Android phones and MuMu, selecting the appropriate runtimes automatically.
- Connect MuMu's Android controls to translated ARM gameplay hooks for Quick Catch, VGP, berries, transfers, IV display, and other native features.
- Fix early permission initialization so spoofing can start with app location permission denied.
- Adapt gift dialog observation and executable-code validation for MuMu while retaining the existing phone runtime path.

## v0.1.3

[Full release notes](docs/releases/v0.1.3.md)

- Ask before a game-map tap stops a planned route or Autowalk; cancelling keeps the route running.

- Avoid replacing the native location-update method; normalize provider events through listener adapters to address Android runtime dispatch crashes.

- Add My location centering and a direct Clear route action to the world map.

- Import GPX waypoints, routes, and tracks; save and export routes from the world map and choose saved GPX routes in Autowalk.

- Recover Dynamax attack controls from the active battle when their setup callbacks were missed, allowing automatic quick and charged attacks to start.
- Vary the circle radius within the selected Nice, Great, or Excellent throw band, preserving one sampled value across a throw's submit/hit callbacks.
- Separate native feature state machines, GPS delivery, VGP/toast policy, and map tile/POI layers into modules with explicit ownership.
- Split the settings menu into named section builders and refresh binders, share theme styling, and stop item-dialog polling when its panel closes.
- Save settings through an ordered background writer, with flush checks for export/import and protection against stale reloads after a failed save.
- Discover all device-free test suites in CI, replace moved-feature source-slice fixtures with module tests, and record hashes for composed runtime scripts and their sources.
- Keep map tile requests tracked until their completion callback runs, avoiding a queue-overflow race during viewport changes.
- Restore catch animation speed and release IV labels during cleanup even when the runtime clock fails.

## v0.1.2

[Full release notes](docs/releases/v0.1.2.md)

- Allow location spoofing with Android's system Location switch off or the app's location permission denied. System Location can stay enabled for other apps; disabling spoofing restores normal device-location requirements.

- Keep spoofed location accuracy, timestamps, and provider status consistent when real GPS updates arrive.

- Make the joystick more transparent with no backing panel, retaining the drag handle; add a tap-to-walk/double-tap-to-teleport game-map mode.

- Add saved 100%, 75%, 50%, and 25% map-overlay UI scale presets under Location & Overlays.

- Simplify the catching berry overlay to an icon/count and add three saved berry priorities with inventory fallback, including out-of-stock selections.

- Add a searchable custom species keep list and optional persistent Keep All transfer overlay, shared by manual and VGP catches and included in settings backup.

- Allow VGP to run while other in-game screens are open; exclude the current manual encounter target and keep world markers map-only.

## v0.1.1

[Full release notes](docs/releases/v0.1.1.md)

- Restore the saved Location spoofing toggle; disabling returns to device location and stops simulated movement.

- Add separate saved IV/level display toggles for encounters and owned Pokémon details, included in settings export/import.

- Quick Catch can skip creating the post-catch details screen for confirmed manual catches, preserving auto-transfer and the game's dismissal callback. Unsupported paths retain normal dismissal.

- Quick Catch also shortens the successful-catch presentation wait to 100 ms starting with the first catch. Summary dismissal and auto-transfer retain their existing completion checks.

## v0.1.0

[Full release notes](docs/releases/v0.1.0.md)

- Fix Google sign-in by opening Google authentication in the system browser.
- Add optional Discord release role pings.

- Pause automated gym, raid, and Dynamax attacks and dodges while the Pokémon switch picker is open; resume after it closes.

## v0.1.0-alpha.4

[Full release notes](docs/releases/v0.1.0-alpha.4.md)

My Shinies, expanded Feed display filters and local presets, plus portable settings export/import.

## v0.1.0-alpha.3

[Full release notes](docs/releases/v0.1.0-alpha.3.md)

Quick menu, map layers and routes, LivePokeMap integration, movable overlays, unlimited egg incubation, VGP improvements, Discord footer, and restored Pokémon GO launcher label.

## Earlier pre-release work

- Rename the project, Java namespace, assets, settings, logs, signing alias, and tooling to PGRazor throughout; remove legacy settings migrations. A fresh installation is required.

- Added independent XXS and XXL keep rules for caught-Pokémon transfers, shared by manual catches and VGP.
- Changed the VGP settings switch to control overlay visibility; the overlay power button starts/stops VGP and displays ON/OFF.
- Added a compact VGP activity display, projected target marker, caught-ID transfer integration, and item cleanup sequencing.
- Introduced private single-APK packaging and a guarded GitHub Actions prerelease workflow.
- Prepared source-only CI artifacts, build/contribution documentation, licensing notices, and repository exclusions.

The new single-APK release path and latest UI changes still require device testing.

Earlier release notes are available on [GitHub Releases](https://github.com/jpitty03/PGRazor/releases).
