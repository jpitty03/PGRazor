#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// Unity-thread entry points. Auto-Raid calls the shared capture primitive directly;
// only this manual encounter controller is governed by the Throws preference.
void pgr_auto_throw_tick(uint64_t tid, const PgrSharedMetadataOutput* metadata, bool raid_owns_game);
void pgr_auto_throw_enter(void* interaction);
void pgr_auto_throw_exit(void* interaction);
void pgr_auto_throw_stop();
bool pgr_auto_throw_pending();
// Supply the exact interaction,
// Pokeball or EncounterState available to the caller.
bool pgr_manual_raid_premium(void* interaction, void* ball, void* state, int item);
// Pinap-berry overrides for hand throws, each behind its own toggle (off by
// default): a legendary/mythical/Ultra Beast reward Pokemon (never flees), a
// shiny one of those from a raid (100% catch rate), or every Scatterbug.
// Independent of the raid premium setting.
bool pgr_manual_pinap_target(void* interaction, void* ball, void* state, int item);
