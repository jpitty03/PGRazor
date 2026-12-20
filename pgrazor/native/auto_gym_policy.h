#pragma once
// Auto Gym decisions that need no game: the session command Java sends on transport string slot 12,
// which loaded gyms can be battled or filled, which one to go to next, how long a gym is skipped after a
// failure, and when a session ends. auto_gym.cpp owns the game work.
#include "gym_repeat_policy.h"
#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <map>
#include <string>
#include <vector>

namespace pgr_auto_gym {

// "A1|token|enabled|walk|radiusM|cooldownMs|maxGyms|deploy"
//  enabled 0 stops after the current action; walk 0 teleports; radiusM is the locked area around the
//  anchor (the player's position when the session started); maxGyms 0 runs until stopped; deploy 1 places
//  defenders (through gym_runtime.cpp's Gym automation, which Java turns on for the session).
struct Command {
    uint64_t token = 0;
    bool running = false;
    bool walk = true;
    int64_t radius_m = 0;
    int64_t cooldown_ms = 0;
    int max_gyms = 0;
    bool deploy = false;
    int expected_defenders=-1;
    std::string target_id; // A2|fortId| followed by the seven A1 fields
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

inline bool parse_command(const char* data, size_t size, Command& out) {
    if (!data || size < 18 || size > 320 || data[0] != 'A' || (data[1] != '1' && data[1] != '2' && data[1] != '3') || data[2] != '|') return false;
    static const uint64_t limits[7] = {static_cast<uint64_t>(INT64_MAX), 1, 1, 10000, 7200000, 1000, 1};
    uint64_t v[7]{};
    size_t field = 0, start = 3;
    Command c;
    if (data[1] == '3') {
        while(start<size && data[start]!='|')++start;
        uint64_t count=0;
        if(start==size || !parse_u64(data+3,start-3,19,count))return false;
        c.expected_defenders=int(count);
        ++start;
    }
    if (data[1] == '2') {
        while (start < size && data[start] != '|') {
            if (data[start] < 33 || data[start] > 126) return false;
            ++start;
        }
        if (start == 3 || start > 195 || start == size) return false;
        c.target_id.assign(data + 3, start - 3);
        ++start;
    }
    for (size_t i = start; i <= size; ++i) {
        if (i < size && data[i] != '|') continue;
        if (field >= 7 || !parse_u64(data + start, i - start, limits[field], v[field])) return false;
        ++field;
        start = i + 1;
    }
    if (field != 7 || v[0] == 0 || v[3] < 100) return false;
    if(c.expected_defenders>=0&&(!v[2]||v[5]!=1||!v[6]))return false;
    c.token = v[0];
    c.running = v[1] == 1;
    c.walk = v[2] == 1;
    c.radius_m = static_cast<int64_t>(v[3]);
    c.cooldown_ms = static_cast<int64_t>(v[4]);
    c.max_gyms = static_cast<int>(v[5]);
    c.deploy = v[6] == 1;
    out = c;
    return true;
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

// A loaded gym as the map shows it (MapGym and its PokemonFortProto). Times are server wall clock.
struct Gym {
    std::string fort_id;
    double lat = 0.0, lon = 0.0;
    bool enabled = true;
    bool battle_disabled = false;     // GymDisplay.DisableGymBattle
    bool friendly = false;            // MapGym.IsFriendly: the player's team
    bool neutral = false;             // MapGym.IsNeutral: no team, no defenders
    int slots = -1;                   // GymDisplay.SlotsAvailable; -1 unknown
    int64_t deploy_lockout_end_ms = 0, same_team_lockout_end_ms = 0;
    int64_t raid_battle_ms = 0, raid_end_ms = 0;  // RaidInfo; 0 without a raid
    bool defending = false;           // one of the player's Pokémon already defends it
};

enum class Kind { Skip, Battle, Deploy };

// An egg that hatches this soon is not worth travelling to: the boss would take the gym mid battle.
constexpr int64_t kEggSoonMs = 120000;

// A raid boss holds the gym (the egg has hatched and the raid has not ended): it cannot be battled.
inline bool raid_boss_active(int64_t battle_ms, int64_t end_ms, int64_t wall_ms) {
    return battle_ms > 0 && battle_ms <= wall_ms && wall_ms < end_ms;
}
inline bool raid_boss_active(const Gym& g, int64_t wall_ms) { return raid_boss_active(g.raid_battle_ms, g.raid_end_ms, wall_ms); }
inline bool egg_hatches_soon(const Gym& g, int64_t wall_ms) {
    return g.raid_battle_ms > wall_ms && g.raid_end_ms > wall_ms && g.raid_battle_ms - wall_ms < kEggSoonMs;
}

// Battle: another team's gym (it has defenders), enabled, battles allowed, no raid boss (an egg is fine).
// Deploy: the player's team's gym with a free slot, or a neutral gym, with no defender of the player's and
// no deployment lockout. Everything else is skipped.
inline Kind classify(const Gym& g, int64_t wall_ms, bool deploy) {
    if (!g.enabled || g.fort_id.empty() || raid_boss_active(g, wall_ms)) return Kind::Skip;
    if (!g.friendly && !g.neutral) {
        if (g.battle_disabled || egg_hatches_soon(g, wall_ms)) return Kind::Skip;
        return Kind::Battle;
    }
    if (!deploy || g.defending) return Kind::Skip;
    if (g.deploy_lockout_end_ms > wall_ms || g.same_team_lockout_end_ms > wall_ms) return Kind::Skip;
    if (g.neutral) return Kind::Deploy;
    return g.slots >= 1 && g.slots <= 6 ? Kind::Deploy : Kind::Skip;
}

// Defenders an enemy gym has, from its free slots (6 when unknown).
inline int defenders_of(const Gym& g) { return g.slots >= 0 && g.slots <= 5 ? 6 - g.slots : 6; }
// Each defender to beat counts as this much extra walking, so a weak gym a little farther away wins
// over a full one next door.
constexpr double kDefenderCostM = 100.0;

// Open placements first, then battles. Within each group use distance plus
// kDefenderCostM per defender for a battle; -1 when none. `deploy` is the command's deploy flag and
// whether a defender can be placed at all right now.
inline int select_target(const std::vector<Gym>& gyms, double lat, double lon, const Command& cmd,
                         const std::map<std::string, int64_t>& quarantine, int64_t now_ms, int64_t wall_ms,
                         double anchor_lat, double anchor_lon, bool deploy, Kind* kind_out = nullptr) {
    int best = -1;
    double best_d = 0.0;
    Kind best_kind = Kind::Skip;
    for (size_t i = 0; i < gyms.size(); ++i) {
        const Gym& g = gyms[i];
        if (!cmd.target_id.empty() && g.fort_id != cmd.target_id) continue;
        if (!valid_coordinates(g.lat, g.lon)) continue;
        if (distance_m(anchor_lat, anchor_lon, g.lat, g.lon) > double(cmd.radius_m)) continue;
        auto q = quarantine.find(g.fort_id);
        if (q != quarantine.end() && q->second > now_ms) continue;
        const Kind k = classify(g, wall_ms, cmd.deploy && deploy);
        if (k == Kind::Skip) continue;
        const double d = distance_m(lat, lon, g.lat, g.lon) + (k == Kind::Battle ? kDefenderCostM * defenders_of(g) : 0.0);
        if (best < 0 || (k == Kind::Deploy && best_kind == Kind::Battle) ||
            (k == best_kind && d < best_d)) {
            best = static_cast<int>(i);
            best_d = d;
            best_kind = k;
        }
    }
    if (kind_out) *kind_out = best_kind;
    return best;
}

// How long a gym is skipped after each kind of failure (boot clock).
constexpr int64_t kFailSkipMs = 600000;            // would not open, a press did nothing, could not reach it
constexpr int64_t kDeployDeclinedSkipMs = 1800000; // the defender was refused or never placed
constexpr int64_t kRaidSkipMaxMs = 1800000;        // a raid boss took it: until the raid ends, at most this
constexpr int64_t kRaidSkipMinMs = 60000;
inline int64_t raid_skip_ms(int64_t raid_end_ms, int64_t wall_ms) {
    if (raid_end_ms <= wall_ms) return kRaidSkipMaxMs;
    return std::max(kRaidSkipMinMs, std::min(kRaidSkipMaxMs, raid_end_ms - wall_ms));
}

// Session counters and when they end the session.
struct Tally {
    int defeated = 0, deployed = 0, losses_in_row = 0;
};
constexpr int kMaxLossesInRow = 3;
enum class End { None, Done, Losses };
inline void on_defeated(Tally& t) { ++t.defeated; t.losses_in_row = 0; }
inline void on_loss(Tally& t) { ++t.losses_in_row; }
// A round won (a defender beaten, the gym not yet down) also breaks a losing streak.
inline void on_round_won(Tally& t) { t.losses_in_row = 0; }
inline End end_rule(const Command& c, const Tally& t) {
    if (t.losses_in_row >= kMaxLossesInRow) return End::Losses;
    if (c.max_gyms > 0 && t.defeated >= c.max_gyms) return End::Done;
    return End::None;
}

// What a finished "Battle until defeated" session (gym_repeat.cpp) means for the gym it fought.
enum class Round { Running, Defeated, Raid, Loss, Other };
inline Round round_from_repeat_end(int end_reason) {
    switch (end_reason) {
        case pgr_gym_repeat::END_NONE: return Round::Running;
        case pgr_gym_repeat::END_DEFEATED: return Round::Defeated;
        case pgr_gym_repeat::END_RAID: return Round::Raid;
        case pgr_gym_repeat::END_LOSS: return Round::Loss;
        // The battle closed with no result (the defeat screen can lead straight back to the map): the
        // round was not finished, which counts as a lost round.
        case pgr_gym_repeat::END_MANUAL_CANCEL: return Round::Loss;
        default: return Round::Other;
    }
}

}  // namespace pgr_auto_gym
