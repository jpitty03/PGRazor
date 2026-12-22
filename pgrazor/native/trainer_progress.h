#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// Reads the statistics, medal goals and Pokedex once per "P|token" command (transport string slot 32). Unity owner only.
void pgr_trainer_progress_tick(uint64_t tid, const PgrSharedMetadataOutput *metadata);
