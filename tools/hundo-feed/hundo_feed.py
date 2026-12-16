#!/usr/bin/env python3
"""PGRazor hundo feed: polls a configured provider's 100% IV list and publishes it as a
static JSON file, so the app can read it without each user signing in.

Runs on a server (systemd: hundo-feed.service). Standard library only. Configuration comes from the
environment (see hundo-feed.env.example):

  HUNDO_SOURCES               several sources merged, e.g. pogocoordinates,citymaps (overrides HUNDO_PROVIDER)
  PGRAZOR_LIVE_URL, PGRAZOR_LIVE_TOKEN  the pgrazorlive source: PGRazor Live's /v1/hundos address and its bearer token
  PGRAZOR_LIVE_INTERVAL, PGRAZOR_LIVE_ASSUME_SECONDS  seconds between reads (30) and how long a spawn is listed after it was last seen (1200)
  CITYMAP_HOSTS, CITYMAP_INTERVAL  the city PokeMaps citymaps reads (default all five) and seconds between reads
  LPM_USERNAME, LPM_PASSWORD   the LivePokeMap account
  HUNDO_PROVIDER              livepokemap (default) or pogocoordinates
  POGO_TOKEN                  PoGoCoordinates bearer token (no Bearer prefix)
  POGO_COORDINATE_MODE        exact (default) or map (approximate coverage, no reveals)
  POGO_TILE_DEGREES           map mode grid size: 15, 30 (default), 45, 60
  POGO_BOUNDS                 south,north,west,east (default worldwide, split into eight regions)
  POGO_REVEALS_PER_POLL        exact-coordinate reveal budget (default 1, shared across regions)
  POGO_LOOKUP_RESULTS          results requested per region (default 100; VIP allows 500)
  POGO_REVEAL_PAUSE_SECONDS    spacing between exact-coordinate requests (default 1)
  HUNDO_OUT                    where to write the file, e.g. /var/www/example.com/pgrazor/hundos.json
  HUNDO_INTERVAL               seconds between polls (default 30 for LPM / 300 for PoGo, at least 15)
  HUNDO_STATE                  where the session token is kept (default /var/lib/hundo-feed/token)

A second, standalone mode is the Golbat raid webhook listener:

  --source golbat-raid         listen for Golbat raid webhooks (ignores HUNDO_SOURCES/HUNDO_PROVIDER)
  GOLBAT_RAID_LISTEN           host:port to listen on (default 127.0.0.1:8080)
  GOLBAT_RAID_TOKEN            optional bearer token required on POST
  GOLBAT_RAID_INTERVAL         published interval_s (default 60)
  GOLBAT_RAID_OUT / --out      output file (falls back to HUNDO_OUT)

It writes {"v":1,"fetched_ms":...,"interval_s":...,"source":"golbat-raid","raids":[...]} and
serves GET /health. See the README for the compact raid fields.

The file is a compact list, written atomically (temp file + rename):

  {"v": 1, "fetched_ms": <ms>, "interval_s": 30,
   "hundos": [[encounter_id, dex, form, lat, lon, despawn_ms, cp, level], ...]}

encounter_id is a decimal string (64-bit). Only 100% IV Pokemon (15/15/15) with at least a minute left
are kept; everything else in LivePokeMap's response (forts, stations, other fields) is dropped.
"""
import json
import argparse
import hmac
import http.server
import math
import os
import re
import sys
import threading
import time
import urllib.error
import urllib.request
import urllib.parse

BASE = "https://play.livepokemap.com"
POGO_API = "https://coordinates-api.pokemongopro.com"
USER_AGENT = "PGRazor-hundo-feed/1.0 (+https://github.com/jpitty03/PGRazor)"
TIMEOUT_S = 20
WORLD = (-85.0, 85.0, -180.0, 180.0)  # min_lat, max_lat, min_lon, max_lon
MAX_TILE_LON = 90.0  # widest tile below the whole map: LivePokeMap sends nothing for a 180 degree one
MIN_TILE_DEG = 1.0  # a tile side this short is not halved again
TILE_PAUSE_S = 1.0  # pause between tile requests
RESET_POLLS = 40  # start again from one whole-map request this often, so tiles do not stay small for ever
GOLBAT_MAX_BODY = 1024 * 1024  # webhook bodies are small; larger ones are refused without reading them
GOLBAT_MAX_RAIDS = 5000  # one feed keeps at most this many active raids
GOLBAT_SOURCE = "golbat-raid"


def log(message):
    print(time.strftime("%Y-%m-%d %H:%M:%S"), message, flush=True)


class FeedError(Exception):
    def __init__(self, message, status=0, retry_after=0):
        super().__init__(message)
        self.status = status
        self.retry_after = retry_after


def request_json(base, path, body=None, token=None):
    request = urllib.request.Request(base + path, data=json.dumps(body).encode("utf-8") if body is not None else None,
                                     method="POST" if body is not None else "GET")
    request.add_header("Content-Type", "application/json; charset=utf-8")
    request.add_header("Accept", "application/json")
    request.add_header("User-Agent", USER_AGENT)
    if token:
        request.add_header("Authorization", "Bearer " + token)
    if base == POGO_API:
        request.add_header("Referer", "https://pogocoordinates.com/")
        request.add_header("Origin", "https://pogocoordinates.com")
    safe_path = "/reveal/[redacted]" if path.startswith("/reveal/") else path
    try:
        with urllib.request.urlopen(request, timeout=TIMEOUT_S) as response:
            return json.loads(response.read().decode("utf-8"))
    except urllib.error.HTTPError as error:
        retry = error.headers.get("Retry-After") if error.headers else None
        try:
            retry_s = max(0, int(retry)) if retry else 0
        except ValueError:
            retry_s = 0
        # This provider also returns cooldown seconds in detail.retry_after.
        try:
            detail = json.loads(error.read().decode('utf-8')).get('detail', {})
            if isinstance(detail, dict):
                seconds = float(detail.get('retry_after') or 0)
                if math.isfinite(seconds):
                    retry_s = max(retry_s, math.ceil(seconds))
        except (ValueError, TypeError, AttributeError, OSError):
            pass
        raise FeedError("HTTP %d from %s" % (error.code, safe_path), error.code, retry_s)
    except (urllib.error.URLError, TimeoutError, OSError) as error:
        raise FeedError("network error on %s (%s)" % (safe_path, type(error).__name__))
    except json.JSONDecodeError:
        raise FeedError("non-JSON reply from %s" % safe_path)


def post(path, body, token=None):
    return request_json(BASE, path, body, token)


def lookup_body(bounds=WORLD, num_results=100):
    return {
        "mode": "pokemon", "s_lat": bounds[0], "n_lat": bounds[1], "w_lng": bounds[2], "e_lng": bounds[3],
        "num_results": num_results,
        "filters": {
            "pokemon_ids": [], "species_forms": [], "blacklist_pokemon_ids": [], "blacklist_species_forms": [],
            "iv_min": 100, "iv_max": None, "cp_min": None, "cp_max": None, "level_min": None, "level_max": None,
            "gender": None, "sizes": [], "boosted": None, "sort": "IV", "pvp_mode": False,
            "pvp_league": "great", "pvp_top_rank": None, "pvp_include_pre_evolutions": True, "pvp_min_cp": None,
            "shiny_only": False, "shiny_account": None, "background_only": False, "always_show": [],
        },
    }


def lookup_tiles(bounds):
    """Split world bounds for the API's measured 12,500 km geographic limit, not account quotas."""
    if bounds != WORLD:
        return [bounds]
    return [(south, north, west, west + 90) for south, north in ((-85.0, 0.0), (0.0, 85.0))
            for west in (-180.0, -90.0, 0.0, 90.0)]


def pogo_row(o, now_ms):
    """Validate metadata before spending a reveal request. Never use approximate map coordinates."""
    if not isinstance(o, dict):
        return None
    try:
        raw_iv = o.get("raw_iv")
        percent = o.get("iv_percent")
        if raw_iv is not None and raw_iv != "15/15/15":
            return None
        if percent is not None and float(percent) != 100:
            return None
        if raw_iv != "15/15/15" and percent is None:
            return None
        encounter = o.get("encounter_id")
        if isinstance(encounter, bool) or not isinstance(encounter, (str, int)) or not re.fullmatch(r"-?[0-9]{1,20}", str(encounter)):
            return None
        encounter = int(encounter)
        if not -(1 << 63) <= encounter < (1 << 64) or encounter == 0:
            return None
        encounter = str(encounter % (1 << 64))
        # The map API uses names such as "Alola", unlike LivePokeMap's numeric forms.
        # Named forms must not cause otherwise valid encounters to be discarded.
        raw_form = o.get("form")
        dex = int(o["pokemon_id"])
        form = int(raw_form or 0) if not isinstance(raw_form, str) or raw_form.isdigit() else 0
        expiry = int(o["despawn_at_ms"])
        cp, level = int(o.get("cp") or 0), float(o.get("level") or 0)
        if dex <= 0 or form < 0 or cp < 0 or not math.isfinite(level) or not 0 <= level <= 55 or expiry < now_ms + 60_000:
            return None
        return [encounter, dex, form, None, None, expiry, cp, level]
    except (KeyError, ValueError, TypeError, OverflowError):
        return None


def revealed_coords(response):
    if not isinstance(response, dict):
        raise FeedError("unexpected reveal response")
    try:
        if response.get("lat") is not None and response.get("lng") is not None:
            lat, lon = float(response["lat"]), float(response["lng"])
        else:
            lat, lon = map(float, response["coords"].split(","))
        if not (-90 <= lat <= 90 and -180 <= lon <= 180):
            raise ValueError()
        return round(lat, 6), round(lon, 6)
    except (KeyError, ValueError, TypeError, AttributeError):
        raise FeedError("reveal response has no valid exact coordinates")


class PogoLookup:
    def __init__(self, token, out, reveal_budget=1, bounds=WORLD, lookup_results=100, reveal_pause=1):
        self.token, self.bounds, self.reveal_budget = token, bounds, reveal_budget
        self.lookup_results, self.reveal_pause = lookup_results, reveal_pause
        self.cache = {}
        # Reuse exact coordinates across restarts; never persist bearer/reveal tokens.
        try:
            with open(out, encoding="utf-8") as source:
                previous = json.load(source)
            if previous.get("source") in ("pogocoordinates", "merged") and previous.get("bounds") == list(bounds):
                now_ms = int(time.time() * 1000)
                for row in previous.get("hundos", []):
                    if row and row[0] in previous.get("approximate_encounters", []):
                        continue  # Exact-only mode must not restore approximate positions.
                    if (isinstance(row, list) and len(row) == 8 and isinstance(row[0], str) and row[0].isdigit()
                            and 0 < int(row[0]) < (1 << 64) and row[1] > 0 and row[5] >= now_ms + 60_000
                            and -90 <= row[3] <= 90 and -180 <= row[4] <= 180):
                        self.cache[row[0]] = row
        except (OSError, ValueError, TypeError, AttributeError):
            self.cache = {}

    def poll(self, known=None):
        """known: encounter id -> row with exact coordinates from other sources; never spend a reveal on those."""
        known = known or {}
        results = []
        tiles = lookup_tiles(self.bounds)
        for index, tile in enumerate(tiles):
            if index:
                time.sleep(1)
            response = request_json(POGO_API, "/map/lookup", lookup_body(tile, self.lookup_results), self.token)
            if not isinstance(response, dict) or response.get("mode") != "pokemon" or not isinstance(response.get("results"), list):
                raise FeedError("unexpected map lookup response; keeping previous published feed")
            results.extend(response["results"])
        now_ms = int(time.time() * 1000)
        self.cache = {key: row for key, row in self.cache.items() if row[5] >= now_ms + 60_000}
        pending, seen = [], set()
        for item in results:
            row = pogo_row(item, now_ms)
            if row is None or row[0] in seen:
                continue
            seen.add(row[0])
            if row[0] in self.cache:
                row[3:5] = self.cache[row[0]][3:5]
                self.cache[row[0]] = row
            elif row[0] in known:
                continue  # Another source already published its exact location.
            elif isinstance(item.get("reveal_code"), str) and item["reveal_code"]:
                pending.append((row, item["reveal_code"]))
        # Prefer spawns with enough life remaining to be useful after the reveal queue.
        pending.sort(key=lambda pair: pair[0][5], reverse=True)
        error, revealed = None, 0
        for row, code in pending[:self.reveal_budget]:
            if revealed:
                time.sleep(self.reveal_pause)
            if row[5] < int(time.time() * 1000) + 150_000:
                continue  # Do not spend reveal quota on a spawn the sniper will skip.
            try:
                coords = request_json(POGO_API, "/reveal/" + urllib.parse.quote(code, safe=""), token=self.token)
                row[3:5] = revealed_coords(coords)
                self.cache[row[0]] = row
                revealed += 1
            except FeedError as exc:
                error = exc
                break  # No retry storms or bypassing account limits.
        now_ms = int(time.time() * 1000)
        rows = [row for row in self.cache.values() if row[5] >= now_ms + 60_000]
        log("%d lookup regions returned %d records; revealed %d; %d exact active hundos; result caps may limit coverage" %
            (len(tiles), len(results), revealed, len(rows)))
        return rows, error


class PogoMapCoverage:
    """Broad map coverage using explicitly labelled approximate positions; no reveal calls."""
    def __init__(self, token, out, bounds=WORLD, tile_degrees=30, pause=5, regions_per_poll=18, refine_dense=False, prioritize_active=False):
        self.token, self.bounds, self.pause = token, bounds, pause
        self.regions_per_poll = regions_per_poll
        self.cursor, self.tile_degrees = 0, tile_degrees
        self.refine_dense = refine_dense
        self.prioritize_active = prioritize_active
        self.priority_cursor, self.selection_step = 0, 0
        self.cache, self.exact, self.forms = {}, set(), {}
        self.comparison_meters = []
        south, north, west, east = bounds
        self.tiles = []
        lat = south
        while lat < north:
            lon = west
            while lon < east:
                tile = (lat, min(lat + tile_degrees, north), lon, min(lon + tile_degrees, east))
                # Finer geography across North America and Europe; the rest of the
                # world remains in the same scan rotation at the same request pace.
                dense = ((lat == 35 and lon in (-150, -120, -90, -30, 0, 30, 120))
                         or (lat == 5 and lon in (-120, -90, 90, 120))
                         or (lat == -25 and lon in (-60, -30)) or (lat == -55 and lon == 150))
                if refine_dense and bounds == WORLD and tile_degrees == 30 and dense:
                    self.tiles.extend((y, y + 15, x, x + 15) for y in (lat, lat+15) for x in (lon, lon+15))
                else:
                    self.tiles.append(tile)
                lon += tile_degrees
            lat += tile_degrees
        try:
            with open(out, encoding="utf-8") as source:
                previous = json.load(source)
            if previous.get("source") == "pogocoordinates" and previous.get("bounds") == list(bounds):
                if (previous.get('tile_degrees') == tile_degrees and previous.get('refine_dense', False) == refine_dense
                        and previous.get('lookup_regions') == len(self.tiles)):
                    self.cursor = int(previous.get('next_region', 0)) % len(self.tiles)
                    self.priority_cursor = int(previous.get('priority_cursor', 0))
                    self.selection_step = int(previous.get('selection_step', 0))
                approximate = set(previous.get("approximate_encounters", []))
                now = int(time.time() * 1000)
                for row in previous.get("map_candidates", previous.get("hundos", [])):
                    if (isinstance(row, list) and len(row) == 8 and isinstance(row[0], str)
                            and row[0].isdigit() and 0 < int(row[0]) < (1 << 64)
                            and row[1] > 0 and row[5] >= now + 60_000
                            and -90 <= row[3] <= 90 and -180 <= row[4] <= 180):
                        self.cache[row[0]] = row
                        if row[0] not in approximate:
                            self.exact.add(row[0])
                self.forms = previous.get("form_names", {})
        except (OSError, ValueError, TypeError, AttributeError):
            self.cache, self.exact, self.forms = {}, set(), {}

    def poll(self):
        error, received, completed = None, 0, 0
        self.comparison_meters = []
        # Three slots revisit known populated regions; every fourth explores the
        # full world grid. Separate persistent cursors keep both rotations fair.
        now = int(time.time() * 1000)
        active = [row for row in self.cache.values() if row[5] >= now + 60_000]
        priority = [i for i,(s,n,w,e) in enumerate(self.tiles)
                    if any(s <= row[3] < n and w <= row[4] < e for row in active)] if self.prioritize_active else []
        visited = set()
        for index in range(min(self.regions_per_poll, len(self.tiles))):
            cursor, hot, step = self.cursor, self.priority_cursor, self.selection_step
            while True:
                if priority and step % 4 != 3:
                    chosen = priority[hot % len(priority)]
                    hot += 1
                else:
                    chosen = cursor
                    cursor = (cursor + 1) % len(self.tiles)
                step += 1
                if chosen not in visited:
                    break
            tile = self.tiles[chosen]
            if index:
                time.sleep(self.pause)
            try:
                response = request_json(POGO_API, "/map/lookup", lookup_body(tile), self.token)
                if not isinstance(response, dict) or response.get("mode") != "pokemon" or not isinstance(response.get("results"), list):
                    raise FeedError("unexpected map lookup response")
            except FeedError as exc:
                error = exc
                break  # Honor rate limits; retain useful progress from completed regions.
            completed += 1
            visited.add(chosen)
            self.cursor, self.priority_cursor, self.selection_step = cursor, hot, step
            received += len(response['results'])
            now = int(time.time() * 1000)
            for item in response['results']:
                row = pogo_row(item, now)
                if row is None:
                    continue
                try:
                    lat, lon = float(item['apx_lat']), float(item['apx_long'])
                    if not (-90 <= lat <= 90 and -180 <= lon <= 180):
                        continue
                except (KeyError, ValueError, TypeError, OverflowError):
                    continue
                if row[0] in self.exact and row[0] in self.cache:
                    row[3:5] = self.cache[row[0]][3:5]
                    a, b = math.radians(lat), math.radians(row[3])
                    dl = math.radians(lon - row[4])
                    h = math.sin((a-b)/2)**2 + math.cos(a)*math.cos(b)*math.sin(dl/2)**2
                    self.comparison_meters.append(round(12_742_000 * math.asin(min(1, math.sqrt(h))), 1))
                else:
                    row[3:5] = [round(lat, 6), round(lon, 6)]
                self.cache[row[0]] = row
                if isinstance(item.get('form'), str):
                    self.forms[row[0]] = item['form']
            if completed % 12 == 0:
                log("map coverage: %d/%d regions, %d cached encounters" % (completed, len(self.tiles), len(self.cache)))
        now = int(time.time() * 1000)
        self.cache = {key: row for key, row in self.cache.items() if row[5] >= now + 60_000}
        self.exact.intersection_update(self.cache)
        self.forms = {key: value for key, value in self.forms.items() if key in self.cache}
        log("map coverage: %d/%d regions, %d records, %d unique active hundos (%d exact, %d approximate)" %
            (completed, len(self.tiles), received, len(self.cache), len(self.exact), len(self.cache)-len(self.exact)))
        if self.comparison_meters:
            log("approximate coordinate offsets: %d comparisons, %.1f..%.1f meters" %
                (len(self.comparison_meters), min(self.comparison_meters), max(self.comparison_meters)))
        return list(self.cache.values()), error

    def metadata(self):
        return {"coordinate_precision": "mixed" if self.exact else "approximate",
                "approximate_encounters": sorted(set(self.cache) - self.exact),
                "form_names": self.forms, "lookup_regions": len(self.tiles),
                "tile_degrees": self.tile_degrees, "next_region": self.cursor, "refine_dense": self.refine_dense,
                "prioritize_active": self.prioritize_active, "priority_cursor": self.priority_cursor,
                "selection_step": self.selection_step}


def login(username, password):
    response = post("/api/auth/login", {"username": username, "password": password})
    data = response.get("data") if isinstance(response.get("data"), dict) else {}
    token = (data.get("token") or response.get("token") or "").strip()
    if not token:
        raise FeedError("sign-in did not return a session")
    return token


def viewport(token, tile=WORLD):
    # A wide span: LivePokeMap then sends only 100% IV Pokemon (its "perfect" span tier).
    body = {
        "min_lat": tile[0], "max_lat": tile[1], "min_lon": tile[2], "max_lon": tile[3], "zoom": 15,
        "display_filters": {
            "show_all": True, "min_iv": 100, "max_iv": 100, "min_level": 0, "max_level": 50,
            "always_show_perfect": False, "always_show_zero": False, "always_show_rare": False,
            "always_show_size": False,
        },
    }
    return post("/api/map/viewport", body, token)


def data_of(response):
    return response.get("data") if isinstance(response.get("data"), dict) else response  # {success, data: {...}}


def parts(tile):
    """The smaller tiles that replace a tile: the whole map becomes bands of MAX_TILE_LON, anything else is
    cut in half across its longer side. None when the tile is already at the smallest size."""
    min_lat, max_lat, min_lon, max_lon = tile
    if max_lon - min_lon > MAX_TILE_LON:
        count = int(-(-(max_lon - min_lon) // MAX_TILE_LON))
        step = (max_lon - min_lon) / count
        return tuple((min_lat, max_lat, min_lon + step * i, min_lon + step * (i + 1)) for i in range(count))
    if max_lon - min_lon >= max_lat - min_lat:
        if max_lon - min_lon <= MIN_TILE_DEG:
            return None
        middle = (min_lon + max_lon) / 2.0
        return (min_lat, max_lat, min_lon, middle), (min_lat, max_lat, middle, max_lon)
    if max_lat - min_lat <= MIN_TILE_DEG:
        return None
    middle = (min_lat + max_lat) / 2.0
    return (min_lat, middle, min_lon, max_lon), (middle, max_lat, min_lon, max_lon)


def world(token, tiles):
    """(responses, tiles): viewport responses that together cover the whole map, and the tiles to ask next time.

    LivePokeMap answers with limit_reached and no Pokemon when one request matches too many (about 10,000).
    A tile that hits the limit is replaced by smaller ones; the tiles that worked are remembered, so the next
    poll does not repeat the requests that failed. An empty whole-map answer counts as over the limit too.
    """
    pending = list(reversed(tiles))
    responses, kept = [], []
    first = True
    while pending:
        tile = pending.pop()
        if not first:
            time.sleep(TILE_PAUSE_S)
        first = False
        response = viewport(token, tile)
        root = data_of(response)
        over = root.get("limit_reached") or (tile[3] - tile[2] > MAX_TILE_LON and not root.get("pokemon"))
        if not over:
            responses.append(response)
            kept.append(tile)
            continue
        smaller = parts(tile)
        if smaller:
            pending += reversed(smaller)
        else:
            kept.append(tile)  # asked again next time
            log("lat %.2f..%.2f lon %.2f..%.2f is still over LivePokeMap's limit; left out of this poll" % tile)
    return responses, kept


def compact(response, now_ms):
    """The 100% IV Pokemon of a viewport response as [encounter_id, dex, form, lat, lon, despawn_ms, cp, level]."""
    root = data_of(response)
    # At a wide span LivePokeMap sends only 100% IV Pokemon ("perfect" tier); stats may then be omitted.
    perfect_tier = root.get("span_tier") == "perfect"
    rows, seen = [], set()
    for o in root.get("pokemon") or []:
        if not isinstance(o, dict):
            continue
        ivs = (o.get("iv_attack"), o.get("iv_defense"), o.get("iv_stamina"))
        hundo = ivs == (15, 15, 15) or o.get("iv_percent") == 100
        has_stats = o.get("has_full_stats") or any(v is not None for v in ivs) or o.get("iv_percent") is not None
        if not hundo and not (perfect_tier and not has_stats):
            continue
        encounter = str(o.get("encounter_id") or o.get("encounterId") or "").strip()
        try:
            lat, lon = float(o["lat"]), float(o["lon"])
            despawn = int(o.get("despawn_ms") or 0)
        except (KeyError, TypeError, ValueError):
            continue
        if not encounter.isdigit() or encounter in seen or not (-90 <= lat <= 90 and -180 <= lon <= 180):
            continue
        if despawn and despawn < now_ms + 60_000:
            continue
        seen.add(encounter)
        level = o.get("level")
        rows.append([encounter, int(o.get("dex_id") or 0), int(o.get("form") or 0), round(lat, 6), round(lon, 6),
                     despawn, int(o.get("cp") or 0), level if isinstance(level, (int, float)) else 0])
    return rows


def write_atomic(path, payload):
    directory = os.path.dirname(path) or "."
    os.makedirs(directory, exist_ok=True)
    temp = path + ".tmp"
    with open(temp, "w", encoding="utf-8") as out:
        json.dump(payload, out, separators=(",", ":"))
    os.chmod(temp, 0o644)
    os.replace(temp, path)


def read_token(path):
    try:
        with open(path, encoding="utf-8") as source:
            return source.read().strip() or None
    except OSError:
        return None


def save_token(path, token):
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path, "w", encoding="utf-8") as out:
        out.write(token)
    os.chmod(path, 0o600)


def valid_row(row, now_ms):
    """A publishable compact row: unsigned encounter id, species, exact coordinates, at least a minute left."""
    try:
        return (isinstance(row, list) and len(row) == 8 and isinstance(row[0], str) and row[0].isdigit()
                and 0 < int(row[0]) < (1 << 64) and int(row[1]) > 0
                and math.isfinite(row[3]) and math.isfinite(row[4])
                and -90 <= row[3] <= 90 and -180 <= row[4] <= 180 and row[5] >= now_ms + 60_000)
    except (TypeError, ValueError):
        return False


def unsigned_id(value):
    """An encounter id (signed/unsigned decimal or 0x hex) as an unsigned decimal string, else None."""
    if isinstance(value, bool) or not isinstance(value, (str, int)):
        return None
    text = str(value).strip()
    try:
        number = int(text, 16) if text.lower().startswith("0x") else int(text) if re.fullmatch(r"-?[0-9]{1,20}", text) else None
    except ValueError:
        return None
    if number is None or number == 0 or not -(1 << 63) <= number < (1 << 64):
        return None
    return str(number % (1 << 64))


SPOT_KEY = re.compile(r"s[0-9a-f]{16}")
SAME_SPAWN_M = 50.0  # a spot this close to a listed hundo of the same species is that hundo


def valid_spot(row, now_ms):
    """A spawn without an encounter id: same columns as a hundo, keyed by spot_key()."""
    return (isinstance(row, list) and len(row) == 8 and isinstance(row[0], str) and SPOT_KEY.fullmatch(row[0])
            is not None and valid_row([str(1)] + row[1:], now_ms))


def spot_key(dex, lat, lon, despawn_ms):
    """A stable key for an id-less spawn: species, spawn point (about 1 m) and despawn minute."""
    import hashlib
    text = "%d:%.5f:%.5f:%d" % (dex, lat, lon, despawn_ms // 60_000)
    return "s" + hashlib.sha1(text.encode("ascii")).hexdigest()[:16]


def meters(lat1, lon1, lat2, lon2):
    a, b = math.radians(lat1), math.radians(lat2)
    h = math.sin((b - a) / 2) ** 2 + math.cos(a) * math.cos(b) * math.sin(math.radians(lon2 - lon1) / 2) ** 2
    return 12_742_000 * math.asin(min(1.0, math.sqrt(h)))


def same_spawn(row, other):
    """Two rows for one spawn: same species, within SAME_SPAWN_M, despawning within three minutes."""
    return (int(row[1]) == int(other[1]) and abs(row[5] - other[5]) <= 180_000
            and meters(row[3], row[4], other[3], other[4]) <= SAME_SPAWN_M)


def merge(sources, now_ms):
    """One row per encounter id, and id-less spots that no listed hundo (or earlier spot) already covers.
    Earlier sources win a duplicate, so list the most trusted first."""
    rows, spots, counts = {}, [], {}
    for source in sources:
        if getattr(source.collector, "spots", False):
            continue
        unique = 0
        for row in source.rows:
            if valid_row(row, now_ms) and row[0] not in rows:
                rows[row[0]] = row
                unique += 1
        counts[source.name] = {"active": sum(1 for row in source.rows if valid_row(row, now_ms)),
                               "unique": unique, "status": source.status}
    # Bucket hundos by rounded position so each spot compares against nearby ones only.
    near = {}
    for row in rows.values():
        near.setdefault((round(row[3], 2), round(row[4], 2)), []).append(row)
    for source in sources:
        if not getattr(source.collector, "spots", False):
            continue
        active = [row for row in source.rows if valid_spot(row, now_ms)]
        unique = 0
        for row in active:
            cell = (round(row[3], 2), round(row[4], 2))
            nearby = [r for dy in (-0.01, 0, 0.01) for dx in (-0.01, 0, 0.01)
                      for r in near.get((round(cell[0] + dy, 2), round(cell[1] + dx, 2)), [])]
            if any(same_spawn(row, other) for other in nearby):
                continue
            spots.append(row)
            near.setdefault(cell, []).append(row)
            unique += 1
        counts[source.name] = {"active": len(active), "unique": unique, "status": source.status}
    return list(rows.values()), spots, counts


CITY_MAPS = ("nycpokemap.com", "sgpokemap.com", "londonpogomap.com", "sydneypogomap.com", "vanpokemap.com")


def city_rows(response, now_ms):
    """The 15/15/15 Pokemon of a city map query2.php answer as spot rows (these maps send no encounter id)."""
    if not isinstance(response, dict) or not isinstance(response.get("pokemons"), list):
        raise FeedError("unexpected city map response")
    rows = {}
    for o in response["pokemons"]:
        try:
            if not isinstance(o, dict) or (o.get("attack"), o.get("defence"), o.get("stamina")) != (15, 15, 15):
                continue
            dex, form = int(o["pokemon_id"]), max(0, int(o.get("form") or 0))
            lat, lon = round(float(o["lat"]), 6), round(float(o["lng"]), 6)
            despawn = int(o["despawn"]) * 1000
            cp, level = max(0, int(o.get("cp") or 0)), float(o.get("level") or 0)
            if dex <= 0 or not math.isfinite(level):
                continue
            row = [spot_key(dex, lat, lon, despawn), dex, form, lat, lon, despawn, cp, level]
            if valid_spot(row, now_ms):
                rows[row[0]] = row
        except (KeyError, TypeError, ValueError, OverflowError):
            continue
    return list(rows.values())


class CityMapSource:
    """One city PokeMap site's 100% IV list. Exact coordinates, no encounter ids: published as spots."""
    spots = True

    def __init__(self, host):
        self.host = host
        self.mons = ",".join(str(n) for n in range(1, 1026))

    def poll(self, known=None):
        query = urllib.parse.urlencode({"mons": self.mons, "minIV": 100, "time": int(time.time() * 1000), "since": 0})
        request = urllib.request.Request("https://%s/query2.php?%s" % (self.host, query))
        request.add_header("Accept", "application/json")
        request.add_header("User-Agent", USER_AGENT)
        request.add_header("Referer", "https://%s/" % self.host)
        request.add_header("X-Requested-With", "XMLHttpRequest")
        try:
            with urllib.request.urlopen(request, timeout=TIMEOUT_S) as response:
                body = json.loads(response.read().decode("utf-8"))
        except urllib.error.HTTPError as error:
            retry = error.headers.get("Retry-After") if error.headers else None
            raise FeedError("HTTP %d from %s" % (error.code, self.host), error.code,
                            int(retry) if retry and retry.isdigit() else 0)
        except (urllib.error.URLError, TimeoutError, OSError) as error:
            raise FeedError("network error on %s (%s)" % (self.host, type(error).__name__))
        except (json.JSONDecodeError, UnicodeDecodeError):
            raise FeedError("non-JSON reply from %s" % self.host)
        return city_rows(body, int(time.time() * 1000)), None


def live_share_rows(response, now_ms, spots, assume_ms):
    """PGRazor Live's GET /v1/hundos answer as hundo rows. Live knows when a spawn was seen, not when it
    ends: a row takes the despawn time of a spot of the same species at the same place when one is listed,
    else assume_ms after it was last seen (never more than an hour after it was first seen)."""
    if not isinstance(response, dict) or not isinstance(response.get("hundos"), list):
        raise FeedError("unexpected PGRazor Live response")
    rows = {}
    for o in response["hundos"]:
        try:
            encounter = unsigned_id(o.get("encounter_id")) if isinstance(o, dict) else None
            if not encounter or encounter in rows:
                continue
            dex, form = int(o["dex"]), max(0, int(o.get("form") or 0))
            lat, lon = round(float(o["lat"]), 6), round(float(o["lon"]), 6)
            cp, level = max(0, int(o.get("cp") or 0)), float(o.get("level") or 0)
            seen_ms = int(o["seen"]) * 1000
            first_ms = int(o.get("first_seen") or o["seen"]) * 1000
            if dex <= 0 or not math.isfinite(level) or seen_ms > now_ms + 600_000:
                continue
            despawn = min(seen_ms + assume_ms, first_ms + 3_600_000)
            for spot in spots:
                if (int(spot[1]) == dex and spot[5] >= now_ms and abs(spot[3] - lat) < 0.001
                        and meters(lat, lon, spot[3], spot[4]) <= SAME_SPAWN_M):
                    despawn = spot[5]
                    break
            row = [encounter, dex, form, lat, lon, despawn, cp, level]
            if valid_row(row, now_ms):
                rows[encounter] = row
        except (KeyError, TypeError, ValueError, OverflowError):
            continue
    return list(rows.values())


class PgrazorLiveSource:
    """Wild 100% IV encounters PGRazor users shared with PGRazor Live (GET /v1/hundos, bearer token).
    They carry encounter ids and exact coordinates. peers is the list of all sources, for spot despawn times."""
    def __init__(self, url, token, assume_ms):
        self.url, self.token, self.assume_ms, self.peers = url, token, assume_ms, []

    def poll(self, known=None):
        request = urllib.request.Request(self.url)
        request.add_header("Accept", "application/json")
        request.add_header("User-Agent", USER_AGENT)
        request.add_header("Authorization", "Bearer " + self.token)
        try:
            with urllib.request.urlopen(request, timeout=TIMEOUT_S) as response:
                body = json.loads(response.read().decode("utf-8"))
        except urllib.error.HTTPError as error:
            retry = error.headers.get("Retry-After") if error.headers else None
            raise FeedError("HTTP %d from PGRazor Live" % error.code, error.code,
                            int(retry) if retry and retry.isdigit() else 0)
        except (urllib.error.URLError, TimeoutError, OSError) as error:
            raise FeedError("network error on PGRazor Live (%s)" % type(error).__name__)
        except (json.JSONDecodeError, UnicodeDecodeError):
            raise FeedError("non-JSON reply from PGRazor Live")
        now_ms = int(time.time() * 1000)
        spots = [row for peer in self.peers if getattr(peer.collector, "spots", False)
                 for row in peer.rows if valid_spot(row, now_ms)]
        return live_share_rows(body, now_ms, spots, self.assume_ms), None


class Scheduled:
    """One source with its own pace and back-off, so a provider's cooldown never stalls the others.
    rows keeps the source's last good result; merge() drops rows as they expire."""
    def __init__(self, name, collector, interval):
        self.name, self.collector, self.interval = name, collector, interval
        self.rows, self.next_at, self.failures, self.status = [], 0.0, 0, "starting"

    def run(self, known):
        started = time.time()
        try:
            rows, error = self.collector.poll(known)
        except FeedError as exc:
            rows, error = None, exc
        if rows is not None:
            self.rows = rows
        if error is None:
            self.failures, self.status = 0, "ok"
            self.next_at = started + self.interval
            return None
        self.failures += 1
        if error.status == 429:
            wait = max(self.interval, error.retry_after or 300)
        else:
            wait = max(self.interval, min(1800, self.interval * 2 ** min(self.failures, 4)))
        # Retry-After starts when the error is received, not when this poll began.
        self.next_at = time.time() + wait
        self.status = "HTTP %d" % error.status if error.status else "error"
        log("%s: poll incomplete (%s); next try in %d s" % (self.name, error, wait))
        if error.status in (401, 403):
            log("%s: check the account or token in the env file, then restart" % self.name)
        return error


def run_sources(out, sources, once, bounds=WORLD):
    """Polls each source when it is due and publishes the merged, deduplicated list after every round."""
    log("hundo feed starting: %s -> %s" % (", ".join("%s every %d s" % (s.name, s.interval) for s in sources), out))
    last_ok_ms, failed = 0, False
    while True:
        due = [s for s in sources if s.next_at <= time.time()]
        failed = False
        for source in due:
            now_ms = int(time.time() * 1000)
            known = {row[0]: row for other in sources if other is not source
                     for row in other.rows if valid_row(row, now_ms)}
            if source.run(known):
                failed = True
            else:
                last_ok_ms = int(time.time() * 1000)
        if due:
            now_ms = int(time.time() * 1000)
            rows, spots, counts = merge(sources, now_ms)
            if last_ok_ms or rows or spots:
                # "spots" (spawns without an encounter id) is a separate list: builds that predate it would
                # otherwise try to open an encounter id that does not exist.
                write_atomic(out, {"v": 1, "fetched_ms": last_ok_ms or now_ms,
                                   "interval_s": min(s.interval for s in sources), "source": "merged",
                                   "bounds": list(bounds), "coordinate_precision": "exact",
                                   "sources": counts, "hundos": rows, "spots": spots})
                log("published %d hundos, %d spots (%s)" % (len(rows), len(spots), ", ".join(
                    "%s %d/%d %s" % (name, c["unique"], c["active"], c["status"]) for name, c in counts.items())))
        if once:
            return 1 if failed else 0
        time.sleep(max(1, min(s.next_at for s in sources) - time.time()))


def pogo_exact_from_env():
    """The exact-coordinate PoGoCoordinates collector configured by POGO_* variables, and its bounds."""
    token = os.environ.get("POGO_TOKEN", "").strip()
    if not token or any(c.isspace() for c in token):
        sys.exit("Set POGO_TOKEN to the bearer token only (without the Bearer prefix).")
    try:
        budget = int(os.environ.get("POGO_REVEALS_PER_POLL", "1"))
        lookup_results = int(os.environ.get("POGO_LOOKUP_RESULTS", "100"))
        reveal_pause = float(os.environ.get("POGO_REVEAL_PAUSE_SECONDS", "1"))
        bounds = tuple(float(v) for v in os.environ.get("POGO_BOUNDS", "-85,85,-180,180").split(","))
        if not 1 <= budget <= 100 or len(bounds) != 4 or not (-90 <= bounds[0] < bounds[1] <= 90 and -180 <= bounds[2] < bounds[3] <= 180):
            raise ValueError()
        if not 1 <= lookup_results <= 500 or not math.isfinite(reveal_pause) or not 1 <= reveal_pause <= 30:
            raise ValueError()
    except ValueError:
        sys.exit("POGO_REVEALS_PER_POLL must be 1..100; POGO_LOOKUP_RESULTS 1..500; POGO_REVEAL_PAUSE_SECONDS 1..30; POGO_BOUNDS south,north,west,east in valid ranges.")
    if os.environ.get("POGO_COORDINATE_MODE", "exact").strip().lower() != "exact":
        sys.exit("HUNDO_SOURCES needs POGO_COORDINATE_MODE=exact; approximate map mode is single-provider only")
    return PogoLookup(token, os.environ.get("HUNDO_OUT", "").strip(), budget, bounds, lookup_results, reveal_pause), bounds


class LivePokeMapSource:
    """The whole-map 100% IV list of a LivePokeMap account (needs Premium since November 2026)."""
    def __init__(self, username, password, state):
        self.username, self.password, self.state = username, password, state
        self.token, self.tiles, self.polls = read_token(state), [WORLD], 0

    def _sign_in(self):
        self.token = login(self.username, self.password)
        save_token(self.state, self.token)
        log("signed in to LivePokeMap")

    def poll(self, known=None):
        if not self.token:
            self._sign_in()
        self.polls += 1
        if self.polls % RESET_POLLS == 0:
            self.tiles = [WORLD]
        try:
            responses, self.tiles = world(self.token, self.tiles)
        except FeedError as error:
            if error.status != 401:
                raise
            self.token = None
            self._sign_in()
            responses, self.tiles = world(self.token, self.tiles)
        now_ms = int(time.time() * 1000)
        rows = {}
        for response in responses:
            for row in compact(response, now_ms):
                encounter = unsigned_id(row[0])
                if encounter and encounter not in rows:  # a Pokemon on a tile edge can come back twice
                    row[0] = encounter
                    rows[encounter] = row
        return list(rows.values()), None


def build_sources(names, interval):
    """Scheduled sources in priority order from HUNDO_SOURCES, e.g. "pogocoordinates,livepokemap"."""
    sources, bounds = [], WORLD
    for name in names:
        if name == "pogocoordinates":
            collector, bounds = pogo_exact_from_env()
            sources.append(Scheduled(name, collector, interval))
        elif name == "livepokemap":
            username, password = os.environ.get("LPM_USERNAME", "").strip(), os.environ.get("LPM_PASSWORD", "")
            if not username or not password:
                sys.exit("livepokemap needs LPM_USERNAME and LPM_PASSWORD")
            state = os.environ.get("HUNDO_STATE", "/var/lib/hundo-feed/token")
            sources.append(Scheduled(name, LivePokeMapSource(username, password, state),
                                     env_seconds("LPM_INTERVAL", 30)))
        elif name == "pgrazorlive":
            url, token = os.environ.get("PGRAZOR_LIVE_URL", "").strip(), os.environ.get("PGRAZOR_LIVE_TOKEN", "").strip()
            if not re.fullmatch(r"(https://[^\s/]+|http://(127\.0\.0\.1|localhost)(:[0-9]+)?)/v1/hundos", url) or not token:
                sys.exit("pgrazorlive needs PGRAZOR_LIVE_URL (https://<host>/v1/hundos) and PGRAZOR_LIVE_TOKEN")
            assume = env_seconds("PGRAZOR_LIVE_ASSUME_SECONDS", 1200, 120) * 1000
            sources.append(Scheduled(name, PgrazorLiveSource(url, token, assume), env_seconds("PGRAZOR_LIVE_INTERVAL", 30)))
        elif name == "citymaps":
            hosts = [h.strip().lower() for h in os.environ.get("CITYMAP_HOSTS", ",".join(CITY_MAPS)).split(",") if h.strip()]
            if not hosts or any(not re.fullmatch(r"[a-z0-9.-]+\.[a-z]{2,}", h) for h in hosts):
                sys.exit("CITYMAP_HOSTS must be a comma-separated list of host names")
            for host in hosts:
                sources.append(Scheduled(host.split(".")[0], CityMapSource(host), env_seconds("CITYMAP_INTERVAL", 60, 30)))
        else:
            sys.exit("unknown source in HUNDO_SOURCES: %s" % name)
    if not sources:
        sys.exit("HUNDO_SOURCES lists no sources")
    if len({s.name for s in sources}) != len(sources):
        sys.exit("HUNDO_SOURCES lists a source twice")
    for source in sources:
        if isinstance(source.collector, PgrazorLiveSource):
            source.collector.peers = sources
    return sources, bounds


def env_seconds(name, default, minimum=15):
    try:
        return max(minimum, int(os.environ.get(name, str(default))))
    except ValueError:
        sys.exit("%s must be a whole number of seconds" % name)


# --- Golbat raid webhook listener ---------------------------------------------------------------

class BodyTooLarge(Exception):
    pass


def stamp_ms(value):
    """A Unix timestamp as milliseconds; feeds send either seconds or milliseconds."""
    if isinstance(value, bool) or value is None:
        return None
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    if not math.isfinite(number) or number <= 0:
        return None
    return int(number if number >= 100_000_000_000 else number * 1000)


def hatch_ms(value, now_ms):
    """An explicit hatch time, or a countdown such as 300 (seconds) from now."""
    if isinstance(value, bool) or value is None:
        return None
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    if not math.isfinite(number) or number <= 0:
        return None
    if number >= 1_000_000_000:  # an epoch timestamp in seconds or milliseconds
        return stamp_ms(number)
    return now_ms + int(number * 1000)  # seconds until the egg hatches


def as_int(value, minimum, maximum):
    if isinstance(value, bool) or value is None:
        return None
    try:
        number = int(value)
    except (TypeError, ValueError, OverflowError):
        return None
    return number if minimum <= number <= maximum else None


def cp_range(value):
    """[min, max] catch CP from either a two-item list or a {"min", "max"} object."""
    if isinstance(value, dict):
        low, high = value.get("min"), value.get("max")
    elif isinstance(value, (list, tuple)) and len(value) == 2:
        low, high = value
    else:
        return None
    low, high = as_int(low, 1, 100_000), as_int(high, 1, 100_000)
    return [low, high] if low is not None and high is not None and low <= high else None


def optional_bool(raid, *keys):
    for key in keys:
        if key not in raid or raid[key] is None:
            continue
        value = raid[key]
        if isinstance(value, bool):
            return value
        if isinstance(value, int) and value in (0, 1):
            return bool(value)
        if isinstance(value, str) and value.strip().lower() in ("true", "false"):
            return value.strip().lower() == "true"
    return None


def first_value(raid, *keys):
    for key in keys:
        if key in raid and raid[key] is not None:
            return raid[key]
    return None


def move_set(raid):
    source = raid.get("moveset") if isinstance(raid.get("moveset"), dict) else raid.get("moves")
    source = source if isinstance(source, dict) else {}
    fast = as_int(first_value(source, "fast", "fast_move", "fastMove"), 1, 100_000)
    charged = as_int(first_value(source, "charged", "charged_move", "chargedMove"), 1, 100_000)
    if fast is None:
        fast = as_int(first_value(raid, "move_1", "fast_move", "fastMove"), 1, 100_000)
    if charged is None:
        charged = as_int(first_value(raid, "move_2", "charged_move", "chargedMove"), 1, 100_000)
    return {"fast": fast, "charged": charged} if fast is not None and charged is not None else None


def golbat_raid_body(payload):
    """The raid object of a Golbat webhook, or None for another event type or a malformed body."""
    if not isinstance(payload, dict):
        return None
    kind = payload.get("type")
    if kind is not None and kind != "raid":
        return None
    message = payload.get("message", payload)
    if not isinstance(message, dict):
        return None
    raid = message.get("raid", message)
    return raid if isinstance(raid, dict) else None


def golbat_raid_row(payload, now_ms=None):
    """One compact raid from a Golbat raid webhook: egg/boss, hatch and battle times, gym coordinates.
    Returns None when the payload is not a usable raid; never invents a time, boss or catch CP."""
    raid = golbat_raid_body(payload)
    if raid is None:
        return None
    now_ms = int(time.time() * 1000) if now_ms is None else int(now_ms)
    gym = raid.get("gym") if isinstance(raid.get("gym"), dict) else {}

    def pick(*keys):
        for source in (raid, gym):
            value = first_value(source, *keys)
            if value is not None:
                return value
        return None

    try:
        lat = float(pick("gym_lat", "latitude", "lat"))
        lon = float(pick("gym_lon", "gym_lng", "longitude", "lon", "lng"))
    except (TypeError, ValueError):
        return None
    if not (math.isfinite(lat) and math.isfinite(lon) and -90 <= lat <= 90 and -180 <= lon <= 180):
        return None
    level = as_int(first_value(raid, "level", "egg_level", "raid_level"), 1, 20)
    if level is None:
        return None
    battle_at = stamp_ms(first_value(raid, "battle_at", "start", "raid_start", "start_time"))
    ends_at = stamp_ms(first_value(raid, "ends_at", "end", "raid_end", "end_time"))
    if battle_at is None:
        battle_at = stamp_ms(first_value(raid, "hatch_at", "hatch_time"))
    hatch_at = hatch_ms(first_value(raid, "hatch_at", "hatch_time", "hatch"), now_ms)
    if hatch_at is None:
        hatch_at = hatch_ms(first_value(raid, "hatch_in", "hatch_seconds", "hatch_countdown"), now_ms)
    if ends_at is None or ends_at <= now_ms or battle_at is None or battle_at <= 0:
        return None
    if hatch_at is None:
        hatch_at = battle_at
    dex = as_int(first_value(raid, "pokemon_id", "boss_id", "dex", "pokemon"), 1, 2000) or 0
    name = first_value(raid, "pokemon_name", "boss_name", "name")
    name = name.strip()[:80] if isinstance(name, str) else ""
    gym_id = pick("gym_id", "fort_id", "id")
    gym_id = str(gym_id).strip()[:80] if gym_id is not None else ""
    gym_name = pick("gym_name", "fort_name")
    gym_name = gym_name.strip()[:120] if isinstance(gym_name, str) else ""
    raid_id = "%s#%d" % (gym_id or "%.5f,%.5f" % (lat, lon), battle_at)
    row = {"id": raid_id, "lat": round(lat, 6), "lon": round(lon, 6), "level": level,
           "dex": dex, "name": name, "hatch_at": hatch_at, "battle_at": battle_at, "ends_at": ends_at}
    if gym_id:
        row["gym_id"] = gym_id
    if gym_name:
        row["gym_name"] = gym_name
    shiny = optional_bool(raid, "shiny", "can_be_shiny", "canBeShiny")
    if shiny is not None:
        row["shiny"] = shiny
    normal = cp_range(first_value(raid, "cp_normal", "cpNormal", "cp"))
    boosted = cp_range(first_value(raid, "cp_boosted", "cpBoosted"))
    combat = raid.get("combatPower") if isinstance(raid.get("combatPower"), dict) else raid.get("combat_power")
    if isinstance(combat, dict):
        normal = normal or cp_range(combat.get("normal"))
        boosted = boosted or cp_range(combat.get("boosted"))
    if normal is not None:
        row["cp_normal"] = normal
    if boosted is not None:
        row["cp_boosted"] = boosted
    moves = move_set(raid)
    if moves is not None:
        row["moveset"] = moves
    return row


class GolbatRaidFeed:
    """In-memory active raids from Golbat raid webhooks, published atomically for the app."""

    def __init__(self, out, token=None, interval_s=60, max_raids=GOLBAT_MAX_RAIDS):
        self.out = out
        self.token = token or ""
        self.interval_s = max(10, int(interval_s))
        self.max_raids = max(1, int(max_raids))
        self.raids = {}
        self.last_event_ms = 0
        self.lock = threading.RLock()  # publish() is called while accept() holds it

    def accept(self, payload, now_ms=None):
        now_ms = int(time.time() * 1000) if now_ms is None else int(now_ms)
        row = golbat_raid_row(payload, now_ms)
        if row is None:
            return None
        with self.lock:
            self.raids[row["id"]] = row
            self.last_event_ms = now_ms
            self._prune(now_ms)
            self.publish(now_ms)
        return row

    def _prune(self, now_ms):
        for raid_id in [key for key, row in self.raids.items() if row["ends_at"] <= now_ms]:
            del self.raids[raid_id]
        if len(self.raids) > self.max_raids:
            expired = sorted(self.raids, key=lambda key: self.raids[key]["ends_at"])[:len(self.raids) - self.max_raids]
            for raid_id in expired:
                del self.raids[raid_id]

    def publish(self, now_ms=None):
        now_ms = int(time.time() * 1000) if now_ms is None else int(now_ms)
        with self.lock:
            rows = sorted(self.raids.values(), key=lambda row: (row["battle_at"], row["id"]))
            payload = {"v": 1, "fetched_ms": self.last_event_ms or now_ms, "interval_s": self.interval_s,
                       "source": GOLBAT_SOURCE, "raids": rows}
        write_atomic(self.out, payload)
        return payload

    def sweep(self, now_ms=None):
        """Drop ended raids even when no webhook arrives, so an idle listener cannot publish stale rows."""
        now_ms = int(time.time() * 1000) if now_ms is None else int(now_ms)
        with self.lock:
            before = len(self.raids)
            self._prune(now_ms)
            if len(self.raids) != before:
                self.publish(now_ms)
            return len(self.raids)

    def health(self):
        with self.lock:
            return {"ok": True, "source": GOLBAT_SOURCE, "raids": len(self.raids),
                    "interval_s": self.interval_s, "last_event_ms": self.last_event_ms}

    def handler(self):
        feed = self

        class Handler(http.server.BaseHTTPRequestHandler):
            server_version = "PGRazor-golbat-raid/1.0"

            def log_message(self, fmt, *args):
                log("%s %s" % (self.command, urllib.parse.urlsplit(self.path).path))

            def reply(self, code, payload):
                body = json.dumps(payload, separators=(",", ":")).encode("utf-8")
                self.send_response(code)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(body)))
                if code == 401:
                    self.send_header("WWW-Authenticate", 'Bearer realm="golbat-raid"')
                self.end_headers()
                try:
                    self.wfile.write(body)
                except (BrokenPipeError, ConnectionResetError):
                    pass

            def authorized(self):
                if not feed.token:
                    return True
                header = self.headers.get("Authorization", "")
                return hmac.compare_digest(header, "Bearer " + feed.token)

            def body(self):
                length = self.headers.get("Content-Length")
                if length is not None:
                    try:
                        size = int(length)
                    except ValueError:
                        raise ValueError("bad Content-Length")
                    if size < 0:
                        raise ValueError("bad Content-Length")
                    if size > GOLBAT_MAX_BODY:
                        raise BodyTooLarge()
                    data = self.rfile.read(size)
                    if len(data) != size:
                        raise ValueError("short body")
                    return data
                data = self.rfile.read(GOLBAT_MAX_BODY + 1)
                if len(data) > GOLBAT_MAX_BODY:
                    raise BodyTooLarge()
                return data

            def do_GET(self):
                if urllib.parse.urlsplit(self.path).path != "/health":
                    self.reply(404, {"error": "not found"})
                    return
                self.reply(200, feed.health())

            def do_POST(self):
                if not self.authorized():
                    self.reply(401, {"error": "unauthorized"})
                    return
                try:
                    raw = self.body()
                except BodyTooLarge:
                    self.reply(413, {"error": "request body too large"})
                    return
                except (ValueError, OSError):
                    self.reply(400, {"error": "invalid request body"})
                    return
                try:
                    payload = json.loads(raw.decode("utf-8"))
                except (UnicodeDecodeError, json.JSONDecodeError):
                    self.reply(400, {"error": "invalid JSON"})
                    return
                if golbat_raid_body(payload) is None:
                    self.reply(202, {"ok": True, "ignored": True})
                    return
                row = feed.accept(payload)
                if row is None:
                    self.reply(400, {"error": "invalid raid"})
                    return
                self.reply(202, {"ok": True, "id": row["id"]})

        return Handler


def parse_listen(value):
    """host:port for the webhook listener; a bare number means port on 127.0.0.1."""
    text = (value or "").strip()
    if not text:
        return "127.0.0.1", 8080
    host, separator, port = text.rpartition(":")
    if not separator:
        host, port = "127.0.0.1", text
    host = host.strip("[]") or "127.0.0.1"
    try:
        number = int(port)
    except ValueError:
        sys.exit("--listen must be host:port")
    if not 1 <= number <= 65535:
        sys.exit("--listen port must be 1..65535")
    return host, number


def run_golbat_raid(out, listen, token, interval):
    host, port = parse_listen(listen)
    feed = GolbatRaidFeed(out, token, interval)
    feed.publish()
    stop = threading.Event()

    def sweep_loop():
        while not stop.wait(max(10, min(60, feed.interval_s))):
            feed.sweep()

    threading.Thread(target=sweep_loop, name="golbat-raid-sweep", daemon=True).start()
    server = http.server.ThreadingHTTPServer((host, port), feed.handler())
    server.daemon_threads = True
    log("golbat raid feed listening on %s:%d -> %s" % (host, port, out))
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        stop.set()
        server.server_close()
    return 0


def run_pogo(out, interval, once):
    token = os.environ.get("POGO_TOKEN", "").strip()
    if not token or any(c.isspace() for c in token):
        sys.exit("Set POGO_TOKEN to the bearer token only (without the Bearer prefix).")
    try:
        budget = int(os.environ.get("POGO_REVEALS_PER_POLL", "1"))
        lookup_results = int(os.environ.get("POGO_LOOKUP_RESULTS", "100"))
        reveal_pause = float(os.environ.get("POGO_REVEAL_PAUSE_SECONDS", "1"))
        bounds = tuple(float(v) for v in os.environ.get("POGO_BOUNDS", "-85,85,-180,180").split(","))
        if not 1 <= budget <= 100 or len(bounds) != 4 or not (-90 <= bounds[0] < bounds[1] <= 90 and -180 <= bounds[2] < bounds[3] <= 180):
            raise ValueError()
        if not 1 <= lookup_results <= 500 or not math.isfinite(reveal_pause) or not 1 <= reveal_pause <= 30:
            raise ValueError()
    except ValueError:
        sys.exit("POGO_REVEALS_PER_POLL must be 1..100; POGO_LOOKUP_RESULTS 1..500; POGO_REVEAL_PAUSE_SECONDS 1..30; POGO_BOUNDS south,north,west,east in valid ranges.")
    mode = os.environ.get("POGO_COORDINATE_MODE", "exact").strip().lower()
    if mode not in ("exact", "map"):
        sys.exit("POGO_COORDINATE_MODE must be exact or map")
    if mode == "map":
        try:
            degrees = int(os.environ.get("POGO_TILE_DEGREES", "30"))
            if degrees not in (15, 30, 45, 60):
                raise ValueError()
        except ValueError:
            sys.exit("POGO_TILE_DEGREES must be 15, 30, 45 or 60")
        collector = PogoMapCoverage(token, out, bounds, degrees,
                                    refine_dense=os.environ.get('POGO_REFINE_DENSE', '0') == '1',
                                    prioritize_active=os.environ.get('POGO_PRIORITIZE_ACTIVE', '0') == '1')
        interval = max(120, interval)
    else:
        collector = PogoLookup(token, out, budget, bounds, lookup_results, reveal_pause)
    failures = 0
    log("hundo feed starting: PoGoCoordinates %s mode, every %d s, up to %d new reveals per poll" % (mode, interval, budget if mode == "exact" else 0))
    while True:
        started = time.time()
        error = None
        try:
            rows, error = collector.poll()
            if rows or error is None:
                metadata = collector.metadata() if mode == "map" else {"coordinate_precision": "exact"}
                if mode == "map":
                    # The existing sniper treats every hundo coordinate as exact.
                    # Approximate markers belong only in a separate diagnostic list.
                    metadata['map_candidates'] = rows
                    metadata['map_coordinate_precision'] = metadata['coordinate_precision']
                    approximate = set(metadata['approximate_encounters'])
                    rows = [row for row in rows if row[0] not in approximate]
                    metadata['coordinate_precision'] = 'exact'
                write_atomic(out, {"v": 1, "fetched_ms": int(time.time() * 1000), "interval_s": interval,
                                   "source": "pogocoordinates", "bounds": bounds, "hundos": rows, **metadata})
                log("published %d hundos" % len(rows))
        except FeedError as exc:
            error = exc
        wait = interval
        if error:
            failures += 1
            wait = max(interval, error.retry_after or 300) if error.status == 429 else max(interval, min(300, interval * 2 ** min(failures, 4)))
            log("poll incomplete (%s); next try in %d s" % (error, wait))
            if error.status in (401, 403):
                log("check POGO_TOKEN and provider account access; update env and restart")
        else:
            failures = 0
        if once:
            return 1 if error else 0
        # Retry-After starts when the error is received, not when this poll began.
        time.sleep(wait if error else max(1, wait - (time.time() - started)))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--once", action="store_true", help="publish one poll and exit (for validation)")
    parser.add_argument("--source", choices=(GOLBAT_SOURCE,),
                        help="standalone webhook listener mode (golbat-raid); ignores the hundo settings")
    parser.add_argument("--listen", help="webhook host:port (default 127.0.0.1:8080)")
    parser.add_argument("--out", help="published JSON path (default HUNDO_OUT or GOLBAT_RAID_OUT)")
    parser.add_argument("--token", help="optional Bearer token for POST requests")
    parser.add_argument("--interval", type=int, help="published interval_s (default 60)")
    args = parser.parse_args()
    if args.source == GOLBAT_SOURCE:
        out = (args.out or os.environ.get("GOLBAT_RAID_OUT") or os.environ.get("HUNDO_OUT") or "").strip()
        if not out:
            sys.exit("Set --out, GOLBAT_RAID_OUT or HUNDO_OUT to the published JSON file path")
        listen = args.listen or os.environ.get("GOLBAT_RAID_LISTEN", "127.0.0.1:8080")
        token = args.token if args.token is not None else os.environ.get("GOLBAT_RAID_TOKEN", "")
        interval = args.interval if args.interval is not None else env_seconds("GOLBAT_RAID_INTERVAL", 60, 10)
        return run_golbat_raid(out, listen, token.strip(), max(10, interval))
    names = [n.strip().lower() for n in os.environ.get("HUNDO_SOURCES", "").split(",") if n.strip()]
    if names:
        out = os.environ.get("HUNDO_OUT", "").strip()
        if not out:
            sys.exit("Set HUNDO_OUT to the published JSON file path")
        sources, bounds = build_sources(names, env_seconds("HUNDO_INTERVAL", 300))
        return run_sources(out, sources, args.once, bounds)
    provider = os.environ.get("HUNDO_PROVIDER", "livepokemap").strip().lower()
    if provider not in ("livepokemap", "pogocoordinates"):
        sys.exit("HUNDO_PROVIDER must be livepokemap or pogocoordinates")
    out = os.environ.get("HUNDO_OUT", "").strip()
    if not out:
        sys.exit("Set HUNDO_OUT to the published JSON file path")
    try:
        interval = max(15, int(os.environ.get("HUNDO_INTERVAL", "300" if provider == "pogocoordinates" else "30")))
    except ValueError:
        sys.exit("HUNDO_INTERVAL must be an integer number of seconds")
    if provider == "pogocoordinates":
        return run_pogo(out, interval, args.once)
    username = os.environ.get("LPM_USERNAME", "").strip()
    password = os.environ.get("LPM_PASSWORD", "")
    if not username or not password or not out:
        sys.exit("Set LPM_USERNAME, LPM_PASSWORD and HUNDO_OUT (see hundo-feed.env.example).")
    state = os.environ.get("HUNDO_STATE", "/var/lib/hundo-feed/token")
    token = read_token(state)
    failures = 0
    logged_shape = False
    tiles, polls = [WORLD], 0
    log("hundo feed starting: every %d s -> %s" % (interval, out))
    while True:
        started = time.time()
        wait = interval
        try:
            if not token:
                token = login(username, password)
                save_token(state, token)
                log("signed in to LivePokeMap")
            polls += 1
            if polls % RESET_POLLS == 0:
                tiles = [WORLD]
            try:
                responses, tiles = world(token, tiles)
            except FeedError as error:
                if error.status != 401:
                    raise
                log("session expired; signing in again")
                token = login(username, password)
                save_token(state, token)
                responses, tiles = world(token, tiles)
            now_ms = int(time.time() * 1000)
            rows, seen = [], set()
            for response in responses:
                for row in compact(response, now_ms):
                    if row[0] not in seen:  # a Pokemon on a tile edge can come back twice
                        seen.add(row[0])
                        rows.append(row)
            if not logged_shape and responses:
                root = data_of(responses[0])
                sample = (root.get("pokemon") or [None])[0]
                log("response keys %s; span_tier %s; first pokemon keys %s" % (sorted(root)[:12], root.get("span_tier"),
                    sorted(sample) if isinstance(sample, dict) else None))
                logged_shape = True
            count = len(rows)
            write_atomic(out, {"v": 1, "fetched_ms": now_ms, "interval_s": interval, "hundos": rows})
            if failures:
                log("recovered after %d failed polls" % failures)
            failures = 0
            log("published %d hundos from %d of %d map tiles" % (count, len(responses), len(tiles)))
        except FeedError as error:
            failures += 1
            if error.status == 401:
                token = None  # wrong password or revoked account: try a fresh sign-in next time
            if error.status == 429:
                wait = max(interval, error.retry_after or 60)
            else:
                wait = min(300, interval * (2 ** min(failures, 4)))  # back off on repeated failures
            log("poll failed (%s); next try in %d s" % (error, wait))
        if args.once:
            return 1 if failures else 0
        time.sleep(max(1, wait - (time.time() - started)))


if __name__ == "__main__":
    sys.exit(main())
