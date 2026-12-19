#include "dailies_policy.h"
#include <cassert>
#include <cstdio>
#include <cstring>
using namespace pgr_dailies;

static bool parse(const char *s, Command &c) { return pgr_dailies::parse(s, std::strlen(s), c); }

int main() {
    Command c;
    assert(parse("D1|42|2|15|35.681236|-139.767125", c));
    assert(c.token == 42 && c.step == BUDDY && c.options == 15 && c.latitude > 35.68 && c.longitude < -139.76);
    assert(parse("D1|7|6|0|0|0", c) && c.step == LEADER && c.options == 0);
    assert(parse("D1|7|7|0|0|0", c) && c.step == INCENSE && c.options == 0);
    const char *bad[] = {"D2|42|2|15|0|0", "D1|0|2|15|0|0", "D1|42|0|15|0|0", "D1|42|8|15|0|0", "D1|42|2|256|0|0",
                         "D1|42|2|15|91|0", "D1|42|2|15|0|181", "D1|42|2|15|0", "D1|42|2|15|0|0|", "D1|42|2|15|1e2|0",
                         "D1|42|2|15|0|-", "D1|42|2|15|--1|0", "D1||2|15|0|0", "D1|42|2|1x|0|0", "D1|42|2|15| 1|0"};
    for (const char *s : bad) { if (parse(s, c)) std::printf("accepted %s\n", s); assert(!parse(s, c)); }

    // Buddy cycle: the tag comes only with CYCLE on the Buddy step.
    assert(parse("D1|42|2|31|0|0|buddy", c) && (c.options & CYCLE) && c.tag == "buddy");
    assert(parse("D1|42|2|31|0|0|Best Buds \xc3\xa9", c) && c.tag == "Best Buds \xc3\xa9");
    const char *bad_cycle[] = {"D1|42|2|31|0|0", "D1|42|2|31|0|0|", "D1|42|2|15|0|0|buddy", "D1|42|3|16|0|0|buddy",
                               "D1|42|2|31|0|0|a|b", "D1|42|2|31|0|0|a\tb",
                               "D1|42|2|31|0|0|12345678901234567890123456789012345678901234567890123456789012345"};
    for (const char *s : bad_cycle) { if (parse(s, c)) std::printf("accepted %s\n", s); assert(!parse(s, c)); }
    assert(normalized_tag("#Buddy") == "buddy" && normalized_tag("buddy") == "buddy");
    assert(swap_budget(-1) == kMaxBuddySwaps && swap_budget(3) == 3 && swap_budget(50) == kMaxBuddySwaps && swap_budget(0) == 0);
    assert((buddy_order(5, {5, 7, 0, 7, 9}) == std::vector<uint64_t>{7, 9}));
    assert(buddies_to_visit(true, 30, 20) == 19 && buddies_to_visit(false, 30, 20) == 20);
    assert(buddies_to_visit(true, 3, 20) == 3 && buddies_to_visit(true, 3, 1) == 0 && buddies_to_visit(false, 3, 0) == 0);

    ShopItem box;
    box.vendor = false; box.can_buy = true; box.expired = false; box.web_sku = false; box.gift = false;
    box.coin_cost = 0; box.limit = 1; box.purchased = 0; box.prices = {0}; box.box = true;
    assert(free_claimable(box) && !free_claimed(box));
    ShopItem claimed = box; claimed.purchased = 1; claimed.can_buy = false;
    assert(!free_claimable(claimed) && free_claimed(claimed));
    ShopItem paid = box; paid.vendor = true; assert(!free_claimable(paid) && !free_claimed(paid));   // real money, even at 0
    ShopItem coins = box; coins.coin_cost = 100; assert(!free_claimable(coins));
    ShopItem dust = box; dust.prices = {0, 500}; assert(!free_claimable(dust) && !free_claimed(dust));
    ShopItem unknown = box; unknown.coin_cost = -1; assert(!free_claimable(unknown));
    ShopItem unlimited = box; unlimited.limit = 0; assert(!free_claimable(unlimited));
    ShopItem web = box; web.web_sku = true; assert(!free_claimable(web));
    ShopItem gift = box; gift.gift = true; assert(!free_claimable(gift));
    ShopItem expired = box; expired.expired = true; assert(!free_claimable(expired));
    ShopItem flair = box; flair.box = false; assert(!free_claimable(flair) && !free_claimed(flair));   // free avatar flair

    assert(hearts({}, 0) == UNKNOWN && hearts({1, 0}, 0) == OPEN && hearts({1, 2}, 0) == FULL);

    std::vector<Mega> megas(3);
    for (auto &m : megas) { m.before = true; m.deployed = false; m.active = false; m.cooldown = false; m.cost = 0; }
    megas[0].id = 1; megas[0].rested_ms = 100;
    megas[1].id = 2; megas[1].rested_ms = 900;
    megas[2].id = 3; megas[2].rested_ms = 5000; megas[2].cost = 40;   // not rested enough to be free
    assert(pick_mega(megas) == 1);
    megas[1].deployed = true; assert(pick_mega(megas) == 0);
    megas[1].deployed = false; megas[1].level = 3; assert(pick_mega(megas) == 0);   // Max Level is left alone
    megas[1].level = 2; assert(pick_mega(megas) == 1);
    megas[1].level = 4; assert(pick_mega(megas) == 0);
    megas[1].deployed = true;
    megas[0].cooldown = true; assert(pick_mega(megas) == -1);

    assert(distance_m(0, 0, 0, 0) == 0);
    const double d = distance_m(35.0, 139.0, 35.001, 139.0);
    assert(d > 110 && d < 112);
    std::puts("PASS EZ Button Dailies policy: command parse, free box rule, hearts, Mega choice, distance");
    return 0;
}
