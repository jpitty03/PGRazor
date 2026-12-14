#pragma once
#include "shared_metadata.h"
#include <stdint.h>
// Radius spin (radius_spin.cpp): opening a PokéStop also spins the PokéStops around it. Unity owner
// thread only; encounter_host.cpp ticks it every frame.
void pgr_radius_spin_tick(uint64_t tid, const PgrSharedMetadataOutput* metadata);
void pgr_radius_spin_stop(uint64_t tid);
