# Nest reports

**Feeds → Nests** opens a directory of dated reports without starting Nearby. It shows the nearest locations first. Search by Pokémon, Pokédex number, place or source. The Stardust filter and Nearby targets apply here too. Tap a report to check its dates or open the pin on the World Map.

A nesting species appears repeatedly at an increased rate in a particular area. Migrations and events can change the species. The app never treats a GPX route, a park boundary or a single sighting as evidence of a nest.

## Publish an update

1. Open [the offline editor](../tools/nest-list.html) in a browser and choose the current [nests.gpx](../pgrazor/assets/tours/nests.gpx). Each publication replaces the whole shared list.
2. Check the species, location, source and dates with the reporting community. Add, edit or remove reports. To copy coordinates from an ordinary GPX, open it and select a waypoint, track or route point. This keeps the existing list and fills in the location. Enter both times in UTC.
3. Download **nests.gpx** before closing the editor. Replace `pgrazor/assets/tours/nests.gpx` in the public repository. Run `python -B pgrazor/build.py --test-only` and review the diff before merging to `main`. To withdraw every report, use **Download empty publication** and publish that file.
4. Once players have a build with automatic updates, changes to this file reach them without another APK or any server settings. The editor works locally and never pushes to GitHub.

The build uses the PGRazor repository identified by GitHub Actions or the checkout’s GitHub origin. A source archive without either defaults to `jpitty03/PGRazor`. Only public files on `main` work. Opening the directory checks for updates when due. Successful checks last six hours. After a failure the app retries after 15 minutes while open or on the next eligible visit. No player coordinates or personal reports are sent with this request.

The app starts with the bundled GPX and the last valid saved update. It keeps the newer one and ignores failed, partial, older, future-dated or conflicting downloads. Reports disappear at their stated expiry even offline. A newly published empty list deliberately withdraws the shared reports.

## Sharing a GPX directly

Under **Feeds → Nests → GPX → Choose GPX**, open a shared nest file, review the changes and tap **Save**. Personal copies stay in the current profile. Clearing them leaves published reports intact. For an exact species and location match, the active published report takes priority. Imports skip inactive records and older duplicates. An ordinary GPX opens a choice of routes for the map builder without starting a walk.

## File format

The editor writes GPX 1.1. Each waypoint supplies latitude, longitude, report time, place name and source in standard GPX fields. The extension namespace is `urn:pgrazor:nests:1`. Each waypoint has an `extensions` element containing a `pg:nest` element with `dex` and `expires` attributes. The file's metadata includes a UTC publication time and an `extensions` element with `pg:catalog` and its waypoint `count`. Use a newer publication time for every change, including corrections and withdrawals. Personal GPX files can omit the catalog metadata.

Use numeric IDs from 1 through 1025, decimal coordinates with up to eight fractional digits and UTC times in `YYYY-MM-DDTHH:mm:ssZ` format. Place and source names are limited to 120 characters. The maximum is 2,000 reports and 2 MiB. A duplicate species and coordinate pair or an invalid report rejects the whole list. An editor that strips GPX extensions will leave ordinary locations without nest details.
