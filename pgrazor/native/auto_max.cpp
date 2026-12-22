#include "auto_max.h"
#include "auto_max_policy.h"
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
#include <string>
#include <time.h>
#include <unistd.h>
#include <vector>

// Auto Max. Each battle is the game's own flow, pressed through its own handlers:
//   MapStation.OnTap -> StationInteractionGuiController.EnterLobby (the Battle button; the game charges
//   the Max Particles) -> BreadLobbyGuiController, where BreadPrepPartyPanel.ReadyPressed readies the
//   game's recommended party -> BreadBattleGuiController (the Dynamax auto attack fights it; Java turns
//   it on for the session) -> BreadBattleResolveGuiController: after a win the game may ask for a Pokémon
//   to station at the Power Spot (its picker's own Clicked, then OnStationContinueClick, or
//   OnSkipStationingClick), then the reward summary's "Go to bonus challenge" button starts the catch
//   -> the encounter (Auto throw throws; Java turns it on for the session) -> the catch summary, then the
//   next Power Spot. The reward summary's coin "Exchange" upgrade is never pressed.
// Everything is resolved by name with reflection; no hooks and no fixed addresses. Managed objects are
// rooted only within a tick.
namespace {
using namespace pgr_auto_max;
using namespace pgr_shared_meta;

struct Failure {std::string where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(const void *p){require(p!=nullptr,"missing runtime export");return reinterpret_cast<F>(const_cast<void*>(p));}

PgrBootBinding boot{};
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
std::string typename_of(void *type){char *p=fn<char*(*)(void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
void *field_info(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);return f;}
void *field_class(void *f){void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));require(k,"field class");return k;}
template<class T>T read(void *o,void *f){T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
void *method(void *k,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);return m;}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(klass(o),name,n),o,args);}
template<class T>T unbox(void *o){require(o,"boxed value");T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");std::memcpy(&v,p,sizeof(v));return v;}
// The only instance field of k whose type is exactly type_name.
void *field_of_type(void *k,const char *type_name){
 void *found=nullptr,*iter=nullptr;
 while(void *f=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(k,&iter)){
  if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
  if(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))!=type_name)continue;
  require(!found,type_name);found=f;
 }
 require(found,type_name);return found;
}
int enum_literal(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)==0x8050,name);int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);return n;}
int enum_literal_or(void *k,const char *name,int fallback){try{return enum_literal(k,name);}catch(const Failure&){return fallback;}}
// A managed string as UTF-8 (dialog titles carry "Pokémon").
std::string text(void *s,int max=256){
 if(!s)return {};const int n=fn<int(*)(void*)>(exp("string_length"))(s);if(n<=0||n>max)return {};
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
// The loaded objects of a class: the unsorted search from scene_cache.h when the game has it.
Root list_of(void *k){
 if(void *fast=pgr_scene_find_all_method()){int32_t unsorted=0;void *args[]={type_object(k),&unsorted};return Root(invoke(fast,nullptr,args));}
 return find_active(k);
}
size_t array_length(void *a){return a?fn<size_t(*)(void*)>(exp("array_length"))(a):0;}
void *element(void *a,size_t i){return reinterpret_cast<void**>(static_cast<char*>(a)+32)[i];}
int32_t gui_state(void *gui){
 static void *f=nullptr;if(!f)f=field_info(cls("Niantic.Holoholo.NUI","GuiController"),"currentState");
 return read<int32_t>(gui,f);
}
// The first instance of a screen class in the given GuiController states (1 opening, 2 open).
Root screen(void *k,bool opening_too=false){
 static void *find=nullptr;if(!find)find=method(cls("UnityEngine","Resources"),"FindObjectsOfTypeAll",1);
 void *args[]={type_object(k)};Root arr(invoke(find,nullptr,args));if(!arr)return Root();
 const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<16;++i){
  void *o=element(arr.get(),i);if(!o||!alive(o))continue;
  const int32_t s=gui_state(o);
  if(s==2||(opening_too&&s==1))return Root(o);
 }
 return Root();
}
Root live(void *k){
 Root arr=find_active(k);if(!arr)return Root();
 const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<16;++i){void *o=element(arr.get(),i);if(o&&alive(o))return Root(o);}
 return Root();
}
// A CanvasGroup the player can see: its object active and mostly opaque.
bool shown(void *group){
 if(!group||!alive(group))return false;
 Root go(call(group,"get_gameObject"));if(!go||!unbox<bool>(call(go.get(),"get_activeInHierarchy")))return false;
 return unbox<float>(call(group,"get_alpha"))>0.5f;
}
// The first active button under a component: the game's own PgoButton, else a Unity Button.
Root button_in(void *component,bool *pgo){
 if(!component||!alive(component))return Root();
 Root go(call(component,"get_gameObject"));if(!go)return Root();
 for(int i=0;i<2;++i){
  void *k=i==0?cls("Niantic.Holoholo.UI","PgoButton"):cls("UnityEngine.UI","Button");
  bool inactive=false;void *args[]={type_object(k),&inactive};  // GetComponentInChildren(Type, bool) is the only 2-argument overload
  Root b(call(go.get(),"GetComponentInChildren",2,args));
  if(b&&alive(b.get())){if(pgo)*pgo=i==0;return b;}
 }
 return Root();
}
// Presses the button under a component as a tap on it would: a PgoButton's OnClick, or a Unity
// Button's Press. False when there is none, or it is disabled.
bool press_button_in(void *component){
 bool pgo=false;Root b=button_in(component,&pgo);
 if(!b||!unbox<bool>(call(b.get(),"get_isActiveAndEnabled")))return false;
 if(pgo){
  if(!unbox<bool>(call(b.get(),"get_Interactable")))return false;
  Root event(call(b.get(),"get_OnClick"));if(!event)return false;
  call(event.get(),"Invoke");return true;
 }
 if(!unbox<bool>(call(b.get(),"IsInteractable")))return false;
 call(b.get(),"Press");return true;
}
// "alpha a, active, PgoButton" for the resolve diagnostic.
std::string describe_group(void *group){
 if(!group||!alive(group))return "missing";
 std::string out;char buf[32];
 try{
  Root go(call(group,"get_gameObject"));
  std::snprintf(buf,sizeof(buf),"alpha %.2f",double(unbox<float>(call(group,"get_alpha"))));out=buf;
  out+=go&&unbox<bool>(call(go.get(),"get_activeInHierarchy"))?", active":", inactive";
  bool pgo=false;Root b=button_in(group,&pgo);out+=b?(pgo?", PgoButton":", Button"):", no button";
 }catch(const Failure &f){out+=" ("+f.where+")";}
 return out;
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
enum class Stage {Idle,Scan,Travel,Heal,Open,Station,Lobby,Leave,Battle,Resolve,Encounter,Settle};
const char *stage_name(Stage s){
 switch(s){case Stage::Scan:return "scan";case Stage::Travel:return "travel";case Stage::Heal:return "heal";case Stage::Open:return "open";
  case Stage::Station:return "station";case Stage::Lobby:return "lobby";case Stage::Leave:return "leave";case Stage::Battle:return "battle";
  case Stage::Resolve:return "resolve";case Stage::Encounter:return "encounter";case Stage::Settle:return "settle";default:return "idle";}
}
constexpr int64_t kHeartbeatMs=4500,kScanMs=1500,kStepMs=250,kArriveM=30,kTapRetryMs=6000,kOpenTimeoutMs=30000;
constexpr int64_t kStationTimeoutMs=25000,kLobbyTimeoutMs=300000,kBattleTimeoutMs=600000,kResolveTimeoutMs=120000,kEncounterTimeoutMs=300000;
constexpr int64_t kSettleMs=2500,kHealWaitMs=30000,kSkipMs=600000,kUnderMinSkipMs=900000,kLossSkipMs=1800000,kLongTravelSlackMs=180000;
constexpr int64_t kBeatenSkipMs=24LL*60*60*1000;  // a battle fought to the end is not fought again
constexpr int64_t kVgpFinishMs=15000;
constexpr int64_t kArriveCloseM=10,kArriveMaxWaitMs=12000,kArriveSettleMs=1000;
constexpr int64_t kStationRetryMs=4000;constexpr int kMaxStationAttempts=3;
// A Power Spot hands out its Max Particles when its screen opens (LootStation); the screen is closed
// once that has had time to land. A visited spot is not visited again for kMpVisitSkipMs.
constexpr int64_t kCollectSettleMs=2500,kMpVisitSkipMs=3600000;
constexpr int64_t kActionMs=1500,kReadyRetryMs=5000,kReadyGiveUpMs=20000,kGoneMs=4000,kLeaveTimeoutMs=20000;
constexpr int64_t kSummaryTimeoutMs=60000,kSummaryGraceMs=2000,kDefeatCloseMs=3000,kResolveFallbackMs=30000,kAfterStationMs=15000,kNoEncounterMs=8000,kResolveDescribeMs=5000;

struct Session {
 bool active=false,stop_requested=false;
 Command command;
 Stage stage=Stage::Idle;
 int64_t stage_ms=0,last_step=0,last_scan=0,last_heartbeat=0,last_tap=0,travel_deadline=0,gone_ms=0,ready_ms=0;
 uint64_t travel_seq=0;
 bool has_anchor=false,returned_to_anchor=false;double anchor_lat=0,anchor_lon=0;
 bool vgp_closed=false;int64_t arrive_ms=0,close_ms=0;
 Candidate target;int taps=0,presses=0;
 bool readied=false,won=false,lost=false,encounter_seen=false,finish_after_leave=false;
 int station_step=0;  // 0 choose, 1 picked, 2 confirmed (watched), 3 done
 int station_attempts=0;std::vector<uint64_t> station_tried;  // Pokémon ids already offered this battle
 bool collecting=false;  // the target is a Power Spot visited only to collect its Max Particles
 bool mp_done=false;     // the daily Max Particle limit or the MP capacity was reached this session
 MpTotals mp_seen;bool mp_known=false;  // the totals the last Power Spot screen showed
 int mp_visits=0;int64_t mp_idle_ms=0;  // a collect-only session: Power Spots visited, and since when none is left
 std::string last_mp_seen;
 bool resolve_described=false;
 int64_t station_answer_ms=0;
 int64_t resolve_open_ms=0,summary_ms=0,encounter_closed_ms=0,map_back_ms=0;
 int battles=0,losses_in_row=0;
 std::string phase,message,leave_message,last_modal;
};
Session session;
uint64_t finished_token=0;
std::map<std::string,int64_t> quarantine;  // battle key -> skip until (boot clock); kept across sessions
std::map<std::string,int64_t> mp_quarantine;  // station id -> no Max Particle visit until (boot clock)
Levels levels;bool levels_ready=false;

void emit(const std::string &json,const char *kind="auto-max"){
 auto tr=transport();if(!tr||!tr->emit)return;
 PgrRuntimeTransportString s[]={{kind,uint32_t(std::strlen(kind))},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,s,2);
}
std::string quote(const std::string &s){std::string o="\"";for(unsigned char c:s){if(c=='"'||c=='\\')o+='\\';if(c>=32)o+=char(c);}return o+"\"";}
void status(const char *phase,const std::string &message,const std::string &extra=""){
 if(!session.command.token)return;
 emit("{\"token\":"+quote(std::to_string(session.command.token))+",\"phase\":"+quote(phase)+",\"message\":"+quote(message)+
      ",\"completed\":"+std::to_string(session.battles)+extra+"}");
 session.phase=phase;session.message=message;session.last_heartbeat=clock_ms();
}
void diag(const char *phase,const std::string &detail){emit("{\"token\":"+quote(std::to_string(session.command.token))+",\"phase\":"+quote(phase)+",\"detail\":"+quote(detail)+"}");}
void heartbeat(int64_t now){
 if(!session.active||now-session.last_heartbeat<kHeartbeatMs)return;
 status(session.phase=="travel"?"walking":session.phase.empty()?"scanning":session.phase.c_str(),session.message.empty()?"Auto Max active":session.message);
}
std::string battles_text(int n){return std::to_string(n)+(n==1?" Max Battle":" Max Battles");}
std::string target_text(){return std::string(tier_text(session.target.tier))+" Max Battle";}
void finish(const char *phase,const std::string &message){
 if(session.command.token){finished_token=std::max(finished_token,session.command.token);status(phase,message);}
 session=Session{};
}
void enter(Stage s,int64_t now){session.stage=s;session.stage_ms=now;session.taps=0;session.presses=0;session.last_tap=0;session.gone_ms=0;}
void next(int64_t now,const std::string &why){
 if(session.command.max_battles>0&&session.battles>=session.command.max_battles){finish("done","Finished "+battles_text(session.battles));return;}
 if(session.stop_requested){finish("stopped","Stopped after "+battles_text(session.battles));return;}
 session.target=Candidate{};session.readied=session.won=session.lost=session.encounter_seen=session.collecting=false;session.station_step=0;
 session.ready_ms=session.resolve_open_ms=session.summary_ms=session.encounter_closed_ms=session.map_back_ms=0;session.resolve_described=false;session.station_answer_ms=0;session.station_attempts=0;session.station_tried.clear();
 session.vgp_closed=false;session.arrive_ms=session.close_ms=0;
 enter(Stage::Settle,now);if(!why.empty())status("next",why);
}

// --- Game reads -----------------------------------------------------------------------------
struct StationFields {void *id,*name,*lat,*lng,*details,*player_status,*available,*inactive,*d_seed,*d_end,*d_level,*d_pokemon,*d_complete;int32_t completed=-1;};
StationFields &station_fields(){
 static StationFields f{};static bool ok=false;if(ok)return f;
 void *k=cls("Niantic.Holoholo.Bread","StationProto"),*d=cls("Niantic.Holoholo.Bread","BreadBattleDetailProto");
 f.id=field_info(k,"Id");f.lat=field_info(k,"Lat");f.lng=field_info(k,"Lng");f.details=field_info(k,"BattleDetails");
 try{f.name=field_info(k,"Name");}catch(const Failure&){f.name=nullptr;}
 f.player_status=field_info(k,"PlayerBattleStatus");f.available=field_info(k,"IsBreadBattleAvailable");f.inactive=field_info(k,"IsInactive");
 f.d_seed=field_info(d,"BreadBattleSeed");f.d_end=field_info(d,"BattleWindowEndMs");f.d_level=field_info(d,"BattleLevel");
 f.d_pokemon=field_info(d,"BattlePokemon");f.d_complete=field_info(d,"Complete");
 f.completed=enum_literal(field_class(f.player_status),"Completed");
 if(!levels_ready){
  void *lk=field_class(f.d_level);static const char *stars[6]={"_1","_2","_3","_4","_5","_6"};
  for(int i=0;i<6;++i)levels.star[i]=enum_literal_or(lk,stars[i],-1);
  levels.dough=enum_literal_or(lk,"BreadDoughBattleLevel1",-1);levels.special=enum_literal_or(lk,"BreadSpecialBattleLevel1",-1);
  levels_ready=true;
 }
 ok=true;return f;
}
// The Power Spot's current battle, when there is one the player has not finished.
bool read_battle(void *proto,int64_t wall,Candidate &c){
 StationFields &f=station_fields();
 if(!read<bool>(proto,f.available)||read<bool>(proto,f.inactive))return false;
 if(read<int32_t>(proto,f.player_status)==f.completed)return false;
 void *d=read<void*>(proto,f.details);if(!d||read<bool>(d,f.d_complete))return false;
 const int64_t end=read<int64_t>(d,f.d_end);if(end>0&&end<=wall)return false;
 c.level=read<int32_t>(d,f.d_level);c.tier=classify(c.level,levels);if(c.tier<0)return false;
 c.end_ms=end;
 if(void *pk=read<void*>(d,f.d_pokemon)){try{c.species=unbox<int32_t>(call(pk,"get_PokemonId"));}catch(const Failure&){c.species=0;}}
 c.station_id=text(read<void*>(proto,f.id));
 if(f.name){try{c.name=text(read<void*>(proto,f.name));}catch(const Failure&){c.name.clear();}}
 c.key=c.station_id+"|"+std::to_string(read<int64_t>(d,f.d_seed));
 c.lat=read<double>(proto,f.lat);c.lon=read<double>(proto,f.lng);
 return !c.station_id.empty();
}
// Power Spots with a battle the game has loaded nearby. When `want` is given, returns that one rooted.
// With `mp`, also lists the Power Spots showing Max Particles (MapStation.MpAvailable); with
// `want_station`, returns that Power Spot whatever it shows.
Root scan(std::vector<Candidate> *out,const std::string *want,int *spots=nullptr,std::vector<MpSpot> *mp=nullptr,const std::string *want_station=nullptr){
 StationFields &sf=station_fields();  // a binding that no longer resolves is an error, not "no battles"
 Root arr=list_of(cls("Niantic.Holoholo.Map","MapStation"));if(!arr)return Root();
 const int64_t wall=wall_ms();const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<400;++i){
  Root station(element(arr.get(),i));
  if(!station||!alive(station.get()))continue;
  if(spots)++*spots;
  try{
   Root proto(call(station.get(),"get_StationProto"));if(!proto)continue;
   if(want_station&&text(read<void*>(proto.get(),sf.id))==*want_station)return station;
   if(mp){  // its own try: a failed Max Particle read must not hide this Power Spot's battle
    try{
     if(unbox<bool>(call(station.get(),"get_MpAvailable"))){
      MpSpot m;m.station_id=text(read<void*>(proto.get(),sf.id));m.lat=read<double>(proto.get(),sf.lat);m.lon=read<double>(proto.get(),sf.lng);
      if(!m.station_id.empty())mp->push_back(m);
     }
    }catch(const Failure &f){static bool told=false;if(!told){told=true;diag("max-particles",std::string("availability unreadable: ")+f.where);}}
   }
   Candidate c;if(!read_battle(proto.get(),wall,c))continue;
   if(want&&*want==c.key)return station;
   if(out)out->push_back(c);
  }catch(const Failure&){continue;}
 }
 return Root();
}
bool encounter_open(){
 Root gui=live(cls("Niantic.Holoholo.Encounter","EncounterGuiController"));
 return gui&&unbox<bool>(call(gui.get(),"get_IsOpen"));
}
Root station_screen(){return screen(cls("Niantic.Holoholo.Station","StationInteractionGuiController"));}
Root lobby_screen(){return screen(cls("Niantic.Holoholo.Bread","BreadLobbyGuiController"),true);}
Root battle_screen(){return screen(cls("Niantic.Holoholo.Bread","BreadBattleGuiController"),true);}
Root resolve_screen(){return screen(cls("Niantic.Holoholo.Bread","BreadBattleResolveGuiController"),true);}
// The Max Particle totals an IBreadMpService reports.
MpTotals mp_totals_of(void *mp){
 require(mp,"Max Particle service");
 MpTotals t;
 t.total=unbox<int32_t>(call(mp,"get_TotalMp"));t.capacity=unbox<int32_t>(call(mp,"get_MpCapacity"));
 t.today=unbox<int32_t>(call(mp,"get_MpCollectedToday"));t.limit=unbox<int32_t>(call(mp,"get_MpDailyLimit"));
 return t;
}
// The totals an open Power Spot screen shows.
MpTotals mp_totals(void *gui){
 static void *mp_f=nullptr;if(!mp_f)mp_f=field_of_type(cls("Niantic.Holoholo.Station","StationInteractionGuiController"),"Niantic.Holoholo.Bread.IBreadMpService");
 return mp_totals_of(read<void*>(gui,mp_f));
}
bool vgp_busy(){
 auto api=static_cast<const PgrVgpControllerApi*>(pgrazor_vgp_controller_api(1));
 if(!api||!api->sample)return false;
 PgrVgpControllerSample sample{};sample.version=1;sample.size=sizeof(sample);
 return api->sample(&sample)==0&&sample.phase!=PGR_VGC_PH_NONE;
}
// The game's generic modal dialog, when one is open: its title, else "".
Root open_modal(std::string *title){
 static void *modal=nullptr,*title_f=nullptr;static bool is_screen=false;
 if(!modal){
  void *k=cls("Niantic.Holoholo.UI","ModalDialog");title_f=field_info(cls("Niantic.Holoholo.UI","BaseModalDialog"),"titleText");
  is_screen=fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(cls("Niantic.Holoholo.NUI","GuiController"),k);
  modal=k;
 }
 Root s=is_screen?screen(modal):live(modal);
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
int lobby_players(void *lobby_gui,int64_t *join_end){
 static void *proto_f=nullptr,*players_f=nullptr,*join_f=nullptr;
 if(!proto_f){
  proto_f=field_of_type(cls("Niantic.Holoholo.Bread","BreadLobbyGuiController"),"Niantic.Holoholo.Bread.BreadLobbyProto");
  void *k=cls("Niantic.Holoholo.Bread","BreadLobbyProto");players_f=field_info(k,"Players");join_f=field_info(k,"PlayerJoinEndMs");
 }
 void *proto=read<void*>(lobby_gui,proto_f);if(!proto)return -1;
 if(join_end)*join_end=read<int64_t>(proto,join_f);
 void *players=read<void*>(proto,players_f);if(!players)return -1;
 return read<int32_t>(players,field_info(klass(players),"count"));
}

bool vgp_mp_totals(MpTotals *out);
// A collect-only session ends here: today's limit or the capacity is reached, or no Power Spot is left.
// "stopped" when it could not collect anything, so the caller does not count it as done.
bool collect_only_over(bool idle,int64_t now){
 // The service cannot always be read from the map; the last Power Spot screen is as good.
 MpTotals t;bool known=vgp_mp_totals(&t);
 if(!known&&session.mp_known){t=session.mp_seen;known=true;}
 if(known&&!t.room()){finish("done",(t.daily_done()?"Today's limit reached (":"Max Particles full (")+std::to_string(t.total)+" of "+std::to_string(t.capacity)+")");return true;}
 if(session.mp_done){finish("done","No room for more Max Particles");return true;}
 if(!idle){session.mp_idle_ms=0;return false;}
 if(!session.mp_idle_ms){session.mp_idle_ms=now;status("waiting","Looking for Power Spots with Max Particles");return false;}
 if(now-session.mp_idle_ms<kCollectIdleMs)return false;
 if(session.mp_visits)finish("done","Visited "+std::to_string(session.mp_visits)+(session.mp_visits==1?" Power Spot":" Power Spots")+(known?"; have "+std::to_string(t.total)+", today "+std::to_string(t.today)+" of "+std::to_string(t.limit):""));
 else finish("stopped","No Power Spots with Max Particles nearby");
 return true;
}
// --- Stages ---------------------------------------------------------------------------------
std::string travel_extra(double lat,double lon){
 char buf[96];std::snprintf(buf,sizeof(buf),",\"travel\":%llu,\"latitude\":%.7f,\"longitude\":%.7f",(unsigned long long)session.travel_seq,lat,lon);return buf;
}
void step_scan(const Permission &p,int64_t now){
 if(now-session.last_scan<kScanMs)return;session.last_scan=now;
 if(!p.map_ready){if(session.message!="Waiting for the map")status("waiting","Waiting for the map");return;}
 if(session.stop_requested){finish("stopped","Stopped after "+battles_text(session.battles));return;}
 std::vector<Candidate> found;std::vector<MpSpot> mp;int spots=0;
 const bool want_mp=session.command.collect&&!session.mp_done;
 scan(&found,nullptr,&spots,want_mp?&mp:nullptr);
 for(auto it=quarantine.begin();it!=quarantine.end();)if(it->second<=now)it=quarantine.erase(it);else ++it;
 for(auto it=mp_quarantine.begin();it!=mp_quarantine.end();)if(it->second<=now)it=mp_quarantine.erase(it);else ++it;
 const int pick=select_target(found,p.lat,p.lon,session.command,quarantine,now,wall_ms(),
                              session.has_anchor,session.anchor_lat,session.anchor_lon);
 // Max Particles: a Power Spot showing them is visited first when it is nearer than the next battle,
 // or when there is no battle to go to.
 const int mp_pick=want_mp?select_mp_spot(mp,p.lat,p.lon,session.command,mp_quarantine,now,session.has_anchor,session.anchor_lat,session.anchor_lon):-1;
 if(want_mp){
  const std::string seen=std::to_string(spots)+" Power Spots, "+std::to_string(mp.size())+" with Max Particles"+(mp_pick<0&&!mp.empty()?" (all visited recently or out of range)":"");
  if(seen!=session.last_mp_seen){session.last_mp_seen=seen;diag("scan",seen);}
 }
 if(session.command.collect_only()&&collect_only_over(mp_pick<0,now))return;
 if(mp_pick>=0){
  const MpSpot &m=mp[size_t(mp_pick)];const double dm=distance_m(p.lat,p.lon,m.lat,m.lon);
  if(pick<0||dm<distance_m(p.lat,p.lon,found[size_t(pick)].lat,found[size_t(pick)].lon)){
   session.returned_to_anchor=false;session.target=Candidate{};session.target.key="mp|"+m.station_id;session.target.station_id=m.station_id;
   session.target.lat=m.lat;session.target.lon=m.lon;session.collecting=true;session.vgp_closed=false;session.arrive_ms=session.close_ms=0;
   if(dm<=kArriveM){status("arrived","At a Power Spot with Max Particles");session.travel_deadline=now+kLongTravelSlackMs;enter(Stage::Travel,now);return;}
   ++session.travel_seq;
   status("travel",std::string(session.command.walk?"Walking to ":"Going to ")+"collect Max Particles ("+std::to_string(int(dm))+" m)",travel_extra(m.lat,m.lon));
   session.travel_deadline=now+(session.command.walk?int64_t(dm/0.8*1000):0)+kLongTravelSlackMs;
   enter(Stage::Travel,now);return;
  }
 }
 if(session.command.collect_only())return;
 if(pick<0){
  if(session.command.radius_m>0&&session.has_anchor&&!session.returned_to_anchor&&
     distance_m(p.lat,p.lon,session.anchor_lat,session.anchor_lon)>200){
   session.returned_to_anchor=true;session.target=Candidate{};session.target.lat=session.anchor_lat;session.target.lon=session.anchor_lon;
   ++session.travel_seq;status("travel","Going back to the start to look for Power Spots",travel_extra(session.anchor_lat,session.anchor_lon));
   session.travel_deadline=now+int64_t(distance_m(p.lat,p.lon,session.anchor_lat,session.anchor_lon)/0.8*1000)+kLongTravelSlackMs;
   enter(Stage::Travel,now);return;
  }
  const std::string msg=spots==0?"No Power Spots nearby; waiting":found.empty()?"No Max Battles at the nearby Power Spots; waiting":
                        "No Max Battles of the chosen kind nearby; waiting";
  if(session.message!=msg){status("waiting",msg);diag("scan",std::to_string(spots)+" Power Spots, "+std::to_string(found.size())+" with a battle");}
  return;
 }
 session.returned_to_anchor=false;
 session.target=found[size_t(pick)];session.vgp_closed=false;session.arrive_ms=session.close_ms=0;
 diag("target","level "+std::to_string(session.target.level)+" ("+tier_text(session.target.tier)+"), boss #"+std::to_string(session.target.species)+
      ", station "+session.target.station_id);
 const double d=distance_m(p.lat,p.lon,session.target.lat,session.target.lon);
 if(d<=kArriveM){status("arrived","At a "+target_text());session.travel_deadline=now+kLongTravelSlackMs;enter(Stage::Travel,now);return;}
 ++session.travel_seq;
 status("travel",std::string(session.command.walk?"Walking to a ":"Going to a ")+target_text()+" ("+std::to_string(int(d))+" m)",
        travel_extra(session.target.lat,session.target.lon));
 session.travel_deadline=now+(session.command.walk?int64_t(d/0.8*1000):0)+kLongTravelSlackMs;
 enter(Stage::Travel,now);
}
void step_travel(const Permission &p,int64_t now){
 if(session.stop_requested){finish("stopped","Stopped after "+battles_text(session.battles));return;}
 const bool to_anchor=session.target.key.empty();
 const double d=distance_m(p.lat,p.lon,session.target.lat,session.target.lon);
 if(d>kArriveM&&now>session.travel_deadline){
  if(session.collecting)mp_quarantine[session.target.station_id]=now+kSkipMs;
  else if(!to_anchor)quarantine[session.target.key]=now+kSkipMs;
  next(now,"Could not reach the Power Spot in time; trying another");return;
 }
 if(!to_anchor&&session.target.end_ms>0&&session.target.end_ms-wall_ms()<kArrivalMarginMs){
  quarantine[session.target.key]=now+kSkipMs;next(now,"That Max Battle ends too soon; trying another");return;
 }
 if(to_anchor){if(d<=kArriveM)enter(Stage::Scan,now);return;}
 if(!session.collecting&&now-session.last_scan>=3000){
  session.last_scan=now;
  if(p.map_ready&&!scan(nullptr,&session.target.key)&&d<=400){quarantine[session.target.key]=now+kSkipMs;next(now,"That Max Battle is gone; looking for another");return;}
 }
 if(d>kArriveM)return;
 if(!session.vgp_closed){
  if(!session.arrive_ms)session.arrive_ms=now;
  if(!session.close_ms&&(d<=kArriveCloseM||now-session.arrive_ms>=kArriveMaxWaitMs))session.close_ms=now;
  if(!session.close_ms||now-session.close_ms<kArriveSettleMs){
   if(session.message!="Arriving at the Power Spot")status("arrived","Arriving at the Power Spot");return;
  }
  if(session.command.walk&&vgp_busy()&&now-session.close_ms<kVgpFinishMs){
   if(session.message!="Waiting for Autopilot to finish")status("arrived","Waiting for Autopilot to finish");return;
  }
  session.vgp_closed=true;
 }
 if(session.command.cooldown_ms>0){if(session.message!="Waiting for cooldown")status("cooldown","Waiting for cooldown");return;}
 if(!p.map_ready)return;
 enter(session.collecting?Stage::Open:Stage::Heal,now);
}
void step_heal(int64_t now){
 if(pgr_heal_busy()&&now-session.stage_ms<kHealWaitMs){if(session.message!="Healing before the battle")status("healing","Healing before the battle");return;}
 enter(Stage::Open,now);
}
void step_open(const Permission &p,int64_t now){
 if(station_screen()){status("opening","At the Power Spot");enter(Stage::Station,now);return;}
 note_modal();
 if(now-session.stage_ms>kOpenTimeoutMs){
  if(session.collecting)mp_quarantine[session.target.station_id]=now+kSkipMs;else quarantine[session.target.key]=now+kSkipMs;
  next(now,"The Power Spot did not open; trying another");return;
 }
 if(session.taps>=3||now-session.last_tap<kTapRetryMs||!p.map_ready)return;
 if(session.collecting){
  Root spot=scan(nullptr,nullptr,nullptr,nullptr,&session.target.station_id);
  if(!spot){mp_quarantine[session.target.station_id]=now+kSkipMs;next(now,"");return;}
  void *args[]={nullptr,nullptr};call(spot.get(),"OnTap",2,args);
  ++session.taps;session.last_tap=now;status("opening","Collecting Max Particles");return;
 }
 Root station=scan(nullptr,&session.target.key);
 if(!station){quarantine[session.target.key]=now+kSkipMs;next(now,"That Max Battle is gone; looking for another");return;}
 void *args[]={nullptr,nullptr};call(station.get(),"OnTap",2,args);
 // Opening a Power Spot collects its Max Particles whatever it is opened for; it keeps showing them
 // for a while after, so it is not visited again just to collect.
 mp_quarantine[session.target.station_id]=now+kMpVisitSkipMs;
 ++session.taps;session.last_tap=now;status("opening","Opening the Power Spot");
}
// Back to the map from whatever Power Spot screen is still open, then on to the next one.
void begin_leave(int64_t now,const std::string &message,bool finish_after){
 session.leave_message=message;session.finish_after_leave=finish_after;enter(Stage::Leave,now);
}
void step_station(const Permission &p,int64_t now){
 if(lobby_screen()){status("lobby","In the lobby");enter(Stage::Lobby,now);return;}
 if(battle_screen()){enter(Stage::Battle,now);return;}
 note_modal();
 Root gui=station_screen();
 if(!gui){
  if(!p.map_ready)return;  // the lobby is loading
  if(!session.gone_ms)session.gone_ms=now;
  if(now-session.gone_ms>=kGoneMs){
   if(session.collecting){mp_quarantine[session.target.station_id]=now+kMpVisitSkipMs;next(now,"");}
   else{quarantine[session.target.key]=now+kSkipMs;next(now,"The Power Spot closed before the lobby; trying another");}
  }
  return;
 }
 session.gone_ms=0;
 if(session.collecting){
  // The Max Particles land as the screen opens; give them a moment, note the totals, close.
  if(now-session.stage_ms<kCollectSettleMs)return;
  mp_quarantine[session.target.station_id]=now+kMpVisitSkipMs;++session.mp_visits;
  try{
   const MpTotals t=mp_totals(gui.get());session.mp_seen=t;session.mp_known=true;
   diag("max-particles","collected; "+t.text());
   if(t.daily_done()||t.full()){
    session.mp_done=true;status("collecting",t.daily_done()?"Daily Max Particle limit reached":"Max Particles full");
   }
  }catch(const Failure &f){diag("max-particles",std::string("totals unavailable: ")+f.where);}
  call(gui.get(),"ReturnToMap");begin_leave(now,"Collected Max Particles",false);return;
 }
 if(now-session.stage_ms>kStationTimeoutMs){
  quarantine[session.target.key]=now+kSkipMs;call(gui.get(),"ReturnToMap");
  begin_leave(now,"The lobby did not open; trying another",false);return;
 }
 // A dialog after Battle is the game refusing the battle ("You need at least one Dynamax Pokémon!",
 // not enough Max Particles and the like). The same would happen at every Power Spot: stop with its text.
 {
  std::string title;
  if(Root modal=open_modal(&title)){
   if(session.presses==0)return;  // not ours; wait for it to close
   diag("join-refused",title.empty()?"(untitled dialog)":title);
   press_modal_ok(modal.get());call(gui.get(),"ReturnToMap");
   begin_leave(now,title.empty()?"Stopped: the game did not allow the battle":"Stopped: "+title,true);return;
  }
 }
 if(session.presses>=3||now-session.last_tap<kTapRetryMs)return;
 if(session.presses==0){
  // The game charges Max Particles when the battle starts; check there are enough before joining.
  static void *mp_f=nullptr;if(!mp_f)mp_f=field_of_type(cls("Niantic.Holoholo.Station","StationInteractionGuiController"),"Niantic.Holoholo.Bread.IBreadMpService");
  if(void *mp=read<void*>(gui.get(),mp_f)){
   int32_t level=session.target.level;bool remote=false;void *args[]={&level,&remote};
   const bool enough=unbox<bool>(call(mp,"EnoughMpToJoinBattleInLobby",2,args));
   int total=-1,cost=-1;
   try{total=unbox<int32_t>(call(mp,"get_TotalMp"));void *a2[]={&level,&remote};cost=unbox<int32_t>(call(mp,"MpToJoinBattleInLobby",2,a2));}catch(const Failure&){}
   diag("max-particles","have "+std::to_string(total)+", battle costs "+std::to_string(cost)+(enough?"":"; not enough"));
   if(!enough){
    call(gui.get(),"ReturnToMap");
    begin_leave(now,"Stopped: not enough Max Particles for a "+target_text()+(total>=0?" ("+std::to_string(total)+" MP)":""),true);return;
   }
  }
 }
 call(gui.get(),"EnterLobby");++session.presses;session.last_tap=now;status("joining","Joining the "+target_text());
}
void step_lobby(const Permission &p,int64_t now){
 if(battle_screen()){status("battle","Battling the "+target_text());enter(Stage::Battle,now);return;}
 if(resolve_screen()){enter(Stage::Resolve,now);return;}
 note_modal();
 Root gui=lobby_screen();
 if(!gui){
  if(!p.map_ready&&!station_screen())return;
  if(!session.gone_ms)session.gone_ms=now;
  if(now-session.gone_ms<kGoneMs)return;
  diag("lobby-closed",session.readied?"the lobby closed after Ready without a battle":"the lobby closed before Ready");
  quarantine[session.target.key]=now+kSkipMs;
  if(Root s=station_screen())call(s.get(),"ReturnToMap");
  begin_leave(now,"The Max Battle did not start; trying another",false);return;
 }
 session.gone_ms=0;
 int64_t join_end=0;const int players=lobby_players(gui.get(),&join_end);
 const int64_t wall=wall_ms();
 if(session.stop_requested&&!session.readied){
  call(gui.get(),"BackButtonPressed");begin_leave(now,"Stopped after "+battles_text(session.battles),true);return;
 }
 if(now-session.stage_ms>kLobbyTimeoutMs){
  call(gui.get(),"BackButtonPressed");quarantine[session.target.key]=now+kSkipMs;
  begin_leave(now,"The lobby did not start a battle; trying another",false);return;
 }
 if(now-session.last_tap<kActionMs)return;
 Root panel=live(cls("Niantic.Holoholo.Bread","BreadPrepPartyPanel"));
 bool ready_shown=false;
 if(panel){static void *rf=nullptr;if(!rf)rf=field_info(cls("Niantic.Holoholo.Bread","BreadPrepPartyPanel"),"readyButtonCanvasGroup");ready_shown=shown(read<void*>(panel.get(),rf));}
 if(session.readied&&ready_shown&&now-session.ready_ms>=kReadyRetryMs){
  // Ready was pressed but the button is still there: the party could not be readied.
  if(now-session.ready_ms>=kReadyGiveUpMs||session.presses>=3){
   diag("ready-refused","the Ready button stayed after "+std::to_string(session.presses)+" press(es)");
   call(gui.get(),"BackButtonPressed");quarantine[session.target.key]=now+kSkipMs;
   begin_leave(now,"Stopped: the battle party could not get ready. Heal or revive your Max Pokémon, then start again",true);return;
  }
  call(panel.get(),"ReadyPressed");++session.presses;session.last_tap=now;return;
 }
 if(session.readied){
  const std::string msg="Ready; waiting for the battle ("+std::to_string(players<0?0:players)+(players==1?" trainer)":" trainers)");
  if(session.message!=msg)status("lobby",msg);
  return;
 }
 switch(lobby_action(players<0?0:players,session.command.min_players,false,join_end,wall)){
  case LobbyAction::Ready:
   if(!ready_shown){if(session.message!="Waiting for the battle party")status("lobby","Waiting for the battle party");return;}
   call(panel.get(),"ReadyPressed");session.readied=true;session.ready_ms=now;++session.presses;session.last_tap=now;
   status("lobby","Ready with "+std::to_string(players)+(players==1?" trainer":" trainers"));return;
  case LobbyAction::Leave:
   diag("lobby-leave",std::to_string(players)+" of "+std::to_string(session.command.min_players)+" trainers when the lobby closed");
   call(gui.get(),"BackButtonPressed");quarantine[session.target.key]=now+kUnderMinSkipMs;
   begin_leave(now,"Not enough trainers ("+std::to_string(players)+"/"+std::to_string(session.command.min_players)+"); trying another",false);return;
  case LobbyAction::Wait:
  default:{
   const std::string msg="Waiting for trainers ("+std::to_string(players<0?0:players)+"/"+std::to_string(session.command.min_players)+")";
   if(session.message!=msg)status("lobby",msg);
   return;
  }
 }
}
void step_leave(const Permission &p,int64_t now){
 // A confirmation the game asks after Back (for example "leave the lobby?") is answered with its OK.
 std::string title;
 if(Root m=open_modal(&title)){
  if(session.presses<4&&now-session.last_tap>=kActionMs&&press_modal_ok(m.get())){
   ++session.presses;session.last_tap=now;diag("leave-confirm",title.empty()?"pressed OK":"pressed OK: "+title);
  }
  return;
 }
 if(Root s=station_screen()){if(now-session.last_tap>=kTapRetryMs){call(s.get(),"ReturnToMap");session.last_tap=now;}return;}
 const bool screens=lobby_screen()||battle_screen();
 if(!screens&&p.map_ready){
  if(session.finish_after_leave){finish("stopped",session.leave_message);return;}
  next(now,session.leave_message);return;
 }
 if(now-session.stage_ms>kLeaveTimeoutMs){finish("error","Stopped: could not leave the Power Spot screens; check the game");}
}
void step_battle(int64_t now){
 if(resolve_screen()){enter(Stage::Resolve,now);return;}
 if(encounter_open()){session.won=true;session.losses_in_row=0;status("catching","Catching the Max Battle Pokémon");enter(Stage::Encounter,now);return;}
 if(now-session.stage_ms>kBattleTimeoutMs){finish("error","Stopped: the Max Battle did not finish");return;}
}
void step_resolve(const Permission &p,int64_t now){
 if(encounter_open()){session.won=true;session.losses_in_row=0;status("catching","Catching the Max Battle Pokémon");enter(Stage::Encounter,now);return;}
 note_modal();
 Root gui=resolve_screen();
 if(!gui){
  if(Root s=station_screen()){if(now-session.last_tap>=kTapRetryMs){call(s.get(),"ReturnToMap");session.last_tap=now;}return;}
  if(!p.map_ready)return;
  if(session.lost){
   if(session.losses_in_row>=kMaxLossesInRow){finish("stopped","Stopped after "+std::to_string(kMaxLossesInRow)+" lost Max Battles in a row");return;}
   next(now,"Lost; trying another");return;
  }
  if(!session.map_back_ms)session.map_back_ms=now;
  if(now-session.map_back_ms<kNoEncounterMs)return;  // between the results and the encounter
  if(session.won){
   ++session.battles;quarantine[session.target.key]=now+kBeatenSkipMs;
   next(now,"Max Battle "+std::to_string(session.battles)+" done (no catch)");return;
  }
  quarantine[session.target.key]=now+kSkipMs;next(now,"The Max Battle ended without a result; trying another");return;
 }
 session.map_back_ms=0;
 if(now-session.stage_ms>kResolveTimeoutMs){finish("error","Stopped: the Max Battle results did not close");return;}
 const int32_t state=gui_state(gui.get());
 if(state!=2)return;
 if(!session.resolve_open_ms)session.resolve_open_ms=now;
 void *k=cls("Niantic.Holoholo.Bread","BreadBattleResolveGuiController");
 static void *status_f=nullptr;static int32_t victory=0,unset=0,active=0;
 if(!status_f){status_f=field_of_type(k,"Niantic.Holoholo.VNext.BattleStatus");void *sk=field_class(status_f);
  victory=enum_literal(sk,"Victory");unset=enum_literal(sk,"Unset");active=enum_literal(sk,"Active");}
 const int32_t result=read<int32_t>(gui.get(),status_f);
 if(result==unset||result==active)return;
 if(now-session.last_tap<kActionMs)return;
 if(result!=victory){
  if(!session.lost){
   session.lost=true;++session.battles;++session.losses_in_row;quarantine[session.target.key]=now+kLossSkipMs;
   diag("result","battle status "+std::to_string(result));
   status("lost",session.losses_in_row>=kMaxLossesInRow?"Lost again":"Lost; skipping this Power Spot");
  }
  if(now-session.resolve_open_ms>=kDefeatCloseMs&&session.presses<3){call(gui.get(),"Close");++session.presses;session.last_tap=now;}
  return;
 }
 if(!session.won){session.won=true;session.losses_in_row=0;status("won","Won the "+target_text());}
 // Skipping asks "Do you want to skip placing a Pokémon at this Power Spot?" first. Only that question, right
 // after our own skip, gets an OK; unanswered it holds up the catch and stays over the map afterwards.
 if(session.station_step==3&&now-session.station_answer_ms<kAfterStationMs){
  std::string title;
  if(Root m=open_modal(&title))if(press_modal_ok(m.get())){session.station_step=4;session.last_tap=session.station_answer_ms=now;diag("station","skip confirmed");return;}
 }
 // 1. The Power Spot asks for a Pokémon to station there.
 static void *pickers_f=nullptr,*parent_f=nullptr,*summary_f=nullptr,*challenge_f=nullptr,*clicked_f=nullptr;
 if(!pickers_f){
  pickers_f=field_info(k,"labelPickerContainer");parent_f=field_info(k,"pickerParent");summary_f=field_info(k,"breadBattleRewardSummaryController");
  challenge_f=field_info(cls("Niantic.Holoholo.Bread","BreadBattleRewardSummaryController"),"goToChallengeButton");
  clicked_f=field_info(cls("Niantic.Holoholo.UI.Pokemon","PokemonPickerUIController"),"Clicked");
 }
 // The picker offers the Pokémon of this battle's party. The lowest CP eligible one is offered, so the
 // strongest attackers stay in the party. Some cannot be stationed at a given Power Spot (Eternatus was
 // refused, 2026-11-28 Pixel): the game then keeps the picker up, so after kStationRetryMs the next
 // lowest is tried, up to kMaxStationAttempts, then stationing is skipped for this battle.
 if(session.station_step<3&&shown(read<void*>(gui.get(),pickers_f))){
  if(!session.command.station){call(gui.get(),"OnSkipStationingClick");session.station_step=3;session.last_tap=session.station_answer_ms=now;diag("station","skipped");status("won","Won; not stationing a Pokémon");return;}
  if(session.station_step==2){
   if(now-session.station_answer_ms<kStationRetryMs)return;
   if(session.station_attempts>=kMaxStationAttempts){
    call(gui.get(),"OnSkipStationingClick");session.station_step=3;session.last_tap=session.station_answer_ms=now;
    diag("station","not accepted after "+std::to_string(session.station_attempts)+" tries; skipped");status("won","Won; no Pokémon could be added to the Power Spot");return;
   }
   diag("station","not accepted; trying the next one");session.station_step=0;
  }
  if(session.station_step==1){
   call(gui.get(),"OnStationContinueClick");session.station_step=2;++session.station_attempts;session.last_tap=session.station_answer_ms=now;
   status("won","Won; adding a Pokémon to the Power Spot");return;
  }
  // Each picker sits under its own child of pickerParent. (GetComponentsInChildren has two 2-argument
  // overloads, so it is not called by name; GetComponentInChildren(Type, bool) is the only one.)
  void *parent=read<void*>(gui.get(),parent_f);
  const int n=parent&&alive(parent)?unbox<int32_t>(call(parent,"get_childCount")):0;
  Root best;int best_cp=0,best_species=0;uint64_t best_id=0;
  for(int32_t i=0;i<n&&i<8;++i){
   void *index[]={&i};Root child(call(parent,"GetChild",1,index));if(!child)continue;
   bool inactive=false;void *args[]={type_object(cls("Niantic.Holoholo.UI.Pokemon","PokemonPickerUIController")),&inactive};
   Root found(call(child.get(),"GetComponentInChildren",2,args));void *picker=found.get();
   if(!picker||!alive(picker))continue;
   if(unbox<bool>(call(picker,"get_Ineligible")))continue;
   if(!read<void*>(picker,clicked_f))continue;
   int cp=0,species=0;uint64_t id=uint64_t(i)+1;
   try{if(void *pk=call(picker,"get_DisplayPokemon")){species=unbox<int32_t>(call(pk,"get_PokemonId"));cp=unbox<int32_t>(call(pk,"get_Cp"));id=unbox<uint64_t>(call(pk,"get_Id"));}}catch(const Failure&){}
   bool tried=false;for(uint64_t t:session.station_tried)if(t==id)tried=true;
   if(tried)continue;
   if(!best||cp<best_cp){best=std::move(found);best_cp=cp;best_species=species;best_id=id;}
  }
  if(best){
   void *clicked=read<void*>(best.get(),clicked_f);
   call(clicked,"Invoke");session.station_step=1;session.last_tap=now;session.station_tried.push_back(best_id);
   diag("station","picked #"+std::to_string(best_species)+" (CP "+std::to_string(best_cp)+") of "+std::to_string(n));return;
  }
  call(gui.get(),"OnSkipStationingClick");session.station_step=3;session.last_tap=session.station_answer_ms=now;diag("station","no Pokémon left to try; skipped");return;
 }
 // The result screen's parts, so a screen the flow does not handle shows up in the log.
 auto describe=[&]()->std::string{
  void *summary=read<void*>(gui.get(),summary_f);
  static void *skip_f=nullptr,*continue_f=nullptr;
  if(!skip_f){skip_f=field_info(k,"skipButton");continue_f=field_info(k,"continueButton");}
  return "station picker: "+describe_group(read<void*>(gui.get(),pickers_f))+"; skip: "+describe_group(read<void*>(gui.get(),skip_f))+
         "; continue: "+describe_group(read<void*>(gui.get(),continue_f))+"; bonus challenge: "+(summary?describe_group(read<void*>(summary,challenge_f)):std::string("no summary"));
 };
 if(!session.resolve_described&&now-session.resolve_open_ms>=kResolveDescribeMs){session.resolve_described=true;diag("resolve-ui",describe());}
 // 2. The reward summary's "Go to bonus challenge" starts the catch. Its coin Exchange is never pressed.
 if(void *summary=read<void*>(gui.get(),summary_f)){
  void *go=read<void*>(summary,challenge_f);
  if(shown(go)&&session.presses<4&&press_button_in(go)){++session.presses;session.last_tap=now;status("won","Won; starting the catch");return;}
 }
 // Close() is the screen's own exit and also starts the catch; it is the fallback when the button never
 // shows. The reward summary only comes after the stationing step, so that gets its own wait.
 if(now-session.resolve_open_ms>=kResolveFallbackMs&&(!session.station_answer_ms||now-session.station_answer_ms>=kAfterStationMs)&&session.presses<4){
  diag("resolve-fallback","no catch button after "+std::to_string((now-session.resolve_open_ms)/1000)+" s; closing the results. "+describe());
  call(gui.get(),"Close");++session.presses;session.last_tap=now;
 }
}
void step_encounter(const Permission &p,int64_t now){
 if(encounter_open()){
  session.encounter_seen=true;session.encounter_closed_ms=0;
  if(now-session.stage_ms>kEncounterTimeoutMs)finish("error","Stopped: the Max Battle catch did not finish");
  return;
 }
 if(!session.encounter_closed_ms)session.encounter_closed_ms=now;
 if(now-session.encounter_closed_ms<kSummaryGraceMs)return;
 Root summary=live(cls("Niantic.Holoholo.Encounter","EncounterSummaryGuiController"));
 if(summary&&unbox<bool>(call(summary.get(),"get_IsOpen"))){
  // Quick catch (on for the game during a session) presses the summary's own OK, whose exit restores
  // the map; closing it any other way leaves the map blank after Max catches (max_catch_flag.h).
  if(!session.summary_ms)session.summary_ms=now;
  if(now-session.summary_ms>kSummaryTimeoutMs)finish("error","Stopped: the catch summary did not close");
  return;
 }
 if(!p.map_ready){if(now-session.stage_ms>kEncounterTimeoutMs)finish("error","Stopped: the map did not come back after the catch");return;}
 ++session.battles;quarantine[session.target.key]=now+kBeatenSkipMs;
 next(now,"Max Battle "+std::to_string(session.battles)+" done");
}

void step(const Permission &p,int64_t now){
 if(now-session.last_step<kStepMs)return;session.last_step=now;
 switch(session.stage){
  case Stage::Scan:step_scan(p,now);break;
  case Stage::Travel:step_travel(p,now);break;
  case Stage::Heal:step_heal(now);break;
  case Stage::Open:step_open(p,now);break;
  case Stage::Station:step_station(p,now);break;
  case Stage::Lobby:step_lobby(p,now);break;
  case Stage::Leave:step_leave(p,now);break;
  case Stage::Battle:step_battle(now);break;
  case Stage::Resolve:step_resolve(p,now);break;
  case Stage::Encounter:step_encounter(p,now);break;
  case Stage::Settle:if(now-session.stage_ms>=kSettleMs&&p.map_ready)enter(Stage::Scan,now);break;
  default:break;
 }
}
// Stop is honoured right away while only looking or travelling; once at a Power Spot the lobby is left
// before Ready, and a battle or catch under way finishes first.
bool stop_point(){return session.stage==Stage::Scan||session.stage==Stage::Travel||session.stage==Stage::Settle||session.stage==Stage::Heal;}

// --- VGP+ Max Particles ---------------------------------------------------------------------
// VGP+ "Nearby Power Spots": a Power Spot in reach that shows Max Particles is collected with the game's
// own BreadRpcService.LootStationRpc(stationId) (0.441.0 metadata), with the station id scan() reads.
// No screen opens, so the collection is as silent as a VGP+ spin and never covers another feature's
// screen. One request at a time; a Power Spot is not asked again for kMpVisitSkipMs (shared with Auto
// Max). A full bag or the daily limit pauses it until the totals show room again; a failure waits
// 1, 2, 4, 8, then 15 minutes. Turning the option or VGP+ off and on clears either wait.
constexpr double kVgpMpReachM=kArriveM;           // the distance Auto Max opens a Power Spot from
constexpr int64_t kVgpMpResponseMs=15000;         // a request with no answer by then has failed
constexpr int64_t kVgpMpRecheckMs=30000;          // while full or at the daily limit: re-read the totals
constexpr int64_t kVgpMpVerifyMs=3000;            // after a collection: look at the Power Spot and totals again
const PgrSharedMetadataOutput *md=nullptr;
void *h(unsigned id){return md?const_cast<void*>(md->opt_handles[id]):nullptr;}
// A game service from the map scene's container (the lookup auto_gym.cpp uses).
Root service(const char *ns,const char *name){
 void *mh=h(H_IL_MAP),*fm=h(H_IL_FIND_M),*cm=h(H_IL_CONTAINER_M),*rm=h(H_IL_RESOLVE_M);
 require(mh&&fm&&cm&&rm,"service container bindings");
 Root map(pgr_scene_map(mh,fm));if(!map)return Root();
 Root container(invoke(cm,map.get()));if(!container)return Root();
 void *args[]={type_object(cls(ns,name))};return Root(invoke(rm,container.get(),args));
}
// The name of an enum value, or the number when the enum has no such literal.
std::string enum_name(void *k,int32_t value){
 void *iter=nullptr;
 while(void *f=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(k,&iter)){
  if((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)!=0x8050)continue;
  int32_t n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);
  if(n==value){const char *name=fn<const char*(*)(void*)>(exp("field_get_name"))(f);if(name&&*name)return name;}
 }
 return std::to_string(value);
}

enum class VgpMpStage {Idle,Request,Verify};
struct VgpMp {
 VgpMpStage stage=VgpMpStage::Idle;
 bool armed=false;    // the option and VGP+ were both on at the last tick
 bool limited=false;  // the bag is full or today's limit is reached: waiting for room
 std::string station;Root promise;
 int64_t stage_ms=0,last_scan=0,retry_at=0,last_recheck=0;int failures=0;
 bool scanned=false;double scan_lat=0,scan_lon=0;
 bool have_before=false;MpTotals before;
};
VgpMp vgp_mp;
void vgp_mp_emit(const std::string &message,const char *phase="",const std::string &detail=""){
 std::string json="{\"message\":"+quote(message);
 if(*phase)json+=",\"phase\":"+quote(phase)+",\"detail\":"+quote(detail);
 emit(json+"}","vgp-max-particles");
}
// A log line only; the VGP+ status keeps what it shows.
void vgp_mp_detail(const char *phase,const std::string &detail){vgp_mp_emit("",phase,detail);}
// The player's totals from the game's Max Particle service; false when it cannot be read.
bool vgp_mp_totals(MpTotals *out){
 try{
  Root mp=service("Niantic.Holoholo.Bread","IBreadMpService");if(!mp)return false;
  *out=mp_totals_of(mp.get());return true;
 }catch(const Failure &f){
  static bool told=false;if(!told){told=true;vgp_mp_detail("totals","Max Particle totals unreadable: "+f.where);}
  return false;
 }
}
void vgp_mp_idle(int64_t now){vgp_mp.stage=VgpMpStage::Idle;vgp_mp.stage_ms=now;vgp_mp.station.clear();vgp_mp.promise=Root();vgp_mp.have_before=false;}
void vgp_mp_limit(const MpTotals &t,int64_t now){
 vgp_mp.limited=true;vgp_mp.last_recheck=now;
 vgp_mp_emit(t.daily_done()?"Daily Max Particle limit reached; Power Spots wait until it resets":"Max Particles full; Power Spots wait until there is room","totals",t.text());
}
void vgp_mp_fail(int64_t now,const std::string &why){
 if(!vgp_mp.station.empty()){int64_t &q=mp_quarantine[vgp_mp.station];if(q<now+kSkipMs)q=now+kSkipMs;}
 ++vgp_mp.failures;const int64_t wait=vgp_mp_retry_ms(vgp_mp.failures);vgp_mp.retry_at=now+wait;
 vgp_mp_emit("Power Spot collection failed ("+why+"); trying again in "+std::to_string(wait/60000)+" min","failure",why);
 vgp_mp_idle(now);
}
// LootStationRpc(System.String) -> IPromise<LootStationOutProto>, checked before every use.
void *loot_station_method(void *rpc){
 void *m=method(klass(rpc),"LootStationRpc",1);
 require(typename_of(fn<void*(*)(void*,unsigned)>(boot.meta.method_get_param)(m,0))=="System.String","LootStationRpc parameter");
 const std::string r=typename_of(fn<void*(*)(void*)>(boot.meta.method_get_return_type)(m));
 require(r.rfind("Niantic.Promises.IPromise",0)==0&&r.find("LootStationOutProto")!=std::string::npos,"LootStationRpc return type");
 return m;
}
Root bread_rpc(){
 for(const char *name:{"IBreadRpcService","BreadRpcService"}){
  try{Root s=service("Niantic.Holoholo.Bread",name);if(s)return s;}catch(const Failure&){}
 }
 return Root();
}
void vgp_mp_send(const MpSpot &spot,int64_t now){
 Root rpc=bread_rpc();require(bool(rpc),"Max Battle service");
 void *m=loot_station_method(rpc.get());
 Root id(fn<void*(*)(const char*)>(boot.runtime.string_new)(spot.station_id.c_str()));require(bool(id),"station id");
 vgp_mp.station=spot.station_id;
 // Asked once whatever the answer: a Power Spot that keeps showing Max Particles is not asked again.
 mp_quarantine[spot.station_id]=now+kMpVisitSkipMs;
 void *args[]={id.get()};vgp_mp.promise=Root(invoke(m,rpc.get(),args));
 require(bool(vgp_mp.promise),"no request");
 vgp_mp.stage=VgpMpStage::Request;vgp_mp.stage_ms=now;
 vgp_mp_emit("Collecting Max Particles at a nearby Power Spot");
}
// The answer: Status, then the reply as the game prints it (Loot, BonusLoot, SpawnedEncounterId ...).
void vgp_mp_answer(void *resp,int64_t now){
 void *k=klass(resp);
 const char *kn=fn<const char*(*)(void*)>(exp("class_get_name"))(k);
 require(kn&&std::strstr(kn,"LootStationOutProto"),"unexpected answer");
 void *sf=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,"Status");require(sf,"answer Status");
 void *ek=field_class(sf);require(fn<bool(*)(void*)>(boot.meta.class_is_enum)(ek),"answer Status enum");
 const int32_t st=read<int32_t>(resp,sf);
 const std::string st_name=enum_name(ek,st);
 const bool ok=st==enum_literal_or(ek,"Success",-1);
 std::string body;try{Root s(call(resp,"ToString"));body=text(s.get(),65536);}catch(const Failure&){}
 if(body.size()>4000){body.resize(4000);body+="...";}
 vgp_mp_detail("answer","status "+st_name+(body.empty()?"":"; "+body));
 // The reply names an encounter it spawned; log it on its own line so a device check can follow it.
 if(void *ef=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,"SpawnedEncounterId")){
  try{
   const std::string t=typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(ef));
   if(t=="System.UInt64"||t=="System.Int64"){const uint64_t e=read<uint64_t>(resp,ef);if(e)vgp_mp_detail("encounter","spawned encounter id "+std::to_string(e));}
  }catch(const Failure&){}
 }
 if(!ok){
  MpTotals t;
  if(vgp_mp_totals(&t)&&!t.room()){vgp_mp_limit(t,now);vgp_mp_idle(now);return;}
  vgp_mp_fail(now,"the Power Spot answered "+st_name);return;
 }
 vgp_mp.failures=0;
 MpTotals after;std::string message="Collected Max Particles";
 if(vgp_mp_totals(&after)){
  if(vgp_mp.have_before&&after.total>vgp_mp.before.total)message="Collected "+std::to_string(after.total-vgp_mp.before.total)+" Max Particles";
  message+=" ("+after.text()+")";
 }
 vgp_mp_emit(message);
 vgp_mp.stage=VgpMpStage::Verify;vgp_mp.stage_ms=now;vgp_mp.promise=Root();
}
// A few seconds later: does the Power Spot still show Max Particles, and did the totals move? Logged
// for the device check; a full bag or the daily limit now pauses collection.
void vgp_mp_verify(int64_t now){
 std::string seen="not loaded";
 try{
  Root spot=scan(nullptr,nullptr,nullptr,nullptr,&vgp_mp.station);
  if(spot)seen=unbox<bool>(call(spot.get(),"get_MpAvailable"))?"still shows Max Particles":"no longer shows Max Particles";
 }catch(const Failure &f){seen="unreadable ("+f.where+")";}
 MpTotals after;const bool known=vgp_mp_totals(&after);
 std::string totals=known?after.text():"unreadable";
 if(known&&vgp_mp.have_before)totals="before "+vgp_mp.before.text()+"; after "+after.text()+(after.total==vgp_mp.before.total&&after.today==vgp_mp.before.today?" (unchanged)":"");
 vgp_mp_detail("verify","Power Spot "+seen+"; totals "+totals);
 if(known&&!after.room())vgp_mp_limit(after,now);
 vgp_mp_idle(now);
}
// `armed`: the option and VGP+ are on. `act`: nothing else owns the map now, so a new request may go out.
void vgp_mp_step(bool armed,bool act,const Permission &p,int64_t now){
 if(armed!=vgp_mp.armed){  // toggled: start over without the pause or the failure wait
  vgp_mp.armed=armed;vgp_mp.limited=false;vgp_mp.failures=0;vgp_mp.retry_at=0;vgp_mp.last_scan=0;vgp_mp.scanned=false;
 }
 switch(vgp_mp.stage){
  case VgpMpStage::Request:{  // an answer already on its way is read even after the option is turned off
   auto vr=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));require(vr&&vr->poll,"answer reader");
   PgrVgpResultsResult out{};const int rc=vr->poll(vgp_mp.promise.get(),PGR_VR_PHASE_ENCOUNTER,owner,&out);
   if(rc==PGR_VR_PENDING){if(now-vgp_mp.stage_ms>kVgpMpResponseMs)vgp_mp_fail(now,"no answer");return;}
   Root resp;resp.h=out.value_handle;vgp_mp.promise=Root();
   if(rc!=PGR_VR_DONE||!resp){vgp_mp_fail(now,rc==PGR_VR_REJECTED?"request refused":"answer unreadable ("+std::to_string(rc)+")");return;}
   vgp_mp_answer(resp.get(),now);return;
  }
  case VgpMpStage::Verify:{
   if(now-vgp_mp.stage_ms<kVgpMpVerifyMs)return;
   if(!pgr_scene_claim())return;  // another scene search ran this frame: next frame
   vgp_mp_verify(now);return;
  }
  case VgpMpStage::Idle:break;
 }
 if(!armed||!act||!p.map_ready||!p.coords||now<vgp_mp.retry_at)return;
 if(vgp_mp.limited){  // re-read the totals instead of waiting a fixed time
  if(now-vgp_mp.last_recheck<kVgpMpRecheckMs)return;
  vgp_mp.last_recheck=now;MpTotals t;
  if(vgp_mp_totals(&t)&&!t.room())return;
  vgp_mp.limited=false;vgp_mp_emit("Room for Max Particles again; Power Spots resumed","totals",t.text());
 }
 const double moved=vgp_mp.scanned?distance_m(vgp_mp.scan_lat,vgp_mp.scan_lon,p.lat,p.lon):kVgpMpMovedM;
 if(now-vgp_mp.last_scan<vgp_mp_scan_interval_ms(moved)||vgp_busy())return;
 if(!pgr_scene_claim())return;  // another scene search ran this frame: next frame
 vgp_mp.last_scan=now;vgp_mp.scanned=true;vgp_mp.scan_lat=p.lat;vgp_mp.scan_lon=p.lon;
 std::vector<MpSpot> mp;scan(nullptr,nullptr,nullptr,&mp);
 for(auto it=mp_quarantine.begin();it!=mp_quarantine.end();)if(it->second<=now)it=mp_quarantine.erase(it);else ++it;
 // Within reach of the player: the player is the anchor and the reach is the radius.
 Command reach;reach.radius_m=int64_t(kVgpMpReachM);
 const int pick=select_mp_spot(mp,p.lat,p.lon,reach,mp_quarantine,now,true,p.lat,p.lon);
 if(pick<0)return;
 vgp_mp.have_before=vgp_mp_totals(&vgp_mp.before);
 if(vgp_mp.have_before&&!vgp_mp.before.room()){vgp_mp_limit(vgp_mp.before,now);return;}
 vgp_mp_send(mp[size_t(pick)],now);
}

}  // namespace

bool pgr_auto_max_tick(uint64_t tid,const PgrSharedMetadataOutput*){
 if(busy||!tid||tid!=uint64_t(gettid()))return session.active;
 if(owner&&owner!=tid)return session.active;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 owner=tid;
 const Permission p=read_permission();
 if(!p.coherent)return session.active;
 const int64_t now=clock_ms();
 if(!session.active){
  if(!p.valid||!p.command.running||p.command.token<=finished_token)return false;
  if(!p.foreground||!p.coords)return false;
  if(vgp_mp.stage==VgpMpStage::Request)return false;  // a VGP+ Power Spot request is answered first
  session=Session{};session.active=true;session.command=p.command;enter(Stage::Scan,now);
  session.has_anchor=true;session.anchor_lat=p.lat;session.anchor_lon=p.lon;
  status("scanning",session.command.collect_only()?"Looking for Power Spots":"Looking for Max Battles");
 }
 if(p.empty||!p.valid||p.command.token!=session.command.token){finish("stopped","Stopped");return false;}
 if(!p.foreground){finish("stopped","Stopped: the game left the foreground");return false;}
 session.command.cooldown_ms=p.command.cooldown_ms;
 if(!p.command.running&&!session.stop_requested){
  session.stop_requested=true;
  if(!stop_point())status(session.phase.c_str(),"Stopping after this battle");
 }
 if(!p.coords)return true;
 try{
  if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
  if(session.stop_requested&&stop_point()){finish("stopped","Stopped after "+battles_text(session.battles));return false;}
  step(p,now);
  heartbeat(now);
 }catch(const Failure &f){
  diag("diagnostic",std::string(stage_name(session.stage))+": "+f.where);
  finish("error","Auto Max stopped: "+f.where);
 }catch(...){finish("error","Auto Max stopped: native failure");}
 return session.active;
}
void pgr_auto_max_stop(uint64_t){if(session.active)finish("stopped","Stopped");}
bool pgr_auto_max_between_battles(){
 return session.active&&(session.stage==Stage::Scan||session.stage==Stage::Travel||session.stage==Stage::Settle);
}
bool pgr_auto_max_vgp_window(){
 return pgr_auto_max_between_battles()&&session.command.walk&&!session.vgp_closed;
}
bool pgr_vgp_max_particles_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata,bool armed,bool act){
 const bool requesting=vgp_mp.stage!=VgpMpStage::Idle;
 if(busy||!tid||tid!=uint64_t(gettid()))return requesting;
 if(owner&&owner!=tid)return requesting;
 if(!armed&&!requesting&&!vgp_mp.armed)return false;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 owner=tid;if(metadata)md=metadata;
 const Permission p=read_permission();
 if(!p.coherent)return requesting;
 const int64_t now=clock_ms();
 try{
  if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
  vgp_mp_step(armed,act&&p.foreground,p,now);
 }catch(const Failure &f){vgp_mp_fail(now,f.where);
 }catch(...){vgp_mp_fail(now,"native failure");}
 return vgp_mp.stage!=VgpMpStage::Idle;
}
// Copies text into a fixed buffer without cutting a UTF-8 character in half: a long Japanese Power Spot
// name cut mid-character is invalid text, and the transport refuses an event carrying it.
static void copy_text(char *dst,size_t cap,const std::string &src){
 size_t n=src.size()<cap?src.size():cap-1;
 if(n<src.size())while(n>0&&(static_cast<unsigned char>(src[n])&0xC0)==0x80)--n;
 std::memcpy(dst,src.data(),n);dst[n]=0;
}
size_t pgr_auto_max_nearby_stations(uint64_t tid,PgrNearbyStation* out,size_t max_out){
 if(!out||max_out==0||busy||!tid||tid!=uint64_t(gettid()))return 0;
 if(owner&&owner!=tid)return 0;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 owner=tid;
 try{
  if(!ready){
   auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));
   boot.version=1;boot.size=sizeof(boot);
   require(api&&api->snapshot(&boot)==0,"Runtime unavailable");
   ready=true;
  }
  if(!boot.runtime.thread_current||fn<void*(*)()>(boot.runtime.thread_current)()==nullptr)return 0;
  std::vector<Candidate> found;
  scan(&found,nullptr);
  std::set<std::string> seen;
  size_t count=0;
  for(const Candidate &c:found){
   if(count>=max_out)break;
   if(c.station_id.empty()||!valid_coordinates(c.lat,c.lon))continue;
   if(!seen.insert(c.station_id).second)continue;
   PgrNearbyStation &dst=out[count++];
   std::memset(&dst,0,sizeof(dst));
   copy_text(dst.id,sizeof(dst.id),c.station_id);
   if(!c.name.empty())copy_text(dst.name,sizeof(dst.name),c.name);
   dst.lat=c.lat;dst.lon=c.lon;
   dst.level=(c.tier>=TIER_1&&c.tier<=TIER_GIGANTAMAX)?(c.tier+1):0;
   dst.species=c.species>0?c.species:0;
   dst.end_ms=c.end_ms>0?c.end_ms:0;
  }
  return count;
 }catch(...){return 0;}
}
