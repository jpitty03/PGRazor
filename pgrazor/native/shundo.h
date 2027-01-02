#pragma once
#include <stdint.h>
#include <cstring>
#include "shared_metadata.h"
// Shundo Sniper, native half. Java teleports to a 100% IV spawn from the feeds and names its encounter
// id on transport string slot 19 ("S1|<request>|<encounter id>|<go>|<running>|<keep>"), or, for a spawn a feed
// lists without an id, its species and point ("S2|<request>|<dex>|<lat>|<lon>|<go>|<running>|<keep>|<bg>|<floor>": the nearest
// wild Pokemon of that species within 50 m, reported as a "matched" event, and dropped as "not-hundo"
// when its IVs are under floor percent: 100, or the Sniper's Min IV for a feed that lists lower ones). This module waits for that spawn to
// load on the map, opens a background encounter (WildMapPokemon.SendEncounterRequest) and reads the
// shiny flag and IVs from the encounter response. A non-shiny is dropped without a berry or a throw,
// so it adds no cooldown. A shiny is held in its encounter until Java sets go (the cooldown estimate
// where the player waits is zero), then caught with the best ball on hand (Ultra, Great, then Poké; never
// a Master Ball) after a Golden Razz (or Razz) Berry, as excellent curveballs. Results go out as
// "shundo-sniper" events tagged with the request number. With keep at 0..100 a non-shiny with at least that
// IV percent is held and caught the same way ("keep" instead of "shiny"); that is the only way a Zorua is
// caught, because its shiny flag is the buddy's. Active requests can append a berry order (|B=...) or skip berries (|B=none)
// and then |T=1 to submit a successful catch to Auto Transfer when enabled and Keep All is off.
void pgr_shundo_tick(uint64_t tid, const PgrSharedMetadataOutput *metadata);
void pgr_shundo_stop(uint64_t tid);

// Sampled once per Autopilot tick on the same Unity owner. No object survives a tick.
struct ShundoReservation {
 char key[22]{}; // Autopilot's 'p' followed by the unsigned encounter ID
 int dex=0;
 double lat=0,lon=0;
 bool throwing=false;
 bool covers_spot(void *candidate) const;
 bool matches(const char *candidate_key,uint32_t length,void *candidate) const {
  if(key[0])return length==std::strlen(key)&&!std::memcmp(key,candidate_key,length);
  return dex>0&&covers_spot(candidate);
 }
};
ShundoReservation pgr_shundo_reservation();
