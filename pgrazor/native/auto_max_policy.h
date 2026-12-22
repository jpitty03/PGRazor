#pragma once
// Auto Max decisions that need no game: the session command Java sends on transport string slot 12,
// how a Power Spot's battle level maps to the tiers the player picked, which Max Battle to go to next,
// and when to give up. auto_max.cpp owns the game work.
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <map>
#include <set>
#include <string>
#include <vector>

namespace pgr_auto_max {

// Tier bits, in the order the settings list them.
enum Tier {
    TIER_1 = 0, TIER_2 = 1, TIER_3 = 2, TIER_4 = 3, TIER_5 = 4,
    TIER_GIGANTAMAX = 5,  // 6-star Gigantamax battles
    TIER_SPECIAL = 6,     // any other special battle level (Eternamax and the like)
    TIER_COUNT = 7
};
constexpr int kTierMaskAll = (1 << TIER_COUNT) - 1;

// "X2|token|running|tierMask|maxBattles|minPlayers|walk|station|collect|cooldownMs|radiusM|bosses"
//  station: 1 offers a Pokémon to the Power Spot after a win when the game asks, 0 skips that.
//  collect: 1 also visits nearby Power Spots that show Max Particles, to collect them.
//  tierMask: 0 fights nothing and only collects Max Particles; needs collect 1.
//  bosses: comma-separated National Dex numbers, empty for any boss.
struct Command {
    uint64_t token = 0;
    bool running = false;
    int tier_mask = 0;
    int max_battles = 0;
    int min_players = 1;
    bool walk = true;
    bool station = false;
    bool collect = false;
    int64_t cooldown_ms = 0;
    int64_t radius_m = 0;
    std::set<int> bosses;
    bool collect_only() const { return tier_mask == 0; }
};

inline bool parse_u64(const char* s, size_t n, uint64_t limit, uint64_t& out) {
    if (n == 0 || n > 19) return false;
    uint64_t v = 0;
    for (size_t i = 0; i < n; ++i) {
        if (s[i] < '0' || s[i] > '9') return false;
        v = v * 10 + static_cast<uint64_t>(s[i] - '0');
    }
    if (v > limit) return false;
    out = v;
    return true;
}

inline bool parse_bosses(const char* s, size_t n, std::set<int>& out) {
    out.clear();
    if (n == 0) return true;
    size_t start = 0;
    for (size_t i = 0; i <= n; ++i) {
        if (i < n && s[i] != ',') continue;
        uint64_t id = 0;
        if (!parse_u64(s + start, i - start, 2000, id) || id == 0) return false;
        out.insert(static_cast<int>(id));
        if (out.size() > 200) return false;
        start = i + 1;
    }
    return true;
}

inline bool parse_command(const char* data, size_t size, Command& out) {
    if (!data || size < 24 || size > 1200 || data[0] != 'X' || data[1] != '2' || data[2] != '|') return false;
    static const uint64_t limits[10] = {
        static_cast<uint64_t>(INT64_MAX), 1, static_cast<uint64_t>(kTierMaskAll), 999, 40, 1, 1, 1, 7200000, 50000};
    uint64_t v[10]{};
    size_t field = 0, start = 3;
    for (size_t i = 3; i < size && field < 10; ++i) {
        if (data[i] != '|') continue;
        if (!parse_u64(data + start, i - start, limits[field], v[field])) return false;
        ++field;
        start = i + 1;
    }
    if (field != 10 || v[0] == 0 || (v[2] == 0 && v[7] == 0) || v[3] == 0 || v[4] == 0) return false;
    Command c;
    if (!parse_bosses(data + start, size - start, c.bosses)) return false;
    c.token = v[0];
    c.running = v[1] == 1;
    c.tier_mask = static_cast<int>(v[2]);
    c.max_battles = static_cast<int>(v[3]);
    c.min_players = static_cast<int>(v[4]);
    c.walk = v[5] == 1;
    c.station = v[6] == 1;
    c.collect = v[7] == 1;
    c.cooldown_ms = static_cast<int64_t>(v[8]);
    c.radius_m = static_cast<int64_t>(v[9]);
    out = c;
    return true;
}

// Holoholo.Proto.Shared.Bread.BreadBattleLevel literal values, resolved from the game by name.
struct Levels {
    int star[6] = {-1, -1, -1, -1, -1, -1};  // _1 .. _6
    int dough = -1;                          // BreadDoughBattleLevel1 (Gigantamax)
    int special = -1;                        // BreadSpecialBattleLevel1
};
// The tier a battle level belongs to, or -1 for no battle (Unset) and unknown levels.
inline int classify(int level, const Levels& l) {
    if (level <= 0) return -1;
    for (int i = 0; i < 5; ++i)
        if (level == l.star[i]) return TIER_1 + i;
    if (level == l.star[5] || level == l.dough) return TIER_GIGANTAMAX;
    if (level == l.special) return TIER_SPECIAL;
    return -1;
}
inline const char* tier_text(int tier) {
    static const char* names[TIER_COUNT] = {"1-star", "2-star", "3-star", "4-star", "5-star", "Gigantamax", "special"};
    return tier >= 0 && tier < TIER_COUNT ? names[tier] : "unknown";
}

inline bool valid_coordinates(double lat, double lon) {
    return std::isfinite(lat) && std::isfinite(lon) && std::fabs(lat) <= 90.0 && std::fabs(lon) <= 180.0 &&
           !(lat == 0.0 && lon == 0.0);
}

inline double distance_m(double lat1, double lon1, double lat2, double lon2) {
    constexpr double kEarth = 6371000.0, kRad = 3.14159265358979323846 / 180.0;
    const double dlat = (lat2 - lat1) * kRad, dlon = (lon2 - lon1) * kRad;
    const double a = std::sin(dlat / 2) * std::sin(dlat / 2) +
                     std::cos(lat1 * kRad) * std::cos(lat2 * kRad) * std::sin(dlon / 2) * std::sin(dlon / 2);
    return 2 * kEarth * std::atan2(std::sqrt(a), std::sqrt(1 - a));
}

struct Candidate {
    std::string key;         // station id + battle seed: a new battle at the same Power Spot is a new target
    std::string station_id;
    std::string name;
    double lat = 0.0, lon = 0.0;
    int tier = -1;
    int level = 0;           // raw BreadBattleLevel
    int species = 0;         // National Dex number of the boss
    int64_t end_ms = 0;      // server wall clock; the battle window closes then
};

// Conservative walking pace for "will we get there before it ends" (Walk's default is 5 km/h).
constexpr double kPlanningSpeedMps = 1.1;
constexpr int64_t kArrivalMarginMs = 300000;  // lobby, battle and catch after arriving

inline bool wanted(const Candidate& c, const Command& cmd) {
    if (c.tier < 0 || !(cmd.tier_mask & (1 << c.tier))) return false;
    return cmd.bosses.empty() || cmd.bosses.count(c.species) > 0;
}

// Nearest wanted, not-quarantined Max Battle that can still be reached and fought before it ends; -1
// when none. With a radius, only Power Spots within it of the anchor (where the session started) count.
inline int select_target(const std::vector<Candidate>& candidates, double lat, double lon, const Command& cmd,
                         const std::map<std::string, int64_t>& quarantine, int64_t now_ms, int64_t wall_ms,
                         bool has_anchor, double anchor_lat, double anchor_lon) {
    int best = -1;
    double best_d = 0.0;
    for (size_t i = 0; i < candidates.size(); ++i) {
        const Candidate& c = candidates[i];
        if (!wanted(c, cmd) || !valid_coordinates(c.lat, c.lon)) continue;
        auto q = quarantine.find(c.key);
        if (q != quarantine.end() && q->second > now_ms) continue;
        if (cmd.radius_m > 0 && has_anchor && distance_m(anchor_lat, anchor_lon, c.lat, c.lon) > double(cmd.radius_m))
            continue;
        const double d = distance_m(lat, lon, c.lat, c.lon);
        const int64_t travel_ms = cmd.walk ? static_cast<int64_t>(d / kPlanningSpeedMps * 1000.0) : 0;
        if (c.end_ms > 0 && wall_ms > 0 && c.end_ms - wall_ms < travel_ms + kArrivalMarginMs) continue;
        if (best < 0 || d < best_d) {
            best = static_cast<int>(i);
            best_d = d;
        }
    }
    return best;
}

// The lobby: get ready once enough trainers are in; leave when the join window is about to close
// without them. Never ready up early when more trainers are wanted, since a lobby where everyone is
// ready starts at once.
enum class LobbyAction { Wait, Ready, Leave };
constexpr int64_t kLeaveBeforeJoinEndMs = 4000;
inline LobbyAction lobby_action(int players, int min_players, bool ready, int64_t join_end_ms, int64_t wall_ms) {
    if (ready) return LobbyAction::Wait;
    if (players >= min_players) return LobbyAction::Ready;
    if (join_end_ms > 0 && wall_ms > 0 && join_end_ms - wall_ms <= kLeaveBeforeJoinEndMs) return LobbyAction::Leave;
    return LobbyAction::Wait;
}

// A Power Spot showing Max Particles to collect.
struct MpSpot {
    std::string station_id;
    double lat = 0.0, lon = 0.0;
};
// Nearest Power Spot with Max Particles that is not quarantined and (with a radius) within it of the
// anchor; -1 when none.
inline int select_mp_spot(const std::vector<MpSpot>& spots, double lat, double lon, const Command& cmd,
                          const std::map<std::string, int64_t>& quarantine, int64_t now_ms,
                          bool has_anchor, double anchor_lat, double anchor_lon) {
    int best = -1;
    double best_d = 0.0;
    for (size_t i = 0; i < spots.size(); ++i) {
        const MpSpot& m = spots[i];
        if (m.station_id.empty() || !valid_coordinates(m.lat, m.lon)) continue;
        auto q = quarantine.find(m.station_id);
        if (q != quarantine.end() && q->second > now_ms) continue;
        if (cmd.radius_m > 0 && has_anchor && distance_m(anchor_lat, anchor_lon, m.lat, m.lon) > double(cmd.radius_m))
            continue;
        const double d = distance_m(lat, lon, m.lat, m.lon);
        if (best < 0 || d < best_d) { best = static_cast<int>(i); best_d = d; }
    }
    return best;
}

// The player's Max Particle totals, as IBreadMpService reports them.
struct MpTotals {
    int total = 0, capacity = 0, today = 0, limit = 0;
    bool daily_done() const { return limit > 0 && today >= limit; }
    bool full() const { return capacity > 0 && total >= capacity; }
    // Room for more: neither the bag nor today's limit is reached.
    bool room() const { return !daily_done() && !full(); }
    std::string text() const {
        return "have " + std::to_string(total) + " of " + std::to_string(capacity) + ", today " + std::to_string(today) +
               " of " + std::to_string(limit);
    }
};

// VGP+ "Nearby Power Spots".
constexpr int64_t kVgpMpRetryMs = 60000;      // the wait after a first failure
constexpr int64_t kVgpMpRetryMaxMs = 900000;  // the longest wait after failures in a row
constexpr int64_t kVgpMpScanMovingMs = 3000;  // between scans while the player moves
constexpr int64_t kVgpMpScanStillMs = 10000;  // between scans while the player stands still
constexpr double kVgpMpMovedM = 5.0;          // moved this far since the last scan: "moving"
// The wait after the n-th failure in a row: 1, 2, 4, 8 minutes, then 15 minutes.
inline int64_t vgp_mp_retry_ms(int failures) {
    if (failures <= 1) return kVgpMpRetryMs;
    int64_t wait = kVgpMpRetryMs;
    for (int i = 1; i < failures && wait < kVgpMpRetryMaxMs; ++i) wait *= 2;
    return wait < kVgpMpRetryMaxMs ? wait : kVgpMpRetryMaxMs;
}
// How long to wait after the last scan, given how far the player moved since it. A Power Spot can also
// refresh while the player stands still, so standing still only slows the scan down.
inline int64_t vgp_mp_scan_interval_ms(double moved_m) {
    return moved_m >= kVgpMpMovedM ? kVgpMpScanMovingMs : kVgpMpScanStillMs;
}

constexpr int kMaxLossesInRow = 2;
// A collect-only session ends after this long on the map without a Power Spot to visit.
constexpr int64_t kCollectIdleMs = 30000;

}  // namespace pgr_auto_max
