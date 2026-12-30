#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace pgr_npc_training {

constexpr const char* kDefaultTrainerTemplate = "TRAINER_BLANCHE_MASTER";
constexpr int kSpeciesDitto = 132;
constexpr int kSpeciesShedinja = 292;
constexpr size_t kPartySize = 3;

struct PokemonSlot {
    uint64_t id = 0;
    int species = 0;
    int stamina = 0;
    bool egg = false;
    bool bad = false;
    bool deployed = false;  // gym or Power Spot station
};

inline bool eligible(const PokemonSlot& p) {
    return p.id != 0 && !p.egg && !p.bad && p.stamina > 0 && !p.deployed &&
           p.species != kSpeciesDitto && p.species != kSpeciesShedinja;
}

// Pick 3 distinct eligible Pokemon IDs for GetNpcCombatRewardsProto.
// When require_buddy is true, buddy_id must be eligible and placed in slot 0 (returns empty otherwise).
// When require_buddy is false, places buddy_id in slot 0 if eligible, then fills remaining slots.
inline std::vector<uint64_t> select_party(const std::vector<PokemonSlot>& bag,
                                          uint64_t buddy_id,
                                          bool require_buddy) {
    std::vector<uint64_t> party;
    party.reserve(kPartySize);
    bool buddy_added = false;
    if (buddy_id != 0) {
        for (const auto& p : bag) {
            if (p.id == buddy_id) {
                if (eligible(p)) {
                    party.push_back(p.id);
                    buddy_added = true;
                }
                break;
            }
        }
    }
    if (require_buddy && !buddy_added) return {};
    for (const auto& p : bag) {
        if (party.size() >= kPartySize) break;
        if (!eligible(p)) continue;
        bool duplicate = false;
        for (uint64_t id : party) {
            if (id == p.id) {
                duplicate = true;
                break;
            }
        }
        if (!duplicate) party.push_back(p.id);
    }
    if (party.size() != kPartySize) return {};
    return party;
}

struct RewardEntry {
    std::string label;
    int count = 0;
};

inline std::string friendly_item_name(const std::string& raw) {
    if (raw == "Gen4EvolutionStone" || raw == "Gen4 Evolution Stone") return "Sinnoh Stone";
    if (raw == "Gen5EvolutionStone" || raw == "Gen5 Evolution Stone") return "Unova Stone";
    if (raw == "MoveRerollFastAttack" || raw == "Move Reroll Fast Attack") return "Fast TM";
    if (raw == "MoveRerollSpecialAttack" || raw == "Move Reroll Special Attack") return "Charged TM";
    if (raw == "MoveRerollEliteFastAttack" || raw == "Move Reroll Elite Fast Attack") return "Elite Fast TM";
    if (raw == "MoveRerollEliteSpecialAttack" || raw == "Move Reroll Elite Special Attack") return "Elite Charged TM";
    if (raw == "XlRareCandy" || raw == "Xl Rare Candy") return "Rare Candy XL";
    return raw;
}

// Aggregate identical reward labels in first-seen order and format as "500 Stardust, 1 Sinnoh Stone".
inline std::string format_rewards(const std::vector<RewardEntry>& entries) {
    std::vector<RewardEntry> merged;
    for (const auto& e : entries) {
        if (e.count <= 0 || e.label.empty()) continue;
        bool found = false;
        for (auto& m : merged) {
            if (m.label == e.label) {
                m.count += e.count;
                found = true;
                break;
            }
        }
        if (!found) merged.push_back(e);
    }
    std::string out;
    for (size_t i = 0; i < merged.size(); ++i) {
        if (i) out += ", ";
        out += std::to_string(merged[i].count) + " " + merged[i].label;
    }
    return out;
}

}  // namespace pgr_npc_training
