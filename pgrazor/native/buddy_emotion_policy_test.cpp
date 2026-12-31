#include "buddy_emotion_policy.h"
#include <cassert>
#include <cstring>
#include <iostream>

using namespace pgr_buddy_ep;

int main() {
    Settings s;
    assert(!s.enabled && s.berry == 703 && s.reserve == 50 && !s.gifts && !s.battle);
    assert(s.berries[0] == 703 && s.berries[1] == 701 && s.berries[2] == 705 &&
           s.berries[3] == 0 && s.berries[4] == 0);
    for (const char* good : {"1;1;703;50;0", "1;0;0;0;1", "1;1;701;1000;1", "1;1;705;1;0"})
    {
        assert(parse(good, std::strlen(good), s));
        assert(s.berries[0] == s.berry);
        for (size_t i = 1; i < 5; ++i) assert(s.berries[i] == 0);
        const int legacy_counts[5] = {1001, 1001, 1001, 1001, 1001};
        assert(select_berry(s, legacy_counts) == s.berry);
    }
    const char* ordered = "2;1;708;703;701;706;705;50;1";
    assert(parse(ordered, std::strlen(ordered), s));
    assert(s.enabled && s.berry == 708 && s.reserve == 50 && s.gifts);
    int counts[5] = {100, 100, 100, 100, 100};
    assert(select_berry(s, counts) == 708);
    counts[0] = 50;
    assert(select_berry(s, counts) == 703);
    counts[1] = 49;
    assert(select_berry(s, counts) == 701);
    counts[2] = 0;
    assert(select_berry(s, counts) == 706);
    counts[3] = 50;
    assert(select_berry(s, counts) == 705);
    counts[4] = 50;
    assert(select_berry(s, counts) == 0);
    const char* empty = "2;1;0;0;0;0;0;0;1";
    assert(parse(empty, std::strlen(empty), s));
    const int full_counts[5] = {100, 100, 100, 100, 100};
    assert(s.berry == 0 && select_berry(s, full_counts) == 0);
    const char* partial = "2;0;706;708;0;0;0;1000;0";
    assert(parse(partial, std::strlen(partial), s));
    assert(!s.enabled && s.berry == 706 && s.berries[1] == 708 && s.reserve == 1000 && !s.gifts && !s.battle);
    const char* v3_on = "3;1;703;701;705;0;0;50;0;1";
    assert(parse(v3_on, std::strlen(v3_on), s));
    assert(s.enabled && s.berry == 703 && s.reserve == 50 && !s.gifts && s.battle);
    const char* v3_off = "3;1;703;0;0;0;0;25;1;0";
    assert(parse(v3_off, std::strlen(v3_off), s));
    assert(s.enabled && s.berry == 703 && s.reserve == 25 && s.gifts && !s.battle);
    s = Settings{true, 703, 50, true};
    for (const char* bad : {"", "1;;703;50;0", "1;1;703;50;0;", "1;1;703;50;0x",
         "2;1;703;50;0", "01;1;703;50;0", "1;2;703;50;0", "1;1;703;50;2", "1;1;704;50;0",
         "1;1;703;-1;0", "1;1;703;1001;0", "1;1;703;18446744073709551616;0",
         "1;1;703; 50;0", "1;1;703;+50;0", "1;1;703;50",
         "1;1;706;50;0", "1;1;708;50;0", "2;1;703;703;0;0;0;50;0",
         "2;1;703;0;701;0;0;50;0", "2;1;0;701;0;0;0;50;0",
         "2;1;709;0;0;0;0;50;0", "2;1;704;0;0;0;0;50;0",
         "3;1;703;701;705;0;0;50;0", "3;1;703;701;705;0;0;50;0;2",
         "3;1;703;701;705;0;0;50;0;1;", "4;1;703;701;705;0;0;50;0;1",
         "02;1;703;701;705;0;0;50;0",
         "2;2;703;701;705;0;0;50;0", "2;1;703;701;705;0;0;1001;0",
         "2;1;703;701;705;0;0;50;2", "2;1;703;701;705;0;0;50;0;",
         "2;1;703;701;705;0;0;50", "2;1;703;701;705;0;0;-1;0"}) {
        assert(!parse(bad, std::strlen(bad), s));
        assert(s.enabled && s.berry == 703 && s.reserve == 50 && s.gifts && !s.battle);
        assert(s.berries[0] == 703 && s.berries[1] == 701 && s.berries[2] == 705 &&
               s.berries[3] == 0 && s.berries[4] == 0);
    }
    assert(!parse(nullptr, 10, s));
    std::string long_config(65, '0');
    assert(!parse(long_config.data(), long_config.size(), s));
    constexpr uint64_t minute = 60000;
    const uint64_t now = 100 * minute;
    History h;
    s.gifts = false;
    assert(choose(s, h, now, true, 100, true) == Snapshot);
    mark_attempt(h, Snapshot, now);
    assert(h.interaction == 0);
    assert(choose(s, h, now, true, 100, true) == Pet);
    mark_attempt(h, Pet, now);
    assert(choose(s, h, now, true, 50, false) == None);
    assert(choose(s, h, now, true, 51, false) == Feed);
    assert(choose(s, h, now, false, 51, false) == None);
    s.berry = 0;
    assert(choose(s, h, now, true, 51, false) == None);
    s.berry = 703;
    mark_attempt(h, Feed, now);
    assert(choose(s, h, now + 30 * minute - 1, true, 100, false) == None);
    // Optional background buddy battle: off by default, requires eligible party on map, 30-min cooldown.
    assert(choose(s, h, now, false, 100, false, true) == None);
    s.battle = true;
    assert(choose(s, h, now, false, 100, false, false) == None);
    assert(choose(s, h, now, false, 100, false, true) == Battle);
    mark_attempt(h, Battle, now);
    assert(choose(s, h, now + 30 * minute - 1, false, 100, false, true) == None);
    assert(choose(s, h, now + 30 * minute, false, 100, false, true) == Snapshot);
    s.battle = false;
    assert(choose(s, h, now + 30 * minute, true, 100, false) == Snapshot);
    s.gifts = true;
    assert(choose(s, h, now, true, 100, true) == Gift);
    mark_attempt(h, Gift, now);
    assert(choose(s, h, now + 30 * minute - 1, true, 100, true) == None);
    assert(choose(s, h, now + 30 * minute, true, 100, true) == Gift);
    s.enabled = false;
    assert(choose(s, History{}, now, true, 100, true) == None);
    s.enabled = true;
    mark_success(h, now);
    assert(choose(s, h, now + 20 * minute - 1, true, 100, false) == None);
    assert(choose(s, h, now + 20 * minute, true, 100, false) == Pet);
    mark_attempt(h, Pet, now + 20 * minute);
    assert(choose(s, h, now + 20 * minute, true, 100, false) == Snapshot);
    mark_attempt(h, Snapshot, now + 20 * minute);
    assert(choose(s, h, now + 20 * minute, true, 100, false) == None);
    for (auto& time : h.action) time = now + 1;
    h.interaction = now + 1;
    assert(choose(s, h, now, true, 100, true) == None);
    mark_attempt(h, None, 1);
    assert(h.action[0] == now + 1);
    // Three single hearts are complete normally, but leave three more while excited.
    {
        const int32_t singles[]{1,1,1}, doubles[]{2,2,2}, mixed[]{0,1,2}, unknown[]{0,3,1};
        assert(open_treat_hearts(singles,3,false)==0);
        assert(open_treat_hearts(singles,3,true)==3);
        assert(open_treat_hearts(doubles,3,true)==0);
        assert(open_treat_hearts(doubles,3,false)==0);
        assert(open_treat_hearts(mixed,3,true)==3 && open_treat_hearts(mixed,3,false)==1);
        assert(open_treat_hearts(unknown,3,true)==-1 && open_treat_hearts(singles,0,true)==-1);
        assert(open_treat_hearts(nullptr,3,true)==-1 && open_treat_hearts(singles,17,true)==-1);
        Settings f{true,703,50,false};
        History h{42};h.action[Snapshot]=h.action[Pet]=now;
        auto read=[&](bool excited,float fill){return appetite(false,5400,fill,open_treat_hearts(singles,3,excited));};
        assert(read(false,0.5f).state==Appetite::HeartsFull);
        const auto active=read(true,0.5f);
        assert(active.state==Appetite::Ready && active.open==3);
        assert(!check_feed(f,h,active,now,50).budget);
        assert(!check_feed(f,h,read(true,5.f/6.f),now,51).budget);
        assert(!check_feed(f,h,appetite(true,5400,0.5f,3),now,51).budget);
        auto plan=check_feed(f,h,active,now,51);
        assert(plan.budget==3 && choose(f,h,now,plan.budget>0,51,false)==Feed);
        reserve_feed(h,active,plan.budget);
        mark_attempt(h,Feed,now);
        History saved{};
        assert(parse_history(encode(h),saved) && saved.feeding.open==3);
        assert(!check_feed(f,saved,active,now+5000,51).budget);
        assert(check_feed(f,saved,read(true,0.8f),now+5000,51).budget==2);
        assert(!check_feed(f,saved,read(false,0.8f),now+5000,51).budget && !saved.feeding.remaining);
        const int32_t gained[]{2,1,1};
        auto after=appetite(false,7200,0.6f,open_treat_hearts(gained,3,true));
        assert(!check_feed(f,h,after,now+5000,51).budget && !h.feeding.remaining);
        assert(appetite(false,5400,0.5f,open_treat_hearts(doubles,3,true)).state==Appetite::HeartsFull);
    }
    // A new top-up needs two missing bars, an open treat heart and no game cooldown.
    {
        assert(appetite(false, 1, 2.f / 3.f, 1).state == Appetite::Ready);
        assert(appetite(false, 1, 0.667f, 1).state == Appetite::WaitForBars);
        assert(appetite(false, 1, 0, 1).state == Appetite::Unknown);
        assert(game_wait_seconds(3700000, 100000) == 3600);
        assert(game_wait_seconds(100001, 100000) == 1);
        assert(game_wait_seconds(100000, 100000) == 0);
        assert(game_wait_seconds(100000, 0) == 0);
        assert(game_wait_seconds(std::numeric_limits<int64_t>::max(), 1) == 0);
        assert(appetite(false, 1, 0.5f, 0).state == Appetite::HeartsFull);
        assert(appetite(true, 1, 0.4f, 1).state == Appetite::Cooldown);
        assert(appetite(true, 0, 0, 0).state == Appetite::Cooldown);
        assert(appetite(false, 0, 1, 0).state == Appetite::Full);
        assert(appetite(false, 0, 0.5f, -1).state == Appetite::Ready);
        assert(appetite(false, 1, 0.5f, -1).state == Appetite::Unknown);
        assert(appetite(false, 1, 0.5f, 17).state == Appetite::Unknown);
        for (float bad : {-0.01f, 1.01f, std::numeric_limits<float>::quiet_NaN(),
                          std::numeric_limits<float>::infinity()})
            assert(appetite(false, 1, bad, 1).state == Appetite::Unknown);
        assert(appetite(false, std::numeric_limits<float>::quiet_NaN(), 0.5f, 1).state == Appetite::Unknown);
    }
    {
        Settings f{true, 703, 50, false};
        History cycle{};
        cycle.buddy = 42;
        cycle.action[Snapshot] = cycle.action[Pet] = now;
        auto empty = appetite(false, 0, 0, 0);
        auto third = appetite(false, 0, 1.f / 3.f, 0);
        auto two_thirds = appetite(false, 0, 2.f / 3.f, 0);
        assert(!check_feed(f, cycle, empty, now, 50).budget);
        auto first = check_feed(f, cycle, empty, now, 51);
        assert(first.budget == 3 && !first.retry_seconds);
        reserve_feed(cycle, empty, first.budget);
        mark_attempt(cycle, Feed, now);
        assert(cycle.feeding.remaining == 2 && cycle.feeding.minimum == 1);
        // A restart before the reply cannot resend a berry on unchanged data.
        History saved{};
        assert(parse_history(encode(cycle), saved));
        assert(check_feed(f, saved, empty, now, 100).retry_seconds == 1800);
        assert(check_feed(f, saved, empty, now + 2531, 100).retry_seconds == 1798);
        assert(check_feed(f, saved, empty, now + 1534000, 100).retry_seconds == 266);
        assert(check_feed(f, saved, empty, now + kActionCooldownMs - 1, 100).retry_seconds == 1);
        assert(!check_feed(f, saved, {}, now + 5000, 100).budget && saved.feeding.remaining == 2);
        assert(!check_feed(f, saved, third, now + 5000, 50).budget && saved.feeding.remaining == 2);
        assert(!check_feed(f, saved, third, now + 5000, 0).budget && saved.feeding.remaining == 2);
        assert(choose(f, saved, now + 5000, true, 100, false) == None);
        auto second = check_feed(f, saved, third, now + 5000, 100);
        assert(second.budget == 2 && !second.retry_seconds);
        reserve_feed(saved, third, second.budget);
        mark_attempt(saved, Feed, now + 5000);
        assert(parse_history(encode(saved), saved));
        assert(!check_feed(f, saved, third, now + 10000, 100).budget);
        auto last = check_feed(f, saved, two_thirds, now + 10000, 100);
        assert(last.budget == 1);
        reserve_feed(saved, two_thirds, last.budget);
        mark_attempt(saved, Feed, now + 10000);
        assert(parse_history(encode(saved), saved) && saved.feeding.remaining == 0);
        assert(!check_feed(f, saved, two_thirds, now + 15000, 100).budget);
        assert(check_feed(f, cycle, third, now + kActionCooldownMs, 100).budget == 3);
        assert(!cycle.feeding.remaining);
        for (bool enabled : {false, true}) {
            auto off = f;
            off.enabled = enabled;
            if (enabled) off.berry = 0;
            cycle.feeding = {2, 1, 0};
            assert(!check_feed(off, cycle, third, now + 5000, 100).budget && !cycle.feeding.remaining);
        }
    }
    {
        Settings f{true, 703, 50, false};
        History h{42};
        auto active = appetite(false, 3600, 0.2f, 2);
        assert(check_feed(f, h, active, now, 51).budget == 3);
        reserve_feed(h, active, 3);
        mark_attempt(h, Feed, now);
        History saved{};
        assert(parse_history(encode(h), saved) && saved.feeding.open == 2);
        assert(check_feed(f, saved, appetite(false, 7200, 0.5f, 2), now + 5000, 51).budget == 2);
        auto one_bar = appetite(false, 9000, 5.f / 6.f, 2);
        History fresh{};
        assert(!check_feed(f, fresh, one_bar, now + 5000, 51).budget);
        assert(check_feed(f, saved, one_bar, now + 5000, 51).budget == 2);
        for (auto stop : {appetite(false, 7200, 0.5f, 1), appetite(false, 7200, 0.5f, 0),
                          appetite(false, 0, 0.5f, 0), appetite(false, 9000, 0.9f, 1),
                          appetite(true, 7200, 0.5f, 2), appetite(false, 7200, 1, 2)}) {
            saved = h;
            assert(!check_feed(f, saved, stop, now + 5000, 100).budget && !saved.feeding.remaining);
        }
        saved = h;
        assert(!check_feed(f, saved, active, now - 1, 100).budget && !saved.feeding.remaining);
        saved = h;
        saved.feeding.open = 0;
        assert(!check_feed(f, saved, appetite(false, 7200, 0.5f, 2), now + 1, 100).budget);
        assert(!saved.feeding.remaining);
    }
    // Battle burst: 3 battles to fill open battle hearts (capped at 3), 1 for EP when full.
    {
        assert(battle_burst_count(3, false) == 3);
        assert(battle_burst_count(6, false) == 3);
        assert(battle_burst_count(2, false) == 2);
        assert(battle_burst_count(1, false) == 1);
        assert(battle_burst_count(0, true) == 1);
        assert(battle_burst_count(-1, true) == 3);
        assert(battle_burst_count(-1, false) == 1);
        Settings b = Settings{true, 703, 50, false};
        b.battle = true;
        int burst = 3;
        assert(resume_battle_burst(b, burst, true, true) && burst == 3);
        --burst;
        assert(resume_battle_burst(b, burst, true, true) && burst == 2);
        assert(!resume_battle_burst(b, burst, true, false) && burst == 0);  // all hearts filled
        burst = 2;
        assert(!resume_battle_burst(b, burst, false, true) && burst == 0);  // buddy off map / ineligible
        burst = 2;
        b.battle = false;
        assert(!resume_battle_burst(b, burst, true, true) && burst == 0);   // battle toggle turned off
        burst = 2;
        b.battle = true;
        b.enabled = false;
        assert(!resume_battle_burst(b, burst, true, true) && burst == 0);   // engine disabled
    }
    const uint64_t max = std::numeric_limits<uint64_t>::max();
    History largest{max, {max, max, max, max, max}, max}, restored;
    assert(parse_history(encode(largest), restored));
    assert(encode(restored) == encode(largest));
    for (const std::string bad : {"", "1;2;3;4;5", "1;2;3;4;5;6;", "1;2;3;4;5;6x",
         "1;2;3;4;5;-6", "1;2;3;4;5;18446744073709551616", "1;;3;4;5;6",
         "1;2;3;4;5;6;7;8", "1;2;3;4;5;6;7;", "1;2;3;4;5;6;7;1;2",
         "0;2;3;4;5;6;7;1;2;0", "1;2;3;0;5;6;7;1;2;0", "1;2;3;4;5;6;7;0;2;0",
         "1;2;3;4;5;6;7;3;2;0", "1;2;3;4;5;6;7;1;0;0", "1;2;3;4;5;6;7;1;1000;0",
         "1;2;3;4;5;6;7;1;2;17", "1;2;3;4;5;6;7;1;2;18446744073709551616"}) {
        assert(!parse_history(bad, restored));
        assert(encode(restored) == encode(largest));
    }
    assert(!parse_history(std::string(257, '0'), restored));
    // Backward compatibility: 6-field saved history loads with Battle timestamp = 0.
    assert(parse_history("42;1;2;3;4;5", restored));
    assert(restored.buddy == 42 && restored.action[Snapshot] == 1 && restored.action[Gift] == 4 &&
           restored.interaction == 5 && restored.action[Battle] == 0);
    assert(parse_history("0;0;0;0;0;0", restored));
    assert(parse_history("0;0;0;0;0;0;0", restored));
    std::cout << "buddy emotion policy tests passed\n";
}
