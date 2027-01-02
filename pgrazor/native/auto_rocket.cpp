#include "auto_rocket.h"
#include "auto_rocket_policy.h"
#include "scene_cache.h"
#include "smart_battle_party.h"
#include <unordered_map>
#include "heal.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "vgp_controller.h"
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <map>
#include <string>
#include <time.h>
#include <unistd.h>
#include <vector>

// Auto Rocket. Each battle is the game's own flow, pressed through its own button handlers:
//   MapPokestop.OnTap -> (grunt dialogue, skipped by Skip cutscenes or pressed here)
//   -> NpcTrainerInterstitialGui.PressChallenge -> CombatPokemonPartyWidget.SubmitButtonPressed
//   -> the battle (Rocket auto attack / shield / swap fight it)
//   -> IncidentCombatResolveGuiController: a win's Close() starts the shadow encounter (Skip cutscenes
//      does the same); a loss presses DoneButtonClicked
//   (with a species list: the opponent's lead, which is the shadow reward, is read as the battle opens; a
//    lead not on the list is left with the surrender button (TrySurrender) and the stop skipped)
//   -> the shadow encounter (Auto throw throws the Premier Balls; Java turns it on for the session. With a
//      species list it asks pgr_auto_rocket_may_throw first: a reward that is not on the list, or cannot be
//      read, is run from)
//   -> the catch summary, then the next stop.
// Everything is resolved by name with reflection; no hooks and no fixed addresses. Managed objects
// are rooted only within a poll, except a refused reward (refused_reward).
namespace {
using namespace pgr_auto_rocket;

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
std::string text(void *s){
 if(!s)return {};const int n=fn<int(*)(void*)>(exp("string_length"))(s);if(n<=0||n>256)return {};
 const uint16_t *p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(s);std::string out;
 for(int i=0;i<n;++i){  // UTF-16 to UTF-8
  uint32_t c=p[i];
  if(c>=0xD800&&c<0xDC00&&i+1<n&&p[i+1]>=0xDC00&&p[i+1]<0xE000)c=0x10000+((c-0xD800)<<10)+(p[++i]-0xDC00);
  else if(c>=0xD800&&c<0xE000)c='?';
  if(c<0x80)out+=char(c);
  else if(c<0x800){out+=char(0xC0|c>>6);out+=char(0x80|(c&0x3F));}
  else if(c<0x10000){out+=char(0xE0|c>>12);out+=char(0x80|(c>>6&0x3F));out+=char(0x80|(c&0x3F));}
  else{out+=char(0xF0|c>>18);out+=char(0x80|(c>>12&0x3F));out+=char(0x80|(c>>6&0x3F));out+=char(0x80|(c&0x3F));}
 }
 return out;
}
bool alive(void *o){
 if(!o)return false;void *args[]={o};
 static void *m=nullptr;if(!m)m=method(cls("UnityEngine","Object"),"op_Implicit",1);
 return unbox<bool>(invoke(m,nullptr,args));
}
void *type_object(void *k){return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k));}
// Live (active) objects of a class, rooted array.
Root find_active(void *k){
 static void *find=nullptr;if(!find)find=method(cls("UnityEngine","Object"),"FindObjectsOfType",1);
 void *args[]={type_object(k)};return Root(invoke(find,nullptr,args));
}
size_t array_length(void *a){return a?fn<size_t(*)(void*)>(exp("array_length"))(a):0;}
void *element(void *a,size_t i){return reinterpret_cast<void**>(static_cast<char*>(a)+32)[i];}
int32_t gui_state(void *gui){
 static void *f=nullptr;if(!f)f=field_info(cls("Niantic.Holoholo.NUI","GuiController"),"currentState");
 return read<int32_t>(gui,f);
}
Root find_screens(){
 static void *find=nullptr;if(!find)find=method(cls("UnityEngine","Resources"),"FindObjectsOfTypeAll",1);
 void *args[]={type_object(cls("Niantic.Holoholo.NUI","GuiController"))};
 return Root(invoke(find,nullptr,args));
}
// The first live, active object of a class (widgets that are not screens of their own).
Root live(void *k){
 Root arr=find_active(k);if(!arr)return Root();
 const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<16;++i){void *o=element(arr.get(),i);if(o&&alive(o))return Root(o);}
 return Root();
}

// --- Transport ------------------------------------------------------------------------------
const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}
struct Permission {bool coherent=false,empty=false,valid=false,foreground=false,map_ready=false,coords=false;double lat=0,lon=0;Command command;};
Permission read_permission(){
 Permission p;auto tr=transport();
 if(!tr||!tr->sample||!tr->get_string||!tr->get_bool||!tr->get_double)return p;
 PgrRuntimeTransportSample a{},z{};if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return p;
 char raw[256]{};uint32_t n=0;int fg=0,map=0,hl=0,ho=0;double lat=0,lon=0;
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
enum class Stage {Idle,Scan,Travel,Heal,Open,Challenge,Party,Battle,Resolve,Encounter,Settle,Leave};
const char *stage_name(Stage s){
 switch(s){case Stage::Scan:return "scan";case Stage::Travel:return "travel";case Stage::Heal:return "heal";case Stage::Open:return "open";
  case Stage::Challenge:return "challenge";case Stage::Party:return "party";case Stage::Battle:return "battle";case Stage::Resolve:return "resolve";
  case Stage::Encounter:return "encounter";case Stage::Settle:return "settle";case Stage::Leave:return "leave";default:return "idle";}
}
constexpr int64_t kHeartbeatMs=4500,kScanMs=1500,kStepMs=250,kArriveM=30,kTapRetryMs=6000,kOpenTimeoutMs=30000;
constexpr int64_t kPartyTimeoutMs=30000,kBattleTimeoutMs=420000,kResolveTimeoutMs=60000,kEncounterTimeoutMs=300000;
constexpr int64_t kSettleMs=2500,kHealWaitMs=30000,kLossSkipMs=1800000,kSkipMs=600000,kLongTravelSlackMs=180000;
constexpr int64_t kWinCloseMs=6000,kLossDoneMs=2500,kSummaryTimeoutMs=60000,kSummaryGraceMs=2000,kSpinnerCloseMs=2000,kGruntAfterExitMs=8000;
constexpr int64_t kBeatenSkipMs=24LL*60*60*1000;  // a beaten invasion is never battled again
constexpr int64_t kVgpFinishMs=15000;  // longest wait at a stop for VGP+ to finish its catch or spin
// Walk right up to the stop and stand still a moment before tapping.
constexpr int64_t kArriveCloseM=10,kArriveMaxWaitMs=12000,kArriveSettleMs=1000;
constexpr int64_t kLateGruntMs=45000;  // a grunt that appears after we gave up on its stop is still battled
// The game can drop the party screen and go back to the map without a battle (the grunt left, or the
// battle was refused). After this long back on the map the stop is skipped; this many in a row stops.
constexpr int64_t kPartyGoneMs=3000;constexpr int kMaxDropsInRow=3;
// Species filter: getting back out of a battle or an encounter that is not wanted.
constexpr int64_t kLeaveTimeoutMs=60000,kLeaveActionMs=3000,kLeaveMapMs=3000;

// A poll spans a few Unity frames. Remember empty results too, and never carry
// them into the next poll, a reloaded scene or a new session.
struct Poll {
 unsigned long long generation=0;
 int64_t started=0,last_frame=0;
 bool checked_combat=false,checked_encounter=false,checked_modal=false,checked_screens=false;
 Root combat,encounter,modal,screens;
 size_t count=0;
};
struct Session {
 Poll poll;
 bool active=false,stop_requested=false;
 Command command;
 Stage stage=Stage::Idle;
 int64_t stage_ms=0,last_step=0,last_scan=0,last_heartbeat=0,last_tap=0,travel_deadline=0,spinner_ms=0,exit_ms=0,party_gone_ms=0;
 uint64_t travel_seq=0;
 bool has_anchor=false,returned_to_anchor=false;double anchor_lat=0,anchor_lon=0;
 // VGP+ catches and spins while walking between stops; closed on arrival once it is idle.
 bool vgp_closed=false;int64_t arrive_ms=0,close_ms=0;
 Candidate abandoned;int64_t abandoned_ms=0;  // the stop given up on last, in case its grunt shows up late
 Candidate target;int taps=0,submits=0;
 bool won=false,acted=false,encounter_seen=false;int64_t resolve_open_ms=0,summary_ms=0,encounter_closed_ms=0;
 // Species filter: the lead read for this battle, and leaving a battle whose lead is not wanted.
 bool lead_checked=false;int lead_dex=0;int64_t lead_try_ms=0;std::string lead_why;
 int skipped=0,leave_presses=0;int64_t leave_map_ms=0;bool surrendered=false;
 // Species filter: why the actual reward is not to be caught (may_throw; empty: nothing refused), and running from it.
 int64_t skip_ms=0;std::string reward_why;
 int battles=0,losses_in_row=0,drops_in_row=0;
 std::string phase,message;
};
Session session;
uint64_t finished_token=0;
Root refused_reward;  // the reward Auto throw must leave alone
std::map<std::string,int64_t> quarantine;  // invasion key -> skip until (boot clock); kept across sessions
DisplayTypes display_types;bool display_types_ready=false;

// Search once for all NUI screens, including inactive ones. Match subclasses
// and check the current state at use time, as a dialog can close between frames.
Root screen(void *k,bool opening_too=false){
 const Poll &poll=session.poll;
 const auto matches=fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from);
 void *arr=poll.screens.get();
 for(size_t i=0;arr&&i<poll.count;++i){
  void *o=element(arr,i);if(!o||!matches(k,klass(o))||!alive(o))continue;
  const int32_t s=gui_state(o);
  if(s==2||(opening_too&&s==1))return Root(o);
 }
 return Root();
}
Root active(const Root &entry){
 void *o=entry.get();if(!alive(o))return Root();
 Root go(call(o,"get_gameObject"));
 if(!go||!unbox<bool>(call(go.get(),"get_activeInHierarchy")))return Root();
 return Root(o);
}
bool modal_is_screen(){
 static const bool result=fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(
     cls("Niantic.Holoholo.NUI","GuiController"),cls("Niantic.Holoholo.UI","ModalDialog"));
 return result;
}
Root current_modal(){
 return modal_is_screen()?screen(cls("Niantic.Holoholo.UI","ModalDialog")):active(session.poll.modal);
}

void emit(const std::string &json){
 auto tr=transport();if(!tr||!tr->emit)return;
 PgrRuntimeTransportString s[]={{"auto-rocket",11},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,s,2);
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
 status(session.phase=="travel"?"walking":session.phase.empty()?"scanning":session.phase.c_str(),session.message.empty()?"Auto Rocket active":session.message);
}
std::string battles_text(int n){return std::to_string(n)+(n==1?" Rocket battle":" Rocket battles");}
void finish(const char *phase,const std::string &message){
 if(session.command.token){finished_token=std::max(finished_token,session.command.token);status(phase,message);}
 pgr_rocket_spin::reserved_fort.clear();
 pgr_rocket_spin::opened_forts.clear();
 pgr_rocket_spin::opening_target=false;
 session=Session{};
}
void enter(Stage s,int64_t now){
 pgr_rocket_spin::reserved_fort=session.command.skip_target_spins?session.target.fort_id:"";
 pgr_rocket_spin::opening_target=false;
 session.stage=s;session.stage_ms=now;session.taps=0;session.submits=0;session.last_tap=0;session.spinner_ms=session.exit_ms=session.party_gone_ms=0;}
// Back to looking for the next stop; the stop session is stopped there if Stop was pressed.
void next(int64_t now,const std::string &why){
 if(session.command.max_battles>0&&session.battles>=session.command.max_battles){finish("done","Finished "+battles_text(session.battles));return;}
 if(session.stop_requested){finish("stopped","Stopped after "+battles_text(session.battles));return;}
 session.target=Candidate{};session.won=session.acted=session.encounter_seen=session.lead_checked=false;session.lead_dex=0;session.lead_why.clear();session.lead_try_ms=0;
 session.skip_ms=0;session.reward_why.clear();
 session.resolve_open_ms=session.summary_ms=session.encounter_closed_ms=0;
 session.vgp_closed=false;session.arrive_ms=session.close_ms=0;
 enter(Stage::Settle,now);if(!why.empty())status("next",why);
}

// --- Game reads -----------------------------------------------------------------------------
struct FortFields {void *id,*lat,*lon,*displays,*display,*list_array,*list_count,*inc_id,*inc_end,*inc_hide,*inc_done,*inc_type;};
FortFields &fort_fields(){
 static FortFields f{};static bool ok=false;if(ok)return f;
 void *fort=cls("Holoholo.Rpc","PokemonFortProto"),*disp=cls("Holoholo.Rpc","PokestopIncidentDisplayProto");
 f.id=field_info(fort,"FortId");f.lat=field_info(fort,"Latitude");f.lon=field_info(fort,"Longitude");
 f.displays=field_info(fort,"PokestopDisplays");f.display=field_info(fort,"PokestopDisplay");
 void *list=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f.displays));require(list,"incident list");
 f.list_array=field_info(list,"array");f.list_count=field_info(list,"count");
 f.inc_id=field_info(disp,"IncidentId");f.inc_end=field_info(disp,"IncidentExpirationMs");f.inc_hide=field_info(disp,"HideIncident");
 f.inc_done=field_info(disp,"IncidentCompleted");f.inc_type=field_info(disp,"IncidentDisplayType");
 if(!display_types_ready){
  void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f.inc_type));require(k,"incident type enum");
  display_types.grunt=enum_literal(k,"InvasionGrunt");display_types.grunt_b=enum_literal(k,"InvasionGruntb");
  display_types.leader=enum_literal(k,"InvasionLeader");display_types.giovanni=enum_literal(k,"InvasionGiovanni");display_types_ready=true;
 }
 ok=true;return f;
}
// The type a grunt announces through its InvasionCharacter name (CharacterWaterGruntMale), resolved
// once. Anything missing leaves every grunt's type unknown, which only a "every grunt" session takes.
struct GruntTypes {bool tried=false;void *getter=nullptr,*character=nullptr;std::unordered_map<int,int> types;};
GruntTypes &grunt_types(){
 static GruntTypes g;if(g.tried)return g;g.tried=true;
 try{
  void *disp=cls("Holoholo.Rpc","PokestopIncidentDisplayProto"),*cd=cls("Holoholo.Rpc","CharacterDisplayProto");
  void *getter=method(disp,"get_CharacterDisplay",0),*character=field_info(cd,"Character");
  void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(character));require(k,"character enum");
  void *iter=nullptr;
  for(int i=0;i<2048;++i){
   void *f=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(k,&iter);if(!f)break;
   if((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)!=0x8050)continue;
   int value=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&value);
   g.types[value]=pgr_smart_party::grunt_type(fn<const char*(*)(void*)>(exp("field_get_name"))(f));
  }
  g.getter=getter;g.character=character;
 }catch(const Failure&){g.types.clear();}
 return g;
}
int grunt_type_of(void *display){
 GruntTypes &g=grunt_types();if(!g.getter)return -1;
 try{
  void *cd=invoke(g.getter,display);if(!cd)return -1;
  auto it=g.types.find(read<int32_t>(cd,g.character));return it==g.types.end()?-1:it->second;
 }catch(const Failure&){return -1;}
}
// The stop's current invasion: the first shown, unfinished, unexpired display.
bool read_invasion(void *fort,int64_t wall,Candidate &c){
 FortFields &f=fort_fields();
 auto take=[&](void *d)->bool{
  if(!d)return false;
  const int32_t type=read<int32_t>(d,f.inc_type);const int64_t end=read<int64_t>(d,f.inc_end);
  if(read<bool>(d,f.inc_hide)||read<bool>(d,f.inc_done)||end<=wall)return false;
  const Kind k=classify(type,display_types);if(k==KIND_NONE)return false;
  c.kind=k;c.end_ms=end;if(k==KIND_GRUNT)c.grunt_type=grunt_type_of(d);c.key=text(read<void*>(fort,f.id))+"|"+text(read<void*>(d,f.inc_id));return true;
 };
 if(void *list=read<void*>(fort,f.displays)){
  void *arr=read<void*>(list,f.list_array);int32_t n=read<int32_t>(list,f.list_count);
  if(arr&&n>0){if(size_t(n)>array_length(arr))n=int32_t(array_length(arr));for(int32_t i=0;i<n&&i<16;++i)if(take(element(arr,i)))return true;}
 }
 return take(read<void*>(fort,f.display));
}
// Invaded stops the game has loaded nearby. When `want` is given, returns that stop rooted.
Root scan(std::vector<Candidate> *out,const std::string *want){
 void *stop_class=cls("Niantic.Holoholo.Pokestop","MapPokestop");
 Root arr=find_active(stop_class);if(!arr)return Root();
 const int64_t wall=wall_ms();FortFields &f=fort_fields();
 const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<600;++i){
  Root stop(element(arr.get(),i));
  if(!stop||!alive(stop.get()))continue;
  try{
   if(!unbox<bool>(call(stop.get(),"get_IsIncidentActive")))continue;
   Root fort(call(stop.get(),"get_FortData"));if(!fort)continue;
   Candidate c;if(!read_invasion(fort.get(),wall,c))continue;
   c.fort_id=text(read<void*>(fort.get(),f.id));c.lat=read<double>(fort.get(),f.lat);c.lon=read<double>(fort.get(),f.lon);
   if(want&&*want==c.key)return stop;
   if(out)out->push_back(c);
  }catch(const Failure&){continue;}
 }
 return Root();
}
bool open_named(const char *ns,const char *name,const char *button){
 Root s=screen(cls(ns,name));if(!s)return false;call(s.get(),button);return true;
}
// Conversation screens that can appear between steps: a skipped-or-not grunt line, the first-shadow
// purification tutorial and similar. Each is pressed through once per tick.
bool press_conversations(){
 bool pressed=false;
 try{if(open_named("Niantic.Holoholo.UI.Conversations","NpcDialogueGuiController","ClickedToContinue"))pressed=true;}catch(const Failure&){}
 try{if(open_named("Niantic.Holoholo.UI.Conversations","ConversationLayoutGui","ConvoTap"))pressed=true;}catch(const Failure&){}
 return pressed;
}
bool encounter_open(){
 Root gui=active(session.poll.encounter);
 return gui&&unbox<bool>(call(gui.get(),"get_IsOpen"));
}
bool vgp_busy(){
 auto api=static_cast<const PgrVgpControllerApi*>(pgrazor_vgp_controller_api(1));
 if(!api||!api->sample)return false;
 PgrVgpControllerSample sample{};sample.version=1;sample.size=sizeof(sample);
 return api->sample(&sample)==0&&sample.phase!=PGR_VGC_PH_NONE;
}
// The game's generic modal while a stop opens (ModalButton.UseCancelButtons = OK, Cancel). A leader
// battle uses a Rocket Radar and asks first ("Use your Rocket Radar?"); its ButtonPressed(OK) is what
// tapping "Use" does. Any other modal here blocks the battle (for example "Your Pokemon storage is
// full", whose OK opens the shop), so it is closed with Cancel and the session stops with its title.
// Once per dialog (buttonClicked).
enum class Prompt {None,Radar,Blocked};
Prompt press_prompt(std::string &heading){
 static void *modal=nullptr,*base=nullptr,*clicked=nullptr,*title=nullptr,*pressed=nullptr;static int32_t ok=0,cancel=0;
 if(!modal){
  void *k=cls("Niantic.Holoholo.UI","ModalDialog");base=cls("Niantic.Holoholo.UI","BaseModalDialog");
  clicked=field_info(base,"buttonClicked");title=field_info(base,"titleText");pressed=method(base,"ButtonPressed",1);
  void *events=cls("Niantic.Holoholo.UI","ModalEvent");ok=enum_literal(events,"OK");cancel=enum_literal(events,"Cancel");
  modal=k;
 }
 Root s=current_modal();
 if(!s||read<bool>(s.get(),clicked))return Prompt::None;
 try{if(void *t=read<void*>(s.get(),title))heading=text(call(t,"get_text"));}catch(const Failure&){}
 const bool radar=session.target.kind==KIND_LEADER&&radar_title(heading);
 int32_t event=radar?ok:cancel;void *args[]={&event};invoke(pressed,s.get(),args);
 if(!radar){diag("blocking-prompt","pressed Cancel: "+heading);return Prompt::Blocked;}
 diag("radar-prompt",heading.empty()?"pressed Use":"pressed Use: "+heading);
 status("radar","Using a Rocket Radar for the leader");
 return Prompt::Radar;
}
void stop_blocked(const std::string &heading){
 quarantine[session.target.key]=clock_ms()+kSkipMs;
 finish("stopped",heading.empty()?"Stopped: the game blocked the Rocket battle":"Stopped: "+heading);
}
Root resolve_screen(){return screen(cls("Niantic.Holoholo.Incident","IncidentCombatResolveGuiController"),true);}

// --- Opponent lead --------------------------------------------------------------------------
// The line-up comes from the battle server after the battle screen opens, so this is the earliest the shadow
// reward is known. The game clears its BattleState, opens the screen, then waits for an entry in
// ActiveOpponents (CombatVNextBattleState.CheckActiveOpponents) and ends the battle by itself if none comes.
// So a battle that goes on has a lead to read, and there is no time limit here after which it goes unchecked.
// Screen -> battleDirector -> CurrentState -> ActiveOpponents (the one actor) -> ActorProto.ActivePokemonId ->
// PokemonList[id] -> Pokemon (BattlePokemonProto).PokedexId.
size_t field_offset(void *f){const size_t o=fn<size_t(*)(void*)>(exp("field_get_offset"))(f);require(o>=0x10&&o<0x1000,"field offset");return o;}
template<class T>T at(void *o,size_t off){T v{};std::memcpy(&v,static_cast<char*>(o)+off,sizeof(v));return v;}
size_t off(void *k,const char *name){return field_offset(field_info(k,name));}
void *field_either(void *k,const char *a,const char *b){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,a);
 return f?f:fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,b);
}
// Dictionary<K,V> with a reference V and a key of at most 8 bytes: entries of { int hash; int next; K key; V value }.
template<class F>void each_entry(void *dict,F &&visit){
 void *k=klass(dict);
 void *ef=field_either(k,"_entries","entries"),*cf=field_either(k,"_count","count");require(ef&&cf,"dictionary fields");
 void *entries=at<void*>(dict,field_offset(ef));if(!entries)return;
 const int count=at<int32_t>(dict,field_offset(cf));
 require(count>=0&&uint64_t(count)<=at<uint64_t>(entries,0x18),"dictionary size");
 for(int i=0;i<count;++i){
  const size_t e=0x20+size_t(i)*24;
  if(at<int32_t>(entries,e)<0||at<int32_t>(entries,e+4)<-1)continue;
  if(void *v=at<void*>(entries,e+16))visit(at<uint64_t>(entries,e+8),v);
 }
}
// The Pokédex number the opponent leads with; 0 while it cannot be read, with why saying which step.
int opponent_lead_dex(const Root &gui,std::string &why){
 static void *field=nullptr;if(!field)field=field_info(cls("Niantic.Holoholo.VNext","BaseBattleGuiManager"),"battleDirector");
 Root director(read<void*>(gui.get(),field));if(!director){why="no battle director";return 0;}
 Root state(call(director.get(),"get_CurrentState"));if(!state){why="no battle state";return 0;}
 void *sk=klass(state.get());
 if(!at<bool>(state.get(),off(sk,"HasReceivedStateForBattle"))){why="battle state not received yet";return 0;}
 void *opponents=at<void*>(state.get(),off(sk,"ActiveOpponents"));if(!opponents){why="no ActiveOpponents";return 0;}
 void *actor=nullptr;each_entry(opponents,[&](uint64_t,void *v){if(!actor)actor=v;});if(!actor){why="ActiveOpponents empty";return 0;}
 void *proto=at<void*>(actor,off(klass(actor),"<ActorProto>k__BackingField"));if(!proto){why="no ActorProto";return 0;}
 const uint64_t id=at<uint64_t>(proto,off(klass(proto),"ActivePokemonId"));if(!id){why="no ActivePokemonId";return 0;}
 void *list=at<void*>(state.get(),off(sk,"PokemonList"));if(!list){why="no PokemonList";return 0;}
 void *lead=nullptr;each_entry(list,[&](uint64_t key,void *v){if(key==id)lead=v;});if(!lead){why="lead not in PokemonList";return 0;}
 void *pokemon=at<void*>(lead,off(klass(lead),"<Pokemon>k__BackingField"));if(!pokemon){why="no Pokemon on the lead";return 0;}
 const int dex=at<int32_t>(pokemon,off(klass(pokemon),"PokedexId"));
 if(dex<=0||uint64_t(dex)>kMaxSpeciesId){why="PokedexId "+std::to_string(dex);return 0;}
 return dex;
}
// The game's modal while leaving a battle ("Exit the battle?"): answered with OK, once per dialog.
bool press_modal_ok(std::string &heading){
 static void *modal=nullptr,*clicked=nullptr,*title=nullptr,*pressed=nullptr;static int32_t ok=0;
 if(!modal){
  void *k=cls("Niantic.Holoholo.UI","ModalDialog"),*base=cls("Niantic.Holoholo.UI","BaseModalDialog");
  clicked=field_info(base,"buttonClicked");title=field_info(base,"titleText");pressed=method(base,"ButtonPressed",1);
  ok=enum_literal(cls("Niantic.Holoholo.UI","ModalEvent"),"OK");
  modal=k;
 }
 Root s=current_modal();
 if(!s||read<bool>(s.get(),clicked))return false;
 try{if(void *t=read<void*>(s.get(),title))heading=text(call(t,"get_text"));}catch(const Failure&){}
 int32_t event=ok;void *args[]={&event};invoke(pressed,s.get(),args);return true;
}

// --- Stages ---------------------------------------------------------------------------------
// The grunt of a stop we just gave up on can still arrive (a slow start after "try again"). Its screens
// then cover the map; battle it rather than walking off with them open.
bool adopt_late_grunt(int64_t now){
 if(!session.abandoned_ms||session.stop_requested)return false;
 if(now-session.abandoned_ms>kLateGruntMs){session.abandoned_ms=0;return false;}
 if(!screen(cls("Niantic.Holoholo.Combat.NpcTrainers","NpcTrainerInterstitialGui"))&&
    !screen(cls("Niantic.Holoholo.Pokestop","PokestopIncidentBackgroundGUIController"),true))return false;
 session.target=session.abandoned;session.abandoned_ms=0;quarantine.erase(session.target.key);
 session.vgp_closed=true;
 status("opening","The Rocket grunt appeared after all; battling it");enter(Stage::Open,now);
 return true;
}
void step_scan(const Permission &p,int64_t now){
 if(adopt_late_grunt(now))return;
 if(now-session.last_scan<kScanMs)return;session.last_scan=now;
 if(!p.map_ready){if(session.message!="Waiting for the map")status("waiting","Waiting for the map");return;}
 if(session.stop_requested){finish("stopped","Stopped after "+battles_text(session.battles));return;}
 if(press_conversations())return;
 std::vector<Candidate> found;scan(&found,nullptr);
 for(auto it=quarantine.begin();it!=quarantine.end();)if(it->second<=now)it=quarantine.erase(it);else ++it;
 const int pick=select_target(found,p.lat,p.lon,session.command.targets,quarantine,now,wall_ms(),session.command.walk,
                              session.has_anchor,session.anchor_lat,session.anchor_lon,session.command.radius_m,
                              session.command.grunt_types);
 if(pick<0){
  if(session.command.radius_m>0&&session.has_anchor&&!session.returned_to_anchor&&
     distance_m(p.lat,p.lon,session.anchor_lat,session.anchor_lon)>200){
   session.returned_to_anchor=true;session.target=Candidate{};session.target.lat=session.anchor_lat;session.target.lon=session.anchor_lon;
   ++session.travel_seq;char buf[96];std::snprintf(buf,sizeof(buf),",\"travel\":%llu,\"latitude\":%.7f,\"longitude\":%.7f",(unsigned long long)session.travel_seq,session.anchor_lat,session.anchor_lon);
   status("travel","Going back to the start to look for Rocket stops",buf);
   session.travel_deadline=now+int64_t(distance_m(p.lat,p.lon,session.anchor_lat,session.anchor_lon)/0.8*1000)+kLongTravelSlackMs;
   enter(Stage::Travel,now);return;
  }
  const std::string msg=found.empty()?"No Team GO Rocket stops nearby; waiting":"No reachable Rocket battles nearby; waiting";
  if(session.message!=msg)status("waiting",msg);
  return;
 }
 session.returned_to_anchor=false;
 session.target=found[size_t(pick)];session.vgp_closed=false;session.arrive_ms=session.close_ms=0;
 const double d=distance_m(p.lat,p.lon,session.target.lat,session.target.lon);
 static const char *const type_names[]={"","Normal","Fighting","Flying","Poison","Ground","Rock","Bug","Ghost","Steel",
  "Fire","Water","Grass","Electric","Psychic","Ice","Dragon","Dark","Fairy"};
 const int gt=session.target.grunt_type;
 const std::string who=session.target.kind==KIND_LEADER?"a Rocket leader":
  gt>=1&&gt<=18?std::string("a ")+type_names[gt]+" grunt":"a Rocket grunt";
 if(d<=kArriveM){status("arrived","At "+who);session.travel_deadline=now+kLongTravelSlackMs;enter(Stage::Travel,now);return;}
 ++session.travel_seq;
 char buf[96];std::snprintf(buf,sizeof(buf),",\"travel\":%llu,\"latitude\":%.7f,\"longitude\":%.7f",(unsigned long long)session.travel_seq,session.target.lat,session.target.lon);
 status("travel",std::string(session.command.walk?"Walking to ":"Going to ")+who+" ("+std::to_string(int(d))+" m)",buf);
 session.travel_deadline=now+(session.command.walk?int64_t(d/0.8*1000):0)+kLongTravelSlackMs;
 enter(Stage::Travel,now);
}
void step_travel(const Permission &p,int64_t now){
 if(adopt_late_grunt(now))return;
 if(session.stop_requested){finish("stopped","Stopped after "+battles_text(session.battles));return;}
 const bool to_anchor=session.target.key.empty();
 const double d=distance_m(p.lat,p.lon,session.target.lat,session.target.lon);
 // The deadline covers getting there; waiting out a cooldown at the stop is bounded by the invasion's end.
 if(d>kArriveM&&now>session.travel_deadline){
  if(!to_anchor)quarantine[session.target.key]=now+kSkipMs;
  next(now,"Could not reach the stop in time; trying another");return;
 }
 if(!to_anchor&&session.target.end_ms>0&&session.target.end_ms-wall_ms()<kArrivalMarginMs){
  quarantine[session.target.key]=now+kSkipMs;next(now,"That Rocket stop ends too soon; trying another");return;
 }
 if(to_anchor){if(d<=kArriveM)enter(Stage::Scan,now);return;}
 if(now-session.last_scan>=3000){  // the invasion can end or be beaten by someone's visit while walking
  session.last_scan=now;
  if(p.map_ready&&!scan(nullptr,&session.target.key)&&d<=400){quarantine[session.target.key]=now+kSkipMs;next(now,"That Rocket stop is gone; looking for another");return;}
 }
 if(d>kArriveM)return;
 // Let a VGP+ catch or spin in progress finish before the stop is opened; closing the window on an
 // idle tick revokes VGP+ before it can start anything else (encounter_host ticks it after us).
 if(!session.vgp_closed){
  if(!session.arrive_ms)session.arrive_ms=now;
  if(!session.close_ms&&(d<=kArriveCloseM||now-session.arrive_ms>=kArriveMaxWaitMs))session.close_ms=now;
  if(!session.close_ms||now-session.close_ms<kArriveSettleMs){
   if(session.message!="Arriving at the stop")status("arrived","Arriving at the stop");return;
  }
  if(session.command.walk&&vgp_busy()&&now-session.close_ms<kVgpFinishMs){
   if(session.message!="Waiting for Autopilot to finish")status("arrived","Waiting for Autopilot to finish");return;
  }
  session.vgp_closed=true;
 }
 if(session.command.cooldown_ms>0){if(session.message!="Waiting for cooldown")status("cooldown","Waiting for cooldown");return;}
 if(!p.map_ready)return;
 enter(Stage::Heal,now);
}
void step_heal(int64_t now){
 if(pgr_heal_busy()&&now-session.stage_ms<kHealWaitMs){if(session.message!="Healing before the battle")status("healing","Healing before the battle");return;}
 enter(Stage::Open,now);
}
void step_open(const Permission &p,int64_t now){
 if(press_conversations()){session.stage_ms=now;return;}
 {std::string heading;const Prompt prompt=press_prompt(heading);
  if(prompt==Prompt::Blocked){stop_blocked(heading);return;}
  if(prompt==Prompt::Radar){session.stage_ms=now;session.spinner_ms=0;return;}}
 if(Root s=screen(cls("Niantic.Holoholo.Combat.NpcTrainers","NpcTrainerInterstitialGui"))){
  call(s.get(),"PressChallenge");status("challenge","Starting the Rocket battle");enter(Stage::Party,now);return;
 }
 // The game opens the plain PokéStop screen first even for an invaded stop, and the grunt's screens
 // wait behind it. Quick spin spins and closes it within ~0.3 s; a stop that cannot be spun (already
 // spun, often by VGP+ on the way) shows "try again" and leaves it open. Close it ourselves, then give
 // the grunt a few seconds; no grunt after that means the stop had no battle.
 if(Root spinner=screen(cls("Niantic.Holoholo.Pokestop","PokestopSpinnerInteractionGuiController"))){
  if(screen(cls("Niantic.Holoholo.Pokestop","PokestopIncidentBackgroundGUIController"),true)){session.spinner_ms=0;return;}
  if(!session.spinner_ms)session.spinner_ms=now;
  if(!session.exit_ms){
   if(now-session.spinner_ms<kSpinnerCloseMs)return;
   call(spinner.get(),"ClickExit");session.exit_ms=now;diag("stop-screen","closed the PokeStop screen to let the grunt in");return;
  }
  if(now-session.exit_ms<kGruntAfterExitMs)return;  // still up after closing it: give up below
 }
 session.spinner_ms=0;
 if(session.exit_ms){
  if(now-session.exit_ms<kGruntAfterExitMs)return;
  quarantine[session.target.key]=now+kSkipMs;session.abandoned=session.target;session.abandoned_ms=now;
  next(now,"That stop has no Rocket battle now; trying another");return;
 }
 if(now-session.stage_ms>kOpenTimeoutMs){
  quarantine[session.target.key]=now+kSkipMs;session.abandoned=session.target;session.abandoned_ms=now;
  next(now,"The Rocket stop did not open; trying another");return;
 }
 if(session.taps>=3||now-session.last_tap<kTapRetryMs||!p.map_ready)return;
 Root stop=scan(nullptr,&session.target.key);
 if(!stop){quarantine[session.target.key]=now+kSkipMs;next(now,"That Rocket stop is gone; looking for another");return;}
 if(!unbox<bool>(call(stop.get(),"get_IsIncidentActiveAndInRange"))){
  if(session.taps==0&&now-session.stage_ms>8000){quarantine[session.target.key]=now+kSkipMs;next(now,"The Rocket stop is out of range; trying another");}
  return;
 }
 pgr_rocket_spin::opening_target=pgr_rocket_spin::reserved(session.target.fort_id);
 // Autopilot can still reach this stop while walking away after the battle.
 if(pgr_rocket_spin::opening_target)pgr_rocket_spin::opened_forts.insert(session.target.fort_id);
 void *args[]={nullptr,nullptr};call(stop.get(),"OnTap",2,args);
 ++session.taps;session.last_tap=now;status("opening","Opening the Rocket stop");
}
void step_party(const Permission &p,int64_t now){
 if(active(session.poll.combat)){session.drops_in_row=0;status("battle","Battling");enter(Stage::Battle,now);return;}
 if(press_conversations())return;
 {std::string heading;const Prompt prompt=press_prompt(heading);
  if(prompt==Prompt::Blocked){stop_blocked(heading);return;}
  if(prompt==Prompt::Radar){session.stage_ms=now;session.party_gone_ms=0;return;}}
 Root w=live(cls("Niantic.Holoholo.Combat.PokemonPartyState","CombatPokemonPartyWidget"));
 // Back on the map with no party screen: this stop's battle is not going to start.
 if(!w&&p.map_ready&&!screen(cls("Niantic.Holoholo.Combat.NpcTrainers","NpcTrainerInterstitialGui"),true)){
  if(!session.party_gone_ms)session.party_gone_ms=now;
  if(now-session.party_gone_ms<kPartyGoneMs)return;
  diag("party-closed","the game closed the party screen without a battle after "+std::to_string(session.submits)+" submit(s)");
  quarantine[session.target.key]=now+kSkipMs;
  if(++session.drops_in_row>=kMaxDropsInRow){
   finish("stopped","Stopped: Rocket battles did not start at "+std::to_string(kMaxDropsInRow)+" stops in a row");return;
  }
  next(now,"The Rocket battle did not start; trying another");return;
 }
 session.party_gone_ms=0;
 if(now-session.stage_ms>kPartyTimeoutMs){
  // A party that cannot start (fainted Pokemon, nothing healed) would fail every stop the same way.
  // The party screen is left open: its own Cancel asks "Exit the Trainer Battle?", which has no
  // handler to press here, so the player backs out (or heals and battles) themselves.
  quarantine[session.target.key]=now+kSkipMs;
  finish("stopped","Stopped: the battle party could not start. Heal or revive your Pokémon, then start again");return;
 }
 if(session.submits>=3||now-session.last_tap<5000||!w)return;
 call(w.get(),"SubmitButtonPressed");++session.submits;session.last_tap=now;status("party","Using the battle party");
}
void step_battle(int64_t now){
 if(Root gui=active(session.poll.combat)){
  session.lead_try_ms=now;
  int dex=0;std::string why;
  try{dex=opponent_lead_dex(gui,why);}catch(const Failure &f){why=std::string("read failed: ")+f.where;}
  if(dex>0){
   session.lead_checked=true;session.lead_dex=dex;
   if(!species_wanted(session.command,dex)){
    diag("rocket-lead","lead #"+std::to_string(dex)+" not on the list; leaving the battle");
    status("skipping","Leading with #"+std::to_string(dex)+", not on the list; leaving the battle");
    enter(Stage::Leave,now);session.leave_presses=0;session.leave_map_ms=0;session.surrendered=false;return;
   }
   diag("rocket-lead","lead #"+std::to_string(dex)+" is on the list");
   status("battle","Battling for #"+std::to_string(dex));
  }else if(why!=session.lead_why){session.lead_why=why;diag("rocket-lead","not read yet: "+why);status("battle","Reading the grunt's first Pokémon ("+why+")");}
 }
 if(resolve_screen()){enter(Stage::Resolve,now);session.resolve_open_ms=0;session.acted=false;return;}
 if(encounter_open()){session.won=true;session.losses_in_row=0;status("catching","Catching the shadow Pokémon");enter(Stage::Encounter,now);return;}
 if(now-session.stage_ms>kBattleTimeoutMs){finish("error","Stopped: the Rocket battle did not finish");return;}
}
void step_resolve(int64_t now){
 if(encounter_open()){session.won=true;session.losses_in_row=0;status("catching","Catching the shadow Pokémon");enter(Stage::Encounter,now);return;}
 Root gui=resolve_screen();
 if(!gui){
  if(!session.acted&&now-session.stage_ms<kResolveTimeoutMs)return;  // between the screen and the encounter
  if(session.won)return enter(Stage::Encounter,now);
  next(now,"");return;
 }
 if(press_conversations())return;
 static void *finish_state=nullptr;
 if(!finish_state)finish_state=field_of_type(cls("Niantic.Holoholo.Incident","IncidentCombatResolveGuiController"),"Holoholo.Rpc.CombatPlayerFinishState");
 const bool winner=read<int32_t>(gui.get(),finish_state)==0;
 const int32_t state=gui_state(gui.get());
 if(state==2&&!session.resolve_open_ms)session.resolve_open_ms=now;
 if(winner){
  session.won=true;session.losses_in_row=0;
  // Skip cutscenes closes a won results screen itself; Close() here only if it is still showing.
  if(state==2&&session.resolve_open_ms&&now-session.resolve_open_ms>kWinCloseMs&&!session.acted){call(gui.get(),"Close");session.acted=true;status("won","Won; starting the shadow encounter");}
  if(now-session.stage_ms>kResolveTimeoutMs){finish("error","Stopped: the shadow encounter did not start");}
  return;
 }
 if(state==2&&session.resolve_open_ms&&now-session.resolve_open_ms>kLossDoneMs&&!session.acted){
  call(gui.get(),"DoneButtonClicked");session.acted=true;
  ++session.battles;++session.losses_in_row;quarantine[session.target.key]=now+kLossSkipMs;
  if(session.losses_in_row>=kMaxLossesInRow){finish("stopped","Stopped after "+std::to_string(kMaxLossesInRow)+" lost Rocket battles in a row");return;}
  status("lost","Lost; skipping this stop");
 }
 if(now-session.stage_ms>kResolveTimeoutMs)finish("error","Stopped: the Rocket results screen did not close");
}
// Out of a battle with an unwanted lead. Whatever the game shows next is closed in turn: the exit
// confirmation (OK), a results screen (Done), the grunt's challenge screen (Cancel), its lines; once the
// map is back for a moment the stop is skipped for good (the grunt keeps the same line-up). It never
// counts as a battle or a loss.
void step_leave(const Permission &p,int64_t now){
 if(encounter_open()){session.won=true;status("catching","Catching the shadow Pokémon");enter(Stage::Encounter,now);return;}
 if(now-session.stage_ms>kLeaveTimeoutMs){finish("error","Stopped: could not leave the Rocket battle");return;}
 const bool may_press=now-session.last_tap>=kLeaveActionMs&&session.leave_presses<12;
 auto pressed=[&](const std::string &what){++session.leave_presses;session.last_tap=now;session.leave_map_ms=0;diag("rocket-leave",what);};
 {std::string heading;if(press_modal_ok(heading)){pressed(heading.empty()?"pressed OK":"pressed OK: "+heading);return;}}
 if(Root gui=resolve_screen()){if(may_press&&gui_state(gui.get())==2){call(gui.get(),"DoneButtonClicked");pressed("closed the results screen");}return;}
 if(Root s=screen(cls("Niantic.Holoholo.Combat.NpcTrainers","NpcTrainerInterstitialGui"))){if(may_press){call(s.get(),"PressCancel");pressed("closed the grunt screen");}return;}
 if(press_conversations()){session.leave_map_ms=0;return;}
 if(Root gui=active(session.poll.combat)){
  // The surrender button's TrySurrender (what a tap runs; the game then asks, answered above) leaves a
  // Rocket battle, during the countdown too; Surrender() alone does not. Pressed once: the screen stays
  // up for a few seconds while it closes, and a second press would run the exit twice.
  if(!session.surrendered){
   void *button=nullptr;try{button=read<void*>(gui.get(),field_info(klass(gui.get()),"surrenderButton"));}catch(const Failure&){}
   if(button&&alive(button)){call(button,"TrySurrender");session.surrendered=true;pressed("pressed the surrender button");}
  }
  return;
 }
 if(!p.map_ready){session.leave_map_ms=0;return;}
 if(!session.leave_map_ms){session.leave_map_ms=now;return;}
 if(now-session.leave_map_ms<kLeaveMapMs)return;
 quarantine[session.target.key]=now+kBeatenSkipMs;++session.skipped;
 next(now,"Skipped a grunt leading with #"+std::to_string(session.lead_dex)+" ("+std::to_string(session.skipped)+" skipped)");
}
// Leaves a reward that is not to be caught with the game's own Run away. The game asks nothing for a Rocket
// encounter (EncounterTypeExt.TryGetFleeModalDialogData) and ignores the press until it allows leaving.
void run_from_reward(int64_t now){
 if(!session.skip_ms){session.skip_ms=now;session.last_tap=0;status("skipping","Not catching: "+session.reward_why);}
 if(now-session.skip_ms>kLeaveTimeoutMs){finish("error","Stopped: could not leave the shadow encounter ("+session.reward_why+")");return;}
 if(now-session.last_tap<kLeaveActionMs)return;
 Root gui=active(session.poll.encounter);
 if(gui){call(gui.get(),"ClickRunAway");session.last_tap=now;diag("rocket-reward","pressed Run away");}
}
void step_encounter(const Permission &p,int64_t now){
 if(encounter_open()){
  session.encounter_seen=true;session.encounter_closed_ms=0;
  if(!session.reward_why.empty()){run_from_reward(now);return;}
  if(now-session.stage_ms>kEncounterTimeoutMs)finish("error","Stopped: the shadow encounter did not finish");
  return;
 }
 if(!session.encounter_closed_ms)session.encounter_closed_ms=now;
 if(press_conversations())return;
 // The catch summary opens a moment after the encounter closes.
 if(now-session.encounter_closed_ms<kSummaryGraceMs)return;
 Root summary=live(cls("Niantic.Holoholo.Encounter","EncounterSummaryGuiController"));
 if(summary&&unbox<bool>(call(summary.get(),"get_IsOpen"))){
  // Quick catch (on for the game during a session) presses the summary's own OK, whose exit restores
  // the map; closing it any other way leaves the map blank after Rocket catches (max_catch_flag.h).
  if(!session.summary_ms)session.summary_ms=now;
  if(now-session.summary_ms>kSummaryTimeoutMs)finish("error","Stopped: the catch summary did not close");
  return;
 }
 if(!p.map_ready){if(now-session.stage_ms>kEncounterTimeoutMs)finish("error","Stopped: the map did not come back after the catch");return;}
 ++session.battles;quarantine[session.target.key]=now+kBeatenSkipMs;
 next(now,"Rocket battle "+std::to_string(session.battles)+" done"+(session.reward_why.empty()?"":"; not caught: "+session.reward_why));
}

// Keep the 250 ms cadence, but spread Unity searches across frames, like
// Pok?Stop Tour. A widget, stop or summary lookup can use the final frame.
bool prepare_poll(const Permission &p,int64_t now){
 Poll &poll=session.poll;
 const auto generation=pgr_scene_generation();
 // Expire an interrupted poll, but let consecutive slow frames make progress.
 if(!poll.started||poll.generation!=generation||now-poll.last_frame>1000){
  poll=Poll{};poll.started=now;poll.generation=generation;
 }
 poll.last_frame=now;
 const Stage s=session.stage;
 const bool read_lead=s==Stage::Battle&&!session.command.species.empty()&&!session.lead_checked&&now-session.lead_try_ms>=1000;
 if((s==Stage::Party||s==Stage::Leave||read_lead)&&!poll.checked_combat){
  if(!pgr_scene_claim())return false;
  poll.combat=live(cls("Niantic.Holoholo.Combat.UI","CombatVNextGuiController"));
  poll.checked_combat=true;return false;
 }
 if(s==Stage::Party&&active(poll.combat))return true;
 if((s==Stage::Battle||s==Stage::Leave||s==Stage::Resolve||s==Stage::Encounter)&&!poll.checked_encounter){
  if(!pgr_scene_claim())return false;
  poll.encounter=live(cls("Niantic.Holoholo.Encounter","EncounterGuiController"));
  poll.checked_encounter=true;return false;
 }
 if((s==Stage::Encounter||s==Stage::Resolve||s==Stage::Leave)&&encounter_open())return true;
 const bool prompt=s==Stage::Open||s==Stage::Party||s==Stage::Leave;
 if(prompt&&!modal_is_screen()&&!poll.checked_modal){
  if(!pgr_scene_claim())return false;
  poll.modal=live(cls("Niantic.Holoholo.UI","ModalDialog"));
  poll.checked_modal=true;return false;
 }
 const bool scan_due=s==Stage::Scan&&now-session.last_scan>=kScanMs&&p.map_ready;
 const bool late=(s==Stage::Scan||s==Stage::Travel||s==Stage::Settle)&&session.abandoned_ms;
 if((prompt||scan_due||late||s==Stage::Battle||s==Stage::Resolve||s==Stage::Encounter)&&!poll.checked_screens){
  if(!pgr_scene_claim())return false;
  poll.screens=find_screens();poll.count=array_length(poll.screens.get());
  poll.checked_screens=true;return false;
 }
 const bool needs_stop=p.map_ready&&((s==Stage::Travel&&now-session.last_scan>=3000)||
     (s==Stage::Open&&session.taps<3&&now-session.last_tap>=kTapRetryMs));
 const bool summary_due=s==Stage::Encounter&&session.encounter_closed_ms&&now-session.encounter_closed_ms>=kSummaryGraceMs;
 return !(scan_due||needs_stop||summary_due||s==Stage::Party)||pgr_scene_claim();
}
void step(const Permission &p,int64_t now){
 if(now-session.last_step<kStepMs||!prepare_poll(p,now))return;
 session.last_step=session.poll.started;
 switch(session.stage){
  case Stage::Scan:step_scan(p,now);break;
  case Stage::Travel:step_travel(p,now);break;
  case Stage::Heal:step_heal(now);break;
  case Stage::Open:step_open(p,now);break;
  case Stage::Party:step_party(p,now);break;
  case Stage::Battle:step_battle(now);break;
  case Stage::Resolve:step_resolve(now);break;
  case Stage::Encounter:step_encounter(p,now);break;
  case Stage::Leave:step_leave(p,now);break;
  case Stage::Settle:if(adopt_late_grunt(now))break;if(now-session.stage_ms>=kSettleMs&&p.map_ready)enter(Stage::Scan,now);break;
  default:break;
 }
 session.poll=Poll{};
}
// Stop is honoured right away while only looking or walking; during a battle or catch the current
// one finishes first, so a fight or a shadow Pokemon is never abandoned midway.
bool stop_point(){return session.stage==Stage::Scan||session.stage==Stage::Travel||session.stage==Stage::Settle||session.stage==Stage::Heal;}

}  // namespace

bool pgr_auto_rocket_tick(uint64_t tid,const PgrSharedMetadataOutput*){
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
  session=Session{};session.active=true;session.command=p.command;enter(Stage::Scan,now);
  session.has_anchor=true;session.anchor_lat=p.lat;session.anchor_lon=p.lon;
  status("scanning","Looking for Team GO Rocket stops");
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
  finish("error","Auto Rocket stopped: "+f.where);
 }catch(...){finish("error","Auto Rocket stopped: native failure");}
 return session.active;
}
void pgr_auto_rocket_stop(uint64_t){if(session.active)finish("stopped","Stopped");}
extern "C" int pgr_auto_rocket_keeps_catches(){
 return session.active&&!session.command.transfer?1:0;
}
// Unity owner thread only, like the tick. Reads the very Pokémon Auto throw is about to throw at; the game
// creates it from the encounter reply, species included, so there is nothing to wait for.
extern "C" int pgr_auto_rocket_may_throw(void *pokemon){
 if(!ready||!pokemon||owner!=uint64_t(gettid()))return 1;
 if(refused_reward.get()==pokemon)return 0;
 if(!session.active||session.command.species.empty())return 1;
 try{if(klass(pokemon)!=cls("Niantic.Holoholo.Map","IncidentMapPokemon"))return 1;}
 catch(const Failure&){if(pgr_auto_rocket_between_battles())return 1;}  // class not found: any encounter now is the reward
 int dex=0;std::string why="no Pokédex number";
 try{dex=unbox<int32_t>(call(pokemon,"get_PokemonId"));}catch(const Failure &f){why=f.where;}
 if(species_wanted(session.command,dex))return 1;
 refused_reward=Root(pokemon);
 session.reward_why=dex>0?"#"+std::to_string(dex)+" is not on the list":"could not tell which Pokémon it is ("+why+")";
 diag("rocket-reward","not catching: "+session.reward_why);
 return 0;
}
bool pgr_auto_rocket_between_battles(){
 return session.active&&(session.stage==Stage::Scan||session.stage==Stage::Travel||session.stage==Stage::Settle);
}
bool pgr_auto_rocket_vgp_window(){
 return pgr_auto_rocket_between_battles()&&session.command.walk&&!session.vgp_closed;
}
