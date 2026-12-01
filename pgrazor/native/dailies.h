#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// EZ Button Dailies: one daily task at a time, as Java asks for it (transport string slot 12,
// "D1|token|step|options|latitude|longitude"): the Shop's free box, Buddy hearts, a rested Mega
// Evolution, the free Raid Pass and a field research stamp. Each goes through the game's own services;
// progress is reported as "ez-dailies" events. Unity owner thread only.
void pgr_dailies_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata);
void pgr_dailies_stop();
