// Map taps: Catch on map (map_auto_throw_controller.inc + map_auto_throw_game.inc) and Block non-shiny
// (shiny_gate.inc) and Area catch (area_catch.inc), all on the one MapPokemon.OnTap hook. Unity owner thread only; encounter_host.cpp
// ticks it every frame through map_auto_throw.h. The il2cpp helpers and the capture/berry primitives
// are the same .inc files auto_raid.cpp uses, each file with its own copy and its own boot binding.
#include "map_auto_throw.h"
#include "rewards.h"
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
#include <unordered_map>
#include <unistd.h>
#include <vector>

// encounter_host.cpp: the shared caught-Pokemon transfer hand-off (adopts all four handles on 1).
extern "C" int pgr_research_transfer_caught(uint64_t,uint64_t,uint64_t,uint64_t,uint64_t,uint64_t,int);
// auto_raid.cpp: the live map's catch record, and whether one of its ticks is running (its own taps
// go straight to the game). Weak: a build without auto_raid.cpp records nothing and never waits.
extern "C" void pgr_catch_record(void* response,void* target,const char* kind) __attribute__((weak));
extern "C" bool pgr_auto_raid_busy() __attribute__((weak));
// radius_spin.cpp: takes a player's PokéStop tap for Area spin (true: spun there, not opened). Weak: not in every build.
extern "C" bool pgr_radius_spin_tap(void* stop) __attribute__((weak));
extern "C" bool pgr_radius_spin_wants_hook() __attribute__((weak));  // Quick spin alone needs the hook too
// jni_core.cpp: how long the finger behind the reported tap was held (-1 unknown). Weak: absent in host fixtures.
extern "C" int64_t pgr_touch_held_ms() __attribute__((weak));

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

void catch_reward(void* response,void* target);  // below: needs map_event
extern "C" void pgr_aod_pokemon_details(uint64_t,void*);

#include "map_auto_throw_controller.inc"

// Show rewards: what the catches on the map gave (the game's caught screen, which shows it, never opens). Each catch
// shows the game's own reward toasts; any catch whose toasts failed goes in one pop-up per run of catches, sent once
// none is still catching (RewardToast in Java).
PgrRewards catch_rewards;
// The sum of one of the score lists (one entry per activity: the catch, a throw bonus, a new Pokédex entry...);
// each entry is also written to parts ("+100+50") for the log.
int reward_sum(void* scores,const char* name,std::string* parts=nullptr){
    void* list=read_field_val<void*>(scores,find_field_by_name_checked(obj_klass(scores),name));
    if(!list)return 0;
    const int n=unbox_val<int32_t>(call_obj(list,"get_Count"));int sum=0;
    for(int i=0;i<n&&i<32;i++){
        void* args[]={&i};const int v=unbox_val<int32_t>(call_obj(list,"get_Item",1,args));
        if(parts)*parts+=(i?"+":"")+std::to_string(v);
        if(v>0&&v<1000000)sum+=v;
    }
    return sum;
}
// A method by name, parameter count and one parameter's type name (for overloads that share a count).
void* method_with_param(void* k,const char* name,uint32_t argc,uint32_t index,const std::string& type){
    auto methods=fn<void*(*)(void*,void**)>(exp_sym("class_get_methods"));auto name_of=fn<const char*(*)(void*)>(exp_sym("method_get_name"));
    auto count=fn<uint32_t(*)(void*)>(exp_sym("method_get_param_count"));auto param=fn<void*(*)(void*,uint32_t)>(exp_sym("method_get_param"));
    void* iter=nullptr;
    for(int i=0;i<4096;++i){void* m=methods(k,&iter);if(!m)break;
        if(std::strcmp(name_of(m),name)==0&&count(m)==argc&&type_name_of(param(m,index))==type)return m;}
    throw Failure{std::string(name)+"("+type+") unavailable"};
}
// The game's reward toasts on the right of the map, as GO Plus catches get: the catch's Stardust, Candy, XL Candy
// and XP as a LootProto, made into toast data by AwardItemBubbleService.GatherBubbleData and shown by ToastItems.
int catch_toasts(int species,int dust,int candy,int xl,int xp){
    Root svc=resolve_di_service("Niantic.Holoholo.UI","IAwardItemBubbleService");require(bool(svc),"bubble service");
    void* k=obj_klass(svc.get());
    auto param=fn<void*(*)(void*,uint32_t)>(exp_sym("method_get_param"));auto from_type=fn<void*(*)(void*)>(boot.meta.class_from_type);
    auto object_new=fn<void*(*)(void*)>(boot.runtime.object_new);
    void* gather=method_with_param(k,"GatherBubbleData",3,1,"Holoholo.Rpc.LootProto");
    void* toast=require_method(k,"ToastItems",1);
    void* item_k=resolve_class("Holoholo.Rpc","LootItemProto");
    void* count_field=find_field_by_name_checked(item_k,"Count","System.Int32");
    Root loot(object_new(resolve_class("Holoholo.Rpc","LootProto")));require(bool(loot),"loot");call_obj(loot.get(),".ctor");
    Root items(read_field_val<void*>(loot.get(),find_field_by_name_checked(obj_klass(loot.get()),"LootItem")));require(bool(items),"loot items");  // a field, not a property
    void* add=method_with_param(obj_klass(items.get()),"Add",1,0,"Holoholo.Rpc.LootItemProto");
    auto put=[&](const char* setter,void* value,int n){
        if(n<=0)return;
        Root it(object_new(item_k));require(bool(it),"loot item");call_obj(it.get(),".ctor");
        void* a[]={value};call_obj(it.get(),setter,1,a);
        fn<void(*)(void*,void*,void*)>(boot.runtime.field_set_value)(it.get(),count_field,&n);  // Count has no setter
        void* add_args[]={it.get()};invoke_method(add,items.get(),add_args);
    };
    bool yes=true;int id=species;
    put("set_Stardust",&yes,dust);
    if(id>0){put("set_PokemonCandy",&id,candy);put("set_XlCandy",&id,xl);}
    (void)xp;  // the game shows a catch's XP itself (its XP counter), so no toast for it
    Root list(object_new(from_type(param(gather,0))));require(bool(list),"toast list");call_obj(list.get(),".ctor");
    int normal=read_enum_literal(from_type(param(gather,2)),"Normal");
    void* gargs[]={list.get(),loot.get(),&normal};invoke_method(gather,svc.get(),gargs);  // Stardust and items
    // Candy and XL Candy have their own gatherers.
    const int before=unbox_val<int32_t>(call_obj(list.get(),"get_Count"));
    try{bool mega=false;void* a[]={list.get(),loot.get(),&mega};invoke_method(method_with_param(k,"GatherCandyData",3,1,"Holoholo.Rpc.LootProto"),svc.get(),a);}
    catch(const Failure& f){map_event("reward","Candy toast: "+f.where);}
    try{void* a[]={list.get(),loot.get()};invoke_method(method_with_param(k,"GatherXlCandyData",2,1,"Holoholo.Rpc.LootProto"),svc.get(),a);}
    catch(const Failure& f){map_event("reward","XL Candy toast: "+f.where);}
    (void)before;
    // The candy gatherers add one "+1" entry per candy; fold entries with the same name into one.
    Root merged(object_new(obj_klass(list.get())));require(bool(merged),"toast list");call_obj(merged.get(),".ctor");
    const int total=unbox_val<int32_t>(call_obj(list.get(),"get_Count"));
    std::vector<std::pair<std::string,Root>> seen;void* name_f=nullptr;void* count_f=nullptr;void* key_f[3]={};
    for(int i=0;i<total;++i){
        void* a[]={&i};Root e(call_obj(list.get(),"get_Item",1,a));if(!e)continue;
        if(!name_f){
            void* ek=obj_klass(e.get());
            name_f=find_field_by_name_checked(ek,"Name","System.String");count_f=find_field_by_name_checked(ek,"Count","System.Int32");
            key_f[0]=find_field_by_name_checked(ek,"AwardType");key_f[1]=find_field_by_name_checked(ek,"CandyId");key_f[2]=find_field_by_name_checked(ek,"CandyType");
        }
        // Candy entries carry no Name yet (the toast fills it from CandyId), so key on the type fields too.
        std::string name=read_managed_string(read_field_val<void*>(e.get(),name_f));
        for(void* f:key_f)name+="|"+std::to_string(read_field_val<int32_t>(e.get(),f));
        Root* same=nullptr;for(auto& s:seen)if(s.first==name)same=&s.second;
        if(same){
            int sum=read_field_val<int32_t>(same->get(),count_f)+read_field_val<int32_t>(e.get(),count_f);
            fn<void(*)(void*,void*,void*)>(boot.runtime.field_set_value)(same->get(),count_f,&sum);
        }else{void* add_args[]={e.get()};call_obj(merged.get(),"Add",1,add_args);seen.emplace_back(name,std::move(e));}
    }
    const int n=unbox_val<int32_t>(call_obj(merged.get(),"get_Count"));if(n<=0)return 0;
    void* targs[]={merged.get()};invoke_method(toast,svc.get(),targs);
    return n;
}
void catch_reward(void* response,void* target){
    if(!response)return;
    try{
        void* scores=read_field_val<void*>(response,find_field_by_name_checked(obj_klass(response),"Scores","Holoholo.Rpc.CaptureScoreProto"));
        if(!scores)return;
        std::string xp,activity;
        const int x=reward_sum(scores,"Exp",&xp),dust=reward_sum(scores,"Stardust"),candy=reward_sum(scores,"Candy"),xl=reward_sum(scores,"XlCandy");
        try{reward_sum(scores,"ActivityType",&activity);}catch(const Failure&){}
        std::string shown;int toasts=0;
        if(map_permission().config.rewards){
            try{
                // The tapped Pokemon's species (the response's DisplayPokedexId is 0 for ordinary catches).
                int species=0;
                try{if(target)species=unbox_val<int32_t>(call_obj(target,"get_PokemonId"));}catch(const Failure&){}
                if(species<=0)species=read_field_val<int32_t>(response,find_field_by_name_checked(obj_klass(response),"DisplayPokedexId","System.Int32"));
                toasts=catch_toasts(species,dust,candy,xl,x);
                shown="; "+std::to_string(toasts)+" game toasts";
            }catch(const Failure& f){shown="; toasts unavailable: "+f.where;}
        }
        if(toasts<=0){  // the game showed nothing for this catch: it goes in the pop-up
            PgrRewards got;got.count=1;got.first_ms=clock_ms();got.xp=x;got.stardust=dust;got.candy=candy;got.xl=xl;
            catch_rewards.add(got);
        }
        map_event("reward","XP "+xp+" for activities "+activity+shown);
    }catch(const Failure&){}
}
void area_queue(void* tapped);  // area_catch.inc
#include "map_auto_throw_game.inc"
#include "shiny_gate.inc"
#include "area_catch.inc"

// Sends the catch rewards once nothing is catching any more (a catch waiting on its transfer is done catching);
// a long run of taps still gets one every 20 s.
void rewards_flush(){
    if(catch_rewards.count<=0)return;
    bool catching=!area_taps.empty();
    for(const auto& s:map_taps)if(!s.ended&&s.phase!=MapTapTransfer)catching=true;
    if(catching&&clock_ms()-catch_rewards.first_ms<20000)return;
    const std::string s=catch_rewards.wire("catch");catch_rewards=PgrRewards{};  // only catches the toasts did not show
    auto tr=transport();if(!tr||!tr->emit)return;
    PgrRuntimeTransportString parts[]={{"rewards",7},{s.c_str(),uint32_t(s.size())}};tr->emit(19,nullptr,0,parts,2);
}

}  // namespace

// auto_raid.cpp: true once for the encounter of a Pokemon held open on the map within the last minute; Auto
// throw leaves that encounter to the player. Owner thread only; the root is released either way.
extern "C" bool pgr_map_held_encounter(void* pokemon){
    if(!boot_ready||owner!=uint64_t(gettid())||!map_held)return false;
    const bool match=pokemon&&map_held.get()==pokemon&&clock_ms()-map_held_at<=60000;
    map_held.reset();
    return match;
}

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
        {const auto p=map_permission();if(map_mode_on(p)||gate_on(p)||(p.coherent&&p.config.spin_m>0)||(pgr_radius_spin_wants_hook&&pgr_radius_spin_wants_hook()))map_install_hook();}
        if(map_hook_ready)try{shiny_gate_tick(tid,blocked);}catch(const Failure& f){gate_event("failed",f.where);}
        map_ghost_tick();
        if(map_hook_ready)map_press_tick();
        if(map_tap_count()){
            auto tr=transport();int32_t mask=0;int allowed=0;
            const auto p=map_permission();
            for(auto &s:map_taps)if(s.actionRadius&&p.coherent){
                if(!tr||!tr->get_int||tr->get_int(9,&mask)||!(mask&1)||
                   tr->get_bool(36,&allowed)||!allowed||p.config.area_m!=s.actionRadius)s.stop_new=true;
            }
        }
        if(map_hook_ready)area_tick(tid);else area_taps.clear();
        step_map_auto_throw(tid,blocked||!map_command_free(),map_vgp_busy());
        rewards_flush();
    }catch(const Failure& f){map_block_all(f.where);}catch(...){map_block_all("Unexpected native failure; not retried");}
}
// Called from an admitted collection scan on the same Unity thread.
bool pgr_map_walk_area(uint64_t tid,double lat,double lon,int radius,int capacity,const int* reserve){
    if(!boot_ready||tid!=owner||busy||!map_gate||capacity<=0||!reserve||
       map_tap_count()||!area_taps.empty()||map_press.pokemon||!std::isfinite(lat)||!std::isfinite(lon)||
       std::fabs(lat)>90||std::fabs(lon)>180)return false;
    try{
        const auto p=map_permission();
        if(!map_command_free()||!p.coherent||!p.foreground||p.config.cooldown_ms||
           radius<=0||p.config.area_m!=radius||gate_on(p))return false;
        if(!map_hook_ready)map_install_hook();
        if(!map_hook_ready)return false;
        int available=0;
        for(int i=1;i<=3;i++)available+=std::max(0,map_stock(i)-reserve[i]);
        if(available<=0)return false;
        // Use the player only to choose one nearby target. The normal tap
        // handler centres its ring and all secondary catches on that target.
        Root all=area_find_all();
        if(!all)return false;
        auto length=fn<size_t(*)(void*)>(exp_sym("array_length"));
        const size_t n=std::min<size_t>(length(all.get()),kAreaScan);
        std::vector<std::pair<double,Root>> candidates;
        for(size_t i=0;i<n;++i)try{
            auto items=reinterpret_cast<void**>(static_cast<char*>(all.get())+32);
            Root target(items[i]);
            AreaLatLng at{};AreaVec3 pos{};
            if(!target||!gate_kind(target.get())||!map_real_alive(target.get())||
               !map_real_eligible(target.get())||!area_where(target.get(),at,pos))continue;
            double distance=area_meters({lat,lon},at);
            if(distance<=radius)candidates.emplace_back(distance,std::move(target));
        }catch(const Failure&){}
        std::sort(candidates.begin(),candidates.end(),[](const auto& a,const auto& b){return a.first<b.first;});
        for(auto &candidate:candidates){
            map_area_tap(candidate.second.get(),true,true);
            if(!map_tap_count())continue;
            auto &seed=map_taps.back();
            seed.actionRadius=radius;
            for(int i=1;i<=3;i++)seed.ballReserve[i]=reserve[i];
            if(!area_taps.empty()){
                auto &tap=area_taps.back();
                tap.limit=std::min({capacity,available,int(kMapTaps)});
                for(int i=1;i<=3;i++)tap.reserve[i]=reserve[i];
            }
            break;
        }
    }catch(const Failure& f){map_event("area",f.where);}
    catch(...){map_event("area","Walking scan unavailable");}
    return map_tap_count()>0;
}
bool pgr_map_tap_queued(){return map_tap_count()!=0;}
bool pgr_map_auto_throw_active(){return map_tap_active();}
void pgr_map_walk_area_take_counts(int* caught,int* throws){
    if(caught)*caught=area_budget_caught;
    if(throws)*throws=area_budget_throws;
    area_budget_caught=area_budget_throws=0;
}
// Explicit AOD selection. Only called on the Unity owner thread with a live map object.
extern "C" int pgr_map_requested_catch(void* target,int action,uint64_t tid){
    if(!target||busy||!boot_ready||tid!=owner||tid!=uint64_t(gettid())||!map_gate)return 0;
    try{
        if(!map_command_free())return 0;
        if(!map_hook_ready)map_install_hook();
        if(!map_hook_ready)return 0;
        const size_t before=map_tap_count();
        map_tap_consume(target,true,map_vgp_busy(),true,action==1,action==2);
        return map_tap_count()>before?1:0;
    }catch(...){return 0;}
}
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
    map_gate=false;gate_live=false;gate_checks.clear();gate_marks.clear();area_taps.clear();catch_rewards=PgrRewards{};map_block_all("Runtime stopped; no retry");
    if(!busy)map_prune();
}
