#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// Unity owner only. True gives the bird exclusive ownership over map catches.
bool pgr_incense_guard_tick(uint64_t owner, const PgrSharedMetadataOutput *metadata);
// Unity owner only. Non-null while observing, never during a bird encounter or retry.
const char *pgr_incense_map_token(uint64_t owner);
// Call only after revoking/disabling automatic catches on that same Unity tick.
void pgr_incense_guard_open(uint64_t owner);
// Nonzero only for the verified encounter opened by this walk.
uint64_t pgr_incense_throw_id(uint64_t owner);
void pgr_incense_throw_finished(uint64_t owner,uint64_t encounter_id);
void pgr_incense_guard_stop(uint64_t owner);
