# Nest reports

A nesting species appears repeatedly at an increased rate within a particular area. Migrations and events can change the species. An admin should check the location and dates with the reporting community before publishing. The app validates file structure and dates only.

## Prepare a release

1. Open [the offline editor](../tools/nest-list.html) in a browser. Enter the Pokédex number, location, source and both UTC times for each current report. Download **nests.csv**.
2. Replace [the release list](../pgrazor/assets/tours/nests.csv) and include it in the release commit. Keep just the header when there are no current reports. Never fill the list from a single spawn, park outline or guessed migration.
3. Run `python -B pgrazor/build.py --test-only`. The Android parser also checks the release file during builds. Preview, rooted and nonroot packages use the same asset. No server configuration is needed.

## Between releases

Share the file or its CSV text. Players open **Feeds → Nests → Import**, choose a file or paste the text, review the counts and tap **Save**. Personal reports stay on the current profile. Clearing imports leaves release reports intact. The editor holds work only until closed.

Use UTF-8 with one report per line. Include this header in the release asset. It is optional for personal imports.

```csv
dex,lat,lon,reported_utc,expires_utc,place,source
```

Use numeric IDs from 1 through 1025, decimal coordinates with up to eight fractional digits, and UTC times in `YYYY-MM-DDTHH:mmZ` or `YYYY-MM-DDTHH:mm:ssZ` format. Use plain names of up to 120 characters for place and source. Quote fields containing commas and double any embedded quotes. Each list is limited to 2,000 reports and 512 KiB.

Only reports within their stated time interval appear. Expiry is exclusive. Imports skip inactive records. For an identical species and coordinates the active release takes precedence. A newer report replaces an older personal one. Duplicate keys within a file or invalid rows reject the whole import. A pin identifies the supplied location. No boundary or spawn frequency is inferred.
