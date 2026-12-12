#pragma once
#include <stdint.h>
#include "shared_metadata.h"
// Nearby Pokemon, native half: a READ-ONLY snapshot of the wild Pokemon the game has already loaded on the
// map. While Java's Nearby view is open (transport string slot 28, "Y1|<session>|<on>") it lists every live
// WildMapPokemon about every 1.5 s: encounter ID, species, display form/costume/gender, position and, from
// the map proto, when it leaves the map. When the game already holds this account's own successful
// encounter response for it (the player or another feature opened it), CP, IVs and shiny are copied from
// that response. Nothing is requested: no encounter, catch, tap, movement or scan is ever started here.
//
// Each snapshot goes out as one "nearby" event (transport action 19) carrying only copied scalars and the
// encounter ID as an exact decimal string: no pointer or GC handle crosses to Java. Temporary managed roots
// are released before the event is built. A snapshot is "ready" (rows), "empty" (complete, no rows) or
// "unavailable" (could not be read); one capped by rows, bytes or the per-tick time budget is marked
// incomplete. The session number from the command is echoed so Java rejects late snapshots.
// Unsupported metadata disables Nearby for that session only; other features are untouched.
void pgr_nearby_tick(uint64_t tid, const PgrSharedMetadataOutput *metadata);
void pgr_nearby_stop(uint64_t tid);
