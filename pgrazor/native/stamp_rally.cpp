#include "stamp_rally.h"
#include "scene_cache.h"
#include "stamp_rally_policy.h"
#include "game_bindings.h"
#include "quick_spin.h"
#include "shared_metadata.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include <algorithm>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <map>
#include <string>
#include <time.h>
#include <unistd.h>
#include <utility>
#include <vector>

// PokéStop Tour (named Stamp Rally at first, hence the file name), one point at a time, through the
// game's own handlers:
//   MapPokestop.OnTap (the PokéStop nearest the point) -> PokestopSpinnerInteractionGuiController; for an
//   unstamped stamp PokéStop the game opens StampMiniGameGuiController on top straight away ->
//   OnButtonDown, held for the screen's own secsToFullPressure, OnButtonUp (the long press) -> the stamp
//   is revealed; a collection reward is claimed with OnClaimRewardPressed (the screen has no other way
//   out) and its Pokémon encounter is either left to Auto throw or run from with
//   EncounterGuiController.ClickRunAway, as Java asks -> OnExit -> back on the PokéStop
//   screen, whose SpinnerInteractionStampButton now shows its completeIcon -> ClickExit. An
//   already-stamped stop shows the completeIcon without opening the stamp screen.
// When Java asks for spins, the first PokéStop opened for the point (the nearest) is spun before its
// screen closes, the way Quick spin does it: PoiItemSpinner.Spin(360) and its spin request. Quick spin's
// count of spin results says when the game has answered; MapPokestop.get_IsCoolingDown (the purple
// disc) says whether it took, and skips a stop spun recently.
// Before the first job Java may ask for the player's stamps (IStampCollectionCacheService.GetStampCollections,
// the list behind the game's own stamp pages): each collected or open stamp goes back with its place.
// Everything is resolved by name with reflection. The current job owns the handles for its
// stop and screen probes. Every reuse checks liveness and the stop's identity.
// Quick spin counts every spin result; it is not linked into the native test executables.
#pragma weak pgrazor_quick_spin_api
namespace {
using namespace pgr_stamp_rally;

struct Failure {std::string where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(const void *p){require(p!=nullptr,"missing runtime export");return reinterpret_cast<F>(const_cast<void*>(p));}

PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
uint64_t owner=0;bool busy=false,ready=false;

int64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return int64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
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
void *field_info(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);return f;}
template<class T>T read(void *o,void *f){T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
void *method(void *k,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);return m;}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(klass(o),name,n),o,args);}
template<class T>T unbox(void *o){require(o,"boxed value");T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");std::memcpy(&v,p,sizeof(v));return v;}
bool alive(void *o){
 if(!o)return false;void *args[]={o};
 static void *m=nullptr;if(!m)m=method(cls("UnityEngine","Object"),"op_Implicit",1);
 return unbox<bool>(invoke(m,nullptr,args));
}
void *type_object(void *k){return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k));}
Root find_active(void *k){
 pgr_scene_mark();
 if(void *unsorted=pgr_scene_find_all_method()){
  int32_t none=0;void *args[]={type_object(k),&none};return Root(invoke(unsorted,nullptr,args));
 }
 static void *find=nullptr;if(!find)find=method(cls("UnityEngine","Object"),"FindObjectsOfType",1);
 void *args[]={type_object(k)};return Root(invoke(find,nullptr,args));
}
size_t array_length(void *a){return a?fn<size_t(*)(void*)>(exp("array_length"))(a):0;}
void *element(void *a,size_t i){return reinterpret_cast<void**>(static_cast<char*>(a)+32)[i];}
std::string text(void *s){
 if(!s)return {};const int n=fn<int(*)(void*)>(exp("string_length"))(s);if(n<=0||n>256)return {};
 const uint16_t *p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(s);std::string out;
 for(int i=0;i<n;++i){uint32_t c=p[i];if(c<0x80)out+=char(c);else out+='?';}
 return out;
}
int32_t gui_state(void *gui){
 static void *f=nullptr;if(!f)f=field_info(cls("Niantic.Holoholo.NUI","GuiController"),"currentState");
 return read<int32_t>(gui,f);
}
// All the dialogs tested by screen() derive from GuiController. Include inactive
// controllers as before, but walk Unity's resources just once per poll.
struct TourScene {
 unsigned long long generation=0;
 Poll poll;
 std::vector<Root> screens;
 Root encounter,stop,disc;
};
TourScene scene;
void reset_scene(){
 scene=TourScene{};
 scene.generation=pgr_scene_generation();
}
void refresh_screens(){
 scene.screens.clear();
 static void *find=nullptr;if(!find)find=method(cls("UnityEngine","Resources"),"FindObjectsOfTypeAll",1);
 void *args[]={type_object(cls("Niantic.Holoholo.NUI","GuiController"))};
 Root arr(invoke(find,nullptr,args));
 const size_t n=array_length(arr.get());
 for(size_t i=0;i<n;++i){
  void *o=element(arr.get(),i);if(!o)continue;
  const int32_t s=gui_state(o);
  if((s==1||s==2)&&alive(o))scene.screens.emplace_back(o);
 }
}
Root screen(void *k,int32_t *state=nullptr){
 const auto matches=fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from);
 for(const auto &entry:scene.screens){
  void *o=entry.get();if(!o||!matches(k,klass(o))||!alive(o))continue;
  const int32_t s=gui_state(o);
  if(s==1||s==2){if(state)*state=s;return Root(o);}
 }
 return Root();
}
bool active_object(void *component){
 if(!component||!alive(component))return false;
 Root go(call(component,"get_gameObject"));return go&&unbox<bool>(call(go.get(),"get_activeInHierarchy"));
}
bool shown(void *group){return active_object(group)&&unbox<float>(call(group,"get_alpha"))>0.5f;}
int enum_literal(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)==0x8050,name);int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);return n;}
// Run away's "Are you sure you want to leave this encounter?" (WarningModalDialog, a BaseModalDialog),
// opening or open. Nothing else opens one while a reward encounter is up.
Root leave_warning(int32_t *state){
 static void *k=nullptr;
 if(!k){
  k=cls("Niantic.Holoholo.UI","WarningModalDialog");
  require(fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(cls("Niantic.Holoholo.UI","BaseModalDialog"),k),"WarningModalDialog base");
 }
 return screen(k,state);
}
// Answers an open modal with its OK, as tapping OK would; false if it was already answered.
bool press_modal_ok(void *modal){
 static void *pressed=nullptr,*clicked=nullptr;static int32_t ok=0;
 if(!pressed){void *base=cls("Niantic.Holoholo.UI","BaseModalDialog");pressed=method(base,"ButtonPressed",1);clicked=field_info(base,"buttonClicked");ok=enum_literal(cls("Niantic.Holoholo.UI","ModalEvent"),"OK");}
 if(read<bool>(modal,clicked))return false;
 int32_t e=ok;void *args[]={&e};invoke(pressed,modal,args);return true;
}

// --- Game screens ---------------------------------------------------------------------------
void *spinner_class(){return cls("Niantic.Holoholo.Pokestop","PokestopSpinnerInteractionGuiController");}
void *game_class(){return cls("Niantic.Holoholo.Collections","StampMiniGameGuiController");}
struct StampFields {void *button_complete,*game_pressure,*game_reward;};
StampFields &stamp_fields(){
 static StampFields f{};static bool ok=false;if(ok)return f;
 f.button_complete=field_info(cls("Niantic.Holoholo.Pokestop","SpinnerInteractionStampButton"),"completeIcon");
 f.game_pressure=field_info(game_class(),"secsToFullPressure");
 f.game_reward=field_info(game_class(),"rewardButton");
 ok=true;return f;
}
// The PokéStop screen's stamp button, when it shows one.
Root stamp_button(){
 Root arr=find_active(cls("Niantic.Holoholo.Pokestop","SpinnerInteractionStampButton"));if(!arr)return Root();
 const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<8;++i){void *o=element(arr.get(),i);if(active_object(o))return Root(o);}
 return Root();
}
bool stamp_complete(void *button){return shown(read<void*>(button,stamp_fields().button_complete));}
// The open PokéStop's spin disc, and whether it takes a swipe now (it stays true after a spin).
Root spin_disc(){
 Root arr=find_active(cls("Niantic.Holoholo.Map","PoiItemSpinner"));if(!arr)return Root();
 const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<8;++i){void *o=element(arr.get(),i);if(active_object(o))return Root(o);}
 return Root();
}
bool can_spin(void *disc){return unbox<bool>(call(disc,"get_CanSpin"));}
// The PokéStop screen's own "too far away" box: shown while the game's player position (which can trail
// a teleport by several seconds) is out of the stop's range. A spin then is refused with a toast.
bool out_of_range(void *spinner){
 static void *f=nullptr;if(!f)f=field_info(spinner_class(),"outOfRangeBox");
 void *box=read<void*>(spinner,f);if(!box||!alive(box))return false;
 return unbox<bool>(call(box,"get_activeInHierarchy"));
}
// The item bag is full (spinning would bring nothing). False when the game's item counts are unavailable.
void *handle(unsigned id){return md?const_cast<void*>(md->opt_handles[id]):nullptr;}
Root service(void *contract){
 using namespace pgr_shared_meta;
 void *map_cls=handle(H_IL_MAP),*find=handle(H_IL_FIND_M),*get=handle(H_IL_CONTAINER_M),*res=handle(H_IL_RESOLVE_M);
 if(!map_cls||!find||!get||!res)return Root();
 Root map(pgr_scene_map(map_cls,find));if(!map)return Root();
 Root container(invoke(get,map.get()));if(!container)return Root();
 void *rargs[]={type_object(contract)};return Root(invoke(res,container.get(),rargs));
}
bool bag_full(){
 using namespace pgr_shared_meta;
 void *total_m=handle(H_VGP_M_TOTAL_ITEMS),*max_m=handle(H_VGP_M_MAX_ITEMS);if(!total_m||!max_m)return false;
 Root bag=service(cls("Niantic.Holoholo","IItemBag")),player=service(cls("Niantic.Holoholo","IPlayerService"));
 if(!bag||!player)return false;
 const int total=unbox<int>(invoke(total_m,bag.get())),maximum=unbox<int>(invoke(max_m,player.get()));
 return maximum>0&&total>=maximum;
}
// Spin results the game has delivered so far (any result), or 0 without Quick spin.
uint32_t spin_results(){
 if(!pgrazor_quick_spin_api)return 0;auto api=static_cast<const PgrQuickSpinApi*>(pgrazor_quick_spin_api(1));
 PgrQuickSpinSample s{};if(!api||!api->sample||api->sample(&s))return 0;return s.cooldown_serial;
}

struct FortFields {void *id,*lat,*lon;};
FortFields &fort_fields(){
 static FortFields f{};static bool ok=false;if(ok)return f;
 void *fort=cls("Holoholo.Rpc","PokemonFortProto");
 f.id=field_info(fort,"FortId");f.lat=field_info(fort,"Latitude");f.lon=field_info(fort,"Longitude");
 ok=true;return f;
}
struct Stop {std::string id;double distance=0;};
// Select and retain the nearest untried stop during the same scene walk.
// For a replacement object after a reload, only accept the original fort ID.
Root scan(double lat,double lon,double radius_m,const std::vector<std::string> &tried,
          const std::string &want,Stop &best,size_t &count){
 Root arr=find_active(cls("Niantic.Holoholo.Pokestop","MapPokestop"));if(!arr)return Root();
 Root selected;
 FortFields &f=fort_fields();const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<800;++i){
  Root stop(element(arr.get(),i));if(!stop||!alive(stop.get()))continue;
  try{
   Root fort(call(stop.get(),"get_FortData"));if(!fort)continue;
   Stop s;s.id=text(read<void*>(fort.get(),f.id));if(s.id.empty())continue;
   if(!want.empty()){if(want==s.id)return stop;continue;}
   s.distance=distance_m(lat,lon,read<double>(fort.get(),f.lat),read<double>(fort.get(),f.lon));
   if(s.distance>radius_m)continue;
   ++count;
   if(std::find(tried.begin(),tried.end(),s.id)!=tried.end())continue;
   if(!selected||s.distance<best.distance||(s.distance==best.distance&&s.id<best.id)){
    selected=std::move(stop);best=std::move(s);
   }
  }catch(const Failure&){continue;}
 }
 return selected;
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
 p.coords=hl==1&&ho==1&&lat>=-90&&lat<=90&&lon>=-180&&lon<=180;p.lat=lat;p.lon=lon;
 if(!n){p.empty=true;return p;}
 p.valid=parse_command(raw,n,p.command);
 return p;
}

// --- Session --------------------------------------------------------------------------------
enum class Stage {Idle,Arrive,Open,Screen,Game,Exit,Spin,Close};
const char *stage_name(Stage s){
 switch(s){case Stage::Arrive:return "arrive";case Stage::Open:return "open";case Stage::Screen:return "screen";
  case Stage::Game:return "game";case Stage::Exit:return "exit";case Stage::Spin:return "spin";case Stage::Close:return "close";default:return "idle";}
}
constexpr int64_t kNearM=80,kStopRadiusM=60,kTargetToleranceM=10,kMapLoadMs=2000,kArriveTimeoutMs=30000,kFindStopMs=40000;
constexpr int64_t kTapRetryMs=5000,kOpenTimeoutMs=15000,kGameWaitMs=2500,kGameIntroMs=1500,kRevealMs=3500,kRewardMs=3000;
constexpr int64_t kExitRetryMs=2000,kExitTimeoutMs=20000,kCloseTimeoutMs=10000,kClearMs=250,kRunDelayMs=3000;
constexpr int64_t kSpinFindMs=4000,kRangeWaitMs=30000;
constexpr int kMaxStops=3,kMaxPresses=3;
// A claimed reward's encounter opens by itself, on a phone several seconds later. The stop is not left
// before it has opened (leaving first makes the game refuse the catch as too far away).
constexpr int64_t kRewardEncounterMs=20000;

struct Session {
 bool active=false;
 Command command;
 uint64_t job=0,last_done=0;
 Stage stage=Stage::Idle;
 int64_t stage_ms=0,last_step=0,last_tap=0,mark=0,released=0,last_exit=0;
 int taps=0,presses=0,clicks=0;
 bool down=false,claimed=false,verify=false,grunt_noted=false;int64_t last_run=0,clear_ms=0,encounter_ms=0,claimed_at=0;bool encounter_seen=false;
 std::string spin_result;int64_t spin_sent=0,spin_answered=0,range_since=0;uint32_t spin_before=0;int spin_tries=0;bool range_noted=false;
 std::vector<std::string> tried;std::string stop_id;
 std::string result,result_message,message,phase;int64_t last_emit=0;
};
Session session;
uint64_t finished_token=0;
// The player's stamps, read once per session when asked: request, answer, then one collection per step.
struct StampList {
 enum State {Off,Ask,Wait,Read} state=Off;
 int64_t since=0,due=0;int next=0,stamps=0;Root promise,collections;
};
StampList stamp_list;

void emit(const std::string &json){
 auto tr=transport();if(!tr||!tr->emit)return;
 PgrRuntimeTransportString s[]={{"stamp-rally",11},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,s,2);
}
std::string quote(const std::string &s){std::string o="\"";for(unsigned char c:s){if(c=='"'||c=='\\')o+='\\';if(c>=32)o+=char(c);}return o+"\"";}
void status(const char *phase,const std::string &message,const std::string &extra=""){
 if(!session.command.token)return;
 emit("{\"token\":"+quote(std::to_string(session.command.token))+",\"phase\":"+quote(phase)+",\"job\":"+std::to_string(session.job)+
      ",\"message\":"+quote(message)+extra+"}");
 session.message=message;session.phase=phase;session.last_emit=clock_ms();
}
void diag(const char *phase,const std::string &detail){emit("{\"token\":"+quote(std::to_string(session.command.token))+",\"phase\":"+quote(phase)+",\"job\":"+std::to_string(session.job)+",\"detail\":"+quote(detail)+"}");}
void enter(Stage s,int64_t now){session.stage=s;session.stage_ms=now;session.mark=now;}
// Reports the point's result once the screens are closed.
void report(const std::string &result,const std::string &message){
 status("result",message,",\"result\":"+quote(result)+(session.spin_result.empty()?"":",\"spin\":"+quote(session.spin_result)));
 session.last_done=session.job;session.stage=Stage::Idle;reset_scene();
}
bool spin_wanted(){return session.command.spin&&session.spin_result.empty();}
// Closes the PokéStop screen with this result; a spin still wanted happens first, on the stop now open.
void close_then(const std::string &result,const std::string &message,int64_t now){
 session.result=result;session.result_message=message;
 int32_t ss=0;
 if(spin_wanted()&&!screen(game_class())&&screen(spinner_class(),&ss)&&ss==2){session.spin_sent=session.spin_answered=session.range_since=0;session.spin_tries=0;session.range_noted=false;enter(Stage::Spin,now);return;}
 session.last_exit=0;enter(Stage::Close,now);
}
void finish(const char *phase,const std::string &message){
 if(session.command.token){finished_token=std::max(finished_token,session.command.token);status(phase,message);}
 session=Session{};stamp_list=StampList{};reset_scene();
}
Root open_encounter();
// Best effort: leaves no stamp or PokéStop screen open behind a stopped session, and runs from a reward
// encounter it was not to catch.
void close_screens(){
 try{refresh_screens();}catch(const Failure&){scene.screens.clear();}
 if(!session.command.catch_reward){try{if(Root e=open_encounter())call(e.get(),"ClickRunAway");}catch(const Failure&){}}
 try{int32_t s=0;if(Root g=screen(game_class(),&s))if(s==2)call(g.get(),"OnExit");}catch(const Failure&){}
 try{int32_t s=0;if(Root sp=screen(spinner_class(),&s))if(s==2)call(sp.get(),"ClickExit");}catch(const Failure&){}
}

// --- The stamps the player already has ----------------------------------------------------------
void *member(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);return f;}
template<class T>T value(void *o,const char *name){return read<T>(o,field_info(klass(o),name));}
int list_count(void *list){return unbox<int32_t>(call(list,"get_Count"));}
Root list_item(void *list,int i){void *args[]={&i};return Root(call(list,"get_Item",1,args));}
void send_stamps(const std::string &list,bool end,const std::string &problem=""){
 emit("{\"token\":"+quote(std::to_string(session.command.token))+",\"phase\":\"stamps\",\"list\":["+list+"],\"end\":"+(end?"true":"false")+
      (problem.empty()?"":",\"problem\":"+quote(problem))+"}");
 if(end)stamp_list=StampList{};
}
void read_collection(void *collection){
 // Enum literals are read once; the class comes from the field, as its name exists twice in the game.
 static int stamped=0,gifted=0;static bool known=false;
 const int64_t ends=value<int64_t>(collection,"ExpirationTimestampMs");timespec t{};clock_gettime(CLOCK_REALTIME,&t);
 const bool expired=ends>0&&ends<int64_t(t.tv_sec)*1000;
 Root rows(value<void*>(collection,"Stamps"));const int n=rows?list_count(rows.get()):0;require(n>=0&&n<=5000,"stamp count");
 std::string out;int done=0,open=0,skipped=0;
 for(int i=0;i<n;++i){
  Root stamp=list_item(rows.get(),i);if(!stamp)continue;
  Root place(value<void*>(stamp.get(),"StampMetadata"));if(!place){++skipped;continue;}
  void *state=field_info(klass(stamp.get()),"State");
  if(!known){
   void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(state));require(k,"stamp state");
   stamped=enum_literal(k,"Stamped");gifted=enum_literal(k,"Gifted");known=true;
  }
  const int s=read<int32_t>(stamp.get(),state);
  const double lat=value<double>(place.get(),"Latitude"),lon=value<double>(place.get(),"Longitude");
  const StampEntry e=stamp_entry(s==stamped||s==gifted,expired,lat,lon);
  if(e==StampEntry::Skip){++skipped;continue;}
  char row[80];std::snprintf(row,sizeof(row),"%s%.6f,%.6f,%d",out.empty()?"":",",lat,lon,e==StampEntry::Done?1:0);out+=row;
  if(e==StampEntry::Done)++done;else ++open;
 }
 stamp_list.stamps+=done+open;
 diag("stamps",text(value<void*>(collection,"CollectionId"))+": "+std::to_string(done)+" stamped, "+std::to_string(open)+" open, "+std::to_string(skipped)+" left out"+(expired?"; ended":""));
 if(!out.empty())send_stamps(out,false);
}
void step_list(int64_t now){
 StampList &l=stamp_list;
 if(now<l.due)return;
 l.due=now+100;
 try{
  if(l.state==StampList::Ask){
   Root stamps=service(cls("Niantic.Holoholo.Collections","IStampCollectionCacheService"));
   if(!stamps){if(now-l.since>8000)send_stamps("",true,"stamp service unavailable");else l.due=now+500;return;}
   bool force=false;void *args[]={&force};
   l.promise=Root(call(stamps.get(),"GetStampCollections",1,args));require(bool(l.promise),"stamp request");
   l.state=StampList::Wait;l.since=now;return;
  }
  if(l.state==StampList::Wait){
   void *p=l.promise.get(),*k=klass(p);
   const bool failed=read<bool>(p,member(k,"errorCalled")),done=read<bool>(p,member(k,"completeCalled"));
   if(failed||(!done&&now-l.since>15000)){send_stamps("",true,failed?"the game refused":"the game did not answer");return;}
   if(!done)return;
   Root answer(read<void*>(p,member(k,"completedValue")));require(bool(answer),"empty stamp answer");
   l.collections=Root(value<void*>(answer.get(),"Collections"));require(bool(l.collections),"stamp collections");
   l.promise=Root();l.next=0;l.state=StampList::Read;return;
  }
  const int n=list_count(l.collections.get());require(n>=0&&n<=500,"collection count");
  if(l.next>=n){diag("stamps",std::to_string(n)+" collections, "+std::to_string(l.stamps)+" stamps");send_stamps("",true);return;}
  Root c=list_item(l.collections.get(),l.next++);if(c)read_collection(c.get());
 }catch(const Failure &f){diag("diagnostic","stamps: "+f.where);send_stamps("",true,f.where);}
}

void step_arrive(const Permission &p,int64_t now){
 const double d=p.coords?distance_m(p.lat,p.lon,session.command.lat,session.command.lon):1e9;
 if(d>kNearM||!p.map_ready){
  session.mark=now;
  if(now-session.stage_ms>kArriveTimeoutMs)report("failed","Not at the stamp location");
  return;
 }
 // Java already settled the walk/teleport and checked the spin cooldown.
 // Stamp hunts keep their wider search's loading window.
 if(session.command.stamp&&now-session.mark<kMapLoadMs)return;
 enter(Stage::Open,now);
}
void step_open(const Permission &p,int64_t now){
 if(!p.map_ready){session.mark=now;return;}
 // Stamp-only runs look a little further for the stamp stop; with spins, only the nearest PokéStop counts.
 if(int(session.tried.size())>=(session.command.spin?1:kMaxStops)){report("none","No stamp at this location");return;}
 Stop s;size_t count=0;
 scene.stop=scan(session.command.lat,session.command.lon,kStopRadiusM,session.tried,"",s,count);
 if(scene.stop){
  // On a map still loading, give the actual GPX stop a chance to appear
  // before accepting a more distant neighbour.
  if(!session.command.stamp&&s.distance>kTargetToleranceM&&now-session.stage_ms<kMapLoadMs)return;
  session.stop_id=s.id;session.tried.push_back(s.id);session.taps=0;session.last_tap=0;
  enter(Stage::Screen,now);
  diag("stop",std::to_string(int(s.distance))+" m from the point, "+std::to_string(count)+" PokéStops within "+std::to_string(int(kStopRadiusM))+" m");
  return;
 }
 if(!session.tried.empty()){report("none","No stamp at this location");return;}
 if(now-session.stage_ms>kFindStopMs)report("none","No PokéStop at this location");
}
// Unity can pool and rebind a live MapPokestop while the player is moving.
bool selected_stop(){
 void *o=scene.stop.get();
 if(!alive(o))return false;
 Root fort(call(o,"get_FortData"));
 return fort&&text(read<void*>(fort.get(),fort_fields().id))==session.stop_id;
}
void recover_stop(){
 Stop unused;size_t count=0;
 scene.stop=scan(0,0,0,session.tried,session.stop_id,unused,count);
}
void step_screen(const Permission &p,int64_t now){
 int32_t gs=0;
 if(Root game=screen(game_class(),&gs)){
  // Not stamping: the stamp screen the game opens by itself is closed unstamped.
  if(!session.command.stamp){
   session.mark=now;
   if(gs==2&&(!session.last_exit||now-session.last_exit>=kExitRetryMs)){call(game.get(),"OnExit");session.last_exit=now;}
   return;
  }
  session.down=false;session.claimed=false;session.encounter_seen=false;session.claimed_at=0;enter(Stage::Game,now);status("stamping","Stamping");return;
 }
 int32_t ss=0;Root spinner=screen(spinner_class(),&ss);
 if(spinner){
  if(ss!=2){session.mark=now;return;}
  if(!session.command.stamp){close_then("none","Visited",now);return;}
  if(now-session.mark<kGameWaitMs)return;  // an unstamped stop opens the stamp screen by itself
  Root button=stamp_button();
  if(!button){diag("stop","no stamp button");close_then("next","",now);return;}
  if(stamp_complete(button.get())){if(session.verify)close_then("stamped","Stamped",now);else close_then("already","Already stamped",now);return;}
  if(session.presses>=kMaxPresses||session.clicks>=kMaxPresses){close_then("failed","The stamp did not take",now);return;}
  call(button.get(),"OnButtonClicked");++session.clicks;session.mark=now;return;
 }
 if(now-session.stage_ms>kOpenTimeoutMs){enter(Stage::Open,now);return;}
 if(session.taps>=3||(session.last_tap&&now-session.last_tap<kTapRetryMs)||!p.map_ready)return;
 if(!selected_stop()){recover_stop();if(!scene.stop)enter(Stage::Open,now);return;}
 void *args[]={nullptr,nullptr};call(scene.stop.get(),"OnTap",2,args);
 ++session.taps;session.last_tap=now;session.mark=now;status("opening","Opening the PokéStop");
}
void step_game(int64_t now){
 int32_t gs=0;Root game=screen(game_class(),&gs);
 if(!game){enter(Stage::Exit,now);return;}
 if(gs!=2){session.mark=now;return;}
 if(!session.down&&!session.released){
  if(now-session.mark<kGameIntroMs)return;
  call(game.get(),"OnButtonDown");session.down=true;session.mark=now;++session.presses;return;
 }
 if(session.down){
  const float secs=read<float>(game.get(),stamp_fields().game_pressure);
  const int64_t hold=std::min<int64_t>(6000,std::max<int64_t>(1500,int64_t(secs*1000)+700));
  if(now-session.mark<hold)return;
  call(game.get(),"OnButtonUp");session.down=false;session.released=now;session.mark=now;return;
 }
 if(now-session.released<kRevealMs)return;
 // A collection reward offered after this stamp is claimed before leaving.
 if(!session.claimed){
  void *reward=read<void*>(game.get(),stamp_fields().game_reward);
  if(active_object(reward)&&unbox<bool>(call(reward,"IsInteractable"))){
   call(game.get(),"OnClaimRewardPressed");session.claimed=true;session.claimed_at=now;session.encounter_seen=false;session.released=now-kRevealMs+kRewardMs;
   diag("reward",session.command.catch_reward?"claimed; Auto throw catches it":"claimed; running from it");return;
  }
 }
 if(now-session.mark<kExitRetryMs)return;
 call(game.get(),"OnExit");session.mark=now;
 if(now-session.stage_ms>kExitTimeoutMs){close_then("failed","The stamp screen did not close",now);return;}
}
void step_exit(int64_t now){
 // Back on the PokéStop screen: its stamp button says whether the stamp took.
 int32_t ss=0;Root spinner=screen(spinner_class(),&ss);
 if(spinner&&ss==2){
  if(Root button=stamp_button()){
   if(stamp_complete(button.get())){close_then("stamped","Stamped",now);return;}
   if(now-session.stage_ms<kGameWaitMs)return;
   session.released=0;enter(Stage::Screen,now);session.mark=now-kGameWaitMs;return;  // press it again
  }
  if(now-session.stage_ms<kGameWaitMs)return;
 }
 if(!spinner&&now-session.stage_ms>=kGameWaitMs){
  // The PokéStop screen closed with the stamp screen (a claimed reward does that): a reward is only
  // offered for a stamp that took; otherwise open the stop again and read its stamp button.
  if(session.claimed&&!spin_wanted()){report("stamped","Stamped");return;}
  if(!session.verify){session.verify=true;session.taps=0;session.last_tap=0;enter(Stage::Screen,now);return;}
 }
 if(now-session.stage_ms>kCloseTimeoutMs)report("failed","The stamp result was not shown");
}
// The open stop is purple (spun, cooling down); false when it is no longer on the map.
bool stop_spun(){return unbox<bool>(call(scene.stop.get(),"get_IsCoolingDown"));}
void spin_done(const char *result,const std::string &detail,int64_t now){
 session.spin_result=result;diag("spin",detail);session.last_exit=0;enter(Stage::Close,now);
}
void step_spin(int64_t now){
 // A stamp overlay can appear after the spinner opened. Close it without
 // issuing a second spin or abandoning a request already in flight.
 int32_t gs=0;
 if(!session.command.stamp){
  if(Root game=screen(game_class(),&gs)){
   if(gs==2&&now-session.last_exit>=kExitRetryMs){call(game.get(),"OnExit");session.last_exit=now;}
   if(now-session.stage_ms>kExitTimeoutMs)spin_done("failed","stamp screen stayed open",now);
   return;
  }
 }
 int32_t ss=0;Root spinner=screen(spinner_class(),&ss);
 if(!session.spin_sent){
  if(!spinner||ss!=2){spin_done("failed","the PokéStop screen closed before the spin",now);return;}
  // Wait for the game to put the player in range (its position trails a teleport).
  if(out_of_range(spinner.get())){
   if(!session.range_since)session.range_since=now;
   if(!session.range_noted){session.range_noted=true;status("spinning","Waiting to be in range of the PokéStop");diag("spin","out of range; waiting for the game to catch up");}
   if(now-session.range_since>kRangeWaitMs)spin_done("failed","the PokéStop stayed out of range",now);
   return;
  }
  if(session.range_since){session.range_since=0;session.stage_ms=now;}
  if(!selected_stop()){
   recover_stop();
   if(!scene.stop&&now-session.stage_ms>kSpinFindMs)spin_done("failed","selected PokéStop disappeared",now);
   return;
  }
  if(stop_spun()){spin_done("unavailable","this PokéStop was spun recently",now);return;}
  if(bag_full()){
   try{call(spinner.get(),"ClickExit");}catch(const Failure&){}
   finish("stopped","Stopped: the item bag is full");return;
  }
  if(!active_object(scene.disc.get()))scene.disc=spin_disc();
  if(!scene.disc||!can_spin(scene.disc.get())){
   if(now-session.stage_ms>kSpinFindMs)spin_done("unavailable",scene.disc?"this PokéStop can't be spun now":"no spin disc on the PokéStop screen",now);
   return;
  }
  session.spin_before=spin_results();session.spin_sent=now;++session.spin_tries;status("spinning","Spinning the PokéStop");
  float speed=360.0f;void *args[]={&speed};call(scene.disc.get(),"Spin",1,args);
  call(scene.disc.get(),PGR_GAME_SHARED_METADATA_CPP_H_SPIN_REQUEST_CODE_NAME);
  scene.disc=Root();
  return;
 }
 const int64_t age=now-session.spin_sent;
 if(!session.spin_answered&&(pgrazor_quick_spin_api?spin_results()!=session.spin_before:age>=4000))
  session.spin_answered=now;
 if(!selected_stop())recover_stop();
 switch(spin_decision(scene.stop&&stop_spun(),age,session.spin_answered!=0,now-session.spin_answered,session.spin_tries)){
  case SpinDecision::Wait:return;
  case SpinDecision::Success:spin_done("spun","spun",now);return;
  case SpinDecision::Retry:
   diag("spin","no answer to the spin; trying again");
   session.spin_sent=0;session.range_noted=false;session.range_since=0;session.stage_ms=now;return;
  case SpinDecision::Failed:spin_done("failed",session.spin_answered?"the spin did not take":"no answer to the spin",now);return;
 }
}
void step_close(const Permission &p,int64_t now){
 int32_t gs=0;if(Root g=screen(game_class(),&gs)){session.clear_ms=0;if(gs==2&&now-session.mark>=kExitRetryMs){call(g.get(),"OnExit");session.mark=now;}}
 else{
  int32_t ss=0;Root spinner=screen(spinner_class(),&ss);
  if(spinner){session.clear_ms=0;if(ss==2&&(!session.last_exit||now-session.last_exit>=kExitRetryMs)){call(spinner.get(),"ClickExit");session.last_exit=now;}}
  else if(p.map_ready){
   if(!session.clear_ms)session.clear_ms=now;
   if(now-session.clear_ms<kClearMs)return;
   if(session.result=="next"){session.released=0;enter(Stage::Open,now);return;}
   report(session.result,session.result_message);return;
  }else session.clear_ms=0;
 }
 if(now-session.stage_ms>kCloseTimeoutMs){
  if(session.result=="next"){enter(Stage::Open,now);return;}
  report(session.result,session.result_message);
 }
}
// The encounter screen is not a NUI GuiController; it says itself whether it is open.
Root open_encounter(){
 Root arr=find_active(cls("Niantic.Holoholo.Encounter","EncounterGuiController"));if(!arr)return Root();
 const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<8;++i){void *o=element(arr.get(),i);if(o&&alive(o)&&unbox<bool>(call(o,"get_IsOpen")))return Root(o);}
 return Root();
}
// Screens that can open over a stamp stop and are closed without acting on them: the "You're going too
// fast" warning after a teleport and the game's introduction to a stamp rally first reached
// (NewStampCollectionGuiController), both with GuiController.Dismiss as Skip cutscenes does; a Team GO Rocket grunt
// on the stop: its lines (NpcDialogueGuiController.ClickedToContinue) and its Battle screen, left with
// NpcTrainerInterstitialGui.PressCancel (the X). True while one is up.
bool clear_blockers(){
 bool up=false;int32_t s=0;
 static void *dismiss=nullptr,*intro=nullptr;
 if(!dismiss){
  void *gui=cls("Niantic.Holoholo.NUI","GuiController");dismiss=method(gui,"Dismiss",0);
  intro=cls("Niantic.Holoholo.UI","NewStampCollectionGuiController");
  require(fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(gui,intro),"NewStampCollectionGuiController base");
 }
 if(Root m=screen(cls("Niantic.Holoholo.Map","SpeedModal"),&s)){up=true;if(s==2)invoke(dismiss,m.get());}
 if(Root m=screen(intro,&s)){up=true;if(s==2){invoke(dismiss,m.get());diag("intro","closed the stamp rally introduction");}}
 if(Root d=screen(cls("Niantic.Holoholo.UI.Conversations","NpcDialogueGuiController"),&s)){up=true;if(s==2)call(d.get(),"ClickedToContinue");}
 if(Root g=screen(cls("Niantic.Holoholo.Combat.NpcTrainers","NpcTrainerInterstitialGui"),&s)){
  up=true;if(s==2&&!session.grunt_noted){session.grunt_noted=true;diag("rocket","a Rocket grunt is on this stop; leaving it");}
  if(s==2)call(g.get(),"PressCancel");
 }
 return up;
}
void step(const Permission &p,int64_t now){
 if(session.stage==Stage::Idle)return;
 if(scene.generation!=pgr_scene_generation())reset_scene();
 Poll &poll=scene.poll;
 if(!poll.ready(now))return;
 // Discover screens, check encounters and search for a stop/disc on
 // separate frames. Late frames still advance an in-progress poll.
 if(poll.next==Probe::Screens){
  if(!pgr_scene_claim())return;
  refresh_screens();
  poll.screens_ready(now,session.claimed&&!session.encounter_seen);
  return;
 }
 if(poll.next==Probe::Encounter){
  if(!pgr_scene_claim())return;
  scene.encounter=open_encounter();
  poll.encounter_ready(now);
  return;
 }
 poll.complete(now,session.command.stamp);
 const int64_t elapsed=now-std::max(session.last_step,session.stage_ms);
 session.last_step=now;
 if(now-session.last_emit>=10000&&!session.phase.empty())status(session.phase.c_str(),session.message);
 // A claimed reward's encounter (or the speed warning) is over everything: timers pause until it is gone.
 if(clear_blockers()){session.stage_ms+=elapsed;session.mark=now;session.clear_ms=0;return;}
 const Root &enc=scene.encounter;
 if(alive(enc.get())&&unbox<bool>(call(enc.get(),"get_IsOpen"))){
  session.stage_ms+=elapsed;session.mark=now;session.clear_ms=0;
  if(session.claimed&&!session.encounter_seen){session.encounter_seen=true;diag("reward","encounter opened after "+std::to_string(now-session.claimed_at)+" ms");}
  if(session.command.catch_reward){if(session.message!="Catching the reward Pokémon")status("encounter","Catching the reward Pokémon");return;}
  if(session.message!="Running from the reward Pokémon")status("encounter","Running from the reward Pokémon");
  // A few seconds on the encounter first, so its IVs and background can be seen before leaving it.
  if(!session.encounter_ms)session.encounter_ms=now;
  if(now-session.encounter_ms<kRunDelayMs)return;
  // Run away asks "Are you sure you want to leave this encounter?": answer Yes (OK). No new Run away
  // while that question is up, or each press stacks another one.
  int32_t ws=0;
  if(Root w=leave_warning(&ws)){if(ws==2&&press_modal_ok(w.get()))diag("run","left the encounter");session.last_run=now;return;}
  if(now-session.last_run>=3000){call(enc.get(),"ClickRunAway");session.last_run=now;}
  return;
 }
 // A reward was claimed and its encounter has not opened yet: stay at the stop for it.
 if(session.claimed&&!session.encounter_seen){
  if(now-session.claimed_at<kRewardEncounterMs){session.stage_ms+=elapsed;session.mark=now;return;}
  session.encounter_seen=true;diag("reward","no encounter opened; moving on");
 }
 switch(session.stage){
  case Stage::Arrive:step_arrive(p,now);break;
  case Stage::Open:step_open(p,now);break;
  case Stage::Screen:step_screen(p,now);break;
  case Stage::Game:step_game(now);break;
  case Stage::Exit:step_exit(now);break;
  case Stage::Spin:step_spin(now);break;
  case Stage::Close:step_close(p,now);break;
  default:break;
 }
}

}  // namespace

bool pgr_stamp_rally_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 const bool working=session.active&&session.stage!=Stage::Idle;
 if(busy||!tid||tid!=uint64_t(gettid()))return working;
 if(owner&&owner!=tid)return working;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 owner=tid;md=metadata;
 const Permission p=read_permission();
 if(!p.coherent)return working;
 const int64_t now=clock_ms();
 if(!session.active){
  if(!p.valid||!p.command.running||p.command.token<=finished_token||!p.foreground)return false;
  session=Session{};session.active=true;session.command=p.command;
  status("ready","PokéStop Tour ready");
  stamp_list=StampList{};if(p.command.list){stamp_list.state=StampList::Ask;stamp_list.since=now;}
 }
 try{
  if(p.empty||!p.valid||p.command.token!=session.command.token||!p.command.running){
   if(ready&&session.stage!=Stage::Idle)close_screens();
   finish("stopped","Stopped");return false;
  }
  if(!p.foreground){finish("stopped","Stopped: the game left the foreground");return false;}
  if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
  if(session.stage==Stage::Idle&&p.command.job>session.last_done){
   reset_scene();session.last_exit=0;
   session.command=p.command;session.job=p.command.job;
   session.tried.clear();session.stop_id.clear();session.result.clear();
   session.presses=session.clicks=0;session.released=0;session.down=false;session.claimed=session.verify=session.grunt_noted=session.encounter_seen=false;session.claimed_at=0;session.last_run=session.clear_ms=session.encounter_ms=0;
   session.spin_result.clear();session.spin_sent=session.spin_answered=0;session.spin_before=0;
   enter(Stage::Arrive,now);status("arriving","Arriving at the location");
  }
  if(session.stage==Stage::Idle&&stamp_list.state!=StampList::Off)step_list(now);
  step(p,now);
 }catch(const Failure &f){
  diag("diagnostic",std::string(stage_name(session.stage))+": "+f.where);
  close_screens();
  if(session.stage!=Stage::Idle)report("failed","PokéStop Tour error: "+f.where);
 }catch(...){finish("error","PokéStop Tour stopped: native failure");}
 return session.active&&session.stage!=Stage::Idle;
}
void pgr_stamp_rally_stop(uint64_t){if(session.active)finish("stopped","Stopped");}
