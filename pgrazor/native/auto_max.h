#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// Auto Max: goes to Power Spots with a Max Battle of the chosen tiers (and bosses), joins the game's
// public lobby, readies up once enough trainers are in, lets the Dynamax auto attack fight, optionally
// offers a Pokémon to the Power Spot after a win, leaves the catch to Auto throw and moves on. Java owns
// the session (transport string slot 12, "X1|...") and the movement; this controller owns finding
// Power Spots and pressing the game's own screens. Unity owner thread only.
// Returns true while a session owns the game, so other map automation waits.
bool pgr_auto_max_tick(uint64_t tid, const PgrSharedMetadataOutput* metadata);
void pgr_auto_max_stop(uint64_t tid);
// True while a session is only looking for or travelling to its next Power Spot.
bool pgr_auto_max_between_battles();
// True while a walking session is between Power Spots and VGP+ may catch and spin; it closes on arrival
// once VGP+ is idle, so VGP+ never acts while a Power Spot is opened or a battle runs.
bool pgr_auto_max_vgp_window();
