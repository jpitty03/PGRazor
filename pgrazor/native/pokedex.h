#pragma once
#include <cstdint>
#include <string>
struct PgrSharedMetadataOutput;
// Read-only view of the player's Pokedex, by species number (forms share one entry). Unity owner thread only.
//  1: registered (the game counts at least one obtained), 0: not registered, -1: unknown (*why says what is missing).
// The game also answers "not registered" while its Pokedex is still empty. Before trusting a 0, check a
// species the player is known to have.
int pgr_pokedex_registered(int species,const PgrSharedMetadataOutput *metadata,std::string *why);
