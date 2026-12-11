#pragma once
#include <stddef.h>
#include <stdint.h>
struct PgrSharedMetadataOutput;
// Active unbeaten Max Battle at a loaded Power Spot, for Nearby map-pois snapshots.
struct PgrNearbyStation {
    char id[128];
    char name[96];
    double lat;
    double lon;
    int32_t level;    // 1..6 stars, 0 when special/unknown
    int32_t species;  // National Dex boss id, 0 when unknown
    int64_t end_ms;   // BattleWindowEndMs
};
// Auto Max: goes to Power Spots with a Max Battle of the chosen tiers (and bosses), joins the game's
// public lobby, readies up once enough trainers are in, lets the Dynamax auto attack fight, optionally
// offers a Pokémon to the Power Spot after a win, leaves the catch to Auto throw and moves on. Java owns
// the session (transport string slot 12, "X1|...") and the movement; this controller owns finding
// Power Spots and pressing the game's own screens. Unity owner thread only.
// Returns true while a session owns the game, so other map automation waits.
bool pgr_auto_max_tick(uint64_t tid, const PgrSharedMetadataOutput* metadata);
void pgr_auto_max_stop(uint64_t tid);
// Read-only scan of loaded Power Spots with an active unbeaten Max Battle. Unity owner thread only; never throws.
size_t pgr_auto_max_nearby_stations(uint64_t tid, PgrNearbyStation* out, size_t max_out);
// True while a session is only looking for or travelling to its next Power Spot.
bool pgr_auto_max_between_battles();
// True while a walking session is between Power Spots and VGP+ may catch and spin; it closes on arrival
// once VGP+ is idle, so VGP+ never acts while a Power Spot is opened or a battle runs.
bool pgr_auto_max_vgp_window();
// VGP+ "Nearby Power Spots": collects the Max Particles of a Power Spot within reach with the game's own
// BreadRpcService.LootStationRpc, without opening its screen. Call every tick. `armed`: the option and
// VGP+ are on (turning either off and on clears a pause or a failure wait). `act`: nothing else owns the
// map now, so a new request may go out; an answer already on its way is read either way. Returns true
// while a request waits for its answer. Unity owner thread only.
bool pgr_vgp_max_particles_tick(uint64_t tid, const PgrSharedMetadataOutput* metadata, bool armed, bool act);
