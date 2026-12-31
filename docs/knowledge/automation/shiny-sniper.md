# Shiny Sniper in PGRazor

## Is Discord sign-in mandatory for Shiny Sniper?

Yes. Join the PGRazor Discord server, then open **Automation → Shiny Sniper → Sign in**. Check which Discord account the browser shows before authorizing. It must be the account that joined the server. This check applies even if you only select a third-party feed. A provider may also require a separate login or subscription.

## Why am I being asked to share my map?

Shiny Sniper needs **Live map sharing** while it runs. **Share & Start** turns on sharing and starts the search. Choose **Cancel** to leave sharing off. Signing in to Discord alone does not enable sharing.

## What does Shiny Sniper do and what do I need to use it?

Shiny Sniper walks or teleports to wild Pokémon from the feeds, opens each one to check whether it is shiny, and catches only shinies unless you turn on Catch non-shiny too. It is for members of the PGRazor Discord server, so you sign in with Discord first. Pick at least one source before starting. It never stays on after a restart.

## Which sources and filters can I set?

Sources include the PGRazor feed, LivePokeMap with sign-in, the slower PoGoCoordinates, and iPlateau for 100 percent IV sightings. Set Min IV from 100 percent down to Any IV, choose species, and set a maximum distance from your start. You can also walk to each Pokémon, add an extra wait after cooldown, and catch only Pokémon that have a background.

## Can I run Autopilot while Shiny Sniper walks?

Yes. Select **Walk to each Pokémon** and turn on **Autopilot** separately. Autopilot can spin stops and catch other Pokémon using its own settings, including while Sniper waits for cooldown. Sniper gets first choice of its current target. Autopilot briefly waits to throw while Sniper makes a catch.

Teleport mode pauses Autopilot. If you change travel mode during a search, the new mode applies to the next target. Autopilot’s timer, limits and cooldown settings still apply.

## How do I use Pinaps to collect Candy for one species?

In **Shiny Sniper**, choose the species and set **Berry override** to **Pinap Berry**. To catch regular Pokémon too, turn on **Catch non-shiny too**. Leave **Exclude a species after catching it** off so Sniper keeps looking for that species.

The override applies to every Sniper catch that matches your filters, including shinies. Choose up to three berries in order. Sniper uses the first one in stock before each throw. If all your choices run out, it throws without a berry. Choose **Default** to restore Golden Razz followed by Razz. Autopilot and manual catches keep their own settings.

## Can I skip species I don’t want or already caught?

Open **Exclude species** in Shiny Sniper and pick the Pokémon to skip. It works with all species or your own selection, and an excluded species is always skipped. Turn on **Exclude a species after catching it** to add each catch and its whole evolution family to that list. After a catch, the result line says “family excluded”. Open **Exclude species** to check the list or remove a species again. Pokémon that were already in your storage are not added automatically.

## Can I search for a female or male Pokémon?

Shiny Sniper has no gender filter. Selecting a species includes both sexes if the species has both. Choosing Snorunt, for example, does not limit results to female Snorunt.

## Why does walking find fewer targets?

**Walk to each Pokémon** checks whether you can reach the target before it disappears. Check your speed in **Settings → Location & Map → Walking speed**. A speed of zero pauses walking. **Max distance from start** sets the search boundary around your starting point.

## Can I skip spawns without an encounter ID?

Turn on **Only spawns with an encounter ID** in Shiny Sniper. This skips listings that need the map to load to find the Pokémon by species and location. You may see fewer targets. An ID doesn’t guarantee the Pokémon is still there.

## Why does Shiny Sniper miss a Pokémon when the feed shows time left?

The PGRazor feed uses the game's despawn time when someone reports it for that encounter. Otherwise, the time may come from a nearby matching spawn or an estimate. The Pokémon can disappear before that estimate runs out. Shiny Sniper also moves on if the game repeatedly says the encounter is closed. That counts as a miss even if the map is still loading.

## Why is it waiting or not catching?

Sniper holds the encounter in the background while it waits for the estimated cooldown and any extra wait you selected. The regular catch screen stays closed. Stopping Sniper releases that encounter. If sign-in fails, check your Discord membership and sign in again.

## What are the risks and what if the map gets stuck?

Constant teleporting and remote catching raise the risk of an account warning or ban, so use a spare account for it. If the game stops following teleports or the map stops loading, Shiny Sniper stops and either starts again after a few minutes or asks you to restart Pokémon GO and turn it on again.
