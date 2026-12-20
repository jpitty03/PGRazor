#include "auto_gym_policy.h"
#include <cassert>
#include <cstdio>
#include <cstring>
using namespace pgr_auto_gym;

static bool parse(const char* s, Command& c) { return parse_command(s, std::strlen(s), c); }

int main() {
    Command c;
    assert(parse("A3|3|42|1|1|1000|0|1|1",c)&&c.expected_defenders==3);
    assert(!parse("A3|20|42|1|1|1000|0|1|1",c));
    assert(!parse("A3|3|42|1|0|1000|0|1|1",c));
    assert(!parse("A3|3|42|1|1|1000|0|2|1",c));
    assert(!parse("A3|3|42|1|1|1000|0|1|0",c));
    assert(parse("A1|42|1|1|1000|0|0|1", c));
    assert(c.token == 42 && c.running && c.walk && c.radius_m == 1000 && c.cooldown_ms == 0 && c.max_gyms == 0 && c.deploy);
    assert(parse("A1|9223372036854775807|0|0|10000|7200000|1000|0", c) && !c.running && !c.walk && c.radius_m == 10000 &&
           c.cooldown_ms == 7200000 && c.max_gyms == 1000 && !c.deploy && c.token == uint64_t(INT64_MAX));
    assert(parse("A1|1|1|0|100|0|5|0", c) && c.radius_m == 100 && c.max_gyms == 5);
    // Other slot-12 commands and malformed frames are never taken for Auto Gym.
    const char* bad[] = {"X2|42|1|7|20|1|1|0|1|0|2000|", "T1|42|1|1|20|1|0|0|2000", "A2|42|1|1|1000|0|0|1",
                         "A1|0|1|1|1000|0|0|1", "A1|42|2|1|1000|0|0|1", "A1|42|1|2|1000|0|0|1", "A1|42|1|1|99|0|0|1",
                         "A1|42|1|1|10001|0|0|1", "A1|42|1|1|1000|7200001|0|1", "A1|42|1|1|1000|0|1001|1",
                         "A1|42|1|1|1000|0|0|2", "A1|42|1|1|1000|0|0", "A1|42|1|1|1000|0|0|1|", "A1|42|1|1|1000|0|0|1|0",
                         "A1|42|1|1|1000||0|1", "A1|42|1|1|1000|0|0|x", "A1|-1|1|1|1000|0|0|1", "A1|42|1|1| 1000|0|0|1",
                         "A1|9223372036854775808|1|1|1000|0|0|1", "A1|"};
    for (const char* s : bad) assert(!parse(s, c));
    assert(!parse_command(nullptr, 0, c));

    // Classification. Wall clock 1,000,000 ms.
    const int64_t wall = 1000000;
    Gym enemy;
    enemy.fort_id = "e"; enemy.lat = 1.0; enemy.lon = 1.0; enemy.slots = 0;
    assert(classify(enemy, wall, true) == Kind::Battle && classify(enemy, wall, false) == Kind::Battle);
    Gym g = enemy;
    g.enabled = false; assert(classify(g, wall, true) == Kind::Skip);
    g = enemy; g.battle_disabled = true; assert(classify(g, wall, true) == Kind::Skip);
    g = enemy; g.fort_id.clear(); assert(classify(g, wall, true) == Kind::Skip);
    // An egg is fine; one about to hatch is not worth the trip; a hatched boss holds the gym; a finished raid is gone.
    g = enemy; g.raid_battle_ms = wall + 30 * 60000; g.raid_end_ms = wall + 75 * 60000;
    assert(classify(g, wall, true) == Kind::Battle);
    g.raid_battle_ms = wall + 60000; assert(classify(g, wall, true) == Kind::Skip);
    g.raid_battle_ms = wall - 1000; assert(raid_boss_active(g, wall) && classify(g, wall, true) == Kind::Skip);
    g.raid_battle_ms = wall; assert(raid_boss_active(g, wall));
    g.raid_battle_ms = wall - 60 * 60000; g.raid_end_ms = wall; assert(!raid_boss_active(g, wall) && classify(g, wall, true) == Kind::Battle);
    g.raid_battle_ms = 0; g.raid_end_ms = 0; assert(classify(g, wall, true) == Kind::Battle);
    // Own team: only with a free slot, no defender of ours, no lockout, deploying on.
    Gym own = enemy; own.friendly = true; own.slots = 2;
    assert(classify(own, wall, true) == Kind::Deploy && classify(own, wall, false) == Kind::Skip);
    g = own; g.slots = 0; assert(classify(g, wall, true) == Kind::Skip);
    g = own; g.slots = -1; assert(classify(g, wall, true) == Kind::Skip);
    g = own; g.slots = 7; assert(classify(g, wall, true) == Kind::Skip);
    g = own; g.defending = true; assert(classify(g, wall, true) == Kind::Skip);
    g = own; g.deploy_lockout_end_ms = wall + 1; assert(classify(g, wall, true) == Kind::Skip);
    g = own; g.same_team_lockout_end_ms = wall + 1; assert(classify(g, wall, true) == Kind::Skip);
    g = own; g.deploy_lockout_end_ms = wall; assert(classify(g, wall, true) == Kind::Deploy);
    g = own; g.raid_battle_ms = wall - 1; g.raid_end_ms = wall + 1; assert(classify(g, wall, true) == Kind::Skip);
    // Neutral: always room once deploying; never battled.
    Gym neutral = enemy; neutral.neutral = true; neutral.slots = -1;
    assert(classify(neutral, wall, true) == Kind::Deploy && classify(neutral, wall, false) == Kind::Skip);

    // Selection: cheapest actionable within the radius of the anchor, quarantine respected.
    Command cmd;
    assert(parse("A1|1|1|1|1000|0|0|1", cmd));
    std::vector<Gym> v;
    Gym far = enemy; far.fort_id = "far"; far.lon = 1.005;        // ~556 m
    Gym near = enemy; near.fort_id = "near"; near.lon = 1.001;    // ~111 m
    Gym out = enemy; out.fort_id = "out"; out.lon = 1.02;         // ~2.2 km: outside the radius
    Gym fill = own; fill.fort_id = "fill"; fill.lon = 1.003;      // ~334 m
    Gym boss = enemy; boss.fort_id = "boss"; boss.lon = 1.0001; boss.raid_battle_ms = wall - 1; boss.raid_end_ms = wall + 600000;
    v.push_back(far); v.push_back(near); v.push_back(out); v.push_back(fill); v.push_back(boss);
    std::map<std::string, int64_t> q;
    Kind k = Kind::Skip;
    Command pinned;
    assert(parse("A2|far|42|1|1|1000|0|0|1", pinned));
    assert(select_target(v,1,1,pinned,q,5000,wall,1,1,true)==0);
    for (const char* id : {"missing", "boss", "out"}) {
        pinned.target_id=id;
        assert(select_target(v,1,1,pinned,q,5000,wall,1,1,true)==-1);
    }
    assert(!parse("A2||42|1|1|1000|0|0|1", pinned));
    // An open slot to fill beats a full enemy gym next door (111 m + 6 x 100 m against 334 m).
    assert(select_target(v, 1.0, 1.0, cmd, q, 5000, wall, 1.0, 1.0, true, &k) == 3 && k == Kind::Deploy);
    // Even a distant open slot outranks a one-defender opponent next door.
    {
        Gym weak=near, open=fill;
        weak.slots=5;open.lon=1.008;
        assert(select_target({weak,open},1,1,cmd,{},5000,wall,1,1,true,&k)==1&&k==Kind::Deploy);
        assert(select_target({open,weak},1,1,cmd,{},5000,wall,1,1,true,&k)==0&&k==Kind::Deploy);
        assert(select_target({weak,open,fill},1,1,cmd,{},5000,wall,1,1,true,&k)==2);
        open.slots=0;
        assert(select_target({weak,open},1,1,cmd,{},5000,wall,1,1,true,&k)==0&&k==Kind::Battle);
    }
    // Among battles alone, the nearest (all full).
    assert(select_target(v, 1.0, 1.0, cmd, q, 5000, wall, 1.0, 1.0, false, &k) == 1 && k == Kind::Battle);
    q["near"] = 6000;
    assert(select_target(v, 1.0, 1.0, cmd, q, 5000, wall, 1.0, 1.0, true, &k) == 3 && k == Kind::Deploy);
    // No defender to place: deploy targets drop out.
    assert(select_target(v, 1.0, 1.0, cmd, q, 5000, wall, 1.0, 1.0, false, &k) == 0 && k == Kind::Battle);
    // Quarantine expiry.
    assert(select_target(v, 1.0, 1.0, cmd, q, 6000, wall, 1.0, 1.0, false, &k) == 1);
    // Nearest from where the player stands now, not from the anchor.
    q.clear();
    assert(select_target(v, 1.0, 1.006, cmd, q, 5000, wall, 1.0, 1.0, false) == 0);
    // The radius is measured from the anchor: from a different anchor the far gym is outside it.
    assert(parse("A1|1|1|1|100|0|0|1", cmd));
    assert(select_target(v, 1.0, 1.0, cmd, q, 5000, wall, 1.0, 1.0, true) == -1);
    assert(select_target(v, 1.0, 1.0, cmd, q, 5000, wall, 1.0, 1.005, true) == 0);
    // Deploying off: own and neutral gyms are skipped.
    assert(parse("A1|1|1|1|1000|0|0|0", cmd));
    q["near"] = 6000; q["far"] = 6000;
    assert(select_target(v, 1.0, 1.0, cmd, q, 5000, wall, 1.0, 1.0, true) == -1);
    // A weak gym a little farther away beats a full one next door.
    assert(parse("A1|1|1|1|1000|0|0|1", cmd));
    {
        std::vector<Gym> w;
        Gym full = enemy; full.fort_id = "full"; full.lon = 1.001;   // ~111 m, 6 defenders: 711
        Gym weak = enemy; weak.fort_id = "weak"; weak.lon = 1.005; weak.slots = 5;  // ~556 m, 1 defender: 656
        w.push_back(full); w.push_back(weak);
        assert(select_target(w, 1.0, 1.0, cmd, {}, 0, wall, 1.0, 1.0, true) == 1);
        w[1].slots = 3;  // 3 defenders: 856
        assert(select_target(w, 1.0, 1.0, cmd, {}, 0, wall, 1.0, 1.0, true) == 0);
        assert(defenders_of(full) == 6 && defenders_of(weak) == 6 - 5);
        Gym unknown = enemy; unknown.slots = -1; assert(defenders_of(unknown) == 6);
    }
    // Bad coordinates are never chosen.
    std::vector<Gym> zero(1, enemy); zero[0].lat = 0.0; zero[0].lon = 0.0;
    assert(select_target(zero, 0.0, 0.0, cmd, {}, 0, wall, 0.0, 0.0, true) == -1);

    // Raid quarantine: until the raid ends, within [1 min, 30 min].
    assert(raid_skip_ms(wall + 10 * 60000, wall) == 10 * 60000);
    assert(raid_skip_ms(wall + 90 * 60000, wall) == kRaidSkipMaxMs);
    assert(raid_skip_ms(wall + 1000, wall) == kRaidSkipMinMs);
    assert(raid_skip_ms(0, wall) == kRaidSkipMaxMs);

    // Stop rules: max gyms ends "done"; three losses in a row end with an error; a win resets the streak.
    Tally t;
    assert(parse("A1|1|1|1|1000|0|2|1", cmd));
    assert(end_rule(cmd, t) == End::None);
    on_loss(t); on_loss(t); assert(end_rule(cmd, t) == End::None);
    on_defeated(t); assert(t.losses_in_row == 0 && t.defeated == 1 && end_rule(cmd, t) == End::None);
    on_loss(t); on_loss(t); on_loss(t); assert(end_rule(cmd, t) == End::Losses);
    t = Tally{}; on_loss(t); on_loss(t); on_round_won(t); on_loss(t); on_loss(t);
    assert(t.losses_in_row == 2 && end_rule(cmd, t) == End::None);  // a round won in between resets
    on_loss(t); assert(end_rule(cmd, t) == End::Losses);
    t = Tally{}; on_defeated(t); on_defeated(t); assert(end_rule(cmd, t) == End::Done);
    assert(parse("A1|1|1|1|1000|0|0|1", cmd));
    for (int i = 0; i < 50; ++i) on_defeated(t);
    assert(end_rule(cmd, t) == End::None);  // 0 runs until stopped

    // gym_repeat end reasons.
    assert(round_from_repeat_end(pgr_gym_repeat::END_NONE) == Round::Running);
    assert(round_from_repeat_end(pgr_gym_repeat::END_DEFEATED) == Round::Defeated);
    assert(round_from_repeat_end(pgr_gym_repeat::END_RAID) == Round::Raid);
    assert(round_from_repeat_end(pgr_gym_repeat::END_LOSS) == Round::Loss);
    assert(round_from_repeat_end(pgr_gym_repeat::END_MANUAL_CANCEL) == Round::Loss);
    assert(round_from_repeat_end(pgr_gym_repeat::END_TIMEOUT) == Round::Other);

    std::puts("auto_gym_policy_test: ok");
    return 0;
}
