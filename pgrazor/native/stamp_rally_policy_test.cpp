#include "stamp_rally_policy.h"
#include <cstdio>
#include <cstring>

using namespace pgr_stamp_rally;

static int failures = 0;
static void check(bool ok, const char* what) {
    if (!ok) { std::printf("FAIL %s\n", what); ++failures; }
}
static bool parse(const char* s, Command& c) { return parse_command(s, std::strlen(s), c); }
static bool near(double a, double b) { return std::fabs(a - b) < 1e-6; }

int main() {
    Poll poll;
    check(poll.ready(0) && poll.next == Probe::Screens, "first frame discovers screens");
    poll.screens_ready(0, false);
    check(poll.next == Probe::Encounter, "encounter on separate frame");
    poll.encounter_ready(40);
    check(poll.ready(1000) && poll.next == Probe::Action, "slow frame still reaches action");
    poll.complete(1000, false);
    check(!poll.ready(1099) && poll.ready(1100), "throttle next poll");
    poll.screens_ready(1100, false);
    poll.encounter_ready(1140);
    poll.complete(1180, false);
    poll.screens_ready(1280, false);
    check(poll.next == Probe::Action, "reuse recent encounter probe");
    poll.complete(1320, true);
    poll.screens_ready(1520, true);
    check(poll.next == Probe::Encounter, "claimed rewards always recheck");
    check(spin_decision(true, 300, true, 0, 1) == SpinDecision::Success, "confirmed immediately");
    check(spin_decision(true, 200, false, 0, 1) == SpinDecision::Wait, "wait for result");
    check(spin_decision(true, 4000, false, 0, 1) == SpinDecision::Success, "counter unavailable");
    check(spin_decision(false, 400, true, 100, 1) == SpinDecision::Wait, "cooldown still updating");
    check(spin_decision(false, 2000, true, 1500, 1) == SpinDecision::Failed, "unrelated result");
    check(spin_decision(false, 10000, false, 0, 1) == SpinDecision::Wait, "keep reply timeout");
    check(spin_decision(false, 10001, false, 0, 1) == SpinDecision::Retry, "retry once");
    check(spin_decision(false, 10001, false, 0, 2) == SpinDecision::Failed, "no third request");
    Command c;
    check(parse("S1|42|1|7|132635755|321610090|1|0|1", c), "valid");
    check(c.token == 42 && c.running && c.job == 7 && c.catch_reward && !c.spin, "fields");
    check(parse("S1|42|1|7|132635755|321610090|0|1|1", c) && c.spin && !c.catch_reward && c.stamp, "spin");
    check(parse("S1|42|1|7|132635755|321610090|0|1|0", c) && c.spin && !c.stamp, "spin only");
    check(near(c.lat, 42.635755) && near(c.lon, 141.61009), "coordinates");
    check(!parse("S1|1|1|1|1|1|0|0|3", c), "stamp not 0..2");
    check(parse("S1|1|1|0|0|0|0|0|2", c) && c.stamp && c.list, "stamp and list");
    check(parse("S1|1|1|0|0|0|0|0|1", c) && c.stamp && !c.list, "stamp without the list");
    check(stamp_entry(true, true, 35.6, 139.7) == StampEntry::Done, "a stamp from an old collection counts");
    check(stamp_entry(false, false, 35.6, 139.7) == StampEntry::Open, "open stamp");
    check(stamp_entry(false, true, 35.6, 139.7) == StampEntry::Skip, "open stamp of an ended collection");
    check(stamp_entry(true, false, 0, 0) == StampEntry::Skip, "stamp without a place");
    check(parse("S1|42|0|0|0|0|0|0|1", c) && !c.running && !c.catch_reward && c.job == 0 && near(c.lat, -90) && near(c.lon, -180), "idle stop");
    check(parse("S1|5|1|1|52300000|57600000|0|0|1", c) && near(c.lat, -37.7) && near(c.lon, -122.4), "southern/western");
    check(!parse("S1|0|1|1|1|1|0|0|1", c), "zero token");
    check(!parse("S2|1|1|1|1|1|0|0|1", c), "wrong version");
    check(!parse("S1|1|2|1|1|1|0|0|1", c), "running not 0/1");
    check(!parse("S1|1|1|1|180000001|1|0|0|1", c), "lat out of range");
    check(!parse("S1|1|1|1|1|360000001|0|0|1", c), "lon out of range");
    check(!parse("S1|1|1|1|1|1|0|0", c), "too few fields");
    check(!parse("S1|1|1|1|1|1|2|0|1", c), "catch not 0/1");
    check(!parse("S1|1|1|1|1|1|0|2|1", c), "spin not 0/1");
    check(!parse("S1|1|1|1|1|1|1|1|1|1", c), "too many fields");
    check(!parse("S1|1|1|1|1|1|1|1|", c), "empty field");
    check(!parse("S1|1|1|-1|1|1|0|0|1", c), "negative");
    check(!parse("X2|1|1|1|1|1|0|0|1", c), "other automation");
    check(std::fabs(distance_m(42.635755, 141.61009, 42.636655, 141.61009) - 100.0) < 0.5, "distance");
    if (failures) return 1;
    std::printf("stamp_rally_policy_test: ok\n");
    return 0;
}
