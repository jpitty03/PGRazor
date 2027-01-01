#pragma once
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <string>

// Showcase Hunter command (transport string slot 12), written by ShowcaseHunter.java:
//   "W1|token|running|job|kind|min|estimate|favorites|lat|lon|fort"
// token: session token (>0). running: 1, or 0 to stop. job: 0 = none yet; each new job gets a larger
// number. kind: 1 scans the Showcases on the loaded map, 2 enters the Showcase at `fort` (Java has moved
// the player there). min: minimum points for the entered Pokémon (0 = none). estimate: 1 lets the
// game's own client points estimate decide on full leaderboards (unverified against the server).
// favorites: 1 also enters favorite Pokémon, 0 skips them. lat/lon: the PokéStop in microdegrees
// offset by +90 / +180 degrees (0 for a scan). fort: the PokéStop's fort id (empty for a scan).
namespace pgr_showcase {

constexpr int kScan = 1, kEnter = 2;
constexpr uint64_t kMaxMinScore = 100000;
constexpr size_t kFortMax = 64;

struct Command {
    uint64_t token = 0;
    bool running = false;
    uint64_t job = 0;
    int kind = 0;
    uint32_t min_score = 0;
    bool estimate = false;
    bool favorites = false;
    double lat = 0, lon = 0;
    std::string fort;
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

// Fort ids are hex with a dot suffix ("0123abcd.16"); accept only that alphabet.
inline bool fort_char(char c) {
    return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '.' || c == '_' || c == '-';
}

inline bool parse_command(const char* data, size_t size, Command& out) {
    if (!data || size < 21 || size > 220 || data[0] != 'W' || data[1] != '1' || data[2] != '|') return false;
    constexpr uint64_t kMicro = 1000000;
    static const uint64_t limits[9] = {static_cast<uint64_t>(INT64_MAX), 1, static_cast<uint64_t>(INT64_MAX), 2,
                                       kMaxMinScore, 1, 1, 180 * kMicro, 360 * kMicro};
    uint64_t v[9]{};
    size_t field = 0, start = 3, i = 3;
    for (; i < size && field < 9; ++i) {
        if (data[i] != '|') continue;
        if (!parse_u64(data + start, i - start, limits[field], v[field])) return false;
        ++field;
        start = i + 1;
    }
    if (field != 9 || v[0] == 0) return false;
    std::string fort(data + start, size - start);
    if (fort.size() > kFortMax) return false;
    for (char c : fort) if (!fort_char(c)) return false;
    // A job names its kind; an enter job names its PokéStop and where it is.
    if (v[2] != 0 && v[3] == 0) return false;
    if (v[3] == kEnter && v[2] != 0 && (fort.empty() || v[7] == 0 || v[8] == 0)) return false;
    if (v[3] == kScan && !fort.empty()) return false;
    Command c;
    c.token = v[0];
    c.running = v[1] == 1;
    c.job = v[2];
    c.kind = static_cast<int>(v[3]);
    c.min_score = static_cast<uint32_t>(v[4]);
    c.estimate = v[5] == 1;
    c.favorites = v[6] == 1;
    c.lat = static_cast<double>(v[7]) / 1e6 - 90.0;
    c.lon = static_cast<double>(v[8]) / 1e6 - 180.0;
    c.fort = fort;
    out = c;
    return true;
}

// The Showcase's leaderboard as the game reported it.
struct Board {
    bool known = false;      // a successful leaderboard response
    int total = 0;           // TotalEntries
    bool has_third = false;  // a row with Rank 3 was returned
    double third = 0;        // its Score
    bool lower_wins = false; // RankingStandard Min (smallest wins)
};

// The game's best eligible Pokémon for the Showcase (SelectBestEligiblePokemonInInventory).
struct Candidate {
    bool present = false;
    bool protected_pick = false;  // favorite (unless allowed) or defending a gym
    bool elsewhere = false;       // already entered in another Showcase (entering would move it)
    bool has_estimate = false;
    double estimate = 0;
};

enum class Decision { Enter, AlreadyEntered, NoCandidate, Protected, InOtherShowcase, BoardUnknown, PointsUnknown, BelowMin, NotTop3 };

// Enter only for a projected top-3 place now: an open podium place (fewer than 3 entries), or points
// strictly better than the current third place (in the Showcase's ranking direction). A configured
// minimum always needs the points estimate and applies to every Showcase.
inline Decision decide(bool entered, const Board& b, const Candidate& c, uint32_t min_score) {
    if (entered) return Decision::AlreadyEntered;
    if (!c.present) return Decision::NoCandidate;
    if (c.protected_pick) return Decision::Protected;
    if (c.elsewhere) return Decision::InOtherShowcase;
    if (!b.known || b.total < 0) return Decision::BoardUnknown;
    if (min_score > 0) {
        if (!c.has_estimate) return Decision::PointsUnknown;
        if (c.estimate < static_cast<double>(min_score)) return Decision::BelowMin;
    }
    if (b.total < 3) return Decision::Enter;
    if (!b.has_third) return Decision::BoardUnknown;
    if (!c.has_estimate) return Decision::PointsUnknown;
    const bool better = b.lower_wins ? c.estimate < b.third : c.estimate > b.third;
    return better ? Decision::Enter : Decision::NotTop3;
}

inline const char* decision_name(Decision d) {
    switch (d) {
        case Decision::Enter: return "enter";
        case Decision::AlreadyEntered: return "entered";
        case Decision::NoCandidate: return "no-pokemon";
        case Decision::Protected: return "protected";
        case Decision::InOtherShowcase: return "in-other";
        case Decision::BoardUnknown: return "board-unknown";
        case Decision::PointsUnknown: return "points-unknown";
        case Decision::BelowMin: return "below-min";
        case Decision::NotTop3: return "not-top3";
    }
    return "board-unknown";
}

inline double distance_m(double lat1, double lon1, double lat2, double lon2) {
    const double r = 6371000.0, k = 3.14159265358979323846 / 180.0;
    const double dlat = (lat2 - lat1) * k, dlon = (lon2 - lon1) * k;
    const double a = std::sin(dlat / 2) * std::sin(dlat / 2) +
                     std::cos(lat1 * k) * std::cos(lat2 * k) * std::sin(dlon / 2) * std::sin(dlon / 2);
    return 2 * r * std::asin(std::sqrt(a < 1 ? a : 1));
}

}  // namespace pgr_showcase
