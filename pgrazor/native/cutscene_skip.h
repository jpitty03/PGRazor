#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// Slot 17: "K3|<skip cutscenes>|<auto incubate>|<Lucky Egg on Ultra/Best friend level-ups>" (K2 and legacy K1 are accepted).
// Auto incubate OR Skip cutscenes skips the egg hatch intro, animation and result details,
// then uses the game's hatch-completion callback without opening the follow-up Eggs inventory.
// If that callback cannot be resolved, only the inventory created by hatch-result dismissal
// is eligible for ClickDismiss. Manually opened Eggs pages remain accessible. Auto incubate
// alone does not skip unrelated cutscenes.
// When Skip cutscenes is on, the game's
// Pokemon cutscenes (evolve, Mega, egg hatch, egg incubate, purify, fusion, unfusion, form change,
// new species / Pokedex) and a Team GO Rocket member's spoken lines are never created: the hooked
// entry points return what the game would get after the cutscene ends, without building its GUI.
// The Rocket screen with the BATTLE button still appears; battles start only when it is pressed.
void pgr_cutscene_skip_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata,bool gym_or_raid=false);
void pgr_cutscene_skip_stop(uint64_t tid);
// Counts the taps Skip cutscenes has made on characters' speech boxes (see onboarding.cpp).
uint32_t pgr_cutscene_dialogue_taps();
