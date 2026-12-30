#include "dailies_policy.h"
#include "npc_training.h"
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
    assert(parse("D1|7|6|1|0|0", c) && c.step == LEADER && c.options == LEADER_FAST);
    assert(!parse("D1|7|6|2|0|0", c));
    assert(parse("D1|42|2|47|0|0", c) && c.step == BUDDY && (c.options & BATTLE) && !(c.options & CYCLE));
    assert(parse("D1|42|2|63|0|0|buddy", c) && c.step == BUDDY && (c.options & BATTLE) && (c.options & CYCLE) && c.tag == "buddy");
    assert(parse("D1|7|7|0|0|0", c) && c.step == INCENSE && c.options == 0);
    assert(parse("D1|7|3|0|0|0", c) && c.step == MEGA && !c.options);
    assert(parse("D1|7|3|1|0|0", c) && c.options == MEGA_INCLUDE_MAX);
    assert(!parse("D1|7|3|2|0|0", c));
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
    std::string summary;
    append_cycle_heart_status(summary,"snapshot",hearts({1},0));
    assert(summary.empty());
    append_cycle_heart_status(summary,"battle",hearts({1,0,0},0));
    append_cycle_heart_status(summary,"play",hearts({},0));
    assert(summary=="battle open, play unconfirmed");

    std::vector<Mega> megas(3);
    for (auto &m : megas) { m.before = true; m.deployed = false; m.active = false; m.cooldown = false; m.cost = 0; }
    megas[0].id = 1; megas[0].rested_ms = 100;
    megas[1].id = 2; megas[1].rested_ms = 900;
    megas[2].id = 3; megas[2].rested_ms = 5000; megas[2].cost = 40;   // not rested enough to be free
    assert(pick_mega(megas) == 1);
    megas[1].deployed = true; assert(pick_mega(megas) == 0);
    megas[1].deployed = false; megas[1].level = 3; assert(pick_mega(megas) == 0);   // Max Level is left alone
    assert(pick_mega(megas, true) == 1);
    megas[1].level = 2; assert(pick_mega(megas) == 1);
    megas[1].level = 4; assert(pick_mega(megas) == 0);
    megas[1].deployed = true;
    megas[0].cooldown = true; assert(pick_mega(megas) == -1);
    assert(pick_mega(megas,true) == -1); // opt-in cannot override deployment, cost, or cooldown

    // More than 20 and longer than three minutes. Each Mewtwo has two free forms.
    std::vector<Mega> storage;
    for (int i=1;i<=125;++i) {
        Mega m{uint64_t(i),150,2,i*1000,0,i>120?3:2,false,false,false,true};
        storage.push_back(m);m.form=3;storage.push_back(m);
    }
    Mega invalid=storage.front();invalid.id=126;invalid.active=true;storage.push_back(invalid);
    invalid.active=false;invalid.before=false;storage.push_back(invalid);
    invalid.before=true;invalid.cost=-1;storage.push_back(invalid);
    MegaBatch normal,all;
    normal.prepare(storage,false,1000);all.prepare(storage,true,1000);
    assert(normal.ids.size()==120&&normal.take()==120);
    assert(all.ids.size()==125);
    uint64_t now=1000;
    for (int i=125;i>=1;--i) {
        assert(!all.stalled(now)&&all.take()==uint64_t(i));
        now+=2200;
        if(i==101)all.skip(now);
        else all.result(i!=110,now);
    }
    assert(now>180000&&all.take()==0&&all.done==123&&all.failed==1&&all.skipped==1);
    assert(!all.stalled(now+179999)&&all.stalled(now+180000));
    // The first form now costs energy. Recheck the other before spending anything.
    auto form=storage.front();form.level=2;
    auto other=form;other.form=3;form.cost=100;
    assert(pick_mega({form,other},true)==1);
    other.cooldown=true;assert(pick_mega({form,other},true)==-1);

    assert(distance_m(0, 0, 0, 0) == 0);
    const double d = distance_m(35.0, 139.0, 35.001, 139.0);
    assert(d > 110 && d < 112);

    // NPC training party selection: 3 distinct healthy, non-egg, non-bad, non-deployed, non-Ditto/Shedinja.
    {
        using namespace pgr_npc_training;
        std::vector<PokemonSlot> bag = {
            {0, 25, 100, false, false, false},    // invalid id
            {1, 132, 100, false, false, false},   // Ditto
            {2, 292, 10, false, false, false},    // Shedinja
            {3, 25, 0, false, false, false},      // fainted
            {4, 25, 100, true, false, false},     // egg
            {5, 25, 100, false, true, false},     // bad
            {6, 25, 100, false, false, true},     // deployed (gym or station)
            {10, 150, 180, false, false, false},  // eligible
            {11, 248, 200, false, false, false},  // eligible (buddy)
            {11, 248, 200, false, false, false},  // duplicate id
            {12, 384, 190, false, false, false},  // eligible
            {13, 445, 210, false, false, false},  // eligible
        };
        assert((select_party(bag, 11, true) == std::vector<uint64_t>{11, 10, 12}));
        assert((select_party(bag, 11, false) == std::vector<uint64_t>{11, 10, 12}));
        // Ineligible buddy (fainted / Ditto / deployed / missing): require_buddy rejects, optional falls back.
        assert(select_party(bag, 3, true).empty());
        assert(select_party(bag, 1, true).empty());
        assert(select_party(bag, 6, true).empty());
        assert(select_party(bag, 999, true).empty());
        assert((select_party(bag, 3, false) == std::vector<uint64_t>{10, 11, 12}));
        assert((select_party(bag, 0, false) == std::vector<uint64_t>{10, 11, 12}));
        // Fewer than 3 distinct eligible Pokemon: always rejected.
        std::vector<PokemonSlot> tiny = {{10, 150, 180, false, false, false}, {11, 248, 200, false, false, false}, {11, 248, 200, false, false, false}};
        assert(select_party(tiny, 11, true).empty());
        assert(select_party(tiny, 11, false).empty());
        // Reward naming & aggregation.
        assert(friendly_item_name("Gen4EvolutionStone") == "Sinnoh Stone");
        assert(friendly_item_name("Gen4 Evolution Stone") == "Sinnoh Stone");
        assert(friendly_item_name("MoveRerollFastAttack") == "Fast TM");
        assert(friendly_item_name("Move Reroll Special Attack") == "Charged TM");
        assert(friendly_item_name("XlRareCandy") == "Rare Candy XL");
        assert(friendly_item_name("Rare Candy") == "Rare Candy");
        assert(format_rewards({}).empty());
        assert(format_rewards({{"Stardust", 0}, {"", 5}}).empty());
        assert(format_rewards({{"Stardust", 500}}) == "500 Stardust");
        assert(format_rewards({{"Stardust", 500}, {"Sinnoh Stone", 1}, {"Stardust", 250}}) == "750 Stardust, 1 Sinnoh Stone");
    }
    std::puts("PASS EZ Button Dailies policy: command parse, free box rule, hearts, Mega choice, distance, NPC training party");
    return 0;
}
