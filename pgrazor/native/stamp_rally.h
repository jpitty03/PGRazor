#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// Stamp Rally: stamps one Poké Lid / stamp-collection PokéStop at a time. Java owns the rally (the GPX
// points, their progress and the travel) and sends each point once the player is there (transport
// string slot 12, "S1|..."); this controller opens the PokéStop nearest the point, presses the game's
// stamp screen (a long press), closes it and the PokéStop screen without spinning, and reports
// stamped / already / none / failed. Unity owner thread only.
// Returns true while a point is being stamped, so other map automation waits.
bool pgr_stamp_rally_tick(uint64_t tid, const PgrSharedMetadataOutput* metadata);
void pgr_stamp_rally_stop(uint64_t tid);
