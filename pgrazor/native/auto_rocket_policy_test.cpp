#include "auto_rocket_policy.h"
#include <cassert>
#include <cstdio>
#include <cstring>
#include <string>
using namespace pgr_auto_rocket;

static bool parse(const char* s, Command& c) { return parse_command(s, std::strlen(s), c); }

int main() {
    Command c;
    assert(parse("T1|42|1|1|20|1|0|0|2000", c));
    assert(!c.skip_target_spins);
    assert(c.token == 42 && c.running && c.targets == 1 && c.max_battles == 20 && c.walk && !c.transfer &&
           c.cooldown_ms == 0 && c.radius_m == 2000);
    assert(parse("T1|7|0|0|1|0|1|120000|0", c) && !c.running && c.targets == 0 && !c.walk && c.transfer &&
           c.cooldown_ms == 120000);
    assert(parse("T1|9|1|0|999|1|0|0|0", c) && c.max_battles == 999 && c.species.empty());  // the settings maximum
    // The optional species list (after grunt types): the grunt's first Pokémon must be one of them.
    assert(parse("T1|42|1|0|20|1|0|0|2000|524287||1", c) && c.skip_target_spins && c.species.empty());
    assert(parse("T1|42|1|0|20|1|0|0|2000|524287|147|1", c) && c.skip_target_spins && species_wanted(c,147));
    assert(parse("T1|42|1|0|20|1|0|0|0|1|1", c) && c.grunt_types == 1u && c.species.size() == 1 && c.species[0] == 1);
    assert(parse("T1|42|1|0|20|1|0|0|2000|524287|1,147,2000", c) && c.species.size() == 3 && c.radius_m == 2000);
    assert(species_wanted(c, 147) && species_wanted(c, 1) && !species_wanted(c, 150));
    assert(parse("T1|42|1|0|20|1|0|0|0|524287", c) && c.species.empty() && species_wanted(c, 150));  // no list: any
    {
        std::string many = "T1|42|1|0|20|1|0|0|0|524287|1";
        for (int i = 2; i <= 30; ++i) many += "," + std::to_string(1000 + i);
        assert(parse(many.c_str(), c) && c.species.size() == 30);
        assert(!parse((many + ",5").c_str(), c));  // more than kMaxSpecies
    }
    // No grunt type at all is refused with and without a species list.
    assert(!parse("T1|42|1|0|20|1|0|0|0|0", c) && !parse("T1|42|1|0|20|1|0|0|0|0|1,147", c));
    // A species that could not be read (0) is never one to catch while there is a list.
    assert(parse("T1|42|1|0|20|1|0|0|0|524287|147", c) && !species_wanted(c, 0));
    // Other slot-12 commands and malformed frames are never taken for Auto Rocket.
    const char* bad[] = {"R3|1|1|1|1|1|1|1|1|1|1|1|1|1|1", "G1|5|1|0", "T2|42|1|0|20|1|0|0|0", "T1|0|1|0|20|1|0|0|0",
                         "T1|42|1|2|20|1|0|0|0", "T1|42|1|0|0|1|0|0|0", "T1|42|1|0|1000|1|0|0|0", "T1|42|1|0|20|1|0|0",
                         "T1|42|1|0|20|1|0|0|0|0", "T1|42|1|0|20|1|0|0|0|524288", "T1|42|1|0|20|1|0|0|0|1|", "T1|42|1|0|20|1|0|0|0|1|0", "T1|42|1|0|20|1|0|0|0|1|2001",
                         "T1|42|1|0|20|1|0|0|0|1|1,,2", "T1|42|1|0|20|1|0|0|0|1|1,", "T1|42|1|0|20|1|0|0|0|1|1|2", "T1|42|1|0|20|1|0|-1|0", "T1|42|1|0|20|1|0|7200001|0",
                         "T1|42|1|0|20|1|0|0|50001", "T1|42|1|0|20|1|0||0", "1|42|1|0|20|1|0|0"};
    for (const char* s : bad) assert(!parse(s, c));

    DisplayTypes t;
    t.grunt = 1; t.leader = 2; t.giovanni = 3; t.grunt_b = 4;
    assert(classify(1, t) == KIND_GRUNT && classify(4, t) == KIND_GRUNT && classify(2, t) == KIND_LEADER &&
           classify(3, t) == KIND_GIOVANNI && classify(5, t) == KIND_NONE && classify(0, t) == KIND_NONE);
    assert(wanted(KIND_GRUNT, 0) && !wanted(KIND_LEADER, 0) && wanted(KIND_LEADER, 1) && !wanted(KIND_GIOVANNI, 1));
    // Grunt types: left out means all; water (11) only takes water grunts; unknown only with all.
    assert(parse("T1|42|1|0|20|1|0|0|0", c) && c.grunt_types == kAllGruntTypes);
    assert(parse("T1|42|1|1|20|1|0|0|0|2048", c) && c.grunt_types == 2048u);
    assert(wanted(KIND_GRUNT, 0, 11, 2048u) && !wanted(KIND_GRUNT, 0, 10, 2048u) && !wanted(KIND_GRUNT, 0, 0, 2048u) &&
           !wanted(KIND_GRUNT, 0, -1, 2048u) && wanted(KIND_GRUNT, 0, -1, kAllGruntTypes) && wanted(KIND_GRUNT, 0, 0, 1u) &&
           wanted(KIND_LEADER, 1, -1, 2048u));

    // Nearest wanted invasion; leaders only when asked; quarantine, radius and expiry respected.
    const double lat = 37.8050, lon = -122.4040;
    std::vector<Candidate> all;
    auto add = [&](const char* key, double dlat, Kind kind, int64_t end) {
        Candidate x; x.key = key; x.lat = lat + dlat; x.lon = lon; x.kind = kind; x.end_ms = end; all.push_back(x);
    };
    const int64_t wall = 1000000000;
    add("far-grunt", 0.0040, KIND_GRUNT, wall + 3600000);     // ~445 m
    add("near-leader", 0.0010, KIND_LEADER, wall + 3600000);  // ~111 m
    add("near-giovanni", 0.0005, KIND_GIOVANNI, wall + 3600000);
    add("mid-grunt", 0.0020, KIND_GRUNT, wall + 3600000);     // ~222 m
    std::map<std::string, int64_t> q;
    assert(all[select_target(all, lat, lon, 0, q, 0, wall, true, false, 0, 0, 0)].key == "mid-grunt");
    assert(all[select_target(all, lat, lon, 1, q, 0, wall, true, false, 0, 0, 0)].key == "near-leader");
    q["mid-grunt"] = 500;
    assert(all[select_target(all, lat, lon, 0, q, 0, wall, true, false, 0, 0, 0)].key == "far-grunt");
    assert(all[select_target(all, lat, lon, 0, q, 600, wall, true, false, 0, 0, 0)].key == "mid-grunt");  // expired quarantine
    assert(select_target(all, lat, lon, 0, q, 0, wall, true, true, lat, lon, 300) == -1);  // far one outside the radius
    // Too little time left to walk there and battle: skipped when walking, kept when teleporting.
    std::vector<Candidate> ending;
    Candidate e; e.key = "ending"; e.lat = lat + 0.0040; e.lon = lon; e.kind = KIND_GRUNT; e.end_ms = wall + 200000;
    ending.push_back(e);
    assert(select_target(ending, lat, lon, 0, {}, 0, wall, true, false, 0, 0, 0) == -1);
    assert(select_target(ending, lat, lon, 0, {}, 0, wall, false, false, 0, 0, 0) == 0);
    assert(select_target({}, lat, lon, 0, {}, 0, wall, true, false, 0, 0, 0) == -1);
    assert(distance_m(lat, lon, lat + 0.001, lon) > 110 && distance_m(lat, lon, lat + 0.001, lon) < 112);
    assert(radar_title("Use your Rocket Radar?") && radar_title("\xC2\xBFUsar el Radar Rocket?"));
    assert(radar_title("\xE3\x83\xAD\xE3\x82\xB1\xE3\x83\x83\xE3\x83\x88\xE3\x83\xAC\xE3\x83\xBC\xE3\x83\x80\xE3\x83\xBC"));
    assert(!radar_title("Your Pok\xC3\xA9mon storage is full.") && !radar_title(""));
    std::puts("PASS Auto Rocket policy: command parse, species list, grunt types, foreign/malformed rejection, kinds, targets, quarantine, radius, expiry, radar prompt");
}
