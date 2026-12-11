#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// Auto Gym: inside a locked area around where the session started, battles other teams' gyms (eggs are
// fine, raid bosses are not) until each is defeated, then lets Gym automation place a defender; it also
// goes to the player's team's gyms with a free slot to fill them. Java owns the session (transport string
// slot 12, "A1|...") and the movement; this controller owns choosing gyms and pressing the game's own
// screens. "Battle until defeated" (gym_repeat.cpp) repeats the rounds; Gym automation (gym_runtime.cpp)
// places the defenders. Unity owner thread only.
// Returns true while a session owns the game, so other map automation waits.
bool pgr_auto_gym_tick(uint64_t tid, const PgrSharedMetadataOutput* metadata);
void pgr_auto_gym_stop(uint64_t tid);
// True while a session is only looking for or travelling to its next gym.
bool pgr_auto_gym_between_battles();
// True while a walking session is between gyms and VGP+ may catch and spin; it closes on arrival.
bool pgr_auto_gym_vgp_window();
// True while a session waits on the map for Gym automation to place a defender: the host must keep
// ticking gym_runtime.cpp then.
bool pgr_auto_gym_deploy_window();
