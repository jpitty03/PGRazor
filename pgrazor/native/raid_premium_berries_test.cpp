// Drive the real held-throw controller with the existing fake inventory.
// Only the raid classification is substituted here. The Auto Throw fixture
// checks the live interaction, owner, species and ball identity separately.
#include "auto_throw.h"
#include <cassert>
#include <initializer_list>
#define PGR_BERRY_DIRECT_TEST 1
#define main unused_berry_suite
#include "encounter_berries_test.cpp"
#undef main

static bool qualifying;
static bool pinap_qualifying;
bool pgr_manual_raid_premium(void* interaction, void* ball, void* state, int item) {
    assert(interaction && ball && !state && (item==1 || item==5));
    return qualifying;
}
bool pgr_manual_pinap_target(void* interaction, void* ball, void* state, int item) {
    assert(interaction && ball && !state && (item==1 || item==5));
    return pinap_qualifying;
}

int main() {
    const uint64_t tid = gettid();
    g_api = static_cast<const pgr_berry_api_v1*>(pgrazor_encounter_berries_api(1));
    auto cfg = make_config();
    assert(g_api && g_api->install(&cfg)==PGR_BERRY_OK);
    g_api->tick(tid,0);
    Obj bag{&c_bag}, ball{&c_pokeball};
    Ui ui{&c_ui,7};
    Scope scope{&c_scope,&bag,&ui};
    const int32_t ids[]={705,703,701};
    const int32_t raid_only=PGR_BERRY_RAID_ONLY;
    g_ball_type=5;
    auto check=[&](bool empty,bool raid,bool eligible_at_feed,int golden,int razz,int expected) {
        qualifying=raid;
        g_stock[706]=golden;g_stock[701]=razz;g_stock[705]=g_stock[0]=1;
        g_api->observe_enter(&scope,tid);
        if(empty)arm(&raid_only,1,tid);
        else arm(ids,3,tid);
        const int before=g_direct_calls;
        if(empty)assert(g_api->submit(&ball,1,0,nullptr,tid)==PGR_BERRY_PASS);
        assert(g_api->submit(&ball,5,0,nullptr,tid)==PGR_BERRY_HOLD);
        qualifying=eligible_at_feed;
        g_api->tick(tid,0);
        if(expected)assert(g_direct_calls==before+1&&g_cb_pool.berry==expected);
        else {
            assert(g_direct_calls==before);
            pgr_berry_resume_v1 resume{};
            const uint64_t ticket=g_api->begin_resume(tid,&resume);
            assert(ticket&&resume.ball==&ball&&resume.first==5);
            assert(g_api->finish_resume(ticket,tid)==PGR_BERRY_OK);
            assert(!g_api->begin_resume(tid,&resume));
        }
        g_api->observe_exit(&scope,tid);
        // The live host drains events each tick. Keep cases independent of the FIFO limit.
        pgr_berry_event_v1 event{};
        while(g_api->next_event(&event)>0){}
    };
    // The same sequence applies with no selection and with Pinap ranked first.
    for(bool empty : {false,true}){
        check(empty,true,true,1,1,706);
        check(empty,true,true,0,1,701);
        check(empty,true,true,0,0,0);
    }
    check(false,false,false,1,1,705);
    check(true,true,false,1,1,0);
    // Pinap targets: research rewards (standard ball) and shiny rare raids.
    // Pinap wins over the saved priority and over premium Golden Razz.
    auto check_pinap=[&](bool empty,int ball_type,bool premium_at_submit,bool pinap_at_submit,
                        bool pinap_at_feed,int silver,int pinap,int golden,int razz,int expected) {
        qualifying=premium_at_submit; pinap_qualifying=pinap_at_submit;
        g_ball_type=ball_type;
        g_stock[708]=silver; g_stock[705]=pinap; g_stock[706]=golden; g_stock[701]=razz;
        g_api->observe_enter(&scope,tid);
        if(empty) arm(&raid_only,1,tid); else arm(ids,3,tid);
        const int before=g_direct_calls;
        int rc=g_api->submit(&ball,ball_type,0,nullptr,tid);
        assert(rc==(empty && !pinap_at_submit && ball_type<=4 ? PGR_BERRY_PASS : PGR_BERRY_HOLD));
        if(empty && !pinap_at_submit && ball_type<=4) { g_api->observe_exit(&scope,tid); return; }
        qualifying=premium_at_submit; pinap_qualifying=pinap_at_feed;
        g_api->tick(tid,0);
        if(expected) assert(g_direct_calls==before+1&&g_cb_pool.berry==expected);
        else {
            assert(g_direct_calls==before);
            pgr_berry_resume_v1 resume{};
            const uint64_t ticket=g_api->begin_resume(tid,&resume);
            assert(ticket&&resume.ball==&ball&&resume.first==(uint64_t)ball_type);
            assert(g_api->finish_resume(ticket,tid)==PGR_BERRY_OK);
            assert(!g_api->begin_resume(tid,&resume));
        }
        g_api->observe_exit(&scope,tid);
        pgr_berry_event_v1 event{};
        while(g_api->next_event(&event)>0){}
    };
    check_pinap(true,1,false,true,true,1,1,1,1,708);   // research reward, empty priority
    check_pinap(true,1,false,true,true,0,1,1,1,705);   // Silver Pinap exhausted
    check_pinap(true,1,false,true,true,0,0,1,1,0);     // both exhausted: resume, no feed
    check_pinap(true,1,false,true,false,1,1,1,1,0);    // encounter changed before feed
    check_pinap(false,1,false,true,true,1,1,1,1,708);  // saved priority overridden
    check_pinap(false,5,true,true,true,1,1,1,1,708);   // shiny rare raid beats Golden Razz
    check_pinap(false,5,true,false,false,1,1,1,1,706);  // premium fallback when not Pinap
    check_pinap(true,1,false,false,false,1,1,1,1,0);   // non-target standard ball passes through
    g_api->observe_enter(&scope,tid);
    arm(&raid_only,1,tid);
    assert(g_api->submit(&ball,5,0,nullptr,tid)==PGR_BERRY_PASS);
    qualifying=true;
    g_api->update(nullptr,0,0,tid);
    assert(g_api->submit(&ball,5,0,nullptr,tid)==PGR_BERRY_PASS);
    g_api->observe_exit(&scope,tid);
    assert(g_live_roots==0);
    std::puts("PASS premium raid berries, Golden Razz then Razz, empty stock resume, normal preference, encounter change and disarm");
}
