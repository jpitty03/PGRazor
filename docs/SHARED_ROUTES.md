# Shared GPX routes

In **PokéStop Tour → Stamp rallies**, search by a stop, city or reward. In Auto-walk or World Map, use **Saved routes → Route library** for both stamp routes and walks. The GPX label identifies shared files. GO Dex keeps its own event dates, prefecture groups and closest-pair rules.

## Choose part of a route

Open a shared GPX with several stops and tap **Choose stops**. With a valid map position the nearest stops appear first. Search for another stop, tap individual rows or use **Add shown** for all matches. Changing the search keeps earlier selections. **Clear** removes all selections, including hidden ones.

**Preview** shows the selected stops in the original GPX order. Back returns to the picker with your choices intact. **Review** in Stamp rallies opens the saved tour with that set of coordinates or creates one for the new set. A subset has its own progress. **Load** in Route library creates a walking draft. Neither action starts travel. The game determines whether stamps are available.

## Update the library

1. Open [the offline editor](../tools/shared-routes.html) in a browser. Use **Open library** to read the current [community.gpx](../pgrazor/assets/tours/community.gpx) from the target repository. Every publication replaces the full list.
2. **Add GPX files** accepts ordinary waypoints, routes and tracks. Each route or track segment becomes a separate entry. As in the Android GPX reader, standalone waypoints are used only when no route or track has points. Repeated stops inside a route are preserved.
3. Check each name and region. Set **Walks only** or **Stamp rallies and walks**. Optional dates include both the first and last day in the player's local calendar. Verify event details before listing a stamp route.
4. Download **community.gpx** and replace `pgrazor/assets/tours/community.gpx`. Run `python -B tools/check.py` with Android SDK sources available. Review the GPX diff and publish the file to the build repository's public `main` branch. To withdraw every route, open the previous edition, remove all entries and publish the confirmed empty download.

The editor works locally. It never uploads files. The library limit is 100 routes, 5,000 stops per route, 10,000 stops total and 2 MiB. GPX 1.1 route names, descriptions, types and stop names are standard fields. The editor adds publication time, route IDs, optional dates and expected counts. Third-party tools can drop these extensions when resaving, so use the editor for the final download.

## Availability

The APK carries an offline copy. The app checks the public GPX when a library opens and while it stays open, at most every six hours after success. Failed checks retry after 15 minutes when the library is open. The repository comes from the build, using the same rules as [Nests](NESTS.md). No server setup, player credentials, personal files or position data are needed for updates.

The GPX and GO Dex downloads have separate caches and schedules. The last valid GPX survives an unavailable network, an incomplete download or an older edition. An update can remove a shared entry without deleting an existing saved tour or its progress. If a preview becomes outdated, choose the route again before loading.
