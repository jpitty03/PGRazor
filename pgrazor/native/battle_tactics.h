#pragma once
// Smart battling's in-battle choices, one engine for every battle: which charged attack to use (or to
// wait), whether to use a Protect Shield, and whether a dodge is worth it. Each battle type has a
// profile (tactics_for) saying which of these apply there. Pure functions over what the battle shows;
// smart_battle.cpp reads the battle and the loops (battles.cpp, rocket_combat.cpp, dailies.cpp) act.
// Every answer can be "unknown", and then the loop keeps its old behaviour.
#include "battle_counter.h"

namespace pgr_tactics {
using pgr_counter::Move;

// One side of the battle: the Pokemon fighting now.
struct Side {
    int type[2] = {0, 0};
    double attack = 0, defense = 0;
    int hp = 0, max_hp = 0, energy = -1, shields = -1;  // -1: not known
    Move fast;
    bool known = false;  // types and stats are known
};

struct Option {
    Move move;
    bool ready = false;  // charged and its button takes a press now
};

enum Kind { kPve = 0, kPvp = 1 };  // kPvp: Rocket and Team Leader battles, where the opponent shields

// The battle types. Values are shared with smart_battle.h (PGR_TACTICS_*).
enum Battle { kTraining = 0, kRocket = 1, kGym = 2, kRaid = 3, kMax = 4 };
// What applies in each battle type.
struct Tactics {
    bool pvp;         // trainer battle rules: the opponent shields, so bait; energy carries to the next Pokemon
    bool shields;     // the game asks "Use a Protect Shield?"
    bool dodges;      // the attacker can swipe to dodge
    bool max_energy;  // Max Energy to collect (Max Battles)
};
constexpr Tactics tactics_for(Battle b) {
    return (b == kTraining || b == kRocket) ? Tactics{true, true, false, false}
         : b == kMax                        ? Tactics{false, false, true, true}
                                            : Tactics{false, false, true, false};  // gyms, raids
}
constexpr bool valid_battle(int b) { return b >= kTraining && b <= kMax; }

struct Choice {
    int index = -2;  // the option to use; -1 keep fast attacking for now; -2 unknown
    const char *why = "";
};

inline double damage(const Move &m, const Side &attacker, const Side &defender) {
    if (!m.known || !attacker.known || !defender.known || defender.defense <= 0) return 0;
    return pgr_counter::hit(m, attacker.type, attacker.attack, defender.defense, defender.type);
}

// Waiting for a better charged attack is worth it only when it is this much better per energy.
constexpr double kSaveRatio = 1.15;
// The attacker is in danger (use energy now) when this many of the foe's fast attacks would faint it.
constexpr int kDangerHits = 2;
// The foe is left to fast attacks when this many of them finish it.
constexpr int kFinishHits = 2;

inline bool in_danger(const Side &me, const Side &foe) {
    const double hit = damage(foe.fast, foe, me);
    if (hit > 0) return me.hp <= kDangerHits * hit;
    return me.max_hp > 0 && me.hp * 5 <= me.max_hp;  // unknown fast attack: under a fifth of HP
}

// Which charged attack to use now.
inline Choice choose_charge(Kind kind, const Option *options, int count, const Side &me, const Side &foe) {
    Choice out;
    if (!options || count <= 0 || !me.known || !foe.known) return out;
    double dmg[8] = {}, dpe[8] = {};
    int known = 0, ready = 0;
    for (int i = 0; i < count && i < 8; ++i) {
        if (!options[i].move.known) continue;
        dmg[i] = damage(options[i].move, me, foe);
        dpe[i] = dmg[i] / (options[i].move.energy > 0 ? options[i].move.energy : 1.0);
        ++known;
        if (options[i].ready) ++ready;
    }
    if (!known) return out;
    // A ready option with no known move: the old behaviour (first ready) is the only safe answer.
    for (int i = 0; i < count && i < 8; ++i)
        if (options[i].ready && !options[i].move.known) return out;
    if (!ready) { out.index = -1; out.why = "nothing ready"; return out; }
    const int n = count < 8 ? count : 8;
    const bool danger = in_danger(me, foe);

    if (kind == kPvp) {
        // Fast attacks will finish it: keep the energy for the next Pokemon. One fast attack is enough
        // even when this Pokemon may faint soon; two only when it is not in danger.
        const double fast = damage(me.fast, me, foe);
        if (fast > 0 && foe.hp > 0 && (foe.hp <= fast || (!danger && foe.hp <= kFinishHits * fast))) {
            out.index = -1; out.why = "fast attacks finish it"; return out;
        }
        // The opponent still has shields: bait with the cheapest.
        if (foe.shields > 0) {
            int best = -1;
            for (int i = 0; i < n; ++i) {
                if (!options[i].ready) continue;
                if (best < 0 || options[i].move.energy < options[best].move.energy ||
                    (options[i].move.energy == options[best].move.energy && dmg[i] > dmg[best]))
                    best = i;
            }
            out.index = best; out.why = "bait a shield"; return out;
        }
    }
    // One that knocks the foe out: the cheapest of them.
    if (foe.hp > 0) {
        int best = -1;
        for (int i = 0; i < n; ++i)
            if (options[i].ready && dmg[i] >= foe.hp && (best < 0 || options[i].move.energy < options[best].move.energy)) best = i;
        if (best >= 0) { out.index = best; out.why = "knocks it out"; return out; }
    }
    int best_ready = -1, best_all = -1;
    for (int i = 0; i < n; ++i) {
        if (!options[i].move.known) continue;
        if (best_all < 0 || dpe[i] > dpe[best_all]) best_all = i;
        if (options[i].ready && (best_ready < 0 || dpe[i] > dpe[best_ready])) best_ready = i;
    }
    // Save up for a clearly better one, unless the energy is full or this Pokemon may faint first.
    const bool full = me.energy >= 100;
    if (best_all != best_ready && dpe[best_all] >= kSaveRatio * dpe[best_ready] && !danger && !full) {
        out.index = -1; out.why = "saving for the stronger one"; return out;
    }
    // About to faint: the energy is lost with it, so the hardest-hitting ready one.
    if (danger) {
        int hardest = -1;
        for (int i = 0; i < n; ++i)
            if (options[i].ready && options[i].move.known && (hardest < 0 || dmg[i] > dmg[hardest])) hardest = i;
        out.index = hardest; out.why = "about to faint"; return out;
    }
    out.index = best_ready; out.why = full ? "energy full" : "most damage per energy";
    return out;
}

// The Protect Shield prompt (Rocket, Team Leader): 1 use one, 0 keep it, -1 unknown.
struct ShieldChoice { int use = -1; const char *why = ""; };
inline ShieldChoice choose_shield(const Side &me, const Side &foe, const Move &incoming, int shields_left) {
    ShieldChoice out;
    if (!incoming.known || !me.known || !foe.known || me.hp <= 0 || shields_left <= 0) return out;
    const double hit = damage(incoming, foe, me), fast = damage(foe.fast, foe, me);
    if (hit <= 0) return out;
    if (fast > 0 && me.hp <= kDangerHits * fast) { out.use = 0; out.why = "fainting anyway"; return out; }
    if (hit >= me.hp) { out.use = 1; out.why = "would faint"; return out; }
    if (shields_left >= 2 && hit * 2 >= me.hp) { out.use = 1; out.why = "big hit"; return out; }
    out.use = 0; out.why = "can take it";
    return out;
}

// A dodge cue (gyms, raids, Max Battles): 1 dodge, 0 keep attacking, -1 unknown. Dodging costs attack time, so only
// charged attacks that hurt are dodged.
struct DodgeChoice { int dodge = -1; const char *why = ""; };
constexpr double kDodgeShare = 0.15;  // of the attacker's current HP
inline DodgeChoice choose_dodge(const Side &me, const Side &foe, const Move &incoming, bool charged) {
    DodgeChoice out;
    if (!incoming.known) return out;
    if (!charged) { out.dodge = 0; out.why = "fast attack"; return out; }
    const double hit = damage(incoming, foe, me);
    if (hit <= 0 || me.hp <= 0) return out;
    if (hit >= me.hp) { out.dodge = 1; out.why = "would faint"; return out; }
    if (hit < kDodgeShare * me.hp) { out.dodge = 0; out.why = "small hit"; return out; }
    out.dodge = 1; out.why = "charged attack";
    return out;
}

// The same choices by battle type: a tactic that does not apply there answers "unknown".
inline Choice choose_charge(Battle b, const Option *options, int count, const Side &me, const Side &foe) {
    return choose_charge(tactics_for(b).pvp ? kPvp : kPve, options, count, me, foe);
}
inline ShieldChoice choose_shield(Battle b, const Side &me, const Side &foe, const Move &incoming, int shields_left) {
    if (!tactics_for(b).shields) return ShieldChoice{};
    return choose_shield(me, foe, incoming, shields_left);
}
inline DodgeChoice choose_dodge(Battle b, const Side &me, const Side &foe, const Move &incoming, bool charged) {
    if (!tactics_for(b).dodges) return DodgeChoice{};
    return choose_dodge(me, foe, incoming, charged);
}

}  // namespace pgr_tactics
