# Shiny Sniper in PGRazor

## Is Discord sign-in mandatory for Shiny Sniper?

Yes. Join the PGRazor Discord server, then tap **Sign in with Discord** at the bottom of Settings or use **Automation → Shiny Sniper → Sign in with Discord**. Check which Discord account the browser shows before authorizing. It must be the account that joined the server. This check applies even if you only select a third-party feed. A provider may also require a separate login or subscription.

## Why am I being asked to share my map?

Shiny Sniper needs **wild encounter sharing** while it runs. **Share & Start** turns on sharing and starts the search. Choose **Cancel** to leave sharing off. Signing in to Discord alone does not enable sharing.

## What does Shiny Sniper do and what do I need to use it?

Shiny Sniper walks or teleports to wild Pokémon from the feeds, opens each one to check whether it is shiny, and catches only shinies unless you turn on Catch non-shinies. It is for members of the PGRazor Discord server, so you sign in with Discord first. Pick at least one source before starting. It never stays on after a restart.

## How do I start a search?

Open **Automation → Shiny Sniper**. Under **Targets**, tap **Pokémon** to pick species. For a nest, enable **PGRazor Live** and set **Minimum IV · PGRazor Live** to **Any**. Choose at least one feed under **Sources** and check its coverage. Each source has its own search area, even when **Max distance from start** is set to **No limit**.

Review **Catching** and **Movement**, then tap **Start**. The header shows the current search and counts for checked, shiny and caught Pokémon. Expand **Session activity** for recent results. Closing the screen leaves an active search running. Tap **Stop** to end it.

## Can I search for lower IVs on just one feed?

Yes. Sign in to that provider under **Feeds**, then enable it in **Shiny Sniper → Sources**. Tap **Customize**, choose an IV range, level range or species, and tap **Apply**. Other providers stay on **Hundos only** unless you customize them too. Choose **Hundos only** in the editor to reset that feed. Signing out of the provider also resets its Sniper filters.

Your target species and maximum distance still apply. A provider’s species list can narrow your targets. If the lists have no species in common, Sniper skips that search. Some maps only offer lower IVs within 5 km. The filters in the main **Feeds** screen stay separate.

## Can I apply my transfer rules to Sniper catches?

Under **Catching**, tap **Review transfer rules** to edit the same settings as **Pokémon & Transfer**. Enable **Transfer new catches**, tap **Done**, then turn on **Use transfer settings** in Shiny Sniper. The rules also apply to shinies. Both **Review transfer rules** and **Manage modules** open over Shiny Sniper. Tap **Done** or use Back to return.

## Can I run Autopilot while Shiny Sniper walks?

Yes. Select **Movement → Walk** and turn on **Autopilot** separately. Autopilot can spin stops and catch other Pokémon using its own settings, including while Sniper waits for cooldown. Sniper gets first choice of its current target. Autopilot briefly waits to throw while Sniper makes a catch.

Teleport mode pauses Autopilot. If you change travel mode during a search, the new mode applies to the next target. Autopilot’s timer, limits and cooldown settings still apply.

## How do I use Pinaps to collect Candy for one species?

In **Shiny Sniper**, choose the species and set **Berry priority** to **Pinap Berry**. To catch regular Pokémon too, turn on **Catch non-shinies**. Leave **Exclude family after catch** off so Sniper keeps looking for that species.

The override applies to every Sniper catch that matches your filters, including shinies. Choose up to three berries in order. Sniper uses the first one in stock before each throw. If all your choices run out, it throws without a berry. Choose **None** to skip berries on every throw, including retries. Choose **Default** to restore Golden Razz followed by Razz. Autopilot and manual catches keep their own settings.

## Can I skip species I don’t want or already caught?

Open **Exclude species** in Shiny Sniper and pick the Pokémon to skip. It works with all species or your own selection, and an excluded species is always skipped. Turn on **Exclude family after catch** to add each catch and its whole evolution family to that list. After a catch, the result line says “family excluded”. Open **Exclude species** to check the list or remove a species again. Pokémon that were already in your storage are not added automatically.

## Can I search for a female or male Pokémon?

Shiny Sniper has no gender filter. Selecting a species includes both sexes if the species has both. Choosing Snorunt, for example, does not limit results to female Snorunt.

## Why does walking find fewer targets?

In **Movement → Walk**, Sniper checks whether you can reach the target before it disappears. Check your speed in **Settings → Location & Map → Walking speed**. A speed of zero pauses walking. **Max distance from start** sets the search boundary around your starting point.

## Can I skip spawns without an encounter ID?

Turn on **Advanced settings → Require encounter ID** in Shiny Sniper. This skips listings that need the map to load to find the Pokémon by species and location. You may see fewer targets. An ID doesn’t guarantee the Pokémon is still there.

## Why does Shiny Sniper miss a Pokémon when the feed shows time left?

The PGRazor feed uses the game's despawn time when someone reports it for that encounter. Otherwise, the time may come from a nearby matching spawn or an estimate. The Pokémon can disappear before that estimate runs out. Shiny Sniper also moves on if the game repeatedly says the encounter is closed. That counts as a miss even if the map is still loading.

## Why is it waiting or not catching?

Sniper holds the encounter in the background while it waits for the estimated cooldown and any extra wait you selected. The regular catch screen stays closed. Stopping Sniper releases that encounter. If sign-in fails, check your Discord membership and sign in again.

## What are the risks and what if the map gets stuck?

Constant teleporting and remote catching raise the risk of an account warning or ban, so use a spare account for it. If the game stops following teleports or the map stops loading, Shiny Sniper stops and either starts again after a few minutes or asks you to restart Pokémon GO and turn it on again.
