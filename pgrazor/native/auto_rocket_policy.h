#pragma once
// Auto Rocket decisions that need no game: the session command Java sends on transport string slot 12,
// which invaded PokéStop to battle next, and when to give up. auto_rocket.cpp owns the game work.
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <map>
#include <string>
#include <vector>

namespace pgr_auto_rocket {

// "T1|token|running|targets|maxBattles|walk|transfer|cooldownMs|radiusM[|gruntTypes[|species[|1]]]"
// A trailing |1 skips spins at Rocket targets. The species field may then be empty.
//  targets: 0 grunts only, 1 grunts and leaders. transfer: 0 keep every catch, 1 apply the transfer rules.
//  gruntTypes: which grunts to battle, bit 0 untyped (mixed) grunts and bit t HoloPokemonType t (1..18);
//  left out means every grunt.
//  species: optional comma-separated Pokédex numbers to catch (at most kMaxSpecies, only after gruntTypes);
//  a grunt whose first Pokémon (the shadow reward) is not one of them is left as the battle opens. Absent = any.
constexpr uint32_t kAllGruntTypes = (1u << 19) - 1;
constexpr size_t kMaxSpecies = 30;
constexpr uint64_t kMaxSpeciesId = 2000;
struct Command {
    uint64_t token = 0;
    bool running = false;
    int targets = 0;
    int max_battles = 0;
    bool walk = true;
    bool transfer = false;
    bool skip_target_spins = false;
    int64_t cooldown_ms = 0;
    int64_t radius_m = 0;
    uint32_t grunt_types = kAllGruntTypes;
    std::vector<int> species;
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

// "1,147,2000": distinct-or-not Pokédex numbers, 1..kMaxSpeciesId, at most kMaxSpecies.
inline bool parse_species(const char* s, size_t n, std::vector<int>& out) {
    out.clear();
    size_t start = 0;
    for (size_t i = 0; i <= n; ++i) {
        if (i < n && s[i] != ',') continue;
        uint64_t id = 0;
        if (!parse_u64(s + start, i - start, kMaxSpeciesId, id) || id == 0 || out.size() >= kMaxSpecies) return false;
        out.push_back(static_cast<int>(id));
        start = i + 1;
    }
    return true;
}

inline bool parse_command(const char* data, size_t size, Command& out) {
    if (!data || size < 19 || size > 255 || data[0] != 'T' || data[1] != '1' || data[2] != '|') return false;
    uint64_t v[9]{};
    std::vector<int> species;
    bool skip_target_spins = false;
    size_t field = 0, start = 3;
    for (size_t i = 3; i <= size; ++i) {
        if (i < size && data[i] != '|') continue;
        if (field == 9) {
            if (i == start && i == size) return false;
            if (i != start && !parse_species(data + start, i - start, species)) return false;
            if (i < size) {
                if (size - i != 2 || data[i+1] != '1') return false;
                skip_target_spins = true;
            }
            ++field;
            break;
        }
        if (field >= 9) return false;
        static const uint64_t limits[9] = {
            static_cast<uint64_t>(INT64_MAX), 1, 1, 999, 1, 1, 7200000, 50000, kAllGruntTypes};
        if (!parse_u64(data + start, i - start, limits[field], v[field])) return false;
        ++field;
        start = i + 1;
    }
    if ((field < 8 || field > 10) || v[0] == 0 || v[3] == 0 || (field >= 9 && v[8] == 0)) return false;
    Command c;
    c.token = v[0];
    c.running = v[1] == 1;
    c.targets = static_cast<int>(v[2]);
    c.max_battles = static_cast<int>(v[3]);
    c.walk = v[4] == 1;
    c.transfer = v[5] == 1;
    c.cooldown_ms = static_cast<int64_t>(v[6]);
    c.radius_m = static_cast<int64_t>(v[7]);
    c.grunt_types = field >= 9 ? static_cast<uint32_t>(v[8]) : kAllGruntTypes;
    c.species = species;
    c.skip_target_spins = skip_target_spins;
    out = c;
    return true;
}

// Holoholo.Rpc.IncidentDisplayType literal values, resolved from the game by name.
struct DisplayTypes {
    int grunt = -1, grunt_b = -1, leader = -1, giovanni = -1;
};
enum Kind { KIND_NONE = 0, KIND_GRUNT = 1, KIND_LEADER = 2, KIND_GIOVANNI = 3 };
inline Kind classify(int display_type, const DisplayTypes& t) {
    if (display_type <= 0) return KIND_NONE;
    if (display_type == t.grunt || display_type == t.grunt_b) return KIND_GRUNT;
    if (display_type == t.leader) return KIND_LEADER;
    if (display_type == t.giovanni) return KIND_GIOVANNI;
    return KIND_NONE;
}
// Grunts of a chosen type; leaders only when asked for. Giovanni is never battled automatically.
// grunt_type: 0 untyped, 1..18 typed, -1 not known (only taken while every grunt type is chosen).
inline bool wanted(Kind kind, int targets, int grunt_type = 0, uint32_t grunt_types = kAllGruntTypes) {
    if (kind == KIND_GRUNT) {
        if (grunt_types == kAllGruntTypes) return true;
        return grunt_type >= 0 && grunt_type <= 18 && (grunt_types >> grunt_type & 1u) != 0;
    }
    return targets >= 1 && kind == KIND_LEADER;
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
    std::string key;     // fort id + incident id
    std::string fort_id;
    double lat = 0.0, lon = 0.0;
    Kind kind = KIND_NONE;
    int grunt_type = -1;  // HoloPokemonType 1..18, 0 untyped, -1 unknown
    int64_t end_ms = 0;  // server wall clock
};

// Conservative walking pace for "will we get there before it ends" (Walk's default is 5 km/h).
constexpr double kPlanningSpeedMps = 1.1;
constexpr int64_t kArrivalMarginMs = 90000;  // time for the battle itself after arriving

// Nearest wanted, not-quarantined invasion that can still be reached before it ends; -1 when none.
// With a radius, only invasions within it of the anchor (where the session started) count.
inline int select_target(const std::vector<Candidate>& candidates, double lat, double lon, int targets,
                         const std::map<std::string, int64_t>& quarantine, int64_t now_ms, int64_t wall_ms,
                         bool walk, bool has_anchor, double anchor_lat, double anchor_lon, int64_t radius_m,
                         uint32_t grunt_types = kAllGruntTypes) {
    int best = -1;
    double best_d = 0.0;
    for (size_t i = 0; i < candidates.size(); ++i) {
        const Candidate& c = candidates[i];
        if (!wanted(c.kind, targets, c.grunt_type, grunt_types) || !valid_coordinates(c.lat, c.lon)) continue;
        auto q = quarantine.find(c.key);
        if (q != quarantine.end() && q->second > now_ms) continue;
        if (radius_m > 0 && has_anchor && distance_m(anchor_lat, anchor_lon, c.lat, c.lon) > double(radius_m)) continue;
        const double d = distance_m(lat, lon, c.lat, c.lon);
        const int64_t travel_ms = walk ? static_cast<int64_t>(d / kPlanningSpeedMps * 1000.0) : 0;
        if (c.end_ms > 0 && wall_ms > 0 && c.end_ms - wall_ms < travel_ms + kArrivalMarginMs) continue;
        if (best < 0 || d < best_d) {
            best = static_cast<int>(i);
            best_d = d;
        }
    }
    return best;
}

constexpr int kMaxLossesInRow = 2;

// Is a grunt leading with this Pokédex number worth winning? Any, when no species were chosen.
inline bool species_wanted(const Command& c, int dex) {
    if (c.species.empty()) return true;
    for (int id : c.species) if (id == dex) return true;
    return false;
}

// Is a modal titled this the leader's "Use your Rocket Radar?" prompt? (UTF-8 title.) Anything else seen
// while a stop opens, such as "Your Pokemon storage is full", must not be answered with OK.
inline bool radar_title(const std::string &heading) {
    std::string lower;
    for (char c : heading) lower += char(c >= 'A' && c <= 'Z' ? c + 32 : c);
    for (const char *word : {"radar", "\xE3\x83\xAC\xE3\x83\xBC\xE3\x83\x80\xE3\x83\xBC" /* レーダー */,
                             "\xEB\xA0\x88\xEC\x9D\xB4\xEB\x8D\x94" /* 레이더 */, "\xE9\x9B\xB7\xE8\xBE\xBE" /* 雷达 */,
                             "\xE9\x9B\xB7\xE9\x81\x94" /* 雷達 */})
        if (lower.find(word) != std::string::npos) return true;
    return false;
}

}  // namespace pgr_auto_rocket
