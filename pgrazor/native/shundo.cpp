#include "shundo.h"
#include "automation_map.h"
#include "shundo_search.h"
#include "scene_cache.h"
#include "game_bindings.h"
#include "hook_engine.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "vgp_results.h"
// Live map encounter record (auto_raid.cpp); weak so harnesses without it still link.
#include "wild_sighting.h"
#include <cstdio>
#include <cmath>
#include <atomic>
#include <cstring>
#include <dlfcn.h>
#include <map>
#include <string>
#include <unordered_set>
#include <utility>
#include <time.h>
#include <unistd.h>
#include <sys/system_properties.h>
extern "C" int pgr_map_catch_transfer(void *response,uint64_t tid);
// Shiny Sniper: one teleported-to spawn at a time (see shundo.h). Every call goes through the game's
// own objects: WildMapPokemon.SendEncounterRequest for the encounter, the encounter response the game
// keeps on the map Pokemon for shiny and IVs, the RPC handler for the berry and MapPokemon.TryCapture
// for each throw. Only while the game is active and the map is showing.
namespace {
using namespace pgr_shared_meta;
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
bool initialized=false,busy=false,faulted=false;uint64_t owner=0;
uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
template<class F>F fn(const void *p){require(p,"missing runtime export");return reinterpret_cast<F>(const_cast<void*>(p));}
void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
struct Root {
 uintptr_t h=0;
 Root()=default;explicit Root(void *v){if(v){h=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(v,0);require(h,"GC root");}}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;
 Root(Root &&r) noexcept:h(r.h){r.h=0;}
 Root& operator=(Root &&r) noexcept {if(this!=&r){reset();h=r.h;r.h=0;}return *this;}
 ~Root(){reset();}void reset(){if(h){fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);h=0;}}
 void *get()const{return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
 explicit operator bool()const{return get()!=nullptr;}
};
void *klass(void *o){require(o,"null object");return fn<void*(*)(void*)>(boot.runtime.object_get_class)(o);}
void *cls(const char *ns,const char *name){
 static std::map<std::string,void*> cache;const std::string key=std::string(ns)+"."+name;auto it=cache.find(key);if(it!=cache.end())return it->second;
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api,"metadata API");
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space=ns;q.name=name;q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult out{};require(api->resolve_class(&q,&out)==0,name);return cache[key]=const_cast<void*>(out.klass);
}
std::string typename_of(void *type){char *p=fn<char*(*)(void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
void *method(void *k,const char *name,int count){
 void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);
 require(fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==unsigned(count),name);return m;
}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(klass(o),name,n),o,args);}
template<class T>T unbox(void *o){require(o,"null result");T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");std::memcpy(&v,p,sizeof(v));return v;}
template<class T>T at(void *o,size_t off){T v{};std::memcpy(&v,static_cast<char*>(o)+off,sizeof(v));return v;}
void *field_info(void *o,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);return f;}
std::string field_type(void *o,const char *name){return typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(field_info(o,name)));}
template<class T>T field(void *o,const char *name,const char *type){require(field_type(o,name)==type,name);T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,field_info(o,name),&v);return v;}
template<class T>void put(void *o,const char *name,const char *type,T value){require(field_type(o,name)==type,name);fn<void(*)(void*,void*,void*)>(boot.runtime.field_set_value)(o,field_info(o,name),&value);}
void put_object(void *o,const char *name,const char *type,void *value){require(field_type(o,name)==type,name);fn<void(*)(void*,void*,void*)>(exp("field_set_value_object"))(o,field_info(o,name),value);}
// An enum field's value plus its enum class, so literal names are read from the game.
int enum_field(void *o,const char *name,void **enum_class){
 void *f=field_info(o,name);void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 require(k&&fn<bool(*)(void*)>(exp("class_is_enum"))(k),name);*enum_class=k;int v=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;
}
int literal(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)==0x8050,name);int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);return n;}
std::string literal_name(void *k,int value){void *iter=nullptr;
 while(auto f=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(k,&iter)){
  if((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)!=0x8050)continue;int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);
  if(n==value)return fn<const char*(*)(void*)>(exp("field_get_name"))(f);}
 return "Unknown "+std::to_string(value);}
void *h(unsigned id){return const_cast<void*>(md->opt_handles[id]);}
Root type_object(void *k){return Root(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k)));}
Root resolve(void *contract){
 Root map(pgr_scene_map(h(H_IL_MAP),h(H_IL_FIND_M)));if(!map)return {};
 Root container(invoke(h(H_IL_CONTAINER_M),map.get()));if(!container)return {};
 Root target=type_object(contract);void *resolve_args[]={target.get()};return Root(invoke(h(H_IL_RESOLVE_M),container.get(),resolve_args));
}
double distance_m(double lat1,double lon1,double lat2,double lon2){
 if(!std::isfinite(lat2)||!std::isfinite(lon2))return 1e12;
 const double r=M_PI/180,a=lat1*r,b=lat2*r,h=std::sin((b-a)/2)*std::sin((b-a)/2)+std::cos(a)*std::cos(b)*std::sin((lon2-lon1)*r/2)*std::sin((lon2-lon1)*r/2);
 return 12742000.0*std::asin(std::sqrt(std::fmin(1.0,h)));
}
std::string quote(const std::string &s){std::string out="\"";for(unsigned char c:s){if(c=='"'||c=='\\')out+='\\';if(c>=32)out+=char(c);}return out+'"';}
const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}

struct Config {
 uint64_t request=0,id=0;int dex=0,keep=-1,floor=100;double lat=0,lon=0;
 bool go=false,running=false,active=false,map=false,bg=false,transfer=false;
 shundo_search::BerryOrder berries;
};
// "S1|<request>|<encounter id>|<go>|<running>|<keep>|<bg>", or for a spawn a feed lists without an encounter id (a
// "spot") "S2|<request>|<dex>|<lat>|<lon>|<go>|<running>|<keep>|<bg>|<floor>": that species' wild Pokemon nearest the
// point, when it has at least floor percent IV (0..100: the lowest the feed lists, which tells it from another one there).
// keep is -1 to catch shinies only, else the lowest IV percent (0..100) at which a non-shiny is caught too.
// bg 1: only a Pokemon with a background is caught (shiny, or a non-shiny when keep allows one).
// Request 0 with a destination reserves it during a walk. Only a nonzero request starts an encounter.
// anything malformed or stale means off. go turns 1 once a found shiny can be caught without cooldown;
// until then the encounter is held.
Config configured(){
 Config c;auto tr=transport();PgrRuntimeTransportSample a{};char s[128]{};uint32_t n=0;
 if(!tr||tr->sample(&a)||!a.snapshot_fresh||a.fault||tr->get_string(19,s,sizeof(s)-1,&n)||n>=sizeof(s))return c;
 s[n]=0;const bool transfer=shundo_search::extract_transfer(s);
 if(!c.berries.extract(s))return {};
 unsigned long long request=0,id=0;int go=0,running=0,dex=0,keep=-1,bg=0,floor=100;double lat=0,lon=0;char tail=0;
 if(std::sscanf(s,"S1|%llu|%llu|%d|%d|%d|%d%c",&request,&id,&go,&running,&keep,&bg,&tail)==6){
  if(!id)request=0;
 }else if(shundo_search::parse_spot(s,request,dex,lat,lon,go,running,keep,bg,floor)){
  if(dex<=0||dex>2000||!(lat>=-90&&lat<=90)||!(lon>=-180&&lon<=180))return {};
 }else return c;
 if((go!=0&&go!=1)||(running!=0&&running!=1)||(bg!=0&&bg!=1)||keep<-1||keep>100)return c;
 c.running=running==1;c.id=id;c.dex=dex;c.lat=lat;c.lon=lon;if(!request)return c;
 int active=0,ready=0,map=0;tr->get_bool(3,&active);tr->get_bool(16,&ready);tr->get_bool(38,&map);
 c.request=request;c.keep=keep;c.floor=floor;c.bg=bg==1;c.go=go==1;c.active=active&&ready;c.map=map!=0;
 c.transfer=shundo_search::transfer_allowed(transfer&&c.running&&c.active&&c.go,tr->get_bool);
 return c;
}

constexpr uint64_t kResponseMs=15000,kBerryMs=10000;
// A search walks every wild Pokemon in the scene on the Unity thread. Short hops show up within 6 s, and after
// a jump the server holds wild Pokemon back for about 30 s, so search slowly in between.
constexpr uint64_t kFindFastMs=750,kFindSlowMs=3000,kFindSlowFromMs=6000,kFindSlowToMs=28000;
// The server sends the new area's wild Pokemon about 30 s after a jump (measured overnight: 136 of 152
// finds at 30-35 s, the rest at 60-65 s). Some Pokemon often show up within a second or two of the
// jump and some vanish again; those come before this point and count as already there, so they never
// start the countdown above.
constexpr uint64_t kServerHoldMs=25000;
constexpr int kMaxThrows=10;
// A spot is the wild Pokemon of its species nearest its point, within this many metres (the feeds give
// the spawn point to about a metre; this leaves room for rounding and nothing more).
constexpr double kSpotRadiusM=50;
constexpr double kMaskedRadiusM=10;constexpr uint64_t kMaskedAfterMs=35000;
enum Step {IDLE,FIND,ENCOUNTER,HOLD,BERRY,BERRY_WAIT,THROW_WAIT,TRANSFER_WAIT,DONE};
struct State {
 uint64_t request=0,id=0,started=0,since=0,next=0;Step step=IDLE;
 // A spot: no encounter id until find_target matches species and place (id stays 0 until then).
 bool spot=false;int dex=0,floor=100;double lat=0,lon=0,matched_m=0;
 // From the config: whether a non-shiny is caught too, and from which IV percent (-1: shinies only).
 int keep=-1;
 // From the config: only a Pokemon with a background is caught.
 bool bg=false;
 Root target,promise,items,catch_response;
 bool transfer_at_throw=false;
 shundo_search::TransferWait transfer_wait{};
 // Kept from the moment a shiny is found, so it can still be caught once its map Pokemon is gone.
 Root rpc,spawn,berry_reflection,catch_reflection;void *berry_method=nullptr,*catch_method=nullptr;
 int throws=0,species=0;
 // A Mighty Pokemon (GO Wild Area) gets a Safari Ball while any are left, unless the game refused one.
 bool mighty=false,safari_refused=false;int last_ball=0;
 // What the last searches saw, for a "missing" report: searches run and wild Pokemon on the map.
 unsigned scans=0,seen=0;std::string sample;
 // The wild Pokemon on the map before the server's hold ends (the area left behind, and any that show up
 // early) and since when ones not among them are on the map: the new area's spawns have arrived.
 // first_fresh (ms after the teleport, 0 = none) and early (how many showed up after the first search but
 // before the hold ended, early_ms the first of them) are reported, so the wait can be tuned from logs.
 std::unordered_set<uint64_t> before;bool have_before=false;uint64_t fresh_at=0,first_fresh=0,early_ms=0;unsigned fresh=0,early=0;
 // The game's map content handler, asked to fetch map objects right away after a teleport (its own
 // fetch throttle otherwise leaves wild spawns off the map for 30-60 s).
 Root map_content;uint64_t next_refresh=0;unsigned refreshes=0;bool throttle_logged=false;
 // The direct encounter request for a spawn with a known id, sent without waiting for its map Pokemon.
 Root probe;uint64_t probe_since=0;unsigned probes=0;bool probe_off=false;std::string token;double player_lat=0,player_lon=0;
 shundo_search::Replies replies;
} st;
Root probe_rpc,probe_reflection;void *probe_method=nullptr;

void event(const char *phase,const std::string &extra=""){
 auto tr=transport();if(!tr)return;
 const std::string json="{\"request\":"+std::to_string(st.request)+",\"phase\":\""+phase+"\""+extra+"}";
 PgrRuntimeTransportString s[]={{"shundo-sniper",13},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,s,2);
}
// A berry or a throw counts toward the cooldown estimate; the encounter itself does not.
void cooldown(const char *action){auto tr=transport();if(!tr)return;PgrRuntimeTransportString s[]={{action,uint32_t(std::strlen(action))}};tr->emit(17,nullptr,0,s,1);}
// A wild Zorua is shown as the player's buddy and copies its look, shiny flag included, so the encounter
// cannot say whether the Zorua itself is shiny (a shiny buddy made the sniper catch an ordinary one).
// So Java queues Zorua only while non-shinies are caught too, and one is never reported as shiny here; this
// also recognises one that arrives under another species.
constexpr int kZorua=570;
bool disguised(int species,bool spot,int dex){return species==kZorua||(spot&&dex>0&&species!=dex);}
// Whether a Pokemon that is not (known to be) shiny is caught: only when asked to, at or above the IV floor.
constexpr bool keeps(int floor,int a,int d,int s){return floor>=0&&(a+d+s)*100>=floor*45;}
static_assert(!keeps(-1,15,15,15)&&keeps(0,0,0,0)&&keeps(100,15,15,15)&&!keeps(100,15,15,14)&&keeps(90,15,15,11)&&!keeps(90,15,15,10));
void reset(){st.catch_response.reset();st.transfer_at_throw=false;st.promise.reset();st.target.reset();st.spawn.reset();st.step=IDLE;st.throws=0;st.species=0;st.mighty=st.safari_refused=false;st.last_ball=0;st.scans=st.seen=0;st.sample.clear();st.next_refresh=0;st.refreshes=0;st.probe.reset();st.probe_since=0;st.probes=0;st.probe_off=false;st.token.clear();st.before.clear();st.have_before=false;st.fresh_at=st.first_fresh=st.early_ms=0;st.fresh=st.early=0;}
void finish(const char *phase,const std::string &message,const std::string &extra=""){
 event(phase,",\"message\":"+quote(message)+extra);st.promise.reset();st.target.reset();st.catch_response.reset();st.step=DONE;
}

// Asks the game's MapContentHandler for an immediate map objects fetch (ForceImmediateGetObjects, then
// ForceRefreshVisibleCells, the game's own refresh). The throttle settings are reported once.
void refresh_map(){
 void *handler_class=cls("Niantic.Holoholo.Map","MapContentHandler");
 if(!st.map_content){
  static void *finder=nullptr;if(!finder)finder=method(cls("UnityEngine","Object"),"FindObjectsOfType",2);
  Root type=type_object(handler_class);bool inactive=false;void *args[]={type.get(),&inactive};
  Root list(invoke(finder,nullptr,args));if(!list||at<uintptr_t>(list.get(),0x18)<1)return;
  void *first=at<void*>(list.get(),0x20);if(!first||klass(first)!=handler_class)return;
  st.map_content=Root(first);
 }
 void *handler=st.map_content.get();if(!handler){st.map_content.reset();return;}
 if(!st.throttle_logged){
  st.throttle_logged=true;
  try{Root throttle(field<void*>(handler,"fetchThrottle","Niantic.Holoholo.SpaceTimeThrottle"));
   if(throttle)event("throttle",",\"minIntervalS\":"+std::to_string(field<double>(throttle.get(),"minIntervalS","System.Double"))+
    ",\"maxIntervalS\":"+std::to_string(field<double>(throttle.get(),"maxIntervalS","System.Double"))+
    ",\"minDistanceM\":"+std::to_string(field<double>(throttle.get(),"minDistanceM","System.Double")));
  }catch(const Failure&){}
 }
 bool yes=true;void *a[]={&yes};call(handler,"set_ForceImmediateGetObjects",1,a);
 call(handler,"ForceRefreshVisibleCells");++st.refreshes;
}
// The requested spawn among the active wild map Pokemon, rooted in st.target.
bool find_target(uint64_t now){
 void *wild=cls("Niantic.Holoholo.Map","WildMapPokemon");
 static void *finder=nullptr;if(!finder)finder=method(cls("UnityEngine","Object"),"FindObjectsOfType",2);
 Root type=type_object(wild);bool inactive=true;void *args[]={type.get(),&inactive};
 Root list(invoke(finder,nullptr,args));if(!list)return false;
 const uintptr_t n=at<uintptr_t>(list.get(),0x18);require(n<=5000,"map Pokemon count");
 void *get_id=method(wild,"get_EncounterId",0);
 static void *get_dex=nullptr,*get_location=nullptr;
 if(st.spot&&!get_dex){get_dex=method(wild,"get_PokemonId",0);get_location=method(wild,"get_Location",0);}
 void *best=nullptr;uint64_t best_id=0;double best_m=kSpotRadiusM;
 // A Zorua spot may be listed on the map under the buddy's species: once the area's spawns have had time to
 // arrive, the Pokemon right at the point counts if none there is called Zorua.
 const bool masked=st.spot&&st.dex==kZorua&&now-st.started>=kMaskedAfterMs;
 void *other=nullptr;uint64_t other_id=0;double other_m=kMaskedRadiusM;
 // The report's ids are the fresh ones when there are any: Java compares them across misses to notice a
 // game that stopped following teleports, and the area left behind can still be listed for a while.
 unsigned seen=0,fresh=0;std::string sample,fresh_sample;
 auto add=[](std::string &list,uint64_t id){list+=(list.empty()?"":",")+std::string("\"")+std::to_string(id)+"\"";};
 for(uintptr_t i=0;i<n;++i){
  void *p=at<void*>(list.get(),0x20+i*8);if(!p||klass(p)!=wild)continue;
  const uint64_t id=unbox<uint64_t>(invoke(get_id,p));
  if(!st.spot&&id==st.id){st.target=Root(p);return true;}
  const bool named=st.spot&&id&&unbox<int32_t>(invoke(get_dex,p))==st.dex;
  if(named||(masked&&id)){
   struct LatLng{double lat,lon;};const LatLng at_=unbox<LatLng>(invoke(get_location,p));
   const double m=distance_m(st.lat,st.lon,at_.lat,at_.lon);
   if(named){if(m<=best_m){best=p;best_id=id;best_m=m;}}
   else if(m<=other_m){other=p;other_id=id;other_m=m;}
  }
  ++seen;if(seen<=6)add(sample,id);
  if(!st.have_before||now-st.started<kServerHoldMs){
   if(st.before.insert(id).second&&st.have_before&&!st.early++)st.early_ms=now-st.started;
  }
  else if(!st.before.count(id)&&++fresh<=6)add(fresh_sample,id);
 }
 if(!best&&other){best=other;best_id=other_id;best_m=other_m;}
 if(best){
  st.target=Root(best);st.id=best_id;st.matched_m=best_m;
  event("matched",",\"id\":\""+std::to_string(best_id)+"\",\"meters\":"+std::to_string(int(best_m+0.5)));
  return true;
 }
 st.have_before=true;
 // The countdown starts again if the fresh ones leave the map.
 st.fresh_at=fresh?(st.fresh_at?st.fresh_at:now):0;
 if(fresh&&!st.first_fresh)st.first_fresh=now-st.started;
 st.seen=seen;st.sample=fresh?fresh_sample:sample;st.fresh=fresh;
 return false;
}
// The encounter response the game keeps on the map Pokemon (its only EncounterOutProto field).
void *encounter_response(void *wild){
 static size_t offset=0;
 if(!offset){
  void *iter=nullptr;int found=0;
  while(auto f=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(klass(wild),&iter)){
   if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
   if(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))!="Holoholo.Rpc.EncounterOutProto")continue;
   offset=fn<size_t(*)(void*)>(exp("field_get_offset"))(f);++found;
  }
  require(found==1&&offset>=0x10&&offset<0x1000,"encounter response field");
 }
 return at<void*>(wild,offset);
}
int poll(Root &value){
 auto vr=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));require(vr,"response polling unavailable");
 PgrVgpResultsResult out{};const int rc=vr->poll(st.promise.get(),PGR_VR_PHASE_ENCOUNTER,owner,&out);value.h=out.value_handle;return rc;
}
int count(int item){void *a[]={&item};const int n=unbox<int32_t>(call(st.items.get(),"GetItemCount",1,a));return n>0?n:0;}
int item_id(const char *name){return literal(cls("Holoholo.Rpc","Item"),name);}

void throw_ball(uint64_t now,bool transfer);
// Why a spawn is left: a shiny without the wanted background, shinies only, or its IV is below the floor
// for a non-shiny (or, with backgrounds only, it has none).
const char *passed_over(bool zorua,bool plain_shiny){
 if(plain_shiny)return "No background";
 return st.keep>=0?(st.bg?"Below Min IV or no background":"Below Min IV"):zorua?"Zorua disguise: shiny can't be checked":"Not shiny";
}
// A location, special or natural-art background, read as the game's own badge reads it. A missing method
// or failed read counts as none. A Zorua shows the buddy's look, so its background is never trusted.
bool background(void *display){
 try{return unbox<bool>(call(display,"get_HasLocationCard"))||unbox<bool>(call(display,"get_IsNaturalArtPokemon"));}
 catch(const Failure&){return false;}
}
std::string background_fact(bool scene){return std::string(",\"background\":")+(scene?"true":"false");}
void read_encounter(){
 Root response(encounter_response(st.target.get()));require(bool(response),"encounter response missing");
 void *k=nullptr;const int status=enum_field(response.get(),"Status",&k);const std::string name=literal_name(k,status);
 if(name!="EncounterSuccess"){finish("failed","Encounter refused: "+name);return;}
 Root wild(field<void*>(response.get(),"Pokemon","Holoholo.Rpc.WildPokemonProto"));require(bool(wild),"encounter Pokemon");
 Root pokemon(field<void*>(wild.get(),"Pokemon","Holoholo.Rpc.PokemonProto"));require(bool(pokemon),"encounter Pokemon");
 try{
  const uint64_t eid=field<uint64_t>(wild.get(),"EncounterId","System.UInt64");
  const double lat=field<double>(wild.get(),"Latitude","System.Double"),lon=field<double>(wild.get(),"Longitude","System.Double");
  if(pgr_encounter_record&&eid)pgr_encounter_record(eid,pokemon.get(),wild.get(),st.target.get(),lat,lon,"sniper");
 }catch(const Failure&){}
 Root display(call(pokemon.get(),"get_PokemonDisplay"));require(bool(display),"Pokemon display");
 const bool shiny=field<uint8_t>(display.get(),"Shiny","System.Boolean")!=0;
 st.species=unbox<int32_t>(call(pokemon.get(),"get_PokemonId"));
 const int a=unbox<int32_t>(call(pokemon.get(),"get_IndividualAttack")),d=unbox<int32_t>(call(pokemon.get(),"get_IndividualDefense")),s=unbox<int32_t>(call(pokemon.get(),"get_IndividualStamina"));
 const std::string facts=",\"ms\":"+std::to_string(clock_ms()-st.started)+",\"refreshes\":"+std::to_string(st.refreshes)+",\"seen\":"+std::to_string(st.seen)+",\"fresh\":"+std::to_string(st.fresh)+",\"fresh_ms\":"+std::to_string(st.first_fresh)+",\"early\":"+std::to_string(st.early)+",\"early_ms\":"+std::to_string(st.early_ms)+",\"shiny\":"+std::string(shiny?"true":"false")+",\"species\":"+std::to_string(st.species)+",\"iv\":["+std::to_string(a)+","+std::to_string(d)+","+std::to_string(s)+"]";
 // A spot was matched by species and place only: make sure it has the IVs the feed lists (100%, or the Sniper's Min IV).
 if(st.spot&&!keeps(st.floor,a,d,s)){finish("not-hundo","Not "+std::to_string(st.floor)+"% IV: a different "+std::to_string(st.species)+" here",facts+",\"meters\":"+std::to_string(int(st.matched_m+0.5)));return;}
 const bool zorua=disguised(st.species,st.spot,st.dex),scene=!zorua&&background(display.get()),fits=!st.bg||scene;
 const bool found=shiny&&!zorua&&fits;
 if(!found&&!(fits&&keeps(st.keep,a,d,s))){finish("checked",passed_over(zorua,shiny&&!zorua&&!fits),facts+background_fact(scene));return;}
 // Optional: a game version without the flag just keeps the ordinary balls.
 try{st.mighty=field<uint8_t>(display.get(),"IsStrongPokemon","System.Boolean")!=0;}catch(const Failure&){st.mighty=false;}
 // It is held in its encounter until Java says a catch needs no cooldown (go).
 st.rpc=Root(field<void*>(st.target.get(),"rpcHandler","Niantic.Holoholo.Rpc.IRpcHandler"));st.spawn=Root(call(st.target.get(),"get_SpawnPointId"));
 require(st.rpc&&st.spawn,"RPC unavailable");
 event(found?"shiny":"keep",facts+",\"mighty\":"+(st.mighty?"true":"false")+",\"zorua\":"+(zorua?"true":"false")+background_fact(scene));st.step=HOLD;
}
// The game's typed RPC handler closed over one request/response pair, made once per pair.
void *rpc_sender(const char *request,const char *response,Root &reflection,void *&closed_method){
 if(closed_method)return closed_method;
 void *open=method(klass(st.rpc.get()),"SendRpc",5);require(fn<bool(*)(void*)>(boot.meta.method_is_generic)(open),"generic RPC");
 Root reflected(fn<void*(*)(void*,void*)>(exp("method_get_object"))(open,klass(st.rpc.get())));
 Root types(fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(cls("System","Type"),2));require(reflected&&types,"RPC reflection");
 void *ks[]={cls("Holoholo.Rpc",request),cls("Holoholo.Rpc",response)};
 for(int i=0;i<2;i++){Root t=type_object(ks[i]);void **slot=reinterpret_cast<void**>(static_cast<char*>(types.get())+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types.get(),slot,t.get());}
 void *args[]={types.get()};reflection=Root(call(reflected.get(),"MakeGenericMethod",1,args));
 void *closed=fn<void*(*)(void*)>(exp("method_get_from_reflection"))(reflection.get());require(closed&&fn<bool(*)(void*)>(boot.meta.method_is_inflated)(closed),"closed RPC");
 return closed_method=closed;
}
Root new_request(const char *type){Root r(fn<void*(*)(void*)>(boot.runtime.object_new)(cls("Holoholo.Rpc",type)));require(bool(r),"request allocation");call(r.get(),".ctor");return r;}
Root send(void *sender,const char *method_name,void *request){
 int id=literal(cls("Holoholo.Rpc","Method"),method_name),zero=0,timeout=10000;void *args[]={&id,request,&zero,&timeout,&zero};
 return Root(invoke(sender,st.rpc.get(),args));
}
// Whether the map Pokemon is still there. A held encounter outlives its spawn timer, but the game takes
// the map Pokemon away when it despawns; then the berry and throws go straight to the game's RPCs.
bool on_map(){return st.target&&!unbox<bool>(call(st.target.get(),"get_Destroyed"));}
// Recheck stock on each attempt, including escapes and held encounters.
void feed_berry(uint64_t now,const Config &c){
 int berry=c.berries.choose(count,item_id);
 if(!berry){throw_ball(now,c.transfer);return;}
 void *sender=rpc_sender("UseItemEncounterProto","UseItemEncounterOutProto",st.berry_reflection,st.berry_method);
 Root request=new_request("UseItemEncounterProto");
 put<int>(request.get(),"Item","Holoholo.Rpc.Item",berry);put<uint64_t>(request.get(),"EncounterId","System.UInt64",st.id);
 put_object(request.get(),"SpawnPointGuid","System.String",st.spawn.get());
 st.promise=send(sender,"UseItemEncounter",request.get());require(bool(st.promise),"berry not sent");
 cooldown("Shiny Sniper berry");st.step=BERRY_WAIT;st.since=now;
}
// One excellent curveball with the best ball on hand: Ultra, Great, then Poke Ball (never a Master Ball).
// A Mighty Pokemon gets a Safari Ball first while there are any.
// Through the map Pokemon's own TryCapture while it is on the map, else the CatchPokemon RPC.
void throw_ball(uint64_t now,bool transfer){
 int ball=0,safari=0;
 if(st.mighty&&!st.safari_refused){try{safari=item_id("WildBall");if(safari<=5||safari>=256||!count(safari))safari=0;}catch(const Failure&){safari=0;}}
 if(safari)ball=safari;
 else for(const char *name:{"UltraBall","GreatBall","PokeBall"}){const int id=item_id(name);if(count(id)){ball=id;break;}}
 if(!ball){finish("failed","No Poké, Great or Ultra Balls left");return;}
 if(on_map()){
  uint8_t pitch[12]{};const float reticle=0.1f;std::memcpy(pitch,&ball,4);std::memcpy(pitch+4,&reticle,4);pitch[8]=1;pitch[9]=1;
  void *args[]={pitch,nullptr};st.promise=Root(call(st.target.get(),"TryCapture",2,args));
 }else{
  void *sender=rpc_sender("CatchPokemonProto","CatchPokemonOutProto",st.catch_reflection,st.catch_method);
  Root request=new_request("CatchPokemonProto");
  put<uint64_t>(request.get(),"EncounterId","System.UInt64",st.id);
  put<int>(request.get(),"Pokeball","System.Int32",ball);
  put<double>(request.get(),"NormalizedReticleSize","System.Double",1.95);
  put_object(request.get(),"SpawnPointGuid","System.String",st.spawn.get());
  put<bool>(request.get(),"HitPokemon","System.Boolean",true);
  put<double>(request.get(),"SpinModifier","System.Double",0.85);
  put<double>(request.get(),"NormalizedHitPosition","System.Double",1.0);
  st.promise=send(sender,"CatchPokemon",request.get());
 }
 require(bool(st.promise),"throw not sent");
 st.transfer_at_throw=transfer;
 if(safari&&ball!=st.last_ball)event("safari-ball",",\"ball\":"+std::to_string(ball));
 st.last_ball=ball;cooldown("Shiny Sniper throw");++st.throws;st.step=THROW_WAIT;st.since=now;
}
std::string throw_count(){return std::to_string(st.throws)+(st.throws==1?" throw":" throws");}
void caught(const char *note=""){
 finish("caught","Caught after "+throw_count()+note,",\"species\":"+std::to_string(st.species));
}
void read_catch(Root &response,uint64_t now,bool transfer){
 void *k=nullptr;const int v=enum_field(response.get(),"Status",&k);const std::string name=literal_name(k,v);
 if(name=="CatchSuccess"){
  if(!st.transfer_at_throw||!transfer){caught();return;}
  st.catch_response=std::move(response);st.transfer_wait={now,now};st.step=TRANSFER_WAIT;return;
 }
 const std::string throws=throw_count();
 if((name=="CatchEscape"||name=="CatchMissed")&&st.throws<kMaxThrows){st.step=BERRY;st.next=now+1200;return;}
 if(name=="CatchEscape"||name=="CatchMissed"||name=="CatchFlee"){finish("fled",(name=="CatchFlee"?"Fled after ":"Still free after ")+throws,",\"species\":"+std::to_string(st.species));return;}
 // A Safari Ball the game would not take: go on with the ordinary balls instead of giving up the shiny.
 if(st.mighty&&!st.safari_refused&&st.last_ball>5&&st.throws<kMaxThrows){st.safari_refused=true;event("safari-refused",",\"status\":"+quote(name));st.step=BERRY;st.next=now+1200;return;}
 finish("failed","Catch refused: "+name);
}
// ---- The direct encounter. After a jump the server leaves wild Pokemon off the map for about 30 s, but it
// answers an encounter request for a known encounter id at once (measured on 0.441.0: 25 of 25 answered
// 1.6-1.9 s after jumps of 2-9000 km). So a spawn listed with its id is asked for directly, with the spawn
// point id computed from the player position (the sniper teleports onto the spawn; the id is the level 20
// S2 cell there, which matched the game's own on all 25). Each answer is reported as a "probe" event; a
// successful one is the check. "Fled" ends the search immediately. Repeated "closed" replies can end
// it early too. Otherwise the map search continues. The debug property can disable direct checks.
int probe_level(){
 static int level=20;static uint64_t read_at=0;const uint64_t now=clock_ms();
 if(!read_at||now-read_at>5000){char b[PROP_VALUE_MAX]{};level=__system_property_get("debug.pgrazor.shundo.direct",b)>0&&b[0]=='0'&&!b[1]?0:20;read_at=now;}
 return level;
}
uint64_t s2_leaf(double lat,double lon){
 const double r=M_PI/180,c=std::cos(lat*r),p[3]={std::cos(lon*r)*c,std::sin(lon*r)*c,std::sin(lat*r)};
 const double ax=std::fabs(p[0]),ay=std::fabs(p[1]),az=std::fabs(p[2]);
 const int axis=ax>ay?(ax>az?0:2):(ay>az?1:2),face=p[axis]<0?axis+3:axis;double u=0,v=0;
 switch(face){case 0:u=p[1]/p[0];v=p[2]/p[0];break;case 1:u=-p[0]/p[1];v=p[2]/p[1];break;case 2:u=-p[0]/p[2];v=-p[1]/p[2];break;
  case 3:u=p[2]/p[0];v=p[1]/p[0];break;case 4:u=p[2]/p[1];v=-p[0]/p[1];break;default:u=-p[1]/p[2];v=-p[0]/p[2];}
 auto ij=[](double x){const double s=x>=0?0.5*std::sqrt(1+3*x):1-0.5*std::sqrt(1-3*x);const long long n=(long long)std::floor(s*1073741824.0);return int(n<0?0:n>1073741823?1073741823:n);};
 const int i=ij(u),j=ij(v);
 static const int pos_to_ij[4][4]={{0,1,3,2},{0,2,3,1},{3,2,0,1},{3,1,0,2}},pos_to_orientation[4]={1,0,0,3};
 uint64_t pos=0;int orientation=face&1;
 for(int k=29;k>=0;--k){const int want=(((i>>k)&1)<<1)|((j>>k)&1);int q=0;while(q<4&&pos_to_ij[orientation][q]!=want)++q;pos=(pos<<2)|uint64_t(q);orientation^=pos_to_orientation[q];}
 return (uint64_t(face)<<61)|(pos<<1)|1;
}
std::string s2_token(uint64_t leaf,int level){
 const uint64_t lsb=uint64_t(1)<<(2*(30-level));const uint64_t id=(leaf&(~lsb+1))|lsb;
 char b[17];std::snprintf(b,sizeof(b),"%016llx",(unsigned long long)id);std::string t=b;while(t.size()>1&&t.back()=='0')t.pop_back();return t;
}
std::string managed_text(void *s){
 if(!s)return "";const int32_t n=at<int32_t>(s,0x10);if(n<0||n>64)return "?";std::string out;
 for(int32_t i=0;i<n;++i){const uint16_t ch=at<uint16_t>(s,0x14+size_t(i)*2);out+=ch>=32&&ch<127?char(ch):'?';}return out;
}
// The game's RPC handler: from the container, else the one a wild map Pokemon holds (found by type).
void *rpc_of(void *wild){
 void *iter=nullptr;
 while(auto f=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(klass(wild),&iter)){
  if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
  if(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))!="Niantic.Holoholo.Rpc.IRpcHandler")continue;
  return at<void*>(wild,fn<size_t(*)(void*)>(exp("field_get_offset"))(f));
 }
 return nullptr;
}
bool player_position(double &lat,double &lon){
 auto tr=transport();int a=0,b=0;return tr&&!tr->get_double(0,&lat,&a)&&!tr->get_double(1,&lon,&b)&&a&&b&&std::isfinite(lat)&&std::isfinite(lon);
}
void probe_send(uint64_t now,int level){
 if(!probe_rpc){
  try{probe_rpc=resolve(cls("Niantic.Holoholo.Rpc","IRpcHandler"));}catch(const Failure&){}
  if(!probe_rpc){
   void *wild=cls("Niantic.Holoholo.Map","WildMapPokemon");
   static void *finder=nullptr;if(!finder)finder=method(cls("UnityEngine","Object"),"FindObjectsOfType",2);
   Root type=type_object(wild);bool inactive=true;void *args[]={type.get(),&inactive};Root list(invoke(finder,nullptr,args));
   const uintptr_t n=list?at<uintptr_t>(list.get(),0x18):0;
   for(uintptr_t i=0;i<n&&i<5000&&!probe_rpc;++i){void *p=at<void*>(list.get(),0x20+i*8);if(p&&klass(p)==wild)probe_rpc=Root(rpc_of(p));}
  }
  if(!probe_rpc)return;  // no handler yet; tried again on the next tick
 }
 require(player_position(st.player_lat,st.player_lon),"player position");
 st.token=s2_token(s2_leaf(st.player_lat,st.player_lon),level);
 if(!probe_method){
  void *open=method(klass(probe_rpc.get()),"SendRpc",5);require(fn<bool(*)(void*)>(boot.meta.method_is_generic)(open),"generic RPC");
  Root reflected(fn<void*(*)(void*,void*)>(exp("method_get_object"))(open,klass(probe_rpc.get())));
  Root types(fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(cls("System","Type"),2));require(reflected&&types,"RPC reflection");
  void *ks[]={cls("Holoholo.Rpc","EncounterProto"),cls("Holoholo.Rpc","EncounterOutProto")};
  for(int i=0;i<2;i++){Root t=type_object(ks[i]);void **slot=reinterpret_cast<void**>(static_cast<char*>(types.get())+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types.get(),slot,t.get());}
  void *args[]={types.get()};probe_reflection=Root(call(reflected.get(),"MakeGenericMethod",1,args));
  void *closed=fn<void*(*)(void*)>(exp("method_get_from_reflection"))(probe_reflection.get());require(closed&&fn<bool(*)(void*)>(boot.meta.method_is_inflated)(closed),"closed RPC");
  probe_method=closed;
 }
 Root request(fn<void*(*)(void*)>(boot.runtime.object_new)(cls("Holoholo.Rpc","EncounterProto")));require(bool(request),"request allocation");call(request.get(),".ctor");
 Root spawn(fn<void*(*)(const char*)>(exp("string_new"))(st.token.c_str()));require(bool(spawn),"spawn id text");
 put<uint64_t>(request.get(),"EncounterId","System.UInt64",st.id);
 put_object(request.get(),"SpawnpointId","System.String",spawn.get());
 put<double>(request.get(),"PlayerLatDegrees","System.Double",st.player_lat);
 put<double>(request.get(),"PlayerLngDegrees","System.Double",st.player_lon);
 int id=literal(cls("Holoholo.Rpc","Method"),"Encounter"),zero=0,timeout=10000;void *args[]={&id,request.get(),&zero,&timeout,&zero};
 st.probe=Root(invoke(probe_method,probe_rpc.get(),args));require(bool(st.probe),"probe not sent");
 ++st.probes;st.probe_since=now;
}
// True when the probe settled the spawn (finished or holding it for the catch).
bool probe_read(void *response,uint64_t now){
 void *k=nullptr;const int status=enum_field(response,"Status",&k);const std::string name=literal_name(k,status);
 char place[96];std::snprintf(place,sizeof(place),",\"lat\":%.6f,\"lon\":%.6f",st.player_lat,st.player_lon);
 std::string extra=",\"n\":"+std::to_string(st.probes)+",\"sent_ms\":"+std::to_string(st.probe_since-st.started)+",\"ms\":"+std::to_string(now-st.started)+",\"status\":"+quote(name)+",\"token\":"+quote(st.token)+place;
 if(st.replies.record(st.spot,name=="EncounterClosed",name=="EncounterAlreadyHappened")){
  event("probe",extra);
  finish("missing",st.replies.completed?"Already gone":"Encounter closed repeatedly",",\"direct\":true,\"closed_replies\":"+std::to_string(st.replies.closed)
         +",\"ms\":"+std::to_string(now-st.started)+",\"scans\":"+std::to_string(st.scans)+",\"seen\":"+std::to_string(st.seen));
  return true;
 }
 if(name=="EncounterPokemonFled"){
  event("probe",extra);
  finish("missing","Already gone",",\"ms\":"+std::to_string(now-st.started)+",\"direct\":true,\"scans\":"+std::to_string(st.scans)+",\"seen\":"+std::to_string(st.seen)+",\"ids\":[]");
  return true;
 }
 if(name!="EncounterSuccess"){event("probe",extra);return false;}
 Root wild(field<void*>(response,"Pokemon","Holoholo.Rpc.WildPokemonProto"));require(bool(wild),"probe Pokemon");
 Root pokemon(field<void*>(wild.get(),"Pokemon","Holoholo.Rpc.PokemonProto"));require(bool(pokemon),"probe Pokemon");
 Root real_spawn(field<void*>(wild.get(),"SpawnPointId","System.String"));
 try{
  const uint64_t eid=field<uint64_t>(wild.get(),"EncounterId","System.UInt64");
  const double lat=field<double>(wild.get(),"Latitude","System.Double"),lon=field<double>(wild.get(),"Longitude","System.Double");
  if(pgr_encounter_record&&eid)pgr_encounter_record(eid,pokemon.get(),wild.get(),nullptr,lat,lon,"direct");
 }catch(const Failure&){}
 Root display(call(pokemon.get(),"get_PokemonDisplay"));require(bool(display),"Pokemon display");
 const bool shiny=field<uint8_t>(display.get(),"Shiny","System.Boolean")!=0;
 st.species=unbox<int32_t>(call(pokemon.get(),"get_PokemonId"));
 const int a=unbox<int32_t>(call(pokemon.get(),"get_IndividualAttack")),d=unbox<int32_t>(call(pokemon.get(),"get_IndividualDefense")),s=unbox<int32_t>(call(pokemon.get(),"get_IndividualStamina"));
 const std::string facts=",\"direct\":true,\"shiny\":"+std::string(shiny?"true":"false")+",\"species\":"+std::to_string(st.species)+",\"iv\":["+std::to_string(a)+","+std::to_string(d)+","+std::to_string(s)+"]";
 event("probe",extra+facts+",\"spawn\":"+quote(managed_text(real_spawn.get())));
 const bool zorua=disguised(st.species,st.spot,st.dex),scene=!zorua&&background(display.get()),fits=!st.bg||scene;
 const bool found=shiny&&!zorua&&fits;
 if(!found&&!(fits&&keeps(st.keep,a,d,s))){finish("checked",passed_over(zorua,shiny&&!zorua&&!fits),",\"ms\":"+std::to_string(now-st.started)+facts+background_fact(scene));return true;}
 try{st.mighty=field<uint8_t>(display.get(),"IsStrongPokemon","System.Boolean")!=0;}catch(const Failure&){st.mighty=false;}
 st.rpc=Root(probe_rpc.get());
 st.spawn=real_spawn?Root(real_spawn.get()):Root(fn<void*(*)(const char*)>(exp("string_new"))(st.token.c_str()));
 require(st.rpc&&st.spawn,"RPC unavailable");st.target.reset();
 event(found?"shiny":"keep",",\"ms\":"+std::to_string(now-st.started)+facts+",\"mighty\":"+(st.mighty?"true":"false")+",\"zorua\":"+(zorua?"true":"false")+background_fact(scene));st.step=HOLD;return true;
}
// One probe at a time, at these times after the teleport, while the map search goes on as usual.
bool probe_step(uint64_t now){
 // Asked 0.5 s after the jump, 10 of 30 answered "not in range" (the server had not seen the new position
 // yet) and succeeded on the next try; at 1.5 s none of 25 did.
 static const uint64_t at_ms[]={1500,4000,8000,16000,23000};
 const int level=probe_level();if(!level||st.spot||st.probe_off)return false;
 try{
  if(st.probe){
   auto vr=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));require(vr,"response polling unavailable");
   PgrVgpResultsResult out{};const int rc=vr->poll(st.probe.get(),PGR_VR_PHASE_ENCOUNTER,owner,&out);Root value;value.h=out.value_handle;
   if(rc==PGR_VR_PENDING&&now-st.probe_since<=kResponseMs)return false;
   st.probe.reset();
   if(rc!=PGR_VR_DONE||!value){
    st.replies.record(st.spot,false);
    event("probe",",\"n\":"+std::to_string(st.probes)+",\"ms\":"+std::to_string(now-st.started)+",\"status\":"+quote(rc==PGR_VR_PENDING?"no answer":"failed")+",\"token\":"+quote(st.token));return false;
   }
   return probe_read(value.get(),now);
  }
  if(st.probes<sizeof(at_ms)/sizeof(at_ms[0])&&now-st.started>=at_ms[st.probes])probe_send(now,level);
 }catch(const Failure &f){st.probe.reset();st.probe_off=true;event("probe-error",",\"message\":"+quote(f.where));}
 return false;
}
// What the map Pokemon really carries, to compare with the computed spawn point id (spots are found on the
// map, so every one of them checks the computation).
void probe_compare(){
 try{
  double lat=0,lon=0;const bool have=player_position(lat,lon);
  Root spawn(call(st.target.get(),"get_SpawnPointId"));
  struct LatLng{double lat,lon;};const LatLng at_=unbox<LatLng>(call(st.target.get(),"get_Location"));
  char b[320];const uint64_t mine=have?s2_leaf(lat,lon):0,theirs=s2_leaf(at_.lat,at_.lon);
  std::snprintf(b,sizeof(b),",\"ms\":%llu,\"spawn\":%s,\"player\":[%.7f,%.7f],\"pokemon\":[%.7f,%.7f],\"player_leaf\":\"%016llx\",\"pokemon_leaf\":\"%016llx\",\"meters\":%.1f",
   (unsigned long long)(clock_ms()-st.started),quote(managed_text(spawn.get())).c_str(),lat,lon,at_.lat,at_.lon,(unsigned long long)mine,(unsigned long long)theirs,have?distance_m(lat,lon,at_.lat,at_.lon):-1.0);
  event("spawn",b);
 }catch(const Failure &f){event("probe-error",",\"message\":"+quote(f.where));}
}
// ---- end of the direct encounter
void step(const Config &c,uint64_t now){
 if(st.step==TRANSFER_WAIT){
  using Wait=shundo_search::TransferWait;
  const auto result=st.transfer_wait.poll(now,c.transfer,[]{
   return pgr_map_catch_transfer(st.catch_response.get(),owner);
  });
  if(result!=Wait::Waiting) caught(result==Wait::Unavailable?" · transfer unavailable, kept":
                                 result==Wait::Submitted?" · sent to Auto Transfer":" · kept");
  return;
 }
 if(st.step==FIND&&probe_step(now))return;
 if(st.step==FIND){
  const std::string facts=",\"ms\":"+std::to_string(now-st.started)+",\"scans\":"+std::to_string(st.scans)+",\"seen\":"+std::to_string(st.seen)+",\"fresh\":"+std::to_string(st.fresh)+",\"fresh_ms\":"+std::to_string(st.first_fresh)+",\"early\":"+std::to_string(st.early)+",\"early_ms\":"+std::to_string(st.early_ms)+",\"ids\":["+st.sample+"]";
  if(now-st.started>shundo_search::find_ms){finish("missing",st.scans?"Not on the map here; it may have despawned":"Map unavailable for scanning",facts);return;}
  if(shundo_search::waited_for_target(st.spot,st.fresh_at,now)){finish("missing","Other Pokémon here appeared, this one did not",facts);return;}
  if(now<st.next||!pgr_automation_map_ready(c.active,c.map))return;
  {const uint64_t elapsed=now-st.started;st.next=now+(elapsed>=kFindSlowFromMs&&elapsed<kFindSlowToMs?kFindSlowMs:kFindFastMs);}
  // After a jump the server leaves wild Pokemon out of map objects for about 30 s however often the game
  // asks (measured: found at 31-33 s with refreshes every 3 s or every 10 s). So one refresh 2 s after the
  // teleport (for a short hop), then one at 30 s and every 3 s after, instead of the game's 10-30 s throttle.
  // A refresh that fails is reported and not tried again for this spawn.
  if(!st.next_refresh)st.next_refresh=st.started+2000;
  else if(now>=st.next_refresh){
   st.next_refresh=now-st.started<30000?st.started+30000:now+3000;
   try{refresh_map();}catch(const Failure &f){event("refresh-failed",",\"message\":"+quote(f.where));st.next_refresh=UINT64_MAX;}
  }
  ++st.scans;if(!find_target(now))return;
  st.probe.reset();probe_compare();
  st.promise=Root(call(st.target.get(),"SendEncounterRequest"));require(bool(st.promise),"encounter not sent");
  st.step=ENCOUNTER;st.since=now;return;
 }
 if(st.step==ENCOUNTER||st.step==BERRY_WAIT||st.step==THROW_WAIT){
  Root value;const int rc=poll(value);
  const uint64_t limit=st.step==BERRY_WAIT?kBerryMs:kResponseMs;
  if(rc==PGR_VR_PENDING&&now-st.since<=limit)return;
  if(st.step==ENCOUNTER){
   st.promise.reset();
   if(rc!=PGR_VR_DONE){finish("failed",rc==PGR_VR_PENDING?"No encounter answer":"Encounter failed");return;}
   read_encounter();return;
  }
  if(st.step==BERRY_WAIT){st.promise.reset();throw_ball(now,c.transfer);return;}  // the throw goes ahead either way
  st.promise.reset();
  if(rc!=PGR_VR_DONE||!value){finish("failed",rc==PGR_VR_PENDING?"No answer to the throw":"Throw failed");return;}
  read_catch(value,now,c.transfer);return;
 }
 if(st.step==HOLD){if(!c.go)return;st.step=BERRY;st.next=now;}
 if(st.step==BERRY&&now>=st.next){
  if(!st.items)st.items=resolve(cls("Niantic.Holoholo","IItemBag"));require(bool(st.items),"item bag unavailable");
  feed_berry(now,c);
 }
}

// While the sniper runs, the player's own taps on map Pokemon, PokeStops and gyms do nothing: the map's
// selection entry points (MapExploreState.PokemonSelected / PokestopSelected / GymSelected) return
// without running. Camera drags, the joystick and menus are untouched. Each hook is pinned by address and
// prologue for this game version; one that does not match is simply not installed.
std::atomic<bool> blocking{false};
std::atomic<void*> orig_pokemon{nullptr},orig_stop{nullptr},orig_gym{nullptr};
std::atomic<uint64_t> last_blocked{0},last_tick_ms{0};
// Blocks only while ticks are arriving, so a stopped host can never leave the player's taps blocked.
bool block_now(){return blocking.load(std::memory_order_acquire)&&clock_ms()-last_tick_ms.load(std::memory_order_acquire)<2000;}
bool hooks_tried=false;
void note_blocked(const char *what){
 const uint64_t now=clock_ms(),prev=last_blocked.load(std::memory_order_relaxed);
 if(now-prev<2000)return;last_blocked.store(now,std::memory_order_relaxed);
 event("blocked",std::string(",\"what\":\"")+what+"\"");
}
void hook_pokemon_selected(void *self,void *pokemon,void *flag,const void *m){
 if(block_now()){note_blocked("pokemon");return;}
 reinterpret_cast<void(*)(void*,void*,void*,const void*)>(orig_pokemon.load(std::memory_order_acquire))(self,pokemon,flag,m);
}
// 0.441.2 added a last argument to both (ExplorationMapMode, an int enum).
void hook_pokestop_selected(void *self,void *stop,void *done,void *flag,int32_t mode,const void *m){
 if(block_now()){note_blocked("pokestop");return;}
 reinterpret_cast<void(*)(void*,void*,void*,void*,int32_t,const void*)>(orig_stop.load(std::memory_order_acquire))(self,stop,done,flag,mode,m);
}
// 0.437.0 added a fifth argument (IncompleteRaidRecoveryData, a reference).
void hook_gym_selected(void *self,void *gym,void *flag,void *done,void *context,void *recovery,int32_t mode,const void *m){
 if(block_now()){note_blocked("gym");return;}
 reinterpret_cast<void(*)(void*,void*,void*,void*,void*,void*,int32_t,const void*)>(orig_gym.load(std::memory_order_acquire))(self,gym,flag,done,context,recovery,mode,m);
}
bool pin(void *owner,const char *name,unsigned params,uint64_t rva,const uint8_t *prologue,void *replacement,std::atomic<void*> &original){
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));if(!api)return false;
 PgrMetaMethodQuery q{};q.version=1;q.size=sizeof(q);q.owner=owner;q.name=name;q.return_type="System.Void";q.return_match=PGR_MD_MATCH_EXACT;
 q.param_count=params;q.expected_code=static_cast<const char*>(boot.module_base)+rva;q.prologue=prologue;q.prologue_len=24;
 PgrMetaMethodResult r{};if(api->validate_method(&q,&r)!=0||!r.code)return false;
 void *o=nullptr;if(pgrazor_hook(const_cast<void*>(r.code),replacement,&o)!=0||!o)return false;
 original.store(o,std::memory_order_release);return true;
}
void install_block(){
 hooks_tried=true;
 void *state=nullptr;try{state=cls("Niantic.Holoholo.Map","MapExploreState");}catch(const Failure&){}
 if(!state){event("block-unavailable",",\"message\":\"Map taps not blocked: map state not found\"");return;}
 static const uint8_t p_pokemon[]=PGR_GAME_SHUNDO_CPP_POKEMON_SELECTED_FINGERPRINT,p_stop[]=PGR_GAME_SHUNDO_CPP_POKESTOP_SELECTED_FINGERPRINT,p_gym[]=PGR_GAME_SHUNDO_CPP_GYM_SELECTED_FINGERPRINT;
 static_assert(sizeof(p_pokemon)==24&&sizeof(p_stop)==24&&sizeof(p_gym)==24,"24-byte prologues");
 std::string missing;
 if(!pin(state,"PokemonSelected",2,PGR_GAME_SHUNDO_CPP_POKEMON_SELECTED_RVA,p_pokemon,reinterpret_cast<void*>(hook_pokemon_selected),orig_pokemon))missing+="Pokémon ";
 if(!pin(state,"PokestopSelected",4,PGR_GAME_SHUNDO_CPP_POKESTOP_SELECTED_RVA,p_stop,reinterpret_cast<void*>(hook_pokestop_selected),orig_stop))missing+="PokéStops ";
 if(!pin(state,"GymSelected",6,PGR_GAME_SHUNDO_CPP_GYM_SELECTED_RVA,p_gym,reinterpret_cast<void*>(hook_gym_selected),orig_gym))missing+="gyms ";
 if(!missing.empty())event("block-unavailable",",\"message\":\"Taps not blocked on: "+missing+"\"");
}
}  // namespace

ShundoReservation pgr_shundo_reservation(){
 const Config c=configured();
 if(!c.running)return {};
 ShundoReservation result;
 result.throwing=c.request&&c.go;
 // A spot has no ID on the walk. Narrow it to the actual spawn as soon as find_target resolves it.
 const uint64_t id=c.id?c.id:(c.request&&c.request==st.request?st.id:0);
 if(id)std::snprintf(result.key,sizeof(result.key),"p%llu",static_cast<unsigned long long>(id));
 else if(c.dex){result.dex=c.dex;result.lat=c.lat;result.lon=c.lon;}
 return result;
}

bool ShundoReservation::covers_spot(void *candidate)const{
 if(!initialized||owner!=uint64_t(gettid())||busy||!candidate)return true;
 try{
  Root wild(candidate);
  if(klass(wild.get())!=cls("Niantic.Holoholo.Map","WildMapPokemon"))return false;
  const int species=unbox<int32_t>(call(wild.get(),"get_PokemonId"));
  if(species!=dex&&dex!=kZorua)return false;
  struct LatLng{double lat,lon;};
  const auto pos=unbox<LatLng>(call(wild.get(),"get_Location"));
  return distance_m(lat,lon,pos.lat,pos.lon)<=(species==dex?kSpotRadiusM:kMaskedRadiusM);
 }catch(...){return true;} // Defer this candidate if we cannot rule out a match.
}

void pgr_shundo_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||faulted||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 const Config c=configured();const uint64_t now=clock_ms();
 try{
  blocking.store(c.running&&!faulted,std::memory_order_release);last_tick_ms.store(now,std::memory_order_release);
  if(!c.request&&!c.running){if(st.step!=IDLE){reset();st.request=0;}return;}
  if(!initialized){
   auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);
   require(api&&api->snapshot(&boot)==0,"runtime unavailable");md=metadata;require(md,"shared metadata");owner=tid;initialized=true;
  }
  require(fn<void*(*)()>(boot.runtime.thread_current)()!=nullptr,"owner thread not attached");
  if(c.running&&!hooks_tried)install_block();
  if(!c.request){if(st.step!=IDLE){reset();st.request=0;}return;}
  if(c.request!=st.request){
   reset();st.request=c.request;st.id=c.id;st.spot=c.id==0;st.dex=c.dex;st.floor=c.floor;st.lat=c.lat;st.lon=c.lon;st.matched_m=0;
   st.replies={};st.step=FIND;st.started=now;st.next=0;event("looking");
  }
  st.keep=c.keep;st.bg=c.bg;
  if(st.step==DONE||st.step==IDLE)return;
  // A throw already sent is followed to its answer; nothing new starts off the map or in the background.
  if(!c.active&&st.step!=ENCOUNTER&&st.step!=BERRY_WAIT&&st.step!=THROW_WAIT&&st.step!=TRANSFER_WAIT)return;
  step(c,now);
 }catch(const Failure &f){
  finish("error",std::string("Shiny Sniper: ")+f.where);
 }catch(...){faulted=true;reset();event("error",",\"message\":\"Shiny Sniper stopped after an unexpected error\"");}
}
void pgr_shundo_stop(uint64_t tid){
 blocking.store(false,std::memory_order_release);
 if(!initialized||tid!=owner||tid!=uint64_t(gettid()))return;
 reset();st.items.reset();st.rpc.reset();st.map_content.reset();st.berry_reflection.reset();st.catch_reflection.reset();st.berry_method=st.catch_method=nullptr;st.request=0;probe_rpc.reset();probe_reflection.reset();probe_method=nullptr;
}
