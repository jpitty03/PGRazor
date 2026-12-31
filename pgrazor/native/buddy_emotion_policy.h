#pragma once

#include <cstddef>
#include <cstdint>
#include <cmath>
#include <limits>
#include <string>

namespace pgr_buddy_ep {

struct Settings {
    bool enabled = false;
    int berry = 703;
    int reserve = 50;
    bool gifts = false;
    int berries[5] = {703, 701, 705, 0, 0};
    bool battle = false;
};

enum Action { None = -1, Snapshot = 0, Pet = 1, Feed = 2, Gift = 3, Battle = 4 };

constexpr uint64_t kActionCooldownMs = 30 * 60 * 1000;
constexpr int kFeedLimit = 3;

struct FeedProgress {
    int remaining = 0;
    int minimum = 0; // First thousandth above the meter before the last request.
    int open = 0;    // Open treat hearts, or zero for a buddy off the map.
};

struct History {
    uint64_t buddy = 0;
    uint64_t action[5]{};
    uint64_t interaction = 0;
    FeedProgress feeding{};
};

namespace detail {
// Require exactly count nonempty decimal fields, with no signs or whitespace.
inline bool fields(const char* text, size_t size, uint64_t* out, size_t count) {
    if (!text || !size) return false;
    size_t field = 0;
    uint64_t value = 0;
    bool digit = false;
    for (size_t i = 0; i < size; ++i) {
        const char c = text[i];
        if (c >= '0' && c <= '9') {
            const uint64_t d = static_cast<uint64_t>(c - '0');
            if (value > (std::numeric_limits<uint64_t>::max() - d) / 10) return false;
            value = value * 10 + d;
            digit = true;
        } else if (c == ';' && digit && field + 1 < count) {
            out[field++] = value;
            value = 0;
            digit = false;
        } else return false;
    }
    if (!digit || field + 1 != count) return false;
    out[field] = value;
    return true;
}

inline bool elapsed(uint64_t now, uint64_t last, uint64_t interval) {
    return now >= last && now - last >= interval;
}
inline bool due(uint64_t now, uint64_t last, uint64_t interval) {
    return last == 0 || elapsed(now, last, interval);
}
} // namespace detail

inline bool parse(const char* text, size_t size, Settings& out) {
    if (!text || size < 2 || size > 64 || text[1] != ';') return false;
    uint64_t f[10]{};
    Settings parsed;
    for (int& berry : parsed.berries) berry = 0;
    if (text[0] == '1') {
        if (!detail::fields(text, size, f, 5) ||
            f[1] > 1 || f[4] > 1 || f[3] > 1000 ||
            !(f[2] == 0 || f[2] == 701 || f[2] == 703 || f[2] == 705)) return false;
        parsed.enabled = f[1] != 0;
        parsed.berries[0] = static_cast<int>(f[2]);
        parsed.reserve = static_cast<int>(f[3]);
        parsed.gifts = f[4] != 0;
    } else if (text[0] == '2' || text[0] == '3') {
        const size_t expected = text[0] == '3' ? 10 : 9;
        if (!detail::fields(text, size, f, expected) ||
            f[1] > 1 || f[7] > 1000 || f[8] > 1 || (expected == 10 && f[9] > 1)) return false;
        bool ended = false;
        for (size_t i = 0; i < 5; ++i) {
            const uint64_t berry = f[i + 2];
            if (berry == 0) { ended = true; continue; }
            if (ended || !(berry == 701 || berry == 703 || berry == 705 ||
                           berry == 706 || berry == 708)) return false;
            for (size_t j = 0; j < i; ++j)
                if (parsed.berries[j] == static_cast<int>(berry)) return false;
            parsed.berries[i] = static_cast<int>(berry);
        }
        parsed.enabled = f[1] != 0;
        parsed.reserve = static_cast<int>(f[7]);
        parsed.gifts = f[8] != 0;
        parsed.battle = expected == 10 && f[9] != 0;
    } else return false;
    parsed.berry = parsed.berries[0];
    out = parsed;
    return true;
}

// Each inventory count corresponds to the berry in the same priority slot.
inline int select_berry(const Settings& s, const int counts[5]) {
    for (size_t i = 0; i < 5; ++i) {
        if (s.berries[i] == 0) break;
        if (counts[i] > s.reserve) return s.berries[i];
    }
    return 0;
}

inline std::string encode(const History& h) {
    std::string value = std::to_string(h.buddy) + ";" + std::to_string(h.action[Snapshot]) + ";" +
        std::to_string(h.action[Pet]) + ";" + std::to_string(h.action[Feed]) + ";" +
        std::to_string(h.action[Gift]) + ";" + std::to_string(h.interaction) + ";" +
        std::to_string(h.action[Battle]);
    if (h.feeding.remaining)
        value += ";" + std::to_string(h.feeding.remaining) + ";" +
            std::to_string(h.feeding.minimum) + ";" + std::to_string(h.feeding.open);
    return value;
}

inline bool parse_history(const std::string& text, History& out) {
    uint64_t f[10]{};
    if (text.size() > 256) return false;
    const bool has_feeding = detail::fields(text.data(), text.size(), f, 10);
    const bool has_battle = has_feeding || detail::fields(text.data(), text.size(), f, 7);
    if (!has_battle && !detail::fields(text.data(), text.size(), f, 6)) return false;
    History h;
    if (has_feeding) {
        if (!f[0] || !f[3] || !f[7] || f[7] >= kFeedLimit || !f[8] || f[8] > 999 || f[9] > 16)
            return false;
        h.feeding = {int(f[7]), int(f[8]), int(f[9])};
    }
    h.buddy = f[0];
    for (size_t i = 0; i < 4; ++i) h.action[i] = f[i + 1];
    h.interaction = f[5];
    h.action[Battle] = has_battle ? f[6] : 0;
    out = h;
    return true;
}

inline Action choose(const Settings& s, const History& h, uint64_t now,
                     bool hungry, int stock, bool has_gift, bool can_battle = false) {
    constexpr uint64_t cooldown = kActionCooldownMs;
    constexpr uint64_t maintenance = 20 * 60 * 1000;
    if (!s.enabled) return None;
    if (s.gifts && has_gift && detail::due(now, h.action[Gift], cooldown)) return Gift;
    if (h.interaction != 0 && detail::elapsed(now, h.interaction, maintenance)) {
        if (detail::elapsed(now, h.action[Pet], maintenance)) return Pet;
        if (detail::elapsed(now, h.action[Snapshot], maintenance)) return Snapshot;
    }
    if (detail::due(now, h.action[Snapshot], cooldown)) return Snapshot;
    if (detail::due(now, h.action[Pet], cooldown)) return Pet;
    if (s.berry != 0 && hungry && stock > s.reserve &&
        detail::due(now, h.action[Feed], cooldown)) return Feed;
    if (s.battle && can_battle && detail::due(now, h.action[Battle], cooldown)) return Battle;
    return None;
}

// BuddyShownHeartType describes a displayed slot. While excited, the second
// heart in a single slot is still available. Count hearts so a gain also
// invalidates a pending refill when the same slot stays visible.
inline int open_treat_hearts(const int32_t* slots, int count, bool excited) {
    if (!slots || count <= 0 || count > 16) return -1;
    int open = 0;
    for (int i = 0; i < count; ++i) {
        switch (slots[i]) {
        case 0: open += excited ? 2 : 1; break; // BuddyHeartUnset
        case 1: open += excited ? 1 : 0; break; // BuddyHeartSingle
        case 2: break;                          // BuddyHeartDouble
        default: return -1;
        }
    }
    return open <= 16 ? open : -1;
}

enum class Appetite { Unknown, Cooldown, Full, HeartsFull, WaitForBars, Ready };
struct FeedReading {
    Appetite state = Appetite::Unknown;
    int fill = 0;
    int open = 0;
};

// Use the active meter on the map and the pre-map percentage elsewhere.
inline FeedReading appetite(bool cooldown, float remaining, float fill, int open) {
    if (cooldown) return {Appetite::Cooldown};
    if (!std::isfinite(remaining) || !std::isfinite(fill) || fill < 0 || fill > 1) return {};
    if (fill >= 0.999f) return {Appetite::Full};
    if (remaining > 0) {
        if (fill == 0 || open < 0 || open > 16) return {};
        if (!open) return {Appetite::HeartsFull};
        if (fill > 2.f / 3.f) return {Appetite::WaitForBars, int(fill * 1000), open};
    }
    return {Appetite::Ready, int(fill * 1000), remaining > 0 ? open : 0};
}

// Display only. The game's own cooldown check always controls eligibility.
inline int game_wait_seconds(int64_t expiration, int64_t server_now) {
    constexpr int64_t day_ms = 24 * 60 * 60 * 1000;
    if (server_now <= 0 || expiration <= server_now || expiration - server_now > day_ms) return 0;
    return int((expiration - server_now + 999) / 1000);
}

struct FeedDecision {
    int budget = 0;
    int retry_seconds = 0;
    const char* reason = nullptr;
};

inline FeedDecision check_feed(const Settings& s, History& h, const FeedReading& r,
                               uint64_t now, int stock) {
    const uint64_t last = h.action[Feed];
    const bool due = detail::due(now, last, kActionCooldownMs);
    if (due || now < last || !s.enabled || !s.berry) h.feeding = {};
    if (r.state != Appetite::Unknown && h.feeding.open != r.open) h.feeding = {};
    if (r.state == Appetite::Cooldown || r.state == Appetite::Full || r.state == Appetite::HeartsFull)
        h.feeding = {};
    if (!s.enabled || !s.berry) return {0, 0, "No feeding berries selected"};
    if (stock <= s.reserve) return {0, 0, "Berries at or below reserve"};
    switch (r.state) {
    case Appetite::Unknown: return {0, 0, "Waiting for buddy hunger data"};
    case Appetite::Cooldown: return {0, 0, "Game feeding cooldown"};
    case Appetite::Full: return {0, 0, "Buddy is full"};
    case Appetite::HeartsFull: return {0, 0, "All treat hearts earned"};
    case Appetite::WaitForBars:
    case Appetite::Ready: break;
    }
    // The two-bar threshold starts a refill. A confirmed partial refill can
    // finish even when the first berry takes the meter past that threshold.
    if (h.feeding.remaining && r.fill >= h.feeding.minimum) return {h.feeding.remaining};
    if (r.state == Appetite::WaitForBars) return {0, 0, "Waiting for two empty bars"};
    if (due) return {kFeedLimit};
    if (now < last) return {0, 0, "Waiting for device clock"};
    return {0, int((kActionCooldownMs - (now - last) + 999) / 1000), "Waiting to feed"};
}

// Debit before dispatch. Even if the reply is lost, continuing needs a higher
// meter on the same buddy, in the same feeding phase, with the same open hearts.
inline void reserve_feed(History& h, const FeedReading& r, int budget) {
    h.feeding = budget > 1 ? FeedProgress{budget - 1, r.fill + 1, r.open} : FeedProgress{};
}

// How many battles to run in this cycle to fill open daily battle hearts (up to 3), or 1 for EP
// maintenance once all hearts are already earned. open_hearts < 0 means heart counts were unread.
inline int battle_burst_count(int open_hearts, bool first_battle) {
    if (open_hearts > 0) return open_hearts < 3 ? open_hearts : 3;
    if (open_hearts < 0 && first_battle) return 3;
    return 1;
}

// Resolve a pending battle burst (armed when a battle cycle starts) against the live state.
// Returns true when another Battle should be issued this tick. Cleared when disabled, battles
// are turned off, all battle hearts are already filled, or the buddy cannot battle.
inline bool resume_battle_burst(const Settings& s, int& burst, bool can_battle, bool hearts_open = true) {
    if (burst <= 0) return false;
    if (!s.enabled || !s.battle || !can_battle || !hearts_open) { burst = 0; return false; }
    return true;
}

inline void mark_attempt(History& h, Action action, uint64_t now) {
    if (action >= Snapshot && action <= Battle) h.action[static_cast<int>(action)] = now;
}

inline void mark_success(History& h, uint64_t now) { h.interaction = now; }

} // namespace pgr_buddy_ep
