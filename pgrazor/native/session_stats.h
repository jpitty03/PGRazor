#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// Once every 10 s on the Unity owner, reads the signed-in player's lifetime counters (PlayerStatsProto)
// and reports them as a "session-stats" event. Read-only; no game request is sent.
void pgr_session_stats_tick(uint64_t tid, const PgrSharedMetadataOutput *metadata, bool aod_only = false);
// Records Stardust awarded on a confirmed CatchPokemonOutProto (e.g., VGP+ / Auto throw / Raid)
// so Stardust gains appear immediately even if Storefront.IIapService.get_Stardusts() lags or is unavailable.
extern "C" void pgr_session_stats_add_stardust(int32_t amount);
