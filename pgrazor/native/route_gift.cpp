#include "route_gift.h"
#include <cmath>
#include "scene_cache.h"
#include "pulse_perf.h"
#include "route_gift_policy.h"
#include "game_bindings.h"
#include "hook_engine.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "shared_metadata.h"
#include "vgp_results.h"
#include <atomic>
#include <cstring>
#include <dlfcn.h>
#include <map>
#include <string>
#include <time.h>
#include <unistd.h>
#include <vector>

// Exchange gifts with Mateo. The game runs the exchange itself as an NPC encounter: his conversation
// (NpcDialogueGuiController), the "Exchange gift?" question (NpcTrainerInterstitialGui), the gift card
// (SendGiftGuiController) and his gift (OpenGiftGuiController). Hooks on NpcEncounterState.EnterState /
// ExitState tell us which encounter is running; only one whose steps include a gift exchange and no
// Pokemon trade is helped, so Team GO Rocket and other characters that share these screens are never
// pressed. Each press is the screen's own button handler, made on the Unity owner thread.
// With "Pin postcards for Vivillon medal" on, Mateo's postcard is pinned before his gift is opened (the
// CreatePostcard request the game's own pin toggle makes on Open) and then deleted again, as Send & Open
// Gifts does for friends' gifts: medal progress stays and the Postcard Book stays free.
namespace {
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(void *p){require(p,"missing runtime export");return reinterpret_cast<F>(p);}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
uint64_t owner=0;bool busy=false,ready=false,installed=false;
std::atomic<bool> faulted{false},active_exchange{false};
uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
uintptr_t root(void *o){return o?fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(o,0):0;}
void *target(uintptr_t h){return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
void unroot(uintptr_t &h){if(h){fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);h=0;}}
struct Root {
 uintptr_t h=0;Root()=default;explicit Root(void *v):h(root(v)){}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;~Root(){unroot(h);}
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

std::string quote(const std::string &s){std::string o="\"";for(char c:s){if(c=='"'||c=='\\')o+='\\';o+=(c>=32&&c<127)?c:'?';}return o+"\"";}
uint64_t event_seq=0;
std::string encounter_id;   // Mateo's encounter, from his encounter proto
const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}
void event(const std::string &json){auto tr=transport();if(!tr||!tr->emit)return;PgrRuntimeTransportString s[]={{"route-gift",10},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,s,2);}
void emit_phase(const char *phase,const std::string &message,const std::string &enc={}){
 std::string j=std::string("{\"phase\":\"")+phase+"\",\"seq\":"+std::to_string(++event_seq)+",\"message\":"+quote(message);
 if(!enc.empty())j+=",\"encounter\":"+quote(enc);
 event(j+"}");
}
void status(const char *phase,const std::string &message){emit_phase(phase,message,encounter_id);}
bool pin_wanted=false;  // the config's pin flag, read with the enabled flag
bool configured(){
 pin_wanted=false;
 auto tr=transport();if(!tr||!tr->sample||!tr->get_string)return false;PgrRuntimeTransportSample a{};
 if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return false;
 char s[16];uint32_t n=0;bool on=false,pin=false;
 if(tr->get_string(24,s,sizeof(s),&n)!=0||n>=sizeof(s)||!pgr_route_gift::parse_config(s,n,on,pin)||!on)return false;
 pin_wanted=pin;return true;
}

// --- Hooks: which NPC encounter is running ----------------------------------------------
using Enter=void(*)(void*,void*,void*,const void*);
using Exit=void(*)(void*,const void*);
std::atomic<void*> orig_enter{nullptr},orig_exit{nullptr};
// Written by the hooks and read by the tick, both on the Unity owner thread.
uintptr_t state_handle=0;uint64_t state_serial=0;bool state_exited=false;
void hook_enter(void *self,void *api,void *data,const void *m){
 reinterpret_cast<Enter>(orig_enter.load(std::memory_order_acquire))(self,api,data,m);
 try{unroot(state_handle);state_handle=root(self);++state_serial;state_exited=false;}catch(...){}
}
void hook_exit(void *self,const void *m){
 try{if(state_handle&&target(state_handle)==self)state_exited=true;}catch(...){}
 reinterpret_cast<Exit>(orig_exit.load(std::memory_order_acquire))(self,m);
}
void *validate_hook(void *k,const char *name,int params,uint64_t rva,const uint8_t *bytes){
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api&&api->validate_method,"metadata validate");
 PgrMetaMethodQuery q{};q.version=1;q.size=sizeof(q);q.owner=k;q.name=name;q.return_type="System.Void";q.return_match=PGR_MD_MATCH_EXACT;
 q.param_count=params;q.expected_code=static_cast<const char*>(boot.module_base)+rva;q.prologue=bytes;q.prologue_len=24;
 PgrMetaMethodResult r{};require(api->validate_method(&q,&r)==0&&r.code,name);return const_cast<void*>(r.code);
}
void install(){
 void *state=cls("Niantic.Holoholo.NpcEncounter","NpcEncounterState");
 static const uint8_t b_enter[]=PGR_GAME_ROUTE_GIFT_CPP_NPC_ENTER_BYTES,b_exit[]=PGR_GAME_ROUTE_GIFT_CPP_NPC_EXIT_BYTES;
 static_assert(sizeof(b_enter)==24&&sizeof(b_exit)==24,"24-byte prologues");
 void *enter=validate_hook(state,"EnterState",2,PGR_GAME_ROUTE_GIFT_CPP_NPC_ENTER_RVA,b_enter);
 void *exit=validate_hook(state,"ExitState",0,PGR_GAME_ROUTE_GIFT_CPP_NPC_EXIT_RVA,b_exit);
 void *o=nullptr;require(pgrazor_hook(enter,reinterpret_cast<void*>(hook_enter),&o)==0&&o,"EnterState hook");orig_enter.store(o,std::memory_order_release);
 o=nullptr;require(pgrazor_hook(exit,reinterpret_cast<void*>(hook_exit),&o)==0&&o,"ExitState hook");orig_exit.store(o,std::memory_order_release);
 installed=true;
}

// --- Pinning Mateo's postcard -------------------------------------------------------------
std::string text(void *s);
void *handle_of(unsigned id){require(md&&md->opt_handles[id],"shared metadata");return const_cast<void*>(md->opt_handles[id]);}
void *type_object(void *k){return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k));}
// A game service from the app's dependency container (the lookup Send & Open Gifts uses). Rooted; 0 if absent.
uintptr_t service(const char *ns,const char *name){
 using namespace pgr_shared_meta;
 Root map(pgr_scene_map(handle_of(H_IL_MAP),handle_of(H_IL_FIND_M)));if(!map)return 0;
 Root container(invoke(handle_of(H_IL_CONTAINER_M),map.get()));if(!container)return 0;
 Root wanted(type_object(cls(ns,name)));void *b[]={wanted.get()};return root(invoke(handle_of(H_IL_RESOLVE_M),container.get(),b));
}
// The one-parameter overload of name whose parameter is the given type (DeletePostcards(String) vs List).
void *method_with(void *k,const char *name,const char *param){
 void *iter=nullptr,*found=nullptr;
 while(void *m=fn<void*(*)(void*,void**)>(exp("class_get_methods"))(k,&iter)){
  if(std::strcmp(fn<const char*(*)(void*)>(exp("method_get_name"))(m),name)||fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=1)continue;
  if(typename_of(fn<void*(*)(void*,unsigned)>(exp("method_get_param"))(m,0))!=param)continue;
  require(!found,name);found=m;
 }
 require(found,name);return found;
}
// Name of the enum literal held in o.<name> (Result codes, VivillonRegion).
std::string enum_name(void *o,const char *name){
 void *f=field_info(klass(o),name);void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 const int value=read<int>(o,f);void *iter=nullptr;
 while(void *ef=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(k,&iter)){
  if((fn<int(*)(void*)>(boot.meta.field_get_flags)(ef)&0x8050)!=0x8050)continue;
  int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(ef,&n);
  if(n==value)return fn<const char*(*)(void*)>(exp("field_get_name"))(ef);
 }
 return "Unknown "+std::to_string(value);
}
enum PinStage{PIN_IDLE,PIN_CREATE,PIN_DELETE,PIN_DONE};
PinStage pin_stage=PIN_IDLE;uintptr_t pin_promise=0;uint64_t pin_since=0;
std::string pin_card;       // the postcard this exchange pinned, deleted again before the gift is opened
bool pending_finish=false;
std::string pending_finish_msg;
void pin_reset(){unroot(pin_promise);pin_stage=PIN_IDLE;pin_card.clear();}
void pin_event(const char *phase,const std::string &message){emit_phase(phase,message,encounter_id);}
void pin_request(void *svc,void *m,void **args,PinStage stage,uint64_t now){
 pin_promise=root(invoke(m,svc,args));require(pin_promise!=0,"postcard request");pin_stage=stage;pin_since=now;
}
// Starts the next postcard request while his gift is on screen. True when one was started.
bool pin_start(void *screen,uint64_t now){
 if(pin_stage==PIN_DONE)return false;
 Root svc;svc.h=service("Niantic.Holoholo.Collections","IPostcardCollectionService");
 if(pin_stage==PIN_DELETE){
  pin_stage=PIN_DONE;if(!svc||pin_card.empty())return false;
  Root card(fn<void*(*)(const char*)>(boot.runtime.string_new)(pin_card.c_str()));void *args[]={card.get()};
  pin_request(svc.get(),method_with(klass(svc.get()),"DeletePostcards","System.String"),args,PIN_DELETE,now);return true;
 }
 pin_stage=PIN_DONE;
 void *details=read<void*>(screen,field_of_type(klass(screen),"Holoholo.Rpc.GiftBoxDetailsProto"));
 if(!details){pin_event("pin-skipped","Mateo's gift has no postcard to pin");return false;}
 Root keep(details);
 if(!read<uint64_t>(details,field_info(klass(details),"GiftboxId"))){pin_event("pin-skipped","Mateo's gift has no postcard to pin");return false;}
 if(!text(read<void*>(details,field_info(klass(details),"PinnedPostcardId"))).empty()){pin_event("pin-skipped","Mateo's postcard is already pinned");return false;}
 if(read<bool>(details,field_info(klass(details),"IsSponsored")))return false;
 if(!svc){pin_event("pin-failed","Postcard service unavailable");return false;}
 // The game sends the gift NPC service's encounter id with this pin request; fall back to the proto's.
 std::string id;
 {Root npc;npc.h=service("Niantic.Holoholo.NpcEncounter","IGiftNpcService");if(npc)id=text(call(npc.get(),"get_EncounterId"));}
 if(id.empty())id=encounter_id;
 Root id_string(id.empty()?nullptr:fn<void*(*)(const char*)>(boot.runtime.string_new)(id.c_str()));
 void *args[]={details,id_string.get(),nullptr};
 pin_request(svc.get(),method(klass(svc.get()),"CreatePostcard",3),args,PIN_CREATE,now);
 return true;
}
// Reads the outstanding postcard reply. True while it is still pending.
bool pin_poll(uint64_t now){
 auto api=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));require(api&&api->poll,"Promise observer unavailable");
 PgrVgpResultsResult out{};const int rc=api->poll(target(pin_promise),1,owner,&out);
 if(rc==PGR_VR_PENDING){
  if(now-pin_since<20000)return true;
  unroot(pin_promise);pin_stage=PIN_DONE;pin_event("pin-failed","No reply to the postcard request; not retried");return false;
 }
 unroot(pin_promise);Root result;result.h=rc==PGR_VR_DONE?out.value_handle:0;
 const PinStage stage=pin_stage;pin_stage=PIN_DONE;
 if(!result){pin_event("pin-failed","Postcard request rejected");return false;}
 const char *type=stage==PIN_CREATE?"CreatePostcardOutProto":"DeletePostcardsOutProto";
 require(klass(result.get())==cls("Holoholo.Rpc",type),"postcard reply identity");
 const std::string reason=enum_name(result.get(),"Result");
 if(stage==PIN_DELETE){pin_event("unpinned",reason=="Success"?"Pinned postcard deleted":"Pinned postcard kept: "+reason);pin_card.clear();return false;}
 if(reason!="Success"){
  pin_event("pin-failed",reason=="ErrorPostcardInventoryFull"?"Postcard Book is full; Mateo's postcard not pinned":"Mateo's postcard not pinned: "+reason);
  return false;
 }
 std::string message="Mateo's postcard pinned";
 void *card=read<void*>(result.get(),field_info(klass(result.get()),"Postcard"));
 if(card){pin_card=text(read<void*>(card,field_info(klass(card),"PostcardId")));if(pin_card.find('?')!=std::string::npos)pin_card.clear();}
 void *medal=read<void*>(result.get(),field_info(klass(result.get()),"ButterflyCollectorUpdatedRegion"));
 if(medal)message+="; Vivillon "+enum_name(medal,"Region")+" "+std::to_string(read<int32_t>(medal,field_info(klass(medal),"Progress")))
  +"/"+std::to_string(read<int32_t>(medal,field_info(klass(medal),"Goal")));
 pin_event("pinned",message);
 if(!pin_card.empty())pin_stage=PIN_DELETE;
 return false;
}

// --- Encounter and screens ---------------------------------------------------------------
pgr_route_gift::State st;
uint64_t seen_serial=0;     // the encounter last classified
uint64_t last_scan=0;
bool reported_give_up=false;

// Event values of the encounter's steps, read from the game's own proto (no guessed numbers).
pgr_route_gift::EncounterKind classify_proto(void *proto,std::string &steps);
pgr_route_gift::EncounterKind classify(void *state,std::string &steps,std::string &id){
 void *proto=read<void*>(state,field_of_type(klass(state),"Holoholo.Rpc.NpcEncounterProto"));
 if(!proto)return pgr_route_gift::ENC_OTHER;
 Root keep(proto);
 id=text(read<void*>(proto,field_info(klass(proto),"EncounterId")));
 return classify_proto(proto,steps);
}
pgr_route_gift::EncounterKind classify_proto(void *proto,std::string &steps){
 Root keep(proto);
 // Protobuf property getters are stripped from the game: read the RepeatedField's own fields.
 void *list=read<void*>(proto,field_info(klass(proto),"Steps"));if(!list)return pgr_route_gift::ENC_OTHER;
 Root keep_list(list);
 const int count=read<int>(list,field_info(klass(list),"count"));require(count>=0&&count<=64,"step count");
 void *items=read<void*>(list,field_info(klass(list),"array"));require(items||!count,"step array");
 Root keep_items(items);
 require(!count||fn<size_t(*)(void*)>(exp("array_length"))(items)>=size_t(count),"step array length");
 std::vector<int> events;int gift=-1,trade=-1;
 for(int i=0;i<count;++i){
  void *step=reinterpret_cast<void**>(static_cast<char*>(keep_items.get())+32)[i];if(!step){events.push_back(0);continue;}
  void *ev=read<void*>(step,field_info(klass(step),"Event"));if(!ev){events.push_back(0);continue;}
  void *f=field_info(klass(ev),"Event");void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
  require(k&&fn<bool(*)(void*)>(exp("class_is_enum"))(k),"NPC event type");
  if(gift<0){gift=enum_literal(k,"GiftExchange");trade=enum_literal(k,"PokemonTrade");}
  const int v=read<int>(ev,f);events.push_back(v);
  if(!steps.empty())steps+=",";steps+=std::to_string(v);
 }
 return pgr_route_gift::classify(events.data(),int(events.size()),gift,trade);
}

bool alive(void *o){
 if(!o)return false;void *args[]={o};
 static void *m=nullptr;if(!m)m=method(cls("UnityEngine","Object"),"op_Implicit",1);
 return unbox<bool>(invoke(m,nullptr,args));
}
// The open instance of a screen class, if any (GuiController.currentState 2 = open).
uintptr_t open_screen(void *k){
 static void *find=nullptr,*state_field=nullptr;
 if(!find)find=method(cls("UnityEngine","Resources"),"FindObjectsOfTypeAll",1);
 if(!state_field)state_field=field_info(cls("Niantic.Holoholo.NUI","GuiController"),"currentState");
 void *type=fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k));
 void *args[]={type};Root arr(invoke(find,nullptr,args));if(!arr)return 0;
 const size_t n=fn<size_t(*)(void*)>(exp("array_length"))(arr.get());
 for(size_t i=0;i<n&&i<16;++i){
  void *o=reinterpret_cast<void**>(static_cast<char*>(arr.get())+32)[i];
  if(o&&alive(o)&&read<int32_t>(o,state_field)==2)return root(o);
 }
 return 0;
}

// Starting the encounter: resolve INpcEncounterService and call BeginEncounter(proto, nullptr)
// instead of MapGym/MapPokestop.OnTap, because OnTap passes a post-encounter Action callback that
// opens the Gym (GymApproachGuiController) or PokéStop on top as soon as Mateo finishes. Calling
// BeginEncounter(proto, nullptr) runs the same encounter start and cleanup path while returning
// cleanly to the map afterward. Range, valid character, ShowNPC (for PokéStops), and service
// registration (GetEncounter) are verified first.
uint64_t last_start_scan=0;
std::map<std::string,uint64_t> tapped;  // encounter id -> last tap
std::string last_tapped;
constexpr uint64_t kDone=~uint64_t(0);    // a tapped encounter whose gift was sent is never tapped again
bool map_ready(){
 auto tr=transport();int ready=0;
 return tr&&tr->get_bool&&tr->get_bool(16,&ready)==0&&ready==1;
}
std::string text(void *s){
 if(!s)return {};const int n=fn<int(*)(void*)>(exp("string_length"))(s);if(n<=0||n>256)return {};
 const uint16_t *p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(s);std::string out;
 for(int i=0;i<n;++i)out+=p[i]<128?char(p[i]):'?';return out;
}
void *style_method(void *stop_class){
 static void *m=nullptr;if(m)return m;void *iter=nullptr;
 while(void *x=fn<void*(*)(void*,void**)>(exp("class_get_methods"))(stop_class,&iter)){
  if(fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(x)!=0)continue;
  const std::string r=typename_of(fn<void*(*)(void*)>(exp("method_get_return_type"))(x));
  if(r.size()>=14&&r.compare(r.size()-14,14,"StyleGuideline")==0){require(!m,"one style method");m=x;}
 }
 require(m,"stop style method");return m;
}
// The loaded map places (PokéStops and Gyms), as the last scene search returned them. Listing them
// is a full scene search, so the list is kept briefly (3 s while settling, 6 s steady — inside the
// Route controller's Mateo discovery wait) or until the player moves ~100 m or the scene reloads.
uintptr_t stops_list=0;uint64_t stops_at=0;double stops_lat=0,stops_lng=0;
bool stops_settling=true;size_t stops_count=0;unsigned long long stops_scene=0;
void forget_stops(){unroot(stops_list);stops_at=0;}
// Mateo only appears along a Route, so the search for him runs only while the game is following one
// and for a few minutes after it ends. If the Route state cannot be read, the search runs as before.
constexpr uint64_t kAfterRouteMs=180000;
uint64_t route_seen=0;int route_gate=-1;  // last time a Route was being followed; last reported gate (-1 none)
bool route_recent(uint64_t now){
 bool following=true;const char *source="unknown";
 try{
  Root svc;svc.h=service("Niantic.Holoholo.Routes","IRouteConsumptionService");
  if(svc){following=unbox<bool>(call(svc.get(),"get_IsConsumingRoute"));source="service";}
 }catch(const Failure &){following=true;source="unknown";}
 if(following)route_seen=now;
 const bool open=following||(route_seen&&now-route_seen<kAfterRouteMs);
 if(int(open)!=route_gate){
  route_gate=int(open);
  event(std::string("{\"phase\":\"route-gate\",\"open\":")+(open?"true":"false")+",\"following\":"+(following?"true":"false")+",\"source\":\""+source+"\"}");
 }
 return open;
}
bool try_start(uint64_t now){
 using namespace pgr_route_gift;
 if(now-last_start_scan<2000||!map_ready())return false;
 last_start_scan=now;
 if(!route_recent(now)){if(stops_list)forget_stops();return false;}
 double lat=0,lng=0;int has_lat=0,has_lng=0;auto tr=transport();
 const bool located=tr&&tr->get_double&&!tr->get_double(0,&lat,&has_lat)&&!tr->get_double(1,&lng,&has_lng)&&has_lat&&has_lng;
 const bool moved=!located||std::fabs(lat-stops_lat)>0.0009||std::fabs(lng-stops_lng)>0.0012;
 pgr_perf::Lap lap;
 void *place_class=cls("Niantic.Holoholo.Map","AbstractMapPlace");
 void *stop_class=cls("Niantic.Holoholo.Pokestop","MapPokestop");
 void *gym_class=cls("Niantic.Holoholo.Gym","MapGym");
 const bool reloaded=stops_scene!=pgr_scene_generation();
 if(!target(stops_list)||now-stops_at>=(stops_settling?3000u:6000u)||moved||reloaded){
  if(!pgr_scene_claim()){last_start_scan=0;return false;}  // another scene search already ran this frame: next frame
  const bool first=!stops_list;
  forget_stops();
  static void *find=nullptr;if(!find){find=pgr_scene_find_all_method();if(!find)find=method(cls("UnityEngine","Object"),"FindObjectsOfType",1);}
  void *type=fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(place_class));
  int32_t unsorted=0;void *args[]={type,&unsorted};  // the second argument is only read by the unsorted search
  void *found=invoke(find,nullptr,args);PGR_LAP(lap,"rg_find");if(!found)return false;
  const size_t found_count=fn<size_t(*)(void*)>(exp("array_length"))(found);
  stops_list=root(found);stops_at=now;stops_lat=lat;stops_lng=lng;
  stops_settling=first||moved||reloaded||found_count!=stops_count;stops_count=found_count;stops_scene=pgr_scene_generation();
 }
 Root arr(target(stops_list));if(!arr)return false;
 struct LapEnd{pgr_perf::Lap &l;~LapEnd(){PGR_LAP(l,"rg_loop");}} lap_end{lap};
 const size_t n=fn<size_t(*)(void*)>(exp("array_length"))(arr.get());
 for(size_t i=0;i<n;++i){
  Root place(reinterpret_cast<void**>(static_cast<char*>(arr.get())+32)[i]);
  if(!place||!alive(place.get()))continue;
  void *k=klass(place.get());
  const bool is_stop=(k==stop_class);
  const bool is_gym=(k==gym_class);
  if(!is_stop&&!is_gym)continue;
  // Range first: MapGym.get_IsPlayerInRange also accepts remote raid range, so Gyms require
  // get_IsPlayerInNearRange (WhitePulseRadiusMeters) to match MapGym.OnTap's NPC range gate.
  if(!unbox<bool>(call(place.get(),is_gym?"get_IsPlayerInNearRange":"get_IsPlayerInRange")))continue;
  Root helper(call(place.get(),"get_MapPlaceNpcHelper"));if(!helper)continue;
  Root proto(call(helper.get(),"get_NpcEncounterProto"));if(!proto)continue;
  std::string steps;if(classify_proto(proto.get(),steps)!=ENC_GIFT)continue;
  const std::string id=text(read<void*>(proto.get(),field_info(klass(proto.get()),"EncounterId")));
  if(id.empty())continue;
  auto seen=tapped.find(id);if(seen!=tapped.end()&&(seen->second==kDone||now-seen->second<60000))continue;
  const char *why=nullptr;
  Root npc_svc;
  if(!unbox<bool>(call(helper.get(),"get_DoesNpcEncounterProtoHaveValidCharacter")))why="no valid character";
  else if(is_stop){Root style(invoke(style_method(stop_class),place.get()));
   if(!style||!read<bool>(style.get(),field_info(klass(style.get()),"ShowNPC")))why="not shown on the stop";}
  if(!why){
   try{
    npc_svc.h=service("Niantic.Holoholo.NpcEncounter","INpcEncounterService");
    if(!npc_svc)why="npc service unavailable";
    else{
     Root id_str(fn<void*(*)(const char*)>(boot.runtime.string_new)(id.c_str()));
     void *get_args[]={id_str.get()};
     Root registered(call(npc_svc.get(),"GetEncounter",1,get_args));
     if(!registered)why="encounter not ready";
    }
   }catch(const Failure &){unroot(npc_svc.h);why="npc service unavailable";}
  }
  if(why){
   static std::string last_skip;const std::string key=id+why;
   if(key!=last_skip){last_skip=key;event(std::string("{\"phase\":\"waiting\",\"reason\":\"")+why+"\"}");}
   continue;
  }
  tapped[id]=now;last_tapped=id;
  void *begin_args[]={proto.get(),nullptr};call(npc_svc.get(),"BeginEncounter",2,begin_args);
  emit_phase("starting","Starting Mateo's gift exchange",id);
  return true;
 }
 return false;
}

void step(uint64_t now){
 using namespace pgr_route_gift;
 void *state=target(state_handle);
 if(st.active&&(state_exited||!state)){
  const std::string &done_id=!encounter_id.empty()?encounter_id:last_tapped;
  if(st.presses[SC_SEND]&&!done_id.empty())tapped[done_id]=kDone;
  pending_finish=true;
  pending_finish_msg=st.presses[SC_SEND]?"Gift exchange with Mateo finished":"Mateo's encounter ended";
  st.end();reported_give_up=false;
 }
 // Drain any outstanding postcard create/delete work even after the encounter exits, so Mateo's
 // postcard is always deleted before "finished" lets Route automation complete the Route.
 if(pin_promise){
  try{if(pin_poll(now))return;}
  catch(const Failure &f){unroot(pin_promise);pin_stage=PIN_DONE;pin_event("pin-failed",std::string("Postcard request failed: ")+f.where);}
 }
 if(!pin_promise&&pin_stage==PIN_DELETE){
  try{if(pin_start(nullptr,now))return;}
  catch(const Failure &f){unroot(pin_promise);pin_stage=PIN_DONE;pin_event("pin-failed",std::string("Postcard request failed: ")+f.where);}
 }
 if(pending_finish&&!pin_promise&&pin_stage!=PIN_DELETE){
  pending_finish=false;
  const std::string msg=pending_finish_msg;pending_finish_msg.clear();
  status("finished",msg);
  encounter_id.clear();
 }
 if(state&&!state_exited&&seen_serial!=state_serial){
  seen_serial=state_serial;std::string steps,id;
  const EncounterKind kind=classify(state,steps,id);
  event(std::string("{\"phase\":\"encounter\",\"gift\":")+(kind==ENC_GIFT?"true":"false")+",\"steps\":["+steps+"]}");
  if(kind==ENC_GIFT){st.begin(int64_t(now));pin_reset();pending_finish=false;pending_finish_msg.clear();encounter_id=id;status("exchanging",pin_wanted?"Exchanging gifts with Mateo (pinning postcard)":"Exchanging gifts with Mateo");}
 }
 if(!st.active){if(!pending_finish&&!pin_promise&&pin_stage!=PIN_DELETE&&(!state||state_exited))try_start(now);return;}
 if(now-last_scan<250)return;last_scan=now;
 static const char *const names[SC_COUNT][2]={
  {"Niantic.Holoholo.UI.Conversations","NpcDialogueGuiController"},
  {"Niantic.Holoholo.Combat.NpcTrainers","NpcTrainerInterstitialGui"},
  {"Niantic.Holoholo.Social.Gifting.UI","SendGiftGuiController"},
  {"Niantic.Holoholo.Social.Gifting.UI","OpenGiftGuiController"}};
 static const char *const buttons[SC_COUNT]={"ClickedToContinue","PressChallenge","OnSendClick","OnOpenClick"};
 uintptr_t screens[SC_COUNT]={};bool open[SC_COUNT]={};
 for(int s=0;s<SC_COUNT;++s){screens[s]=open_screen(cls(names[s][0],names[s][1]));open[s]=screens[s]!=0;}
 // His gift waits on screen while its postcard is pinned and deleted again.
 if(pin_wanted&&pin_stage!=PIN_DONE&&!st.gave_up&&(open[SC_OPEN]||pin_stage==PIN_DELETE)){
  bool started=false;
  try{void *screen=open[SC_OPEN]?target(screens[SC_OPEN]):nullptr;if(pin_stage==PIN_DELETE||(screen&&alive(screen)))started=pin_start(screen,now);}
  catch(const Failure &f){unroot(pin_promise);pin_stage=PIN_DONE;pin_event("pin-failed",std::string("Postcard request failed: ")+f.where);}
  if(started){for(auto &h:screens)unroot(h);return;}
 }
 const Action act=decide(st,true,open,int64_t(now));
 if(act!=ACT_NONE){
  void *screen=target(screens[act]);
  try{if(screen&&alive(screen))call(screen,buttons[act]);event(std::string("{\"phase\":\"pressed\",\"button\":\"")+buttons[act]+"\"}");}
  catch(const Failure &f){event(std::string("{\"phase\":\"press-failed\",\"button\":\"")+buttons[act]+"\",\"why\":\""+f.where+"\"}");}
 }
 for(auto &h:screens)unroot(h);
 if(st.gave_up&&!reported_give_up){reported_give_up=true;status("stopped",st.why);}
}
}  // namespace

void pgr_route_gift_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid())||faulted.load(std::memory_order_acquire))return;
 if(owner&&owner!=tid)return;
 struct Guard{
  Guard(){busy=true;}
  ~Guard(){active_exchange.store(st.active||pin_promise!=0||pin_stage==PIN_DELETE,std::memory_order_release);busy=false;}
 }guard;
 owner=tid;md=metadata;
 const bool on=configured();
 if(!on){if(st.active||pending_finish||pin_promise||pin_stage==PIN_DELETE){st.end();pin_reset();pending_finish=false;pending_finish_msg.clear();status("off","Mateo gift exchange turned off");encounter_id.clear();}if(stops_list&&ready)forget_stops();return;}
 try{
  if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
  if(!installed){install();status("ready","Mateo gift exchange ready");}
  step(clock_ms());
 }catch(const Failure &f){faulted.store(true,std::memory_order_release);st.end();pin_reset();pending_finish=false;pending_finish_msg.clear();if(ready)forget_stops();status("error",std::string("Mateo gift exchange stopped: ")+f.where);encounter_id.clear();}
 catch(...){faulted.store(true,std::memory_order_release);st.end();pin_reset();pending_finish=false;pending_finish_msg.clear();if(ready)forget_stops();status("error","Mateo gift exchange stopped: native failure");encounter_id.clear();}
}
void pgr_route_gift_stop(){st.end();pending_finish=false;pending_finish_msg.clear();encounter_id.clear();active_exchange.store(false,std::memory_order_release);if(ready&&owner&&owner==uint64_t(gettid())){pin_reset();if(stops_list)forget_stops();}}
extern "C" int pgr_route_gift_active(){return active_exchange.load(std::memory_order_acquire)?1:0;}
