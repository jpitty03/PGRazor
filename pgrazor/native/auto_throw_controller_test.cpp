// Executes the production controller with a small managed-game fixture. Game
// signature/ABI acceptance still requires the device check recorded separately.
#include <cassert>
#include <cstring>
#include <string>
#include <stdexcept>
#include <map>
#include <set>
#include "runtime_transport.h"
#include "vgp_results.h"
#include "safari_ball_policy.h"
#include "auto_throw_values.h"
#include "smart_catch.h"
namespace {
struct Failure {std::string where;};
void require(bool ok,const char* why){if(!ok)throw Failure{why};}
std::map<uintptr_t,void*> roots;uintptr_t next_root=1;
struct Root {
 uintptr_t h=0;Root()=default;explicit Root(void* p){if(p){h=next_root++;roots[h]=p;}}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;
 Root(Root&& o):h(o.h){o.h=0;}~Root(){reset();}
 Root& operator=(Root&& o){reset();h=o.h;o.h=0;return *this;}
 void reset(){if(h){assert(roots.erase(h)==1);h=0;}}
 void* get()const{return h?roots.at(h):nullptr;}explicit operator bool()const{return get()!=nullptr;}
};
int gui,interaction,state,pokemon,ball,bag,promise,response,probability;
union Box {bool b;int i;} boxed;
bool fresh=true,foreground=true,coherent=true,ownership=true,ready=true,in_play=false,photo=false,full_bread=false;
bool premium_setting=false, expect_excellent=false, berries_allowed=true, is_shiny=false, pinap_setting=false, scatterbug_setting=false;
int species=150;
int selected=1,stock=10,active_berry=0,attempts=0,polls=0,completions=0,last_completion=0,rearm=0,result=2,poll_rc=PGR_VR_PENDING;
int64_t now=10000;
constexpr int64_t kPromiseTimeoutMs=15000,kThrowCadenceMs=1200;
int g_berry_success=1,g_berry_active_exists=3,g_berry_no_stock=2;
uint64_t bird=0,encounter=999;
int expected_ball=0,berry_sent=0,berry_status=1,golden=1,razz=1,best=3;
uint64_t pgr_incense_throw_id(uint64_t){return bird;}
void pgr_incense_throw_finished(uint64_t,uint64_t id){assert(id&&bird==id);bird=0;}
bool pgr_map_held_encounter(void*){return false;}
std::string settings="C3|1|1|75|0|0|1|0",account="account";
std::string json_quote(const std::string& s){return "\""+s+"\"";}
int64_t clock_ms(){return now;}
unsigned sample_count=0;
int sample(PgrRuntimeTransportSample* out){*out={};out->snapshot_fresh=fresh;out->snapshot_seq=coherent?1:++sample_count;return 0;}
int get_string(uint32_t slot,char* out,uint32_t cap,uint32_t* len){assert(slot==15&&cap>settings.size());*len=settings.size();std::memcpy(out,settings.data(),*len);return 0;}
int get_bool(uint32_t slot,int* out){assert(slot==3||slot==7||slot==41||slot==42||slot==43);*out=slot==41?premium_setting:slot==42?pinap_setting:slot==43?scatterbug_setting:slot==7?berries_allowed:foreground;return 0;}
int emit(uint32_t,const int64_t*,uint32_t,const PgrRuntimeTransportString*,uint32_t){return 0;}
PgrRuntimeTransportApi tr{};
const PgrRuntimeTransportApi* transport(){return &tr;}
void* resolve_class(const char*,const char*){return &gui;}
void* obj_klass(void* o){return o;}
std::string pokemon_class="WildMapPokemon";
std::string obj_class_name(void* o);
bool unity_obj_alive(void*){return ownership;}
int unity_lookups=0;
Root find_live_unity_object(void*){++unity_lookups;return Root(&gui);}
Root resolve_di_service(const char*,const char*){return Root(&bag);}
std::string real_read_account_id(){return account;}
int read_enum_literal(void*,const char* n){return std::string(n)=="CapturedPokemon"?1:3;}
int item_literal_opt(const char* n){return std::string(n)=="PremierBall"?5:std::string(n)=="BeastBall"?6:7;}
void* find_field_by_name_checked(void*,const char* name,const char* =nullptr){return std::string(name)=="Status"?&berry_status:&berry_sent;}
template<class T>T read_field_val(void*,void*){return T{};}
template<> int32_t read_field_val<int32_t>(void*,void* field){return *static_cast<int*>(field);}
template<class T>T unbox_val(void* p){return *static_cast<T*>(p);}
void* call_obj(void* o,const char* method,int=0,void** args=nullptr){
 const std::string n=method;
 if(n=="get_PokemonId")return &species;
 if(n=="bvpy")return ownership?&interaction:nullptr;
 if(n=="bvpx")return &state;
 if(n=="get_EncounterId")return &encounter;
 if(n=="get_MapPokemon")return &pokemon;
 if(n=="get_Pokeball")return &ball;
 if(n=="get_BallType"){boxed.i=selected;return &boxed.i;}
 if(n=="get_CanUseBerry"){boxed.b=active_berry==0;return &boxed.b;}
 if(n=="get_EncounterStrategyReady"){boxed.b=ready;return &boxed.b;}
 if(n=="get_IsInPhotoMode"){boxed.b=photo;return &boxed.b;}
 if(n=="get_PokeballInPlay"){boxed.b=in_play;return &boxed.b;}
 if(n=="get_IsRaidOrIncidentEncounter"){boxed.b=selected==5||selected==6;return &boxed.b;}
 if(n=="get_IsEncounteredPokemonShiny"){boxed.b=is_shiny;return &boxed.b;}
 if(n=="get_IsFullBreadEncounter"){if(!full_bread)throw Failure{"no Max getter"};boxed.b=true;return &boxed.b;}
 if(n=="GetItemCount"){int id=args&&args[0]?*static_cast<int*>(args[0]):-1;assert(id>0);boxed.i=id==706?golden:id==701?razz:id<=3&&id>best?0:stock;return &boxed.i;}
 if(n=="get_RaidBallCount"){boxed.i=stock;return &boxed.i;}
 if(n=="get_ActiveBerry"){boxed.i=active_berry;return &boxed.i;}
 if(n=="set_ActiveBerry"){active_berry=*static_cast<int*>(args[0]);return nullptr;}
 if(n=="EncounterStateComplete"){assert(o==&state);++completions;last_completion=*static_cast<int*>(args[0]);return nullptr;}
 throw Failure{"Unexpected fixture call: "+n};
}
void pgr_catch_chance_enter(void* o){assert(o==&interaction);++rearm;}
bool real_ensure_berry_ready(){return true;}
void* require_map_method(void*,const char*,int,const char*,const char*,const char*){return nullptr;}
void* invoke_method(void*,void*,void** args){berry_sent=*static_cast<int*>(args[0]);return &promise;}
int rewrite_throw(void* b,PgrThrowValue* v){assert(b==&ball);v->radius=0.5f;v->bullseye=1;v->spinning=0;return 0;}
PgrThrowApi throws_api{1,sizeof(PgrThrowApi),nullptr,nullptr,nullptr,rewrite_throw};
const void* pgrazor_throws_api(uint32_t){return &throws_api;}
Root submit_auto_throw(Root& s,Root& p,const PgrThrowValue& v){
 assert(s.get()==&state&&p.get()==&pokemon&&v.bullseye==1&&v.missed==0);
 if(expected_ball)assert(v.item==expected_ball&&v.radius==0.1f&&v.spinning==1);
 else assert(v.item==selected&&v.radius==(expect_excellent?0.1f:0.5f)&&v.spinning==0);
 ++attempts;return Root(&promise);
}
int poll_auto_throw(Root& p,uint64_t,Root& value,int& status){assert(p.get()==&promise);++polls;if(poll_rc==PGR_VR_DONE){value=Root(&response);status=result;}return poll_rc;}
int berry_response;
int poll_berry(void*,uint32_t,uint64_t,PgrVgpResultsResult* out){out->value_handle=next_root++;roots[out->value_handle]=&berry_response;return PGR_VR_DONE;}
const void* pgrazor_vgp_results_api(uint32_t){static PgrVgpResultsApi api{};api.poll=poll_berry;return &api;}
int rocket_keeps=0,transfers=0,transfer_rc=1;
int pgr_auto_rocket_keeps_catches(){return rocket_keeps;}
int rocket_may_throw=1;
int pgr_auto_rocket_may_throw(void* p){assert(p==&pokemon);return rocket_may_throw;}
void live_catch_record(void*,void*,const char* =nullptr){}
#include "auto_throw_controller.inc"
int map_real_transfer(void* r,uint64_t){assert(r==&response);++transfers;return transfer_rc;}
std::string obj_class_name(void* o){return o==&pokemon?pokemon_class:o==&berry_response?"UseItemEncounterOutProto":"CatchPokemonOutProto";}
void reset(){
 manual_throw=ManualThrowSession{};rocket_transfer_response.reset();recent_transfer_response.reset();assert(roots.empty());manual_throw.interaction=Root(&interaction);
 rocket_keeps=transfers=0;transfer_rc=1;pokemon_class="WildMapPokemon";full_bread=false;
 bird=0;expected_ball=berry_sent=0;golden=razz=berry_status=1;best=3;
 fresh=foreground=coherent=ownership=ready=true;in_play=photo=false;selected=1;stock=10;active_berry=0;
 attempts=polls=completions=rearm=0;poll_rc=PGR_VR_PENDING;result=2;now=10000;account="account";
 settings="C3|1|1|75|0|0|1|0";
 premium_setting=expect_excellent=false;berries_allowed=true;pinap_setting=false;scatterbug_setting=false;species=150;is_shiny=false;unity_lookups=0;
}
void tick(bool raid=false){now+=1300;try{step_manual_throw(1,raid);}catch(const Failure& f){throw_block(f.where);}}
}
int main(){
 tr.sample=sample;tr.get_string=get_string;tr.get_bool=get_bool;tr.emit=emit;
 reset();settings="C3|1|1|75|0|0|0|0";tick();assert(!attempts);
 bird=encounter+1;tick();assert(!attempts&&!berry_sent);
 bird=encounter;pokemon_class="IncenseMapPokemon";expected_ball=3;
 tick();assert(berry_sent==706&&!attempts);tick();assert(active_berry==706&&!attempts);
 tick();assert(attempts==1);poll_rc=PGR_VR_DONE;result=2;tick();assert(!active_berry&&bird);
 golden=0;tick();assert(berry_sent==701);tick();tick();assert(attempts==2);
 result=1;tick();assert(!bird&&completions==1);
 reset();bird=encounter;best=expected_ball=2;berry_status=g_berry_no_stock;
 tick();tick();tick();assert(berry_sent==701&&!attempts);berry_status=1;tick();tick();assert(attempts==1);
 reset();bird=encounter;golden=razz=0;best=expected_ball=1;tick();assert(!berry_sent&&attempts==1);
 reset();bird=encounter;stock=0;tick();assert(!berry_sent&&!attempts);
 reset();bird=encounter;settings="C3|1|0|75|0|0|0|1000";tick();assert(!berry_sent&&!attempts);
 reset();bird=encounter;tick();bird=0;tick();tick();assert(!attempts); // revoked during feed
 reset();active_berry=705;settings="C3|1|1|75|705|0|1|0";tick();assert(attempts==1); // Berry already active must NOT block throwing.
 reset();tick(true);assert(!attempts);tick();assert(attempts==1);
 for(int i=0;i<5;i++)tick();assert(attempts==1&&polls==5); // pending never resubmits
 poll_rc=PGR_VR_DONE;result=2;active_berry=701;tick();assert(attempts==1&&active_berry==0&&rearm==1);
 tick();assert(attempts==2);result=1;tick();assert(completions==1&&last_completion==1);tick();assert(attempts==2);
 reset();tick();poll_rc=PGR_VR_DONE;result=3;tick();assert(completions==1&&last_completion==3);
 reset();selected=5;tick();stock=0;poll_rc=PGR_VR_DONE;result=2;tick();assert(completions==1&&last_completion==3);
 reset();tick();now+=15001;tick();assert(manual_throw.blocked&&attempts==1);tick();assert(attempts==1);
 reset();tick();poll_rc=PGR_VR_REJECTED;tick();assert(manual_throw.blocked&&attempts==1);
 reset();tick();poll_rc=PGR_VR_DONE;result=0;tick();assert(manual_throw.blocked&&attempts==1);
 for(int loss=0;loss<5;loss++){
  reset();tick();if(loss==0)foreground=false;if(loss==1)fresh=false;if(loss==2)coherent=false;if(loss==3)ownership=false;if(loss==4)account="changed";
  tick();assert(manual_throw.blocked&&attempts==1&&polls==0);
  foreground=fresh=coherent=ownership=true;account="account";tick();assert(attempts==1);
 }
 reset();tick();settings="C3|1|1|75|0|0|0|0";tick();assert(attempts==1&&polls==1);
 poll_rc=PGR_VR_DONE;result=2;tick();tick();assert(attempts==1); // off drains result, no next throw
 for(int wait=0;wait<6;wait++){
  reset();if(wait==0)in_play=true;if(wait==1)photo=true;if(wait==2)ready=false;if(wait==3)selected=4;if(wait==4)stock=0;if(wait==5)settings="C3|1|1|75|0|0|1|100";
  tick();tick();assert(attempts==0&&!manual_throw.blocked);
 }
 // A reward Pokemon collected from a menu is never thrown at or completed by Auto Throw.
 reset();pokemon_class="QuestMapPokemon";tick();tick();assert(!attempts&&!completions&&manual_throw.blocked);pokemon_class="WildMapPokemon";
 // A Rocket reward Auto Rocket refuses gets no berry and no throw; an allowed one does.
 reset();selected=5;pokemon_class="IncidentMapPokemon";settings="C3|1|1|75|705|0|1|0";rocket_may_throw=0;
 for(int i=0;i<3;i++){tick();assert(!attempts&&!manual_throw.promise&&!manual_throw.berry_prepared&&!manual_throw.blocked);}
 settings="C3|1|1|75|0|0|1|0";rocket_may_throw=1;tick();assert(attempts==1);
 // A caught Pokemon is handed to the transfer rules once storage lists it (Auto Throw skips the summary).
 reset();selected=5;pokemon_class="IncidentMapPokemon";tick();poll_rc=PGR_VR_DONE;result=1;transfer_rc=0;tick();assert(completions==1&&transfers==0&&rocket_transfer_response);
 tick();assert(transfers==1);transfer_rc=1;tick();assert(transfers==2&&!rocket_transfer_response);tick();assert(transfers==2);
 reset();selected=5;pokemon_class="IncidentMapPokemon";tick();poll_rc=PGR_VR_DONE;result=1;transfer_rc=0;tick();now+=15001;tick();assert(!rocket_transfer_response);
 reset();tick();poll_rc=PGR_VR_DONE;result=1;tick();tick();assert(transfers==1&&!rocket_transfer_response);  // a wild catch
 reset();selected=5;pokemon_class="RaidMapPokemon";tick();poll_rc=PGR_VR_DONE;result=1;tick();tick();assert(transfers==1);  // a raid catch
 reset();full_bread=true;selected=5;pokemon_class="RaidMapPokemon";tick();poll_rc=PGR_VR_DONE;result=1;tick();tick();assert(transfers==1&&!rocket_transfer_response);  // a Max Battle catch
 reset();rocket_keeps=1;selected=5;pokemon_class="IncidentMapPokemon";tick();poll_rc=PGR_VR_DONE;result=1;tick();tick();assert(completions==1&&transfers==0);  // Auto Rocket keeping everything
 reset();selected=5;pokemon_class="RaidMapPokemon";tick();poll_rc=PGR_VR_DONE;result=3;tick();tick();assert(transfers==0);  // fled: nothing to hand off
 reset();tick();poll_rc=PGR_VR_DONE;result=2;tick();tick();assert(transfers==0);  // broke free: nothing to hand off
 // The catch observer (hand throws) feeds the same queue; the same response is queued once.
 reset();assert(queue_caught_transfer(&response,now)&&!queue_caught_transfer(&response,now));tick();assert(transfers==1&&!rocket_transfer_response);
 assert(!queue_caught_transfer(&response,now));  // already handed off once
 recent_transfer_response.reset();assert(queue_caught_transfer(&response,now));rocket_transfer_response.reset();
 manual_throw=ManualThrowSession{};rocket_transfer_response.reset();recent_transfer_response.reset();assert(roots.empty());
 // Use the live owner and species path, including Premier and Beast Balls.
 auto raid=[](){
    reset();premium_setting=expect_excellent=true;
    settings="C3|1|1|75|705|0|1|0";selected=5;pokemon_class="RaidMapPokemon";
 };
 raid();tick();assert(berry_sent==706);tick();tick();assert(attempts==1);
 // An ordinary Pinap preference must never replace either raid berry.
 raid();golden=0;tick();assert(berry_sent==701);tick();tick();assert(attempts==1);
 raid();golden=razz=0;tick();assert(!berry_sent&&attempts==1);
 raid();berry_status=g_berry_no_stock;tick();tick();tick();assert(berry_sent==701);
 berry_status=g_berry_success;tick();tick();assert(attempts==1);
 // Replay the Ho-Oh stock and empty priority, with one extra throw after both stacks run out.
 auto no_choice=[&](){raid();settings="C3|1|1|75|0|0|1|0";species=250;};
 no_choice();golden=razz=5;stock=11;poll_rc=PGR_VR_DONE;
 for(int i=0;i<11;++i){
    berry_sent=0;tick();
    const int expected=i<5?706:i<10?701:0;
    assert(berry_sent==expected);
    if(expected){
       assert(attempts==i);tick();assert(active_berry==expected);
       if(expected==706)--golden;else --razz;
       tick();
    }
    assert(attempts==i+1);
    result=i==10?1:2;tick();
    if(i<10)assert(!active_berry);
 }
 assert(golden==0&&razz==0&&completions==1);
 // Stale inventory on both stacks must not cause a retry loop after a breakout.
 no_choice();berry_status=g_berry_no_stock;
 tick();assert(berry_sent==706);tick();tick();assert(berry_sent==701&&!attempts);
 tick();tick();assert(attempts==1);
 poll_rc=PGR_VR_DONE;result=2;tick();berry_sent=0;tick();assert(!berry_sent&&attempts==2);
 no_choice();golden=0;berries_allowed=false;tick();assert(!berry_sent&&attempts==1);
 no_choice();berries_allowed=false;tick();assert(!berry_sent&&attempts==1);
 no_choice();active_berry=701;tick();assert(!berry_sent&&attempts==1);
 no_choice();tick(true);assert(!berry_sent&&!attempts);
 no_choice();species=25;expect_excellent=false;tick();assert(!berry_sent&&attempts==1);
 no_choice();premium_setting=expect_excellent=false;tick();assert(!berry_sent&&attempts==1);
 reset();premium_setting=true;tick();assert(!berry_sent&&attempts==1);
 raid();active_berry=705;tick();assert(attempts==1&&!berry_sent);
 raid();species=793;selected=6;tick();assert(berry_sent==706);tick();tick();assert(attempts==1);
 raid();species=151;tick();assert(berry_sent==706);
 raid();species=25;expect_excellent=false;tick();assert(berry_sent==705);tick();tick();assert(attempts==1);
 raid();premium_setting=expect_excellent=false;tick();assert(berry_sent==705);tick();tick();assert(attempts==1);
 raid();fresh=false;tick();assert(!berry_sent&&!attempts);
 raid();tick(true);assert(!berry_sent&&!attempts); // Auto-Raid owns the encounter.
 raid();assert(premium_for_hand_throw(&interaction,&ball,nullptr,5));
 assert(premium_for_hand_throw(nullptr,nullptr,&state,5));
 assert(!premium_for_hand_throw(&gui,&ball,nullptr,5));
 assert(!premium_for_hand_throw(&interaction,&bag,nullptr,5));
 assert(!premium_for_hand_throw(nullptr,nullptr,&gui,5));
 assert(!premium_for_hand_throw(nullptr,&ball,nullptr,4));
 fresh=false;assert(!premium_for_hand_throw(nullptr,&ball,nullptr,5));fresh=true;
 // Pinap targets: any rare research reward, shiny rare raid bosses, and Scatterbug.
 // (Both toggles are off by default, so the positive cases enable them explicitly.)
 reset();pinap_setting=true;pokemon_class="QuestMapPokemon";species=150;manual_throw.pokemon=Root(&pokemon);
 assert(pinap_target_for_hand_throw(&interaction,&ball,nullptr,1));
 assert(unity_lookups); // the enabled path still does its one live-object lookup
 reset();pinap_setting=true;pokemon_class="QuestMapPokemon";species=25;manual_throw.pokemon=Root(&pokemon);
 assert(!pinap_target_for_hand_throw(&interaction,&ball,nullptr,1));
 reset();pinap_setting=true;pokemon_class="RaidMapPokemon";species=150;is_shiny=true;selected=5;manual_throw.pokemon=Root(&pokemon);
 assert(pinap_target_for_hand_throw(&interaction,&ball,nullptr,5));
 reset();pinap_setting=true;pokemon_class="RaidMapPokemon";species=150;is_shiny=false;selected=5;manual_throw.pokemon=Root(&pokemon);
 assert(!pinap_target_for_hand_throw(&interaction,&ball,nullptr,5));
 reset();pinap_setting=true;pokemon_class="RaidMapPokemon";species=25;is_shiny=true;selected=5;manual_throw.pokemon=Root(&pokemon);
 assert(!pinap_target_for_hand_throw(&interaction,&ball,nullptr,5));

 // Scatterbug (#664): a Pinap target when its toggle is on, with or without a captured
 // pokemon yet. Spewpa (#665) must not qualify — the old #665 constant fed it instead.
 reset();scatterbug_setting=true;species=664;manual_throw.pokemon=Root(&pokemon);
 assert(pinap_target_for_hand_throw(&interaction,&ball,nullptr,1));
 reset();scatterbug_setting=true;species=664;
 assert(pinap_target_for_hand_throw(&interaction,&ball,nullptr,1));
 reset();scatterbug_setting=true;species=665;manual_throw.pokemon=Root(&pokemon);
 assert(!pinap_target_for_hand_throw(&interaction,&ball,nullptr,1));
 reset();scatterbug_setting=true;species=25;manual_throw.pokemon=Root(&pokemon);
 assert(!pinap_target_for_hand_throw(&interaction,&ball,nullptr,1));
 // Default off: a qualifying encounter does not qualify until its toggle is enabled.
 reset();pokemon_class="QuestMapPokemon";species=150;manual_throw.pokemon=Root(&pokemon);
 assert(!pinap_target_for_hand_throw(&interaction,&ball,nullptr,1));
 assert(!unity_lookups); // both toggles off: no ~10 ms live-object lookup at all
 // Pinap toggle off: the same qualifying encounters no longer qualify.
 reset();pinap_setting=false;pokemon_class="QuestMapPokemon";species=150;manual_throw.pokemon=Root(&pokemon);
 assert(!pinap_target_for_hand_throw(&interaction,&ball,nullptr,1));
 reset();pinap_setting=false;pokemon_class="RaidMapPokemon";species=150;is_shiny=true;selected=5;manual_throw.pokemon=Root(&pokemon);
 assert(!pinap_target_for_hand_throw(&interaction,&ball,nullptr,5));
 reset();pinap_setting=true;pokemon_class="QuestMapPokemon";species=150;manual_throw.pokemon=Root(&pokemon);
 assert(pinap_target_for_hand_throw(&interaction,&ball,nullptr,1));
 // Scatterbug toggle off: Scatterbug no longer qualifies, but Pinap still does.
 reset();scatterbug_setting=false;species=664;manual_throw.pokemon=Root(&pokemon);
 assert(!pinap_target_for_hand_throw(&interaction,&ball,nullptr,1));
 reset();scatterbug_setting=false;pinap_setting=true;pokemon_class="QuestMapPokemon";species=150;manual_throw.pokemon=Root(&pokemon);
 assert(pinap_target_for_hand_throw(&interaction,&ball,nullptr,1));
 // Pinap toggle off: Scatterbug still qualifies on its own toggle.
 reset();pinap_setting=false;scatterbug_setting=true;species=664;manual_throw.pokemon=Root(&pokemon);
 assert(pinap_target_for_hand_throw(&interaction,&ball,nullptr,1));

 // Neither Pinap override may use stale permissions or look up a scene while feeding is suspended.
 for (int dex : {150, 664}) {
    reset();
    species = dex;
    pokemon_class = "QuestMapPokemon";
    pinap_setting = dex == 150;
    scatterbug_setting = dex == 664;
    manual_throw.pokemon = Root(&pokemon);
    coherent = false;
    assert(!pinap_target_for_hand_throw(&interaction, &ball, nullptr, 1));
    coherent = true;
    foreground = false;
    assert(!pinap_target_for_hand_throw(&interaction, &ball, nullptr, 1));
    foreground = true;
    berries_allowed = false;
    assert(!pinap_target_for_hand_throw(&interaction, &ball, nullptr, 1));
    assert(unity_lookups == 0);
    berries_allowed = true;
    assert(pinap_target_for_hand_throw(&interaction, &ball, nullptr, 1));
 }

 // Exit and open a wild encounter without an intervening controller tick.
 ++manual_throw_generation;manual_throw=ManualThrowSession{};
 assert(!premium_for_hand_throw(nullptr,&ball,nullptr,5));
 manual_throw.interaction=Root(&interaction);pokemon_class="WildMapPokemon";
 assert(!premium_for_hand_throw(nullptr,&ball,nullptr,5));
 selected=1;expect_excellent=false;settings="C3|1|1|75|705|0|1|0";tick();assert(berry_sent==705);tick();tick();assert(attempts==1);
 manual_throw=ManualThrowSession{};assert(roots.empty());
 puts("PASS Auto Throw production controller: reward encounters left manual, toggle, raid exclusion, pending, breakout, success/flee, exhausted supply, timeout/rejection/unknown, lifecycle/account, cooldown, Master Ball, stock, Auto Rocket and Max Battle transfer hand-off and roots, raid premium five Golden Razz then five Razz and unassisted throw, stock/permission/setting fallbacks, berry-effect and normal-encounter pass-through");
}
