#pragma once
#include <stdint.h>

// Borrowed managed objects are only used synchronously on the Unity thread.
// Direct encounters have a WildPokemonProto response but no map object.
extern "C" void pgr_encounter_record(uint64_t id, void* pokemon, void* wild_proto, void* map,
                                     double lat, double lon, const char* source) __attribute__((weak));
