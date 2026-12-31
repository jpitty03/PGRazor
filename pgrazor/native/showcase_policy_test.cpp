#include "showcase_policy.h"
#include <cstdio>
#include <cstring>

using namespace pgr_showcase;

static int failures = 0;
static void check(bool ok, const char* what) {
    if (!ok) { std::printf("FAIL %s\n", what); ++failures; }
}
static bool parse(const char* s, Command& c) { return parse_command(s, std::strlen(s), c); }
static bool near(double a, double b) { return std::fabs(a - b) < 1e-6; }

static Board board(int total, bool has_third = false, double third = 0, bool lower = false) {
    Board b; b.known = true; b.total = total; b.has_third = has_third; b.third = third; b.lower_wins = lower; return b;
}
static Candidate pick(bool estimate = false, double points = 0) {
    Candidate c; c.present = true; c.has_estimate = estimate; c.estimate = points; return c;
}

int main() {
    Command c;
    check(parse("W1|42|1|1|1|0|0|0|0|0|", c), "scan");
    check(c.token == 42 && c.running && c.job == 1 && c.kind == kScan && c.fort.empty() && !c.estimate && !c.favorites, "scan fields");
    check(parse("W1|42|1|3|2|650|1|1|132635755|321610090|0123abcd.16", c), "enter");
    check(c.kind == kEnter && c.min_score == 650 && c.estimate && c.favorites && c.fort == "0123abcd.16", "enter fields");
    check(near(c.lat, 42.635755) && near(c.lon, 141.61009), "coordinates");
    check(parse("W1|42|0|0|0|0|0|0|0|0|", c) && !c.running && c.job == 0, "idle stop");
    check(!parse("W1|0|1|1|1|0|0|0|0|0|", c), "zero token");
    check(!parse("W2|1|1|1|1|0|0|0|0|0|", c), "wrong version");
    check(!parse("S1|1|1|1|1|0|0|0|0|0|", c), "other automation");
    check(!parse("W1|1|1|1|3|0|0|0|0|0|", c), "kind out of range");
    check(!parse("W1|1|1|1|0|0|0|0|0|0|", c), "job without kind");
    check(!parse("W1|1|1|2|2|0|0|0|132635755|321610090|", c), "enter without fort");
    check(!parse("W1|1|1|2|2|0|0|0|0|0|abc.16", c), "enter without location");
    check(!parse("W1|1|1|1|1|0|0|0|0|0|abc.16", c), "scan with fort");
    check(!parse("W1|1|1|2|2|0|0|0|1|1|abc\"16", c), "fort alphabet");
    check(!parse("W1|1|1|1|1|100001|0|0|0|0|", c), "min out of range");
    check(!parse("W1|1|1|1|1|0|2|0|0|0|", c), "estimate not 0/1");
    check(!parse("W1|1|1|1|1|0|0|0|0|", c), "too few fields");
    check(!parse("W1|1|1|-1|1|0|0|0|0|0|", c), "negative");
    check(!parse("W1|1|1|2|2|0|0|0|1|1|0123456789012345678901234567890123456789012345678901234567890123x", c), "fort too long");

    // Open podium place: no points needed.
    check(decide(false, board(0), pick(), 0) == Decision::Enter, "empty board");
    check(decide(false, board(2), pick(), 0) == Decision::Enter, "two entries");
    check(decide(false, board(3, true, 500), pick(), 0) == Decision::PointsUnknown, "full board needs points");
    check(decide(false, board(3, true, 500), pick(true, 500.5), 0) == Decision::Enter, "beats third");
    check(decide(false, board(3, true, 500), pick(true, 500), 0) == Decision::NotTop3, "tie is not better");
    check(decide(false, board(40, false), pick(true, 900), 0) == Decision::BoardUnknown, "no third row");
    check(decide(false, board(40, true, 1.2, true), pick(true, 1.1), 0) == Decision::Enter, "smallest wins");
    check(decide(false, board(40, true, 1.2, true), pick(true, 1.3), 0) == Decision::NotTop3, "smallest loses");
    // Minimum points.
    check(decide(false, board(1), pick(), 600) == Decision::PointsUnknown, "min needs points");
    check(decide(false, board(1), pick(true, 599), 600) == Decision::BelowMin, "below min");
    check(decide(false, board(1), pick(true, 600), 600) == Decision::Enter, "at min");
    check(decide(false, board(1, false, 0, true), pick(), 600) == Decision::PointsUnknown, "min needs points when smallest wins");
    check(decide(false, board(1, false, 0, true), pick(true, 599), 600) == Decision::BelowMin, "min applies when smallest wins");
    // Skips.
    check(decide(true, board(0), pick(), 0) == Decision::AlreadyEntered, "already entered");
    check(decide(false, board(0), Candidate{}, 0) == Decision::NoCandidate, "no candidate");
    Candidate guarded = pick(); guarded.protected_pick = true;
    check(decide(false, board(0), guarded, 0) == Decision::Protected, "protected");
    check(decide(false, Board{}, pick(), 0) == Decision::BoardUnknown, "board unknown");
    Candidate moved = pick(); moved.elsewhere = true;
    check(decide(false, board(0), moved, 0) == Decision::InOtherShowcase, "in another Showcase");
    check(std::strcmp(decision_name(Decision::NotTop3), "not-top3") == 0, "names");
    check(std::fabs(distance_m(42.635755, 141.61009, 42.636655, 141.61009) - 100.0) < 0.5, "distance");
    if (failures) return 1;
    std::printf("showcase_policy_test: ok\n");
    return 0;
}
