#include "auto_max_policy.h"
#include <cassert>
#include <cstdio>
#include <cstring>
using namespace pgr_auto_max;

static bool parse(const char* s, Command& c) { return parse_command(s, std::strlen(s), c); }

int main() {
    Command c;
    assert(parse("X2|42|1|7|20|1|1|0|1|0|2000|", c));
    assert(c.token == 42 && c.running && c.tier_mask == 7 && c.max_battles == 20 && c.min_players == 1 && c.walk &&
           !c.station && c.collect && c.cooldown_ms == 0 && c.radius_m == 2000 && c.bosses.empty());
    assert(parse("X2|7|0|127|999|40|0|1|1|120000|0|25,6,849", c) && !c.running && c.tier_mask == 127 &&
           c.max_battles == 999 && c.min_players == 40 && !c.walk && c.station && c.cooldown_ms == 120000 &&
           c.bosses.size() == 3 && c.bosses.count(6) && c.bosses.count(849));
    // Other slot-12 commands and malformed frames are never taken for Auto Max.
    const char* bad[] = {"T1|42|1|1|20|1|0|0|2000", "R3|1|1|1|1|1|1|1|1|1|1|1|1|1|1", "X3|42|1|7|20|1|1|0|1|0|0|",
                         "X2|0|1|7|20|1|1|0|1|0|0|", "X2|42|1|0|20|1|1|0|0|0|0|", "X2|42|1|128|20|1|1|0|1|0|0|",
                         "X2|42|1|7|0|1|1|0|1|0|0|", "X2|42|1|7|1000|1|1|0|1|0|0|", "X2|42|1|7|20|0|1|0|1|0|0|",
                         "X2|42|1|7|20|41|1|0|1|0|0|", "X2|42|1|7|20|1|2|0|1|0|0|", "X2|42|1|7|20|1|1|0|1|7200001|0|",
                         "X2|42|1|7|20|1|1|0|1|0|50001|", "X2|42|1|7|20|1|1|0|1|0|0", "X2|42|1|7|20|1|1|0|1|0|0|0,1",
                         "X2|42|1|7|20|1|1|0|1|0|0|2001", "X2|42|1|7|20|1|1|0|1|0|0|1,,2", "X2|42|1|7|20|1|1|0|1|0|0|1|2",
                         "X2|42|1|7|20|1|1|0|1||0|"};
    for (const char* s : bad) assert(!parse(s, c));

    Levels l;
    for (int i = 0; i < 6; ++i) l.star[i] = i + 1;
    l.dough = 7; l.special = 8;
    assert(classify(0, l) == -1 && classify(1, l) == TIER_1 && classify(5, l) == TIER_5 &&
           classify(6, l) == TIER_GIGANTAMAX && classify(7, l) == TIER_GIGANTAMAX && classify(8, l) == TIER_SPECIAL &&
           classify(9, l) == -1);

    // Nearest wanted battle; tiers, bosses, quarantine, radius and the battle window respected.
    Command cmd;
    assert(parse("X2|1|1|3|10|1|1|0|1|0|0|", cmd));  // 1- and 2-star, walking
    std::vector<Candidate> v(4);
    v[0].key = "far"; v[0].lat = 1.0; v[0].lon = 1.01; v[0].tier = TIER_1; v[0].species = 25;
    v[1].key = "near"; v[1].lat = 1.0; v[1].lon = 1.001; v[1].tier = TIER_2; v[1].species = 6;
    v[2].key = "big"; v[2].lat = 1.0; v[2].lon = 1.0001; v[2].tier = TIER_5; v[2].species = 144;  // tier not chosen
    v[3].key = "none"; v[3].lat = 1.0; v[3].lon = 1.0002; v[3].tier = -1;                            // no battle
    std::map<std::string, int64_t> q;
    assert(select_target(v, 1.0, 1.0, cmd, q, 1000, 0, false, 0, 0) == 1);
    q["near"] = 5000;
    assert(select_target(v, 1.0, 1.0, cmd, q, 1000, 0, false, 0, 0) == 0);
    assert(select_target(v, 1.0, 1.0, cmd, q, 6000, 0, false, 0, 0) == 1);  // quarantine expired
    q.clear();
    // A boss list only takes those species.
    assert(parse("X2|1|1|3|10|1|1|0|1|0|0|25", cmd));
    assert(select_target(v, 1.0, 1.0, cmd, q, 1000, 0, false, 0, 0) == 0);
    // A radius around the anchor drops the far Power Spot (about 1.1 km away).
    assert(parse("X2|1|1|3|10|1|1|0|1|0|1000|25", cmd));
    assert(select_target(v, 1.0, 1.0, cmd, q, 1000, 0, true, 1.0, 1.0) == -1);
    // A battle that ends before a walk there and a fight is skipped; teleporting only needs the fight.
    assert(parse("X2|1|1|3|10|1|1|0|1|0|0|", cmd));
    v[1].end_ms = 100000 + kArrivalMarginMs + 60000;  // ~111 m walk takes ~101 s
    assert(select_target(v, 1.0, 1.0, cmd, q, 1000, 100000, false, 0, 0) == 0);
    assert(parse("X2|1|1|3|10|1|0|0|1|0|0|", cmd));
    assert(select_target(v, 1.0, 1.0, cmd, q, 1000, 100000, false, 0, 0) == 1);

    // Lobby: ready once enough trainers are in, leave only at the end of the join window.
    assert(lobby_action(1, 1, false, 0, 0) == LobbyAction::Ready);
    assert(lobby_action(2, 4, false, 60000, 10000) == LobbyAction::Wait);
    assert(lobby_action(2, 4, false, 60000, 56000) == LobbyAction::Leave);
    assert(lobby_action(4, 4, false, 60000, 59000) == LobbyAction::Ready);
    assert(lobby_action(1, 4, true, 60000, 59000) == LobbyAction::Wait);  // already ready: the game decides
    assert(lobby_action(1, 4, false, 0, 59000) == LobbyAction::Wait);     // no join deadline known yet

    // The collect flag: 0 and 1 only.
    assert(parse("X2|5|1|7|10|1|1|0|0|0|0|", c) && !c.collect);
    assert(!parse("X2|5|1|7|10|1|1|0|2|0|0|", c));
    // No battle level: only valid to collect Max Particles, and never picks a battle.
    assert(parse("X2|5|1|0|1|1|1|0|1|0|2000|", c) && c.collect_only());
    assert(!parse("X2|5|1|0|1|1|1|0|0|0|2000|", c));
    assert(select_target(v, 1.0, 1.0, c, {}, 1000, 0, false, 0, 0) == -1);
    // Max Particles: nearest spot not quarantined and within the radius.
    {
        Command cmd;
        assert(parse("X2|1|1|3|10|1|1|0|1|0|1000|", cmd));
        std::vector<MpSpot> m(3);
        m[0].station_id = "near"; m[0].lat = 1.0; m[0].lon = 1.001;
        m[1].station_id = "far"; m[1].lat = 1.0; m[1].lon = 1.005;
        m[2].station_id = "out"; m[2].lat = 1.0; m[2].lon = 1.02;  // about 2.2 km from the anchor
        std::map<std::string, int64_t> q;
        assert(select_mp_spot(m, 1.0, 1.0, cmd, q, 1000, true, 1.0, 1.0) == 0);
        q["near"] = 5000;
        assert(select_mp_spot(m, 1.0, 1.0, cmd, q, 1000, true, 1.0, 1.0) == 1);
        q["far"] = 5000;
        assert(select_mp_spot(m, 1.0, 1.0, cmd, q, 1000, true, 1.0, 1.0) == -1);
    }
    // VGP+ Nearby Power Spots: the player is the anchor and the 30 m reach is the radius.
    {
        Command reach;
        reach.radius_m = 30;
        std::vector<MpSpot> m(2);
        m[0].station_id = "reach"; m[0].lat = 1.0; m[0].lon = 1.0002;   // about 22 m away
        m[1].station_id = "beyond"; m[1].lat = 1.0; m[1].lon = 1.0004;  // about 44 m away
        std::map<std::string, int64_t> q;
        assert(select_mp_spot(m, 1.0, 1.0, reach, q, 1000, true, 1.0, 1.0) == 0);
        q["reach"] = 5000;
        assert(select_mp_spot(m, 1.0, 1.0, reach, q, 1000, true, 1.0, 1.0) == -1);
    }
    // VGP+ Nearby Power Spots: room for more Max Particles.
    {
        MpTotals t;
        assert(t.room());  // unknown capacity and limit do not block
        t.total = 800; t.capacity = 1000; t.today = 400; t.limit = 800;
        assert(t.room());
        t.total = 1000;
        assert(t.full() && !t.room());
        t.total = 600;  // spent in a Max Battle: room again
        assert(t.room());
        t.today = 800;
        assert(t.daily_done() && !t.room());
        t.today = 0;  // a new day
        assert(t.room());
    }
    // VGP+ Nearby Power Spots: the wait after failures in a row doubles up to 15 minutes.
    {
        assert(vgp_mp_retry_ms(0) == 60000);
        assert(vgp_mp_retry_ms(1) == 60000);
        assert(vgp_mp_retry_ms(2) == 120000);
        assert(vgp_mp_retry_ms(4) == 480000);
        assert(vgp_mp_retry_ms(5) == 900000);
        assert(vgp_mp_retry_ms(50) == 900000);
    }
    // VGP+ Nearby Power Spots: standing still scans less often.
    {
        assert(vgp_mp_scan_interval_ms(0.0) == kVgpMpScanStillMs);
        assert(vgp_mp_scan_interval_ms(4.9) == kVgpMpScanStillMs);
        assert(vgp_mp_scan_interval_ms(5.0) == kVgpMpScanMovingMs);
        assert(kVgpMpScanMovingMs < kVgpMpScanStillMs);
    }
    std::puts("auto_max_policy_test: ok");
    return 0;
}
