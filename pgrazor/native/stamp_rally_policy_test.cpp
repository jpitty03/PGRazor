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
    Command c;
    check(parse("S1|42|1|7|132635755|321610090|1|0|1", c), "valid");
    check(c.token == 42 && c.running && c.job == 7 && c.catch_reward && !c.spin, "fields");
    check(parse("S1|42|1|7|132635755|321610090|0|1|1", c) && c.spin && !c.catch_reward && c.stamp, "spin");
    check(parse("S1|42|1|7|132635755|321610090|0|1|0", c) && c.spin && !c.stamp, "spin only");
    check(!parse("S1|1|1|1|1|1|0|0|2", c), "stamp not 0/1");
    check(near(c.lat, 42.635755) && near(c.lon, 141.61009), "coordinates");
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
