#include "today_cards.h"
#include "auto_gym.h"
#include "auto_gym_policy.h"
#include "gym_automation.h"
#include "gym_repeat.h"
#include "heal.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "scene_cache.h"
#include "shared_metadata.h"
#include "vgp_controller.h"
#include "vgp_results.h"
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <map>
#include <set>
#include <string>
#include <time.h>
#include <unistd.h>
#include <vector>

// gym_repeat.cpp is part of the core; fixtures that link this file without it see no repeat sessions.
extern "C" const void *pgrazor_gym_repeat_api(uint32_t version) __attribute__((weak));

// Auto Gym. Each gym is the game's own flow, pressed through its own handlers:
//   MapGym.OnTapped -> GymApproachGuiController.ClickBattle -> GymBattlePrepUIController.Battle (the
//   game's recommended team). That Battle press arms "Battle until defeated" (gym_repeat.cpp hooks
//   GymBattlePrepUIController.Battle and takes any press that is not its own), which repeats the rounds
//   until the gym is cleared, lost or taken by a raid; the gym auto attack fights (Java turns both on for
//   the session). If no repeat session arms, this controller presses ClickBattle/Battle again itself on
//   the approach the game re-shows. Once the gym is neutral the screens are closed and Gym automation
//   (gym_runtime.cpp, deploy on for the session) places a defender from the map; its outcome is read back.
//   A raid boss taking the gym is checked every step from the gym's raid times: the battle is left
//   (SurrenderButton.TrySurrender, GymBattleContinueGuiController.LeaveBattle,
//   GymBattlePrepUIController.ExitPressed, GymApproachGuiController.OnBackButtonPressed) and the gym skipped.
// Everything is resolved by name with reflection; no hooks and no fixed addresses. Managed objects are
// rooted only within a tick, except the Pokémon bag enumerator of the defender check.
namespace {
using namespace pgr_auto_gym;
using namespace pgr_shared_meta;

struct Failure {std::string where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(const void *p){require(p!=nullptr,"missing runtime export");return reinterpret_cast<F>(const_cast<void*>(p));}

PgrBootBinding boot{};
const PgrSharedMetadataOutput *md=nullptr;
uint64_t owner=0;bool busy=false,ready=false;

int64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return int64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
int64_t wall_ms(){timespec t{};clock_gettime(CLOCK_REALTIME,&t);return int64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
uintptr_t root(void *o){return o?fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(o,0):0;}
void *target(uintptr_t h){return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
void unroot(uintptr_t &h){if(h){fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);h=0;}}
struct Root {
 uintptr_t h=0;Root()=default;explicit Root(void *v):h(root(v)){}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;
 Root(Root&&o)noexcept:h(o.h){o.h=0;}
 Root& operator=(Root&&o)noexcept{if(this!=&o){unroot(h);h=o.h;o.h=0;}return *this;}
 ~Root(){unroot(h);}
 void *get()const{return target(h);}explicit operator bool()const{return get()!=nullptr;}
};
void *klass(void *o){require(o,"null object");return fn<void*(*)(void*)>(boot.runtime.object_get_class)(o);}
void *cls(const char *ns,const char *name){
 static std::map<std::string,void*> cache;std::string key=std::string(ns)+"."+name;auto it=cache.find(key);if(it!=cache.end())return it->second;
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api,"metadata API");
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space=ns;q.name=name;q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult out{};require(api->resolve_class(&q,&out)==0,name);return cache[key]=const_cast<void*>(out.klass);
}
void *cls_or_null(const char *ns,const char *name){try{return cls(ns,name);}catch(const Failure&){return nullptr;}}
void *field_info(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);return f;}
int enum_literal(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)==0x8050,name);int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);return n;}
template<class T>T read(void *o,void *f){T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
void *method(void *k,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);return m;}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(klass(o),name,n),o,args);}
template<class T>T unbox(void *o){require(o,"boxed value");T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");std::memcpy(&v,p,sizeof(v));return v;}
bool get_bool(void *o,const char *name){return unbox<bool>(call(o,name));}
// A managed string as UTF-8.
std::string text(void *s){
 if(!s)return {};const int n=fn<int(*)(void*)>(exp("string_length"))(s);if(n<=0||n>256)return {};
 const uint16_t *p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(s);std::string out;
 for(int i=0;i<n;++i){
  uint32_t c=p[i];
  if(c>=0xD800&&c<0xDC00&&i+1<n&&p[i+1]>=0xDC00&&p[i+1]<0xE000){c=0x10000+((c-0xD800)<<10)+(p[i+1]-0xDC00);++i;}
  else if(c>=0xD800&&c<0xE000)c='?';
  if(c<0x80)out+=char(c);
  else if(c<0x800){out+=char(0xC0|(c>>6));out+=char(0x80|(c&0x3F));}
  else if(c<0x10000){out+=char(0xE0|(c>>12));out+=char(0x80|((c>>6)&0x3F));out+=char(0x80|(c&0x3F));}
  else{out+=char(0xF0|(c>>18));out+=char(0x80|((c>>12)&0x3F));out+=char(0x80|((c>>6)&0x3F));out+=char(0x80|(c&0x3F));}
 }
 return out;
}
bool alive(void *o){
 if(!o)return false;void *args[]={o};
 static void *m=nullptr;if(!m)m=method(cls("UnityEngine","Object"),"op_Implicit",1);
 return unbox<bool>(invoke(m,nullptr,args));
}
void *type_object(void *k){return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k));}
Root find_active(void *k){
 static void *find=nullptr;if(!find)find=method(cls("UnityEngine","Object"),"FindObjectsOfType",1);
 void *args[]={type_object(k)};return Root(invoke(find,nullptr,args));
}
// The loaded objects of a class: the unsorted search when the game has it.
Root list_of(void *k){
 if(void *fast=pgr_scene_find_all_method()){int32_t unsorted=0;void *args[]={type_object(k),&unsorted};return Root(invoke(fast,nullptr,args));}
 return find_active(k);
}
size_t array_length(void *a){return a?fn<size_t(*)(void*)>(exp("array_length"))(a):0;}
void *element(void *a,size_t i){return reinterpret_cast<void**>(static_cast<char*>(a)+32)[i];}
void *gui_class(){return cls("Niantic.Holoholo.NUI","GuiController");}
bool is_gui(void *k){return k&&fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(gui_class(),k);}
int32_t gui_state(void *gui){
 static void *f=nullptr;if(!f)f=field_info(gui_class(),"currentState");
 return read<int32_t>(gui,f);
}
// The first open instance (GuiController state 2) of a screen class.
Root screen(void *k){
 if(!k||!is_gui(k))return Root();
 static void *find=nullptr;if(!find)find=method(cls("UnityEngine","Resources"),"FindObjectsOfTypeAll",1);
 void *args[]={type_object(k)};Root arr(invoke(find,nullptr,args));if(!arr)return Root();
 const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<16;++i){void *o=element(arr.get(),i);if(o&&alive(o)&&gui_state(o)==2)return Root(o);}
 return Root();
}
Root live(void *k){
 if(!k)return Root();
 Root arr=find_active(k);if(!arr)return Root();
 const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<16;++i){void *o=element(arr.get(),i);if(o&&alive(o))return Root(o);}
 return Root();
}
// A GuiController screen when it is one, else any live instance.
Root open_ui(void *k){return is_gui(k)?screen(k):live(k);}
bool on_top(void *gui){return get_bool(gui,"get_IsTopGui");}
void dismiss(void *gui){invoke(method(gui_class(),"Dismiss",0),gui);}
void *h(unsigned id){return md?const_cast<void*>(md->opt_handles[id]):nullptr;}
// A game service from the map scene's container (the same lookup gym_repeat.cpp uses).
Root service(const char *ns,const char *name){
 void *mh=h(H_IL_MAP),*fm=h(H_IL_FIND_M),*cm=h(H_IL_CONTAINER_M),*rm=h(H_IL_RESOLVE_M);
 if(!mh||!fm||!cm||!rm)return Root();
 Root map(pgr_scene_map(mh,fm));if(!map)return Root();
 Root container(invoke(cm,map.get()));if(!container)return Root();
 void *args[]={type_object(cls(ns,name))};return Root(invoke(rm,container.get(),args));
}

// --- Transport ------------------------------------------------------------------------------
const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}
struct Permission {bool coherent=false,empty=false,valid=false,foreground=false,map_ready=false,coords=false;double lat=0,lon=0;Command command;};
Permission read_permission(){
 Permission p;auto tr=transport();
 if(!tr||!tr->sample||!tr->get_string||!tr->get_bool||!tr->get_double)return p;
 PgrRuntimeTransportSample a{},z{};if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return p;
 static char raw[1280];std::memset(raw,0,sizeof(raw));uint32_t n=0;int fg=0,map=0,hl=0,ho=0;double lat=0,lon=0;
 if(tr->get_string(12,raw,sizeof(raw),&n)||n>=sizeof(raw))return p;
 if(tr->get_bool(3,&fg)||tr->get_bool(16,&map)||tr->get_double(0,&lat,&hl)||tr->get_double(1,&lon,&ho))return p;
 if(tr->sample(&z)||!z.snapshot_fresh||z.fault||a.snapshot_seq!=z.snapshot_seq)return p;
 p.coherent=true;p.foreground=fg==1;p.map_ready=map==1;
 p.coords=hl==1&&ho==1&&valid_coordinates(lat,lon);p.lat=lat;p.lon=lon;
 if(!n){p.empty=true;return p;}
 p.valid=parse_command(raw,n,p.command);
 return p;
}

// --- Session --------------------------------------------------------------------------------
enum class Stage {Idle,Scan,Travel,Heal,Open,Approach,Prep,Battle,Leave,Deploy,Settle};
const char *stage_name(Stage s){
 switch(s){case Stage::Scan:return "scan";case Stage::Travel:return "travel";case Stage::Heal:return "heal";case Stage::Open:return "open";
  case Stage::Approach:return "approach";case Stage::Prep:return "prep";case Stage::Battle:return "battle";case Stage::Leave:return "leave";
  case Stage::Deploy:return "deploy";case Stage::Settle:return "settle";default:return "idle";}
}
// Why the gym screens are being closed, and what comes after.
enum class Why {Failed,Defeated,Cleared,Raid,Loss,Stop,Team,Refused};
constexpr int64_t kHeartbeatMs=4500,kScanMs=2000,kStepMs=250,kArriveM=30,kRangeM=80,kTapRetryMs=6000,kActionMs=1500;
constexpr int64_t kOpenTimeoutMs=30000,kApproachTimeoutMs=45000,kPrepTimeoutMs=30000,kTeamBlockedMs=10000;
// Battling time per gym; one that has not fallen by then (busy gyms get fed between rounds) is left
// alone for kSlowGymSkipMs.
constexpr int64_t kGymTimeMs=900000,kSlowGymSkipMs=1800000,kMaxLockoutWaitMs=300000;
constexpr int64_t kPrepStuckMs=12000,kRoundSettleMs=2500,kGoneMs=4000,kLeaveTimeoutMs=45000,kSettleMs=2500,kHealWaitMs=30000;
constexpr int64_t kDeployWaitMs=45000,kNoDefenderMs=600000,kLongTravelSlackMs=180000,kVgpFinishMs=15000,kCheckMs=3000;
constexpr int64_t kArriveCloseM=10,kArriveMaxWaitMs=12000,kArriveSettleMs=1000,kDefenderRescanMs=600000;
constexpr int kMaxStarts=12;

struct Session {
 bool active=false,stop_requested=false;
 Command command;
 Stage stage=Stage::Idle;
 int64_t stage_ms=0,last_step=0,last_scan=0,last_check=0,last_heartbeat=0,last_tap=0,travel_deadline=0,gone_ms=0;
 uint64_t travel_seq=0;
 double anchor_lat=0,anchor_lon=0;bool returned_to_anchor=false;
 bool vgp_closed=false;int64_t arrive_ms=0,close_ms=0;
 Gym target;Kind kind=Kind::Skip;int taps=0,presses=0;
 // The battle at the current gym: Battle presses, whether a repeat session took it, rounds seen.
 int starts=0,restarts=0,rounds=0,completed_rounds=0,refusals_in_row=0;bool battled=false,repeat_armed=false;uint64_t repeat_sessions=0;
 int64_t battle_ms=0,blocked_ms=0,gym_ms=0;
 Why why=Why::Failed;std::string leave_message;
 int64_t deploy_from=0,deploy_started=0,no_defender_until=0,lockout_end=0,winner_lock=0;bool won=false;
 Tally tally;
 std::string phase,message,last_modal;
};
Session session;
uint64_t finished_token=0;
std::map<std::string,int64_t> quarantine;  // fort id -> skip until (boot clock); kept across sessions

// The player's defenders: forts named by a Pokémon's deployedFortId_, read a few hundred Pokémon per step.
struct Defenders {std::set<std::string> forts;int64_t done_ms=0;int scanned=0,failures=0;};
Defenders defenders;
bool defenders_known(){return defenders.done_ms>0||defenders.failures>=2;}

void emit(const std::string &json){
 auto tr=transport();if(!tr||!tr->emit)return;
 PgrRuntimeTransportString s[]={{"auto-gym",8},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,s,2);
}
std::string quote(const std::string &s){std::string o="\"";for(unsigned char c:s){if(c=='"'||c=='\\')o+='\\';if(c>=32)o+=char(c);}return o+"\"";}
void status(const char *phase,const std::string &message,const std::string &extra=""){
 if(!session.command.token)return;
 emit("{\"token\":"+quote(std::to_string(session.command.token))+",\"phase\":"+quote(phase)+",\"message\":"+quote(message)+
      ",\"completedRounds\":"+std::to_string(session.completed_rounds)+
      ",\"defeated\":"+std::to_string(session.tally.defeated)+",\"deployed\":"+std::to_string(session.tally.deployed)+extra+"}");
 session.phase=phase;session.message=message;session.last_heartbeat=clock_ms();
}
void diag(const char *phase,const std::string &detail){emit("{\"token\":"+quote(std::to_string(session.command.token))+",\"phase\":"+quote(phase)+",\"detail\":"+quote(detail)+"}");}
// A "travel" event moves the player, so the heartbeat repeats it as "waiting".
void heartbeat(int64_t now){
 if(!session.active||now-session.last_heartbeat<kHeartbeatMs)return;
 status(session.phase=="travel"||session.phase.empty()?"waiting":session.phase.c_str(),session.message.empty()?"Auto Gym active":session.message);
}
std::string gyms_text(int n){return std::to_string(n)+(n==1?" gym":" gyms");}
void finish(const char *phase,const std::string &message){
 if(session.command.token){finished_token=std::max(finished_token,session.command.token);status(phase,message);}
 pgr_gym_allow_neutral(false);
 defenders=Defenders{};  // checked again next session (the account may change)
 session=Session{};
}
void enter(Stage s,int64_t now){session.stage=s;session.stage_ms=now;session.taps=0;session.presses=0;session.last_tap=0;session.gone_ms=0;session.blocked_ms=0;}
void next(int64_t now,const std::string &why){
 if(session.command.expected_defenders>=0){finish("done",why);return;}
 switch(end_rule(session.command,session.tally)){
  case End::Losses:finish("error","Lost "+std::to_string(kMaxLossesInRow)+" battles in a row");return;
  case End::Done:finish("done","Finished: "+gyms_text(session.tally.defeated)+" defeated");return;
  default:break;
 }
 if(session.stop_requested){finish("stopped","Stopped after "+gyms_text(session.tally.defeated));return;}
 if(!session.command.target_id.empty()){
  pgr_gym_battle_won("");
  finish("done",why.empty()?"Selected gym finished":why);return;
 }
 session.target=Gym{};session.kind=Kind::Skip;
 session.starts=session.restarts=session.completed_rounds=session.rounds=0;session.battled=session.repeat_armed=false;session.battle_ms=session.gym_ms=0;
 session.deploy_from=session.deploy_started=session.lockout_end=session.winner_lock=0;session.won=false;pgr_gym_battle_won("");session.vgp_closed=false;session.arrive_ms=session.close_ms=0;
 enter(Stage::Settle,now);if(!why.empty())status("scanning",why);
}
void skip(const std::string &fort,int64_t until){if(!fort.empty())quarantine[fort]=std::max(quarantine[fort],until);}

// --- Game reads -----------------------------------------------------------------------------
struct FortFields {void *id,*lat,*lon,*enabled,*raid,*display,*lockout,*team_lockout,*r_battle,*r_end,*slots,*disabled;};
FortFields &fort_fields(){
 static FortFields f{};static bool ok=false;if(ok)return f;
 void *k=cls("Holoholo.Rpc","PokemonFortProto"),*r=cls("Holoholo.Rpc","RaidInfoProto"),*d=cls("Holoholo.Rpc","GymDisplayProto");
 f.id=field_info(k,"FortId");f.lat=field_info(k,"Latitude");f.lon=field_info(k,"Longitude");f.enabled=field_info(k,"Enabled");
 f.raid=field_info(k,"RaidInfo");f.display=field_info(k,"GymDisplay");
 f.lockout=field_info(k,"DeployLockoutEndMs");f.team_lockout=field_info(k,"SameTeamDeployLockoutEndMs");
 f.r_battle=field_info(r,"RaidBattleMs");f.r_end=field_info(r,"RaidEndMs");
 f.slots=field_info(d,"SlotsAvailable");f.disabled=field_info(d,"DisableGymBattle");
 ok=true;return f;
}
// One MapGym as the policy sees it. `keep` decides from the id and position alone whether the rest is read.
template<class Keep>bool read_gym(void *gym,Gym &g,Keep keep){
 FortFields &f=fort_fields();
 Root fort(call(gym,"get_FortData"));if(!fort||klass(fort.get())!=cls("Holoholo.Rpc","PokemonFortProto"))return false;
 g=Gym{};g.fort_id=text(read<void*>(fort.get(),f.id));if(g.fort_id.empty())return false;
 g.lat=read<double>(fort.get(),f.lat);g.lon=read<double>(fort.get(),f.lon);
 if(!keep(g))return false;
 g.enabled=read<bool>(fort.get(),f.enabled);
 g.deploy_lockout_end_ms=read<int64_t>(fort.get(),f.lockout);g.same_team_lockout_end_ms=read<int64_t>(fort.get(),f.team_lockout);
 if(void *raid=read<void*>(fort.get(),f.raid)){g.raid_battle_ms=read<int64_t>(raid,f.r_battle);g.raid_end_ms=read<int64_t>(raid,f.r_end);}
 if(void *d=read<void*>(fort.get(),f.display)){const int32_t s=read<int32_t>(d,f.slots);g.slots=s>=0&&s<=6?s:-1;g.battle_disabled=read<bool>(d,f.disabled);}
 g.friendly=get_bool(gym,"get_IsFriendly");g.neutral=!g.friendly&&get_bool(gym,"get_IsNeutral");
 g.defending=defenders.forts.count(g.fort_id)>0;
 return true;
}
// The loaded gyms within the locked area. With `want`, returns that gym rooted (and its read in *found).
Root scan_gyms(std::vector<Gym> *out,const std::string *want=nullptr,Gym *found=nullptr,int *loaded=nullptr){
 fort_fields();  // a binding that no longer resolves is an error, not "no gyms"
 void *k=cls("Niantic.Holoholo.Gym","MapGym");
 Root arr=list_of(k);if(!arr)return Root();
 const double reach=double(session.command.radius_m)+100.0;
 const size_t n=array_length(arr.get());int unreadable=0;std::string first_error;
 for(size_t i=0;i<n&&i<600;++i){
  Root gym(element(arr.get(),i));
  if(!gym||klass(gym.get())!=k||!alive(gym.get()))continue;
  if(loaded)++*loaded;
  try{
   Gym g;
   const bool ok=read_gym(gym.get(),g,[&](const Gym &x){
    if(want)return x.fort_id==*want;
    return distance_m(session.anchor_lat,session.anchor_lon,x.lat,x.lon)<=reach;
   });
   if(!ok)continue;
   if(want){if(found)*found=g;return gym;}
   if(out)out->push_back(g);
  }catch(const Failure &f){if(!unreadable++)first_error=f.where;}
 }
 static std::string told;
 if(unreadable&&first_error!=told){told=first_error;diag("scan",std::to_string(unreadable)+" gyms unreadable: "+first_error);}
 return Root();
}
// The gym the game has open (IGymRootController), when one is.
struct GymScreen {bool active=false,friendly=false,neutral=false;std::string fort;int64_t raid_battle=0,raid_end=0;};
GymScreen gym_screen(){
 GymScreen r;Root rc=service("Niantic.Holoholo.Gym","IGymRootController");if(!rc)return r;
 r.active=get_bool(rc.get(),"get_IsActive");if(!r.active)return r;
 r.fort=text(call(rc.get(),"get_FortId"));
 r.friendly=get_bool(rc.get(),"get_IsFriendly");r.neutral=!r.friendly&&get_bool(rc.get(),"get_IsNeutral");
 if(get_bool(rc.get(),"get_HasRaidInfo")){
  Root raid(call(rc.get(),"get_RaidInfo"));
  if(raid){FortFields &f=fort_fields();r.raid_battle=read<int64_t>(raid.get(),f.r_battle);r.raid_end=read<int64_t>(raid.get(),f.r_end);}
 }
 return r;
}
Root approach_screen(){return screen(cls("Niantic.Holoholo.Gym.Approach","GymApproachGuiController"));}
Root prep_screen(){return screen(cls("Niantic.Holoholo.Gym","GymBattlePrepUIController"));}
Root continue_screen(){return screen(cls("Niantic.Holoholo.Gym.Battle","GymBattleContinueGuiController"));}
Root raid_approach(){return open_ui(cls_or_null("Niantic.Holoholo.Raid","RaidApproachUIController"));}
// The in-battle UI (VNext first; the older one where it is still used).
Root battle_ui(){
 if(Root ui=live(cls_or_null("Niantic.Holoholo.VNext","GymBattleUIVNext")))return ui;
 return live(cls_or_null("Niantic.Holoholo.Battle","GymBattleUI"));
}
// A game error dialog or the gym badge award still open over the map or the gym.
Root popup(){
 for(int i=0;i<2;++i){
  void *k=i==0?cls_or_null("Niantic.Holoholo.UI","GlobalErrorController"):cls_or_null("Niantic.Holoholo.GymBadges","GymBadgeAwardGuiController");
  Root s=screen(k);if(s&&!get_bool(s.get(),"get_IsFullyDismissed"))return s;
 }
 return Root();
}
// "Battle until defeated" (gym_repeat.cpp), when it is installed.
bool repeat_sample(PgrGymRepeatSample &s){
 if(!pgrazor_gym_repeat_api)return false;
 auto api=static_cast<const PgrGymRepeatApi*>(pgrazor_gym_repeat_api(PGR_GYM_REPEAT_API_VERSION));
 if(!api||api->size!=sizeof(PgrGymRepeatApi)||!api->sample)return false;
 std::memset(&s,0,sizeof(s));
 return api->sample(&s)==PGR_GR_OK&&s.ready;
}
// Ends a "Battle until defeated" session, so it does not start another round while Auto Gym leaves.
void repeat_stop(){
 if(!pgrazor_gym_repeat_api)return;
 auto api=static_cast<const PgrGymRepeatApi*>(pgrazor_gym_repeat_api(PGR_GYM_REPEAT_API_VERSION));
 if(api&&api->size==sizeof(PgrGymRepeatApi)&&api->stop)api->stop(owner);
}
bool repeat_running(const PgrGymRepeatSample &s){
 return s.state==pgr_gym_repeat::ST_ARMED||s.state==pgr_gym_repeat::ST_IN_ROUND||s.state==pgr_gym_repeat::ST_WON;
}
bool vgp_busy(){
 auto api=static_cast<const PgrVgpControllerApi*>(pgrazor_vgp_controller_api(1));
 if(!api||!api->sample)return false;
 PgrVgpControllerSample sample{};sample.version=1;sample.size=sizeof(sample);
 return api->sample(&sample)==0&&sample.phase!=PGR_VGC_PH_NONE;
}
// The game's generic modal dialog, when one is open: its title, else "".
Root open_modal(std::string *title){
 static void *modal=nullptr,*title_f=nullptr;
 if(!modal){title_f=field_info(cls("Niantic.Holoholo.UI","BaseModalDialog"),"titleText");modal=cls("Niantic.Holoholo.UI","ModalDialog");}
 Root s=open_ui(modal);
 if(s&&title){title->clear();try{if(void *t=read<void*>(s.get(),title_f))*title=text(call(t,"get_text"));}catch(const Failure&){}}
 return s;
}
// Answers an open modal with its OK, as tapping OK would; false if it was already answered.
bool press_modal_ok(void *modal){
 static void *pressed=nullptr,*clicked=nullptr;static int32_t ok=0;
 if(!pressed){void *base=cls("Niantic.Holoholo.UI","BaseModalDialog");pressed=method(base,"ButtonPressed",1);clicked=field_info(base,"buttonClicked");ok=enum_literal(cls("Niantic.Holoholo.UI","ModalEvent"),"OK");}
 if(read<bool>(modal,clicked))return false;
 int32_t e=ok;void *args[]={&e};invoke(pressed,modal,args);return true;
}
// Records each new modal once, so a dialog the flow does not expect shows up in the log.
void note_modal(){
 std::string title;Root m=open_modal(&title);
 if(!m){session.last_modal.clear();return;}
 if(title==session.last_modal)return;
 session.last_modal=title;diag("modal",title.empty()?"(untitled dialog)":title);
}

// The player's defenders, from the Pokémon bag: one CopyTo of get_AllPokemon (the path Smart healing
// uses; the bag's enumerator failed on a live game), every kDefenderRescanMs. Always returns false.
#include "defender_today.inc"
std::set<std::string> read_defending(int &scanned,std::string *roster=nullptr,const TodayData *data=nullptr,std::string *names=nullptr){
  Root bag=service("Niantic.Holoholo","IPokemonBag");require(bool(bag),"Pokémon bag");
  Root all(call(bag.get(),"get_AllPokemon"));require(bool(all),"Pokémon list");
  static void *pokemon_k=nullptr,*fort_f=nullptr;
  if(!fort_f){pokemon_k=cls("Holoholo.Rpc","PokemonProto");fort_f=field_info(pokemon_k,"deployedFortId_");}
  void *k=klass(all.get());
  const int n=unbox<int32_t>(invoke(method(k,"get_Count",0),all.get()));require(n>=0&&n<=30000,"Pokémon count");
  Root array(fn<void*(*)(void*,uintptr_t)>(exp("array_new"))(pokemon_k,uintptr_t(n)));require(bool(array),"Pokémon copy");
  int zero=0;void *args[]={array.get(),&zero};invoke(method(k,"CopyTo",2),all.get(),args);
  std::set<std::string> forts;
  for(int i=0;i<n;++i){
   void *pk=*reinterpret_cast<void**>(static_cast<char*>(array.get())+0x20+size_t(i)*8);
   if(!pk||klass(pk)!=pokemon_k)continue;
   const std::string id=text(read<void*>(pk,fort_f));if(id.empty()||!forts.insert(id).second||!roster)continue;
   try{
    uint64_t key=today_number<uint64_t>(pk,"id_","UInt64");
    int species=today_number<int32_t>(pk,"pokemonId_","Int32");
    int64_t age=-1;
    if(data&&data->ages.count(key))age=data->ages.at(key);
    else{
     try{int64_t duration=today_number<int64_t>(pk,"deployedDurationMs_","Int64");
     if(duration>0)age=duration/1000;}catch(const Failure&){}
    }
    if(!roster->empty())*roster+=",";
    *roster+=std::to_string(key)+":"+std::to_string(species)+":"+std::to_string(age);
   }catch(const Failure&){ /* Keep the count even when details are unavailable. */ }
  }
  // Match Today IDs in timer order when the bag lacks deployed fort IDs.
  if(forts.empty()&&data&&names&&!data->order.empty()){
   std::map<uint64_t,int> species;
   try{
    for(int i=0;i<n&&species.size()<data->ages.size();++i){
     void *pk=*reinterpret_cast<void**>(static_cast<char*>(array.get())+0x20+size_t(i)*8);
     if(!pk||klass(pk)!=pokemon_k)continue;
     auto key=today_number<uint64_t>(pk,"id_","UInt64");
     if(data->ages.count(key))species[key]=today_number<int32_t>(pk,"pokemonId_","Int32");
    }
   }catch(const Failure&){}
   for(auto id:data->order){
    if(!names->empty())*names+=",";
    *names+=std::to_string(species[id]);
   }
  }
  scanned=n;return forts;
}
// The Today cards are transient. Only associate numbers under the same card,
// never a wallet balance or a clock elsewhere in the scene.
int today_cards(void *k,std::string &timers){
 Root arr=list_of(k);
 size_t n=array_length(arr.get());
 if(!n||n>600)return -1;
 std::vector<TodayLabel> labels;
 int earned=-1,gyms=-1,coins=-1;
 for(size_t i=0;i<n;++i){
  Root label(element(arr.get(),i));
  if(!label||!alive(label.get()))continue;
  std::string s=text(call(label.get(),"get_text"));
  if(s.empty())continue;
  if(s=="Earned Today"||s=="Coins earned today"||s=="PokéCoins earned today")earned=int(labels.size());
  else if(s=="Pokémon in Gyms"||s=="Defending Pokémon")gyms=int(labels.size());
  else if(s=="PokéCoins")coins=int(labels.size());
  else if(!today_value_label(s))continue;
  labels.push_back({s,{int(i)}});
 }
 if(gyms<0&&(earned<0||coins<0))return -1;
 for(auto &l:labels){
  Root node(call(element(arr.get(),size_t(l.parents.front())),"get_transform"));
  l.parents.clear();
  for(int d=0;node&&d<10;++d){
   l.parents.push_back(unbox<int>(call(node.get(),"GetInstanceID")));
   node=Root(call(node.get(),"get_parent"));
  }
 }
 return today_values(labels,earned,coins,gyms,timers);
}
void observe_today(int64_t now){
 static int64_t next_read=0,next_bag=0;
 static int source=0;
 if(now<next_read)return;
 next_read=now+500;
 char config[80]{};uint32_t n=0;
 if(transport()->get_string(32,config,sizeof(config),&n)||n<3){today=TodayRefresh{};return;}
 const bool visibleOnly=!std::memcmp(config,"P1|",3)||!std::memcmp(config,"P3|",3);
 if(!visibleOnly&&(std::memcmp(config,"P4|",3)&&(std::memcmp(config,"D1|",3)&&std::memcmp(config,"D2|",3)))){today=TodayRefresh{};return;}
 if(!md)return;
 // In passive mode, only look for visible Today cards on a scheduled read.
 const bool passive=config[0]=='D';
 if(passive&&now<next_bag&&now<today.next&&!today.request&&today.next-now>60000)return;
 if(session.active){
  if(now<next_bag&&!today.request)return;
 }
 // Poll a pending Today request independently of other periodic scene scans.
 // The service read uses the shared map cache; only the visible-label fallback
 // needs a full scene search claim.
 next_read=now+1600;
 if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
 TodayData data;bool direct=false;
 if(visibleOnly)today=TodayRefresh{};
 else try{direct=refresh_today(now,data);}catch(const Failure& f){
  today.request=Root();
  emit("{\"phase\":\"today-refresh\",\"message\":"+quote("Automatic Today refresh unavailable: "+f.where)+"}");
 }
 if(!today.request)today.service=Root();
 source^=1;
 std::string timers;
 int amount=direct?data.coins:-1;
 if(direct)timers=data.timers;
 else if(!passive||now>=next_bag||today.next-now<=60000)try{
  void *k=source?cls_or_null("TMPro","TMP_Text"):cls_or_null("UnityEngine.UI","Text");
  if(!session.active&&k&&pgr_scene_claim())amount=today_cards(k,timers);
 }catch(const Failure&){}
 if(visibleOnly||(!direct&&!data.gyms&&amount<0&&!timers.empty())){
  // Keep partial card reads separate from inventory and deployment decisions.
  if(amount>=0||!timers.empty())
   emit("{\"phase\":\"today-goal\",\"bagRead\":0,\"coins\":"+std::to_string(amount)+",\"todayTimers\":"+quote(timers)+"}");
  return;
 }
 if(amount<0&&!data.gyms&&now<next_bag)return;
 int scanned=0;
 std::string roster,names;
 std::set<std::string> forts;
 // A valid Today result must survive an unavailable or still-loading inventory.
 try{forts=read_defending(scanned,&roster,data.gyms?&data:nullptr,&names);}
 catch(const Failure&){scanned=0;roster.clear();names.clear();}
 if(forts.empty()&&data.gyms&&!data.order.empty())today.next=now+90000;
 if(!scanned&&amount<0&&!data.gyms)return;
 next_bag=now+(scanned?30000:5000);
 std::string ids;
 for(auto &id:forts){if(!ids.empty())ids+=",";ids+=id;}
 emit("{\"phase\":\"today-goal\",\"bagRead\":"+std::to_string(scanned>0)+",\"gymsRead\":"+std::to_string(data.gyms)+",\"direct\":"+std::to_string(direct?1:0)+",\"todaySpecies\":"+quote(names)+",\"todayTimers\":"+quote(data.gyms?data.timers:timers)+",\"roster\":"+quote(roster)+",\"ids\":"+quote(ids)+",\"coins\":"+std::to_string(amount)+",\"timers\":"+quote(timers)+"}");
}
bool step_defenders(int64_t now){
 if(defenders.failures>=2)return false;
 if(defenders.done_ms&&now-defenders.done_ms<kDefenderRescanMs)return false;
 try{
  int n=0;auto forts=read_defending(n);
  defenders.forts.swap(forts);defenders.done_ms=now;defenders.failures=0;defenders.scanned=n;
  diag("defenders",gyms_text(int(defenders.forts.size()))+" already defended, "+std::to_string(n)+" Pokémon checked");
  return false;
 }catch(const Failure &f){
  ++defenders.failures;
  diag("defenders",std::string("check failed: ")+f.where);return false;
 }
}

// --- Stages ---------------------------------------------------------------------------------
std::string travel_extra(double lat,double lon){
 char buf[96];std::snprintf(buf,sizeof(buf),",\"travel\":%llu,\"latitude\":%.7f,\"longitude\":%.7f",(unsigned long long)session.travel_seq,lat,lon);return buf;
}
bool deploy_possible(int64_t now){return session.command.deploy&&defenders_known()&&now>=session.no_defender_until;}
std::string target_text(){return session.kind==Kind::Battle?"a gym to battle":"a gym to fill";}
void begin_leave(int64_t now,Why why,const std::string &message){
 if(session.repeat_armed&&why!=Why::Defeated){repeat_stop();session.repeat_armed=false;diag("repeat","stopped to leave");}
 session.why=why;session.leave_message=message;enter(Stage::Leave,now);status("leaving",message);
}
void raid_took(int64_t now,int64_t raid_end){
 skip(session.target.fort_id,now+raid_skip_ms(raid_end,wall_ms()));
 begin_leave(now,Why::Raid,"Raid boss took the gym; leaving");
}
// The gym is cleared: count it if this session fought it, then place a defender or move on.
void after_clear(int64_t now,bool ours){
 if(ours){on_defeated(session.tally);diag("defeated",session.target.fort_id);}
 session.won=ours;pgr_gym_battle_won(ours?session.target.fort_id.c_str():"");
 if(deploy_possible(now)){
  session.deploy_from=now;session.deploy_started=0;enter(Stage::Deploy,now);
  status("deploying",ours?"Gym defeated; placing a defender":"Placing a defender");return;
 }
 if(!ours)skip(session.target.fort_id,now+kFailSkipMs);
 next(now,ours?"Gym defeated ("+std::to_string(session.tally.defeated)+")":"Gym already cleared; moving on");
}
void step_scan(const Permission &p,int64_t now){
 const bool checking=session.command.deploy&&step_defenders(now);
 if(session.command.expected_defenders>=0&&(!defenders.scanned||int(defenders.forts.size())!=session.command.expected_defenders||!deploy_possible(now))){
  finish("done","Refresh defenders or check deployment settings");return;
 }
 if(now-session.last_scan<kScanMs)return;
 if(!p.map_ready){session.last_scan=now;if(session.message!="Waiting for the map")status("waiting","Waiting for the map");return;}
 if(session.stop_requested){finish("stopped","Stopped after "+gyms_text(session.tally.defeated));return;}
 if(!pgr_scene_claim())return;  // another scene search ran this frame: next frame
 session.last_scan=now;
 std::vector<Gym> found;int loaded=0;
 scan_gyms(&found,nullptr,nullptr,&loaded);
 for(auto it=quarantine.begin();it!=quarantine.end();)if(it->second<=now)it=quarantine.erase(it);else ++it;
 const int64_t wall=wall_ms();
 Kind kind=Kind::Skip;
 const int pick=select_target(found,p.lat,p.lon,session.command,quarantine,now,wall,session.anchor_lat,session.anchor_lon,deploy_possible(now),&kind);
 if(pick<0){
  if(session.command.expected_defenders>=0){finish("done","No eligible gym nearby");return;}
  if(!session.command.target_id.empty()){
   if(now-session.stage_ms<3000)return;
   finish("done","Selected gym unavailable or ineligible for Auto Gym");return;
  }
  if(!session.returned_to_anchor&&distance_m(p.lat,p.lon,session.anchor_lat,session.anchor_lon)>200){
   session.returned_to_anchor=true;session.target=Gym{};session.target.lat=session.anchor_lat;session.target.lon=session.anchor_lon;
   ++session.travel_seq;status("travel","Going back to the start to look for gyms",travel_extra(session.anchor_lat,session.anchor_lon));
   session.travel_deadline=now+int64_t(distance_m(p.lat,p.lon,session.anchor_lat,session.anchor_lon)/0.8*1000)+kLongTravelSlackMs;
   enter(Stage::Travel,now);return;
  }
  const std::string msg=checking&&session.command.deploy?"Checking your defenders":"No gyms to battle or fill nearby; waiting";
  if(session.message!=msg){
   int battle=0,fill=0,raid=0,held=0;
   for(const Gym &g:found){
    const Kind k=classify(g,wall,session.command.deploy);
    if(k==Kind::Battle)++battle;else if(k==Kind::Deploy)++fill;else if(raid_boss_active(g,wall))++raid;
    if(k!=Kind::Skip&&quarantine.count(g.fort_id))++held;
   }
   status("waiting",msg);
   diag("scan",std::to_string(loaded)+" gyms loaded, "+std::to_string(found.size())+" in the area: "+std::to_string(battle)+" to battle, "+
        std::to_string(fill)+" to fill, "+std::to_string(raid)+" raids, "+std::to_string(held)+" skipped for now");
  }
  return;
 }
 session.returned_to_anchor=false;
 session.target=found[size_t(pick)];session.kind=kind;session.vgp_closed=false;session.arrive_ms=session.close_ms=0;
 session.starts=session.restarts=session.completed_rounds=session.rounds=0;session.battled=session.repeat_armed=false;
 diag("target",std::string(kind==Kind::Battle?"battle ":"fill ")+session.target.fort_id+(session.target.neutral?" (neutral)":"")+
      (session.target.raid_battle_ms>wall?" (egg)":"")+", slots "+std::to_string(session.target.slots));
 const double d=distance_m(p.lat,p.lon,session.target.lat,session.target.lon);
 if(d<=kArriveM){status("waiting","At "+target_text());session.travel_deadline=now+kLongTravelSlackMs;enter(Stage::Travel,now);return;}
 ++session.travel_seq;
 status("travel",std::string(session.command.walk?"Walking to ":"Going to ")+target_text()+" ("+std::to_string(int(d))+" m)",
        travel_extra(session.target.lat,session.target.lon));
 session.travel_deadline=now+(session.command.walk?int64_t(d/0.8*1000):0)+kLongTravelSlackMs;
 enter(Stage::Travel,now);
}
void step_travel(const Permission &p,int64_t now){
 const bool to_anchor=session.target.fort_id.empty();
 const double d=distance_m(p.lat,p.lon,session.target.lat,session.target.lon);
 if(d>kArriveM&&now>session.travel_deadline){
  if(!to_anchor)skip(session.target.fort_id,now+kFailSkipMs);
  next(now,"Could not reach the gym; trying another");return;
 }
 if(to_anchor){if(d<=kArriveM)enter(Stage::Scan,now);return;}
 // Still worth it? Once the gym is loaded, its state is read again every few seconds.
 if(now-session.last_check>=kCheckMs&&p.map_ready&&pgr_scene_claim()){
  session.last_check=now;Gym g;
  if(scan_gyms(nullptr,&session.target.fort_id,&g)){
   const int64_t wall=wall_ms();
   if(raid_boss_active(g,wall)){skip(g.fort_id,now+raid_skip_ms(g.raid_end_ms,wall));next(now,"Raid boss took the gym; looking again");return;}
   if(classify(g,wall,deploy_possible(now))!=session.kind){next(now,"That gym changed; looking again");return;}
   session.target=g;
  }else if(d<=400){skip(session.target.fort_id,now+kFailSkipMs);next(now,"That gym is gone; looking again");return;}
 }
 if(d>kArriveM)return;
 if(!session.vgp_closed){
  if(!session.arrive_ms)session.arrive_ms=now;
  if(!session.close_ms&&(d<=kArriveCloseM||now-session.arrive_ms>=kArriveMaxWaitMs))session.close_ms=now;
  if(!session.close_ms||now-session.close_ms<kArriveSettleMs){
   if(session.message!="Arriving at the gym")status("waiting","Arriving at the gym");return;
  }
  if(session.command.walk&&vgp_busy()&&now-session.close_ms<kVgpFinishMs){
   if(session.message!="Waiting for Autopilot to finish")status("waiting","Waiting for Autopilot to finish");return;
  }
  session.vgp_closed=true;
 }
 if(session.command.cooldown_ms>0){if(session.message!="Waiting for cooldown")status("waiting","Waiting for cooldown");return;}
 if(!p.map_ready)return;
 if(session.kind==Kind::Deploy){session.deploy_from=now;session.deploy_started=0;enter(Stage::Deploy,now);status("deploying","Placing a defender");return;}
 enter(Stage::Heal,now);
}
void step_heal(int64_t now){
 if(pgr_heal_busy()&&now-session.stage_ms<kHealWaitMs){if(session.message!="Healing before the battle")status("waiting","Healing before the battle");return;}
 enter(Stage::Open,now);
}
void step_open(const Permission &p,int64_t now){
 const GymScreen r=gym_screen();
 if(r.active){
  if(r.fort!=session.target.fort_id){begin_leave(now,Why::Failed,"Another gym opened; leaving");return;}
  if(raid_boss_active(r.raid_battle,r.raid_end,wall_ms())){raid_took(now,r.raid_end);return;}
  if(approach_screen()){status("opening","At the gym");enter(Stage::Approach,now);return;}
 }
 note_modal();
 if(now-session.stage_ms>kOpenTimeoutMs){skip(session.target.fort_id,now+kFailSkipMs);begin_leave(now,Why::Failed,"The gym did not open; trying another");return;}
 if(r.active||session.taps>=3||now-session.last_tap<kTapRetryMs||!p.map_ready)return;
 Gym g;Root gym=scan_gyms(nullptr,&session.target.fort_id,&g);
 if(!gym){skip(session.target.fort_id,now+kFailSkipMs);next(now,"That gym is gone; looking again");return;}
 const int64_t wall=wall_ms();
 if(raid_boss_active(g,wall)){skip(g.fort_id,now+raid_skip_ms(g.raid_end_ms,wall));next(now,"Raid boss took the gym; looking again");return;}
 session.target=g;
 if(g.friendly||g.neutral){after_clear(now,false);return;}
 if(classify(g,wall,false)!=Kind::Battle){skip(g.fort_id,now+kFailSkipMs);next(now,"That gym cannot be battled; looking again");return;}
 if(distance_m(p.lat,p.lon,g.lat,g.lon)>kRangeM){skip(g.fort_id,now+kFailSkipMs);next(now,"Too far from the gym; trying another");return;}
 if(get_bool(gym.get(),"get_InGymState"))return;  // still closing from before
 call(gym.get(),"OnTapped");++session.taps;session.last_tap=now;status("opening","Opening the gym");
}
void step_approach(int64_t now){
 if(prep_screen()){enter(Stage::Prep,now);return;}
 const GymScreen r=gym_screen();
 if(!r.active||r.fort!=session.target.fort_id){
  if(!session.gone_ms)session.gone_ms=now;
  if(now-session.gone_ms>=kGoneMs){
   if(session.battled){enter(Stage::Battle,now);return;}  // a round ended on the map: Battle reads the gym
   skip(session.target.fort_id,now+kFailSkipMs);begin_leave(now,Why::Failed,"The gym closed; trying another");
  }
  return;
 }
 session.gone_ms=0;
 if(raid_boss_active(r.raid_battle,r.raid_end,wall_ms())){raid_took(now,r.raid_end);return;}
 if(r.neutral||r.friendly){
  if(session.battled){begin_leave(now,Why::Defeated,"Gym defeated; leaving");return;}
  if(deploy_possible(now)){begin_leave(now,Why::Cleared,"Gym already cleared; leaving");return;}
  skip(session.target.fort_id,now+kFailSkipMs);begin_leave(now,Why::Failed,"Gym already cleared; leaving");return;
 }
 PgrGymRepeatSample s{};
 if(session.repeat_armed&&repeat_sample(s)&&repeat_running(s)){enter(Stage::Battle,now);return;}  // it presses the next round
 if(session.stop_requested){begin_leave(now,Why::Stop,"Stopping");return;}
 {
  // A dialog after ClickBattle is the game refusing the battle (a fainted team, the gym busy and the like).
  std::string title;
  if(Root modal=open_modal(&title)){
   if(session.presses==0)return;  // not ours; wait for it to close
   diag("battle-refused",title.empty()?"(untitled dialog)":title);
   press_modal_ok(modal.get());skip(session.target.fort_id,now+kFailSkipMs);
   ++session.refusals_in_row;session.leave_message=title;
   begin_leave(now,Why::Refused,title.empty()?"The game refused the battle":title);return;
  }
 }
 if(now-session.stage_ms>kApproachTimeoutMs||session.presses>=3){
  if(now-session.last_tap>=kTapRetryMs){skip(session.target.fort_id,now+kFailSkipMs);begin_leave(now,Why::Failed,"The battle did not start; trying another");}
  return;
 }
 if(now-session.last_tap<kTapRetryMs)return;
 if(session.starts>=kMaxStarts){skip(session.target.fort_id,now+kFailSkipMs);begin_leave(now,Why::Failed,"The gym held out; trying another");return;}
 Root gui=approach_screen();if(!gui||!on_top(gui.get()))return;
 call(gui.get(),"ClickBattle");++session.presses;session.last_tap=now;status("battle",session.battled?"Next round":"Starting a battle");
}
void step_prep(int64_t now){
 const GymScreen r=gym_screen();
 if(r.active&&r.fort==session.target.fort_id&&raid_boss_active(r.raid_battle,r.raid_end,wall_ms())){raid_took(now,r.raid_end);return;}
 Root gui=prep_screen();
 if(!gui){
  if(approach_screen()){if(now-session.stage_ms>=kGoneMs)enter(Stage::Approach,now);return;}  // the team screen was closed
  if(!r.active){if(!session.gone_ms)session.gone_ms=now;if(now-session.gone_ms>=kGoneMs)enter(session.battled?Stage::Battle:Stage::Approach,now);return;}
  if(now-session.stage_ms>kPrepTimeoutMs){skip(session.target.fort_id,now+kFailSkipMs);begin_leave(now,Why::Failed,"The team screen did not open; trying another");}
  return;
 }
 session.gone_ms=0;
 if(session.stop_requested){begin_leave(now,Why::Stop,"Stopping");return;}
 if(now-session.stage_ms>kPrepTimeoutMs){skip(session.target.fort_id,now+kFailSkipMs);begin_leave(now,Why::Failed,"The battle did not start; trying another");return;}
 static void *button_f=nullptr;if(!button_f)button_f=field_info(cls("Niantic.Holoholo.Gym","GymBattlePrepUIController"),"battleButton");
 void *button=read<void*>(gui.get(),button_f);
 const bool can=button&&alive(button)&&get_bool(button,"get_interactable");
 if(!can){
  // The game keeps Battle disabled when the team cannot fight (all fainted).
  if(!session.blocked_ms)session.blocked_ms=now;
  if(now-session.blocked_ms>=kTeamBlockedMs){begin_leave(now,Why::Team,"Team can't battle; heal first");return;}
  if(session.message!="Waiting for the battle team")status("battle","Waiting for the battle team");
  return;
 }
 session.blocked_ms=0;
 if(now-session.last_tap<kTapRetryMs||!on_top(gui.get()))return;
 PgrGymRepeatSample s{};
 session.repeat_sessions=repeat_sample(s)?s.sessions:0;
 // This press arms "Battle until defeated" (its hook takes every press that is not its own).
 call(gui.get(),"Battle");++session.presses;++session.starts;session.last_tap=now;if(!session.gym_ms)session.gym_ms=now;session.battled=true;session.battle_ms=now;
 session.refusals_in_row=0;
 status("battle",session.starts>1?"Battling the gym (round "+std::to_string(session.starts)+")":"Battling the gym");
 enter(Stage::Battle,now);session.last_tap=now;
}
// A gym gets kGymTimeMs of battling from the first round (wins and lost rounds alike).
bool gym_time_up(int64_t now){return session.gym_ms&&now-session.gym_ms>kGymTimeMs;}
void step_battle(const Permission &p,int64_t now){
 const int64_t wall=wall_ms();
 const GymScreen r=gym_screen();
 const bool ours=r.active&&r.fort==session.target.fort_id;
 if(ours&&raid_boss_active(r.raid_battle,r.raid_end,wall)){raid_took(now,r.raid_end);return;}
 if(raid_boss_active(session.target,wall)){raid_took(now,session.target.raid_end_ms);return;}  // the egg hatched
 PgrGymRepeatSample s{};const bool rep=repeat_sample(s);
 if(rep&&!session.repeat_armed&&s.sessions>session.repeat_sessions&&now-session.battle_ms<30000){
  session.rounds=0;session.repeat_armed=true;diag("repeat","Battle until defeated took the battle");
 }
 // Repeat counters restart after healing. Count only new results, including the final sample.
 if(rep&&session.repeat_armed&&int(s.rounds)>session.rounds)
  session.completed_rounds+=int(s.rounds)-session.rounds;
 if(rep&&session.repeat_armed&&repeat_running(s)){
  const int rounds=int(s.rounds);
  if(rounds!=session.rounds||session.message.rfind("Battling",0)!=0){
   if(rounds>session.rounds)on_round_won(session.tally);
   session.rounds=rounds;status("battle",rounds>0?"Battling the gym ("+std::to_string(rounds)+(rounds==1?" round won)":" rounds won)"):"Battling the gym");
  }
  if(gym_time_up(now)){skip(session.target.fort_id,now+kSlowGymSkipMs);begin_leave(now,Why::Failed,"Gym not falling; trying another");}
  return;
 }
 if(rep&&session.repeat_armed){
  // Its session for this gym ended: why.
  session.repeat_armed=false;session.repeat_sessions=s.sessions;
  diag("repeat",std::string("ended: ")+pgr_gym_repeat::end_reason_label(pgr_gym_repeat::EndReason(s.last_end)));
  switch(round_from_repeat_end(s.last_end)){
   case Round::Raid:raid_took(now,session.target.raid_end_ms);return;
   case Round::Loss:
    ++session.completed_rounds;
    // A lost round: heal and go again at the same gym; kMaxLossesInRow in a row ends the session.
    if(session.stop_requested){begin_leave(now,Why::Stop,"Stopping");return;}
    on_loss(session.tally);
    if(session.tally.losses_in_row>=kMaxLossesInRow){begin_leave(now,Why::Loss,"Lost "+std::to_string(kMaxLossesInRow)+" rounds in a row; stopping");return;}
    if(gym_time_up(now)){skip(session.target.fort_id,now+kSlowGymSkipMs);begin_leave(now,Why::Failed,"Gym not falling; trying another");return;}
    status("battle","Lost a round; trying again");enter(Stage::Heal,now);return;
   default:break;  // cleared, or ended some other way: the screens decide
  }
 }
 if(ours&&(r.neutral||r.friendly)){begin_leave(now,Why::Defeated,"Gym defeated; leaving");return;}
 if(prep_screen()){if(now-session.battle_ms>=kPrepStuckMs)enter(Stage::Prep,now);return;}  // Battle did not start it
 if(ours&&approach_screen()){
  // A round ended and the gym still has defenders; nobody is repeating: press the next round.
  if(now-session.stage_ms<kRoundSettleMs)return;
  if(session.stop_requested){begin_leave(now,Why::Stop,"Stopping");return;}
  enter(Stage::Approach,now);return;
 }
 if(!r.active){
  // Back on the map: the battle ended or the game closed it.
  if(!p.map_ready)return;
  if(!session.gone_ms)session.gone_ms=now;
  if(now-session.gone_ms<kGoneMs)return;
  Gym g;
  if(scan_gyms(nullptr,&session.target.fort_id,&g)){
   session.target=g;
   if(raid_boss_active(g,wall)){skip(g.fort_id,now+raid_skip_ms(g.raid_end_ms,wall));next(now,"Raid boss took the gym; moving on");return;}
   if(g.neutral||g.friendly){after_clear(now,true);return;}
  }
  if(++session.restarts>2){skip(session.target.fort_id,now+kFailSkipMs);next(now,"The game closed the battle; trying another");return;}
  status("opening","Back to the gym");enter(Stage::Open,now);return;
 }
 session.gone_ms=0;
 if(gym_time_up(now)){skip(session.target.fort_id,now+kSlowGymSkipMs);begin_leave(now,Why::Failed,"Gym not falling; trying another");}
}
// Back to the map from whatever gym screen is open, one press at a time, then on.
void left(int64_t now){
 switch(session.why){
  case Why::Defeated:after_clear(now,true);return;
  case Why::Cleared:after_clear(now,false);return;
  case Why::Loss:finish("error","Lost "+std::to_string(kMaxLossesInRow)+" rounds in a row");return;
  case Why::Stop:finish("stopped","Stopped after "+gyms_text(session.tally.defeated));return;
  case Why::Team:finish("error","Team can't battle; heal first");return;
  case Why::Refused:
   if(session.refusals_in_row>=2){finish("error",session.leave_message.empty()?"The game refused the battle":"Stopped: "+session.leave_message);return;}
   next(now,"Battle refused; trying another");return;
  case Why::Raid:next(now,"Left: a raid boss took the gym");return;
  default:next(now,session.leave_message);return;
 }
}
void step_leave(const Permission &p,int64_t now){
 std::string title;Root modal=open_modal(&title);
 Root pop=modal?Root():popup();
 const GymScreen r=gym_screen();
 if(!modal&&!pop&&!r.active&&p.map_ready){left(now);return;}
 if(now-session.stage_ms>kLeaveTimeoutMs){finish("error","Could not leave the gym; check the game");return;}
 if(now-session.last_tap<kActionMs||session.presses>=12)return;
 auto pressed=[&](const std::string &what){++session.presses;session.last_tap=now;diag("leave",what);};
 // A confirmation the game asks (for example to quit the battle) is answered with its OK.
 if(modal){if(press_modal_ok(modal.get()))pressed(title.empty()?std::string("pressed OK"):"pressed OK: "+title);return;}
 if(pop){if(on_top(pop.get())){dismiss(pop.get());pressed("closed a popup");}return;}
 if(Root ui=continue_screen()){call(ui.get(),"LeaveBattle");pressed("left between defenders");return;}
 if(Root ui=prep_screen()){call(ui.get(),"ExitPressed");pressed("closed the team screen");return;}
 if(Root ui=approach_screen()){if(on_top(ui.get())){call(ui.get(),"OnBackButtonPressed");pressed("closed the gym");}return;}
 if(Root ui=raid_approach()){call(ui.get(),"OnBackButtonPressed");pressed("closed the raid screen");return;}
 // Still fighting: only a raid boss or a stop quits a battle; otherwise its results lead back to the gym.
 if(session.why==Why::Raid||session.why==Why::Stop||session.why==Why::Failed){
  if(Root ui=battle_ui()){
   Root button(call(ui.get(),"get_SurrenderButton"));
   if(button&&alive(button.get())){call(button.get(),"TrySurrender");pressed("surrendered the battle");}
   else{call(ui.get(),"PressBackButton");pressed("pressed the battle back button");}
  }
 }
}
void step_deploy(const Permission &p,int64_t now){
 // Java turns Gym automation's deploy on only while there is no cooldown to wait for.
 if(session.command.cooldown_ms>0){session.deploy_started=0;if(session.message!="Waiting for cooldown")status("waiting","Waiting for cooldown");return;}
 // A just-beaten gym is locked for placing a while (DeployLockoutEndMs). That lock is the winner's own
 // window, so a gym this session won is placed in at once; for any other gym (or if the server refuses
 // the winner) wait there for a short lock, come back later for a long one. The 45 s wait starts after.
 const int64_t wall=wall_ms();
 if(session.lockout_end>wall){
  const int64_t left=session.lockout_end-wall;
  if(left>kMaxLockoutWaitMs){
   skip(session.target.fort_id,now+left);
   diag("deploy","locked "+std::to_string(left/1000)+" s; coming back");
   next(now,"Gym locked; coming back later");return;
  }
  session.deploy_started=0;
  const std::string m="Gym locked; placing in "+std::to_string((left+999)/1000)+" s";
  if(now-session.last_heartbeat>=kHeartbeatMs||session.message.rfind("Gym locked",0)!=0)status("deploying",m);
 }else if(!session.deploy_started){session.deploy_started=now;if(session.message!="Placing a defender")status("deploying","Placing a defender");}
 const PgrGymDeployNote note=pgr_gym_last_deploy();
 if(note.outcome!=0&&int64_t(note.at)>=session.deploy_from){
  const std::string &id=session.target.fort_id;
  if(note.outcome==-2){
   session.no_defender_until=now+kNoDefenderMs;skip(id,now+kDeployDeclinedSkipMs);
   next(now,"No #Gym Pokémon to place; battling only");return;
  }
  if(note.fort==id&&note.outcome!=1&&session.won&&session.winner_lock>wall){
   // Refused inside the winner window: it is a lock for this player too after all; wait it out.
   session.won=false;pgr_gym_battle_won("");session.lockout_end=std::max(session.lockout_end,session.winner_lock);
   session.deploy_from=now;session.deploy_started=0;diag("deploy","refused during the winner lock; waiting for it");return;
  }
  if(note.fort==id){
   if(note.outcome==1){++session.tally.deployed;defenders.forts.insert(id);next(now,"Defender placed ("+std::to_string(session.tally.deployed)+")");return;}
   skip(id,now+kDeployDeclinedSkipMs);next(now,"Defender not accepted; moving on");return;
  }
 }
 if(session.deploy_started&&now-session.deploy_started>=kDeployWaitMs){
  // A gym won here is still empty: come back once its lock is over rather than in 30 minutes.
  skip(session.target.fort_id,now+(session.won&&session.winner_lock>wall?session.winner_lock-wall+5000:kDeployDeclinedSkipMs));
  diag("deploy","no outcome for "+session.target.fort_id+" in "+std::to_string(kDeployWaitMs/1000)+" s");
  next(now,"No defender placed; moving on");return;
 }
 // Someone else took the gym meanwhile.
 if(now-session.last_check>=kCheckMs&&p.map_ready&&pgr_scene_claim()){
  session.last_check=now;Gym g;
  if(scan_gyms(nullptr,&session.target.fort_id,&g)){
   if(!g.friendly&&!g.neutral){next(now,"The gym was taken; moving on");return;}
   const int64_t both=std::max(g.deploy_lockout_end_ms,g.same_team_lockout_end_ms);
   if(both>wall&&both!=session.winner_lock)
    diag("deploy","lockout "+std::to_string(std::max<int64_t>(0,g.deploy_lockout_end_ms-wall)/1000)+" s, same-team "+
     std::to_string(std::max<int64_t>(0,g.same_team_lockout_end_ms-wall)/1000)+" s"+(session.won?", won here: trying anyway":""));
   session.winner_lock=both;
   const int64_t lock=session.won?0:both;
   if(lock>session.lockout_end)session.lockout_end=lock;
  }
 }
}

void step(const Permission &p,int64_t now){
 if(now-session.last_step<kStepMs)return;session.last_step=now;
 switch(session.stage){
  case Stage::Scan:step_scan(p,now);break;
  case Stage::Travel:step_travel(p,now);break;
  case Stage::Heal:step_heal(now);break;
  case Stage::Open:step_open(p,now);break;
  case Stage::Approach:step_approach(now);break;
  case Stage::Prep:step_prep(now);break;
  case Stage::Battle:step_battle(p,now);break;
  case Stage::Leave:step_leave(p,now);break;
  case Stage::Deploy:step_deploy(p,now);break;
  case Stage::Settle:if(now-session.stage_ms>=kSettleMs&&p.map_ready)enter(Stage::Scan,now);break;
  default:break;
 }
}
// Stop is honoured right away while only looking or travelling; at a gym its screens are closed before a
// battle starts, and a battle (with its repeated rounds) or a defender being placed finishes first.
// Waiting to place (a locked gym, the cooldown) is on the map with nothing in flight, so a stop ends there too.
bool stop_point(){return session.stage==Stage::Scan||session.stage==Stage::Travel||session.stage==Stage::Settle||session.stage==Stage::Heal||(session.stage==Stage::Deploy&&!session.deploy_started);}
// Stop leaves the gym at once, mid-battle too.
bool stop_leaves(){return session.stage==Stage::Open||session.stage==Stage::Approach||session.stage==Stage::Prep||session.stage==Stage::Battle;}

}  // namespace

bool pgr_auto_gym_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid()))return session.active;
 if(owner&&owner!=tid)return session.active;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 owner=tid;if(metadata)md=metadata;
 const Permission p=read_permission();
 if(!p.coherent)return session.active;
 const int64_t now=clock_ms();
 if(p.foreground&&p.coords&&(!p.valid||(session.active&&session.command.expected_defenders>=0))){
  try{observe_today(now);}catch(...){ /* Missing UI or bag data cannot authorize a gym. */ }
 }
 if(!session.active){
  if(!p.valid||!p.command.running||p.command.token<=finished_token)return false;
  if(!p.foreground||!p.coords)return false;
  session=Session{};session.active=true;session.command=p.command;enter(Stage::Scan,now);
  session.anchor_lat=p.lat;session.anchor_lon=p.lon;
  pgr_gym_allow_neutral(session.command.deploy);
  status("scanning","Looking for gyms");
 }
 if(p.empty||!p.valid||p.command.token!=session.command.token){finish("stopped","Stopped");return false;}
 if(!p.foreground){finish("stopped","Stopped: the game left the foreground");return false;}
 session.command.cooldown_ms=p.command.cooldown_ms;
 if(!p.command.running&&!session.stop_requested){
  session.stop_requested=true;
  if(!stop_point()&&!stop_leaves())status(session.phase.c_str(),"Stopping after this gym");
 }
 if(!p.coords)return true;
 try{
  if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
  require(md!=nullptr,"shared metadata");
  if(session.stop_requested&&stop_point()){finish("stopped","Stopped after "+gyms_text(session.tally.defeated));return false;}
  if(session.stop_requested&&stop_leaves()&&session.stage!=Stage::Leave)begin_leave(now,Why::Stop,"Stopping");
  step(p,now);
  heartbeat(now);
 }catch(const Failure &f){
  diag("diagnostic",std::string(stage_name(session.stage))+": "+f.where);
  finish("error","Auto Gym stopped: "+f.where);
 }catch(...){finish("error","Auto Gym stopped: native failure");}
 return session.active;
}
void pgr_auto_gym_stop(uint64_t){if(session.active)finish("stopped","Stopped");}
bool pgr_auto_gym_between_battles(){
 return session.active&&(session.stage==Stage::Scan||session.stage==Stage::Travel||session.stage==Stage::Settle);
}
bool pgr_auto_gym_vgp_window(){
 return pgr_auto_gym_between_battles()&&session.command.walk&&!session.vgp_closed;
}
bool pgr_auto_gym_deploy_window(){
 return session.active&&session.stage==Stage::Deploy&&session.command.cooldown_ms==0;
}
