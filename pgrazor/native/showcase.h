#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// Showcase Hunter: scans the PokéStop Showcases the game has loaded and enters the game's best eligible
// Pokémon where it would place in the top 3 now. Java owns the session and the travel (transport string
// slot 12, "W1|..."); this controller runs one job at a time through the game's own Showcase services
// (ContestService, ContestRpcService), one request at a time, and reports each finding and result.
// Unity owner thread only.
// Returns true while a job runs, so other map automation waits.
bool pgr_showcase_tick(uint64_t tid, const PgrSharedMetadataOutput* metadata);
void pgr_showcase_stop(uint64_t tid);
