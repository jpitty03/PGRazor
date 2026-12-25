#include "rocket_lineup.h"
#include <cstdio>
#include <cstdlib>
using namespace pgr_rocket_lineup;
using pgr_counter::Fighter;
using pgr_counter::Foe;
using pgr_counter::Move;

namespace {
enum { NORMAL = 1, FIGHTING, FLYING, POISON, GROUND, ROCK, BUG, GHOST, STEEL, FIRE, WATER, GRASS, ELECTRIC, PSYCHIC, ICE, DRAGON, DARK, FAIRY };
void check(bool ok, const char *what) { if (!ok) { std::printf("FAIL %s\n", what); std::exit(1); } }
Fighter fighter(int t1, int t2, int move, double attack = 200) {
    Fighter f;
    f.type[0] = t1; f.type[1] = t2; f.attack = attack; f.defense = 150; f.hp = 150;
    f.fast.type = f.charged[0].type = move;
    f.fast.power = 12; f.fast.seconds = 1; f.fast.energy = 10; f.fast.known = true;
    f.charged[0].power = 90; f.charged[0].seconds = 3; f.charged[0].energy = 50; f.charged[0].known = true;
    return f;
}
struct Rated { std::vector<std::vector<double>> scores; std::vector<int> slots; };
Rated rate(const Lineup &l, const std::vector<Fighter> &mine) {
    Rated out;
    std::vector<Foe> foes;
    for (int s = 0; s < kSlots; ++s) for (const Option &o : l.slot[s]) {
        Foe e; e.type[0] = o.type[0]; e.type[1] = o.type[1]; foes.push_back(e); out.slots.push_back(s);
    }
    for (const Fighter &f : mine) { std::vector<double> row; for (const Foe &e : foes) row.push_back(pgr_counter::duel(f, e)); out.scores.push_back(row); }
    return out;
}
bool has(const std::vector<int> &team, int i) { return std::find(team.begin(), team.end(), i) != team.end(); }
}  // namespace

int main() {
    // Parsing what RocketLineups.java writes.
    Lineups all;
    check(parse_lineups("", all) && all.empty(), "no line-ups yet is valid");
    check(parse_lineups("cliff:104.5/143.1,623.5.8,110.4.18/248.6.17,323.10.5,475.14.2;t11m:129.11/129.11/130.11.3", all) && all.size() == 2, "two opponents");
    const Lineup cliff = all["cliff"];
    check(cliff.slot[0].size() == 1 && cliff.slot[1].size() == 3 && cliff.slot[2].size() == 3, "options per slot");
    check(cliff.slot[1][2].dex == 110 && cliff.slot[1][2].type[0] == POISON && cliff.slot[1][2].type[1] == FAIRY, "dex and types");
    for (const char *bad : {"cliff", "cliff:", ":1.1/1.1/1.1", "cliff:104.5/143.1", "cliff:104/1.1/1.1", "cliff:104.19/1.1/1.1", "cliff:0.5/1.1/1.1",
                            "cliff:104.5/1.1/1.1/1.1", "cliff:104.5/1.1/1.1;", "cliff:104.5,/1.1/1.1", "cliff:104.5.0/1.1/1.1",
                            "a:1.1/1.1/1.1;a:1.1/1.1/1.1", "cliff:104.5/1.1/1.1x"})
        check(!parse_lineups(bad, all) && all.empty(), bad);

    // Java sends an empty list once the last one is too old: nothing of the old one may stay.
    check(parse_lineups("cliff:104.5/143.1/248.6.17", all) && find_lineup(all, "cliff") && parse_lineups("", all) && !find_lineup(all, "cliff"), "an outdated list is dropped");

    // Opponent names from InvasionCharacter.
    struct { const char *name, *key; } names[] = {
        {"CharacterGiovanni", "giovanni"}, {"CharacterExecutiveCliff", "cliff"}, {"CharacterExecutiveArlo", "arlo"}, {"CharacterExecutiveSierra", "sierra"},
        {"CHARACTER_EXECUTIVE_SIERRA", "sierra"}, {"CharacterWaterGruntMale", "t11m"}, {"CharacterWaterBalloonGruntFemale", "t11f"},
        {"CharacterGruntMale", "t0m"}, {"CharacterBalloonGruntFemale", "t0f"}, {"CharacterDecoyGruntFemale", "decoyf"},
        {"CharacterGruntbFemale", ""}, {"CharacterDarknessGruntMale", ""}, {"CharacterBlanche", ""}, {"CharacterUnset", ""}};
    for (const auto &n : names) check(character_key(n.name) == n.key, n.name);
    check(character_key(nullptr).empty(), "missing name");
    check(parse_lineups("t11m:129.11/129.11/130.11.3;t11f:258.11/751.11.7/365.15.11;t10f:77.10/126.10/555.10;t0m:1.12/2.12/3.12", all), "lookup fixture");
    check(find_lineup(all, "t11m")->slot[2][0].dex == 130 && find_lineup(all, "t11f")->slot[2][0].dex == 365, "both characters listed: each its own");
    check(find_lineup(all, "t10m") == find_lineup(all, "t10f") && find_lineup(all, "t10m"), "one listed: shared by type");
    check(!find_lineup(all, "t0f") && !find_lineup(all, "cliff") && !find_lineup(all, ""), "untyped grunts are not interchangeable");

    // A weakness has to cost more than a small lead in attack; it barely did with the raid ranking.
    {
        Foe grass; grass.type[0] = GRASS; grass.type[1] = POISON;
        const Fighter resists = fighter(FIRE, 0, FIRE), weak = fighter(GROUND, 0, FIRE, 290);
        check(pgr_counter::matchup(weak, grass) > pgr_counter::matchup(resists, grass), "raid ranking takes the weak one");
        check(pgr_counter::duel(resists, grass) > pgr_counter::duel(weak, grass), "Rocket ranking takes the one that resists");
        Fighter none = resists; none.fast.known = false;
        check(pgr_counter::duel(none, grass) == 0, "no fast move, no score");
    }

    // Cliff: Cubone, then Snorlax / Golurk / Galarian Weezing, then Tyranitar / Camerupt / Gallade.
    {
        const std::vector<Fighter> mine = {
            fighter(FIRE, 0, FIRE, 230), fighter(ELECTRIC, 0, ELECTRIC, 230),  // strong but wrong
            fighter(WATER, 0, WATER), fighter(FIGHTING, 0, FIGHTING), fighter(ROCK, FIRE, ROCK), fighter(GHOST, 0, GHOST)};
        const Rated r = rate(cliff, mine);
        const auto team = pick_team(r.scores, r.slots, 3);
        check(team.size() == 3 && team[0] == 2, "water leads against Cubone");
        check(has(team, 3), "fighting for Snorlax and Tyranitar");
        check(!has(team, 0) && !has(team, 1) && !has(team, 4), "nothing weak to Cliff's ground types");
    }

    // The team is rated as a whole: a specialist for one slot beats a third copy of the same counter.
    {
        const std::vector<std::vector<double>> s = {{10, 1, 1}, {9.9, 1, 1}, {9.8, 1, 1}, {1, 5, 1}, {1, 1, 5}};
        check(pick_team(s, {0, 1, 2}, 3) == std::vector<int>({0, 3, 4}), "one per slot, in slot order");
        check(pick_team(s, {0, 1, 2}, 3, 1) == std::vector<int>({3, 4}), "fills around a kept Pokemon");
        check(pick_team(s, {0, 1, 2}, 3, 2).size() == 1, "one place left");
    }
    // One known type: the three best, strongest first. Unusable ones never fill a place.
    check(pick_team({{4}, {10}, {7}, {2}}, {0}, 3) == std::vector<int>({1, 2, 0}), "single foe: best three in order");
    check(pick_team({{4}, {0}, {7}}, {0}, 3) == std::vector<int>({2, 0}), "unusable left out");
    check(pick_team({}, {0}, 3).empty() && pick_team({{1}}, {}, 3).empty() && pick_team({{1}}, {0}, 0).empty(), "nothing to choose from");

    check(candidate_order({{9, 1}, {8, 1}, {1, 7}, {0, 0}}) == std::vector<int>({0, 2, 1}), "each foe's best first, unusable dropped");
    std::puts("PASS rocket_lineup: parsing, names, weakness and whole-team choice");
}
