#pragma once
#include <atomic>

// Raid premium catch. When the user's "Raid premium catch" setting (transport bool 41) is on,
// legendary, mythical and Ultra Beast raid bosses get an Excellent throw and, when berry use is
// enabled, a Golden Razz Berry. The berry override respects the existing berry permission gate:
// if berries are disabled or the permission has expired, no berry is used. Other encounters keep
// the user's settings. quickball_host publishes the setting and forces the throw grade; auto_raid's
// throw tick walks the live encounter and records whether it is a qualifying raid boss; the
// encounter host forces the berry list to Golden Razz (706) while the record is live, and the
// manual Auto Throw controller feeds Golden Razz (706) itself when the record is live and the
// player's berry permission is open (falling back to the player's selected berry without stock).
// Include at global scope only.
inline std::atomic<int> g_pgr_raid_premium_setting{0};
inline std::atomic<int> g_pgr_raid_premium_boss{0};
inline void pgr_set_raid_premium_setting(bool on) { g_pgr_raid_premium_setting.store(on ? 1 : 0, std::memory_order_relaxed); }
inline bool pgr_raid_premium_setting_on() { return g_pgr_raid_premium_setting.load(std::memory_order_relaxed) != 0; }
inline void pgr_note_raid_premium_boss() { g_pgr_raid_premium_boss.store(1, std::memory_order_relaxed); }
inline void pgr_clear_raid_premium_boss() { g_pgr_raid_premium_boss.store(0, std::memory_order_relaxed); }
inline bool pgr_raid_premium_boss_live() { return g_pgr_raid_premium_boss.load(std::memory_order_relaxed) != 0; }
inline bool raid_premium_berry_active() { return pgr_raid_premium_setting_on() && pgr_raid_premium_boss_live(); }