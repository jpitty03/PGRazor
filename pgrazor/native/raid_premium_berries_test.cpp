// Drive the real held-throw controller with the existing fake inventory.
// Only the raid classification is substituted here. The Auto Throw fixture
// checks the live interaction, owner, species and ball identity separately.
#include "auto_throw.h"
#include <cassert>
#define PGR_BERRY_DIRECT_TEST 1
#define main unused_berry_suite
#include "encounter_berries_test.cpp"
#undef main

static bool qualifying;
bool pgr_manual_raid_premium(void* interaction, void* ball, void* state, int item) {
    assert(interaction && ball && !state && item==5);
    return qualifying;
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
