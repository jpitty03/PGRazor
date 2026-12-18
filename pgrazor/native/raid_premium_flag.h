#pragma once
#include <atomic>

// Raid premium catch. When the user's "Raid premium catch" setting (transport bool 41) is on,
// legendary, mythical and Ultra Beast raid bosses are always caught with an Excellent throw and a
// Golden Razz Berry, regardless of the user's throw rating and berry settings.
// quickball_host publishes the setting and forces the throw grade; auto_raid's throw tick walks the
// live encounter and records whether it is a qualifying raid boss; the encounter host forces the
// berry list to Golden Razz (706) while the record is live. Include at global scope only.
inline std::atomic<int> g_pgr_raid_premium_setting{0};
inline std::atomic<int> g_pgr_raid_premium_boss{0};
inline void pgr_set_raid_premium_setting(bool on) { g_pgr_raid_premium_setting.store(on ? 1 : 0, std::memory_order_relaxed); }
inline bool pgr_raid_premium_setting_on() { return g_pgr_raid_premium_setting.load(std::memory_order_relaxed) != 0; }
inline void pgr_note_raid_premium_boss() { g_pgr_raid_premium_boss.store(1, std::memory_order_relaxed); }
inline void pgr_clear_raid_premium_boss() { g_pgr_raid_premium_boss.store(0, std::memory_order_relaxed); }
inline bool pgr_raid_premium_boss_live() { return g_pgr_raid_premium_boss.load(std::memory_order_relaxed) != 0; }