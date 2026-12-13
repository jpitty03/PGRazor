# Shared GPX routes

In **PokéStop Tour → Stamp rallies**, search by a stop, city or reward. In Auto-walk or World Map, use **Saved routes → Route library** for both stamp routes and walks. The GPX label identifies shared files. GO Dex keeps its own event dates, prefecture groups and closest-pair rules.

## Choose part of a route

Open a shared GPX with several stops and tap **Choose stops**. With a valid map position the nearest stops appear first. Search for another stop, tap individual rows or use **Add shown** for all matches. Changing the search keeps earlier selections. **Clear** removes all selections, including hidden ones.

**Preview** shows the selected stops in the original GPX order. Back returns to the picker with your choices intact. **Review** in Stamp rallies opens the saved tour with that set of coordinates or creates one for the new set. A subset has its own progress. **Load** in Route library creates a walking draft. Neither action starts travel. The game determines whether stamps are available.

## Find missed stops

Open **Automation → PokéStop Tour**, tap a saved tour and choose **View progress**. Enter part of a name or an original stop number such as `#12`. Tap **All stops** to filter by result. **Pending or missed** shows unvisited stops and failed visits. **Stamped** includes stops that were already stamped. **Spun only** is separate. The visited total counts every attempted stop, including misses.

Tap **GPX order** to put nearby stops first. Distances are straight lines from your current map position. Tap a row to see its pin. To work with the results as a group, choose **Open draft** when the tour is stopped or **Export GPX** to save a file. Both use the displayed subset in the original tour order. You can reorder the draft in World Map. Opening a draft leaves you stationary and preserves tour progress. The file contains names and coordinates only.

Tours and their settings belong to the active profile. The first profile keeps tours saved before this update. Reopening the same set of coordinates fills missing names without changing your tour name, existing labels, order or results. A changed set creates a separate tour. A tour combines GPX segments and counts an exact coordinate once. Files with over 5,000 unique stops are rejected in full. Split a large tour into smaller GPX files.

## Record a walk

1. Open **Auto-walk → Record a walk → Start recording**. Use the joystick or follow a route. The recorder uses your in-game position and never requests phone GPS.
2. Tap the floating recording status or return to **Auto-walk**. Choose **Mark this stop** wherever you want to return. Each mark gets a number. Closing the panel keeps recording.
3. Tap **Finish recording**. Any active walk continues. The full path keeps turns and marks. With two or more marks, **Use marked stops only** connects those stops directly. **Reverse direction** works with either choice.
4. Choose **Preview on map** to edit a copy, **Save to routes** to keep it in the current profile, or **Export GPX** to share a file. Use **Discard recording** to clear the temporary copy before starting another. Saved copies stay intact.

Teleporting, leaving the foreground, losing location controls or reaching 5,000 points ends the recording. Review the path in Auto-walk when you return. Save before switching profiles or closing the app. Unsaved recordings live only in memory.

## Save the rest of a walk

After starting a draft, tap the movable walk overlay and choose **Upcoming stops**. You can also tap the progress text on World Map. The list follows your walking order. Each row shows the distance along the route and estimated time from your current position at the selected speed. Tap a row to see its pin. At speed zero you can still review distances.

Use **Save remaining** to keep a copy in **Saved routes** for this profile. **Export GPX** opens the system file picker, which may interrupt movement. If a walk is interrupted, you can still open **Auto-walk → Upcoming stops** during the same session without resuming it. Save a copy before closing the app if you want to keep the rest of the walk.

The copy starts at the next destination and follows the remaining points once, including pending detours. A loop ends when you return to its starting stop. A round trip includes the walk home. The copy carries names and coordinates. It does not carry speed, repeat settings or stamp results. If detours or the lap finish bring the count over 5,000, the app tells you how many more points to reach before saving.

## Update the library

1. Open [the offline editor](../tools/shared-routes.html) in a browser. Use **Open library** to read the current [community.gpx](../pgrazor/assets/tours/community.gpx) from the target repository. Every publication replaces the full list.
2. **Add GPX files** accepts ordinary waypoints, routes and tracks. Each route or track segment becomes a separate entry. As in the Android GPX reader, standalone waypoints are used only when no route or track has points. Repeated stops inside a route are preserved.
3. Check each name and region. Set **Walks only** or **Stamp rallies and walks**. Optional dates include both the first and last day in the player's local calendar. Verify event details before listing a stamp route.
4. Download **community.gpx** and replace `pgrazor/assets/tours/community.gpx`. Run `python -B tools/check.py` with Android SDK sources available. Review the GPX diff and publish the file to the build repository's public `main` branch. To withdraw every route, open the previous edition, remove all entries and publish the confirmed empty download.

The editor works locally. It never uploads files. The library limit is 100 routes, 5,000 stops per route, 10,000 stops total and 2 MiB. GPX 1.1 route names, descriptions, types and stop names are standard fields. The editor adds publication time, route IDs, optional dates and expected counts. Third-party tools can drop these extensions when resaving, so use the editor for the final download.

## Availability

The APK carries an offline copy. The app checks the public GPX when a library opens and while it stays open, at most every six hours after success. Failed checks retry after 15 minutes when the library is open. The repository comes from the build, using the same rules as [Nests](NESTS.md). No server setup, player credentials, personal files or position data are needed for updates.

The GPX and GO Dex downloads have separate caches and schedules. The last valid GPX survives an unavailable network, an incomplete download or an older edition. An update can remove a shared entry without deleting an existing saved tour or its progress. If a preview becomes outdated, choose the route again before loading.
