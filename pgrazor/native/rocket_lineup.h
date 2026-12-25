#pragma once
// Team GO Rocket line-ups and the team to bring against them. Pure functions, no game or runtime
// dependency: Java sends the published line-ups (RocketLineups.java) and smart_battle.cpp owns the game work.
//
// A Rocket opponent has three slots with up to a few possible Pokemon each, and which one is used is only
// known once the battle starts. So the team is rated against every possibility instead of one type.
#include "battle_counter.h"
#include "smart_battle_party.h"
#include <cstdlib>
#include <numeric>
#include <string>
#include <unordered_map>
#include <vector>

namespace pgr_rocket_lineup {
constexpr int kSlots = 3, kMaxOptions = 8, kMaxDex = 2000;

struct Option { int dex = 0; int type[2] = {0, 0}; };
struct Lineup { std::vector<Option> slot[kSlots]; };
using Lineups = std::unordered_map<std::string, Lineup>;

// "key:slot/slot/slot;key:..." with slot "dex.type[.type],..." and HoloPokemonType numbers.
// False when any part is malformed; out is then empty.
inline bool parse_lineups(const std::string &text, Lineups &out) {
    out.clear();
    Lineups parsed;
    size_t at = 0;
    auto number = [&](int limit, int &value) {
        const size_t start = at;
        value = 0;
        while (at < text.size() && text[at] >= '0' && text[at] <= '9' && at - start < 5) value = value * 10 + (text[at++] - '0');
        return at > start && value >= 1 && value <= limit;
    };
    while (at < text.size()) {
        const size_t colon = text.find(':', at);
        if (colon == std::string::npos || colon == at || colon - at > 16) return false;
        const std::string key = text.substr(at, colon - at);
        at = colon + 1;
        Lineup l;
        for (int s = 0; s < kSlots; ++s) {
            for (;;) {
                Option o;
                if (!number(kMaxDex, o.dex) || at >= text.size() || text[at++] != '.' || !number(pgr_counter::kTypeCount, o.type[0])) return false;
                if (at < text.size() && text[at] == '.' && (++at, !number(pgr_counter::kTypeCount, o.type[1]))) return false;
                l.slot[s].push_back(o);
                if (int(l.slot[s].size()) > kMaxOptions) return false;
                if (at < text.size() && text[at] == ',') { ++at; continue; }
                break;
            }
            if (s + 1 < kSlots && (at >= text.size() || text[at++] != '/')) return false;
        }
        if (!parsed.emplace(key, std::move(l)).second) return false;
        if (at < text.size() && (text[at++] != ';' || at == text.size())) return false;
    }
    out.swap(parsed);
    return true;
}

// InvasionCharacter name -> line-up key: "giovanni", "cliff", "arlo", "sierra", or for grunts
// "t<type><m|f>" (type 0 untyped) and "decoy<m|f>". Balloon grunts share the grunt's. "" when unknown.
inline std::string character_key(const char *name) {
    if (!name) return "";
    const std::string key = pgr_smart_party::plain_name(name);
    if (key == "charactergiovanni") return "giovanni";
    for (const char *leader : {"cliff", "arlo", "sierra"})
        if (key == std::string("characterexecutive") + leader) return leader;
    const bool female = key.size() > 6 && key.compare(key.size() - 6, 6, "female") == 0;
    const std::string sex = female ? "f" : "m", suffix = female ? "gruntfemale" : "gruntmale";
    if (const int type = pgr_smart_party::grunt_type(name)) return "t" + std::to_string(type) + sex;
    if (key == "character" + suffix || key == "characterballoon" + suffix) return "t0" + sex;
    if (key == "characterdecoy" + suffix) return "decoy" + sex;
    return "";
}

// A typed grunt is usually published for one of its two characters only and both use the same Pokemon
// then. Untyped and decoy grunts differ by character, so those must match exactly.
inline const Lineup *find_lineup(const Lineups &all, const std::string &key) {
    auto it = all.find(key);
    if (it == all.end() && key.size() >= 3 && key[0] == 't' && key[1] != '0') {
        std::string other = key;
        other.back() = key.back() == 'm' ? 'f' : 'm';
        it = all.find(other);
    }
    return it == all.end() ? nullptr : &it->second;
}

// The order to ask the game about candidates in: every foe's best counter, then every foe's second...
// so a counter for just one of them is not crowded out. scores[candidate][foe].
inline std::vector<int> candidate_order(const std::vector<std::vector<double>> &scores) {
    std::vector<int> out;
    if (scores.empty()) return out;
    const size_t foes = scores[0].size();
    std::vector<std::vector<int>> ranked(foes, std::vector<int>(scores.size()));
    for (size_t f = 0; f < foes; ++f) {
        std::iota(ranked[f].begin(), ranked[f].end(), 0);
        std::stable_sort(ranked[f].begin(), ranked[f].end(), [&](int a, int b) { return scores[a][f] > scores[b][f]; });
    }
    std::vector<bool> used(scores.size(), false);
    for (size_t rank = 0; rank < scores.size(); ++rank)
        for (size_t f = 0; f < foes; ++f) {
            const int c = ranked[f][rank];
            if (!used[c] && scores[c][f] > 0) { used[c] = true; out.push_back(c); }
        }
    return out;
}

// How much the team's best, second and third Pokemon against a foe count. The backups count too: the
// best one may have fainted by then, and a Pokemon weak to the line-up is a wasted place.
constexpr double kDepth[kSlots] = {1.0, 0.5, 0.25};

// The Pokemon to add to a team, in battle order. scores[candidate][foe]; slot[foe] is the opponent's slot
// that foe may appear in. The first `kept` candidates are already in the team and are not returned.
// Every combination is rated, so a team is chosen as a whole and not one Pokemon at a time.
inline std::vector<int> pick_team(const std::vector<std::vector<double>> &scores, const std::vector<int> &slot, int size, int kept = 0) {
    std::vector<int> best;
    const int n = int(scores.size()), foes = int(slot.size());
    if (!foes || size < 1 || size > kSlots || kept < 0 || kept >= size || kept > n) return best;
    // Each slot counts the same however many Pokemon it may hold; each foe is relative to its best counter.
    std::vector<double> weight(foes, 0);
    int options[kSlots] = {};
    for (int s : slot) { if (s < 0 || s >= kSlots) return best; ++options[s]; }
    for (int f = 0; f < foes; ++f) {
        double top = 0;
        for (const auto &row : scores) top = std::max(top, row[f]);
        if (top > 0) weight[f] = 1.0 / (options[slot[f]] * top);
    }
    std::vector<int> usable;
    for (int c = kept; c < n; ++c)
        if (*std::max_element(scores[c].begin(), scores[c].end()) > 0) usable.push_back(c);
    const int add = std::min(size - kept, int(usable.size()));
    if (add <= 0) return best;
    std::vector<int> team;
    for (int c = 0; c < kept; ++c) team.push_back(c);
    double best_value = -1;
    auto rate = [&] {
        double value = 0;
        for (int f = 0; f < foes; ++f) {
            double s[kSlots] = {};
            for (size_t i = 0; i < team.size(); ++i) s[i] = scores[team[i]][f];
            std::sort(s, s + kSlots, [](double a, double b) { return a > b; });
            for (int i = 0; i < kSlots; ++i) value += weight[f] * kDepth[i] * s[i];
        }
        if (value > best_value) { best_value = value; best.assign(team.begin() + kept, team.end()); }
    };
    auto extend = [&](auto &&self, size_t from) -> void {
        if (int(team.size()) == kept + add) { rate(); return; }
        for (size_t i = from; i < usable.size(); ++i) { team.push_back(usable[i]); self(self, i + 1); team.pop_back(); }
    };
    extend(extend, 0);
    // Each place goes to the one that does best against the same slot of the opponent, the lead first.
    for (int place = kept; place < kept + add; ++place) {
        auto against = [&](int c) {
            double value = 0, all = 0;
            for (int f = 0; f < foes; ++f) { all += weight[f] * scores[c][f]; if (slot[f] == place) value += weight[f] * scores[c][f]; }
            return options[place] ? value : all;
        };
        auto begin = best.begin() + (place - kept);
        std::iter_swap(begin, std::max_element(begin, best.end(), [&](int a, int b) { return against(a) < against(b); }));
    }
    return best;
}
}  // namespace pgr_rocket_lineup
