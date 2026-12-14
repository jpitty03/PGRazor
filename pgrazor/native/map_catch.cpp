// Map taps: Catch on map (map_auto_throw_controller.inc + map_auto_throw_game.inc) and Block non-shiny
// (shiny_gate.inc) and Area catch (area_catch.inc), all on the one MapPokemon.OnTap hook. Unity owner thread only; encounter_host.cpp
// ticks it every frame through map_auto_throw.h. The il2cpp helpers and the capture/berry primitives
// are the same .inc files auto_raid.cpp uses, each file with its own copy and its own boot binding.
#include "map_auto_throw.h"
#include "scene_cache.h"
#include "vgp_controller.h"
extern int pgrazor_hook(void*,void*,void**);
#include "catch_chance.h"
#include "safari_ball_policy.h"
#include "game_bindings.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "shared_metadata.h"
#include "throws.h"
#include "vgp_results.h"
#include "vgp_marker.h"
#include "vgp_aux.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <deque>
#include <dlfcn.h>
#include <list>
#include <map>
#include <set>
#include <string>
#include <time.h>
#include <unistd.h>
#include <vector>

// encounter_host.cpp: the shared caught-Pokemon transfer hand-off (adopts all four handles on 1).
extern "C" int pgr_research_transfer_caught(uint64_t,uint64_t,uint64_t,uint64_t,uint64_t,uint64_t,int);
// auto_raid.cpp: the live map's catch record, and whether one of its ticks is running (its own taps
// go straight to the game). Weak: a build without auto_raid.cpp records nothing and never waits.
extern "C" void pgr_catch_record(void* response,void* target,const char* kind) __attribute__((weak));
extern "C" bool pgr_auto_raid_busy() __attribute__((weak));

namespace {

using namespace pgr_shared_meta;

#include "managed_helpers.inc"
#include "catch_helpers.inc"

// The same request timeout as Auto-Raid's catches. After a break-free the Pokemon stands on the map for the
// throw cadence, then the next ball follows.
constexpr int64_t kPromiseTimeoutMs=15000,kThrowCadenceMs=350;

uint64_t owner = 0;
bool busy = false;
bool boot_ready = false;

void live_catch_record(void* response,void* target,const char* kind=nullptr){
    if(pgr_catch_record)pgr_catch_record(response,target,kind);
}

#include "map_auto_throw_controller.inc"
void area_queue(void* tapped);  // area_catch.inc
#include "map_auto_throw_game.inc"
#include "shiny_gate.inc"
#include "area_catch.inc"

}  // namespace

// auto_raid.cpp: Auto throw's Rocket and Max catches use the same transfer hand-off as map catches.
extern "C" int pgr_map_catch_transfer(void* response,uint64_t tid){
    if(!boot_ready||owner!=uint64_t(gettid()))return 0;
    try{return map_real_transfer(response,tid);}catch(const Failure&){return -1;}catch(...){return -1;}
}

void pgr_map_auto_throw_tick(uint64_t tid,const PgrSharedMetadataOutput* metadata,bool blocked,bool window) {
    if(!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid)||busy)return;
    owner=tid;md=metadata;map_gate=!blocked;
    // A running map catch pauses the automation's own tick, so its window is not reported then: keep the
    // window the catch started in until the catch ends.
    if(!map_tap_active())map_window=window&&!blocked;
    struct Guard{Guard(){busy=true;}~Guard(){busy=false;}} guard;
    try{
        if(!boot_ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);if(!api||api->snapshot(&boot)!=0)return;boot_ready=true;}
        {const auto p=map_permission();if(map_mode_on(p)||gate_on(p))map_install_hook();}
        if(map_hook_ready)try{shiny_gate_tick(tid,blocked);}catch(const Failure& f){gate_event("failed",f.where);}
        map_ghost_tick();
        if(map_hook_ready)area_tick(tid);else area_taps.clear();
        step_map_auto_throw(tid,blocked||!map_command_free(),map_vgp_busy());
    }catch(const Failure& f){map_block_all(f.where);}catch(...){map_block_all("Unexpected native failure; not retried");}
}
bool pgr_map_auto_throw_active(){return map_tap_active();}
// map_tap.cpp: ground taps between two quick catches are misses, not a place to walk to.
extern "C" bool pgr_map_catch_stray(){return owner==uint64_t(gettid())&&map_stray_tap(clock_ms());}
// The marker shows the longest-running catch, and only once it takes a while: most end before it would show.
void* pgr_map_auto_throw_target(){
    if(owner!=uint64_t(gettid()))return nullptr;
    for(const auto& s:map_taps)
        if(!s.ended&&s.phase!=MapTapTransfer&&s.phase!=MapTapWaiting&&clock_ms()-s.tap_ms>=1500)return s.target.get();
    return nullptr;
}
void pgr_map_auto_throw_stop(){
    if(owner!=uint64_t(gettid()))return;
    map_gate=false;gate_live=false;gate_checks.clear();gate_marks.clear();area_taps.clear();map_block_all("Runtime stopped; no retry");
    if(!busy)map_prune();
}
