#include "batch_showcase.h"
#include "batch_showcase_policy.h"
#include "batch_evolution.h"
#include "batch_purify.h"
#include "evolve_transfer.h"
#include "game_bindings.h"
#include "scene_cache.h"
#include "shared_metadata.h"
#include "runtime_bootstrap.h"
#include "runtime_transport.h"
#include <android/log.h>
#include <dlfcn.h>
#include <unistd.h>
#include <time.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <map>
#include <set>
#include <string>
#include <vector>
// Auto Showcase Enter (transport slot 33, "SC1|...") on the Unity owner thread.
// Every game symbol is resolved by name and then cross-checked against the 0.441.1 RVA table in
// game_bindings.h (MethodInfo->methodPointer must equal module base + RVA). A method that is missing, moved
// or whose parameters this executor cannot map to values it owns makes the feature stop with an explicit
// error instead of guessing. Never more than 5 simultaneous showcases or maxDaily (<= 50) attempts a day.
namespace {
using namespace pgr_shared_meta;
using namespace pgr_showcase;
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
bool initialized=false,busy=false;uint64_t owner=0;
const char *managed_context="managed call failed";
constexpr uint64_t kPaceMs=2500,kConfirmMs=15000,kHopSettleMs=8000,kHopWaitMs=180000,kTravelSlackMs=90000;
constexpr size_t kMaxStops=200;
uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
template<class F>F fn(void *p){require(p,"missing runtime export");return reinterpret_cast<F>(p);}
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
 static std::map<std::string,void*> cache;std::string key=std::string(ns)+"."+name;auto it=cache.find(key);if(it!=cache.end())return it->second;
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api,"metadata API");
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space=ns;q.name=name;q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult out{};require(api->resolve_class(&q,&out)==0,name);return cache[key]=const_cast<void*>(out.klass);
}
std::string typename_of(void *type){char *p=fn<char*(*)(void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
std::string class_name(void *k){return typename_of(fn<void*(*)(void*)>(boot.meta.class_get_type)(k));}
void *find_field(void *k,const char *name){return fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);}
void *find_method(void *k,const char *name,int count){
 void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);
 return m&&(count<0||fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==unsigned(count))?m:nullptr;
}
void *invoke(void *m,void *o,void **args=nullptr){
 void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);
 if(ex){char detail[512]{};auto format=reinterpret_cast<void(*)(void*,char*,int)>(dlsym(boot.handle,"il2cpp_format_exception"));if(format)format(ex,detail,sizeof(detail));
  __android_log_print(ANDROID_LOG_ERROR,"PGRazorShowcase","%s: %s",managed_context,detail);throw Failure{managed_context};}
 return v;
}
template<class T>T boxed(void *o,const char *type){require(o&&class_name(klass(o))==type,type);T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");memcpy(&v,p,sizeof(v));return v;}
std::string string(void *o){
 if(!o)return {};
 require(klass(o)==cls("System","String"),"string identity");int n=fn<int(*)(void*)>(exp("string_length"))(o);require(n>=0&&n<=512,"string bound");
 auto p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(o);std::string s;
 for(int i=0;i<n;i++){uint32_t c=p[i];if(c<128)s+=char(c);else s+='?';}
 return s;
}
void *h(unsigned id){return const_cast<void*>(md->opt_handles[id]);}
Root type_object(void *k){return Root(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k)));}
Root resolve(const char *ns,const char *name){
 void *contract=cls(ns,name);
 Root map(pgr_scene_map(h(H_IL_MAP),h(H_IL_FIND_M)));if(!map)return {};
 Root container(invoke(h(H_IL_CONTAINER_M),map.get()));if(!container)return {};
 Root target=type_object(contract);void *resolve_args[]={target.get()};return Root(invoke(h(H_IL_RESOLVE_M),container.get(),resolve_args));
}
std::string escape(const std::string &s){std::string out;for(unsigned char c:s){if(c=='"'||c=='\\')out+='\\';if(c>=32)out+=char(c);}return out;}

// Reads a member as a property getter first, then as a field of the expected type.
void *member_object(void *o,const char *base){
 std::string get=std::string("get_")+base;
 if(void *m=find_method(klass(o),get.c_str(),0))return invoke(m,o);
 void *f=find_field(klass(o),base);if(!f)return nullptr;
 void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;
}
double member_double(void *o,const char *base){
 std::string get=std::string("get_")+base;
 if(void *m=find_method(klass(o),get.c_str(),0))return boxed<double>(invoke(m,o),"System.Double");
 void *f=find_field(klass(o),base);require(f&&typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))=="System.Double",base);
 double v=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;
}
std::string member_string(void *o,const char *base){
 std::string get=std::string("get_")+base;
 if(void *m=find_method(klass(o),get.c_str(),0))return string(invoke(m,o));
 void *f=find_field(klass(o),base);if(!f)return {};
 require(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))=="System.String",base);
 void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return string(v);
}
template<class T>T field(void *o,const char *name,const char *type){
 void *f=find_field(klass(o),name);require(f&&typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))==type,name);
 T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;
}
int enum_value(void *o){require(o&&fn<bool(*)(void*)>(boot.meta.class_is_enum)(klass(o)),"enum value");int v=0;memcpy(&v,fn<void*(*)(void*)>(boot.runtime.object_unbox)(o),4);return v;}

// --- RVA-verified game methods ------------------------------------------------------------------
struct Bound {void *m=nullptr;bool is_static=false;};
Bound bind(void *k,const char *name,uint64_t rva){
 void *m=find_method(k,name,-1);require(m,name);
 const uintptr_t base=reinterpret_cast<uintptr_t>(boot.module_base);
 require(base&&rva<=UINTPTR_MAX-base,"Showcase module address overflow");
 const uintptr_t expected=base+uintptr_t(rva);
 uintptr_t actual=0;memcpy(&actual,m,sizeof(actual));
 require(rva!=0&&rva<boot.module_size&&actual==expected,"Showcase method moved; update the game profile");
 uint32_t implementation_flags=0;
 const uint32_t flags=fn<uint32_t(*)(void*,uint32_t*)>(boot.meta.method_get_flags)(m,&implementation_flags);
 return {m,(flags&0x10u)!=0};
}
struct Game {
 Bound all,nearest,best,fits,enter,limit,active,fort_id;Root service,buddy;bool open=false;
};
Game game;
std::set<uint64_t> restricted;

struct ArgCtx {void *pokemon=nullptr,*contest=nullptr,*stop=nullptr;std::string text;};
// Maps each parameter to a value this executor owns, by exact type. Anything else fails closed.
struct ArgPack {std::vector<void*> slots;std::vector<double> doubles;};
void build_args(void *m,const ArgCtx &c,ArgPack &pack){
 const unsigned n=fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m);require(n<=4,"Showcase signature");
 pack.doubles.assign(4,0.0);pack.slots.assign(n,nullptr);
 for(unsigned i=0;i<n;i++){
  const std::string t=typename_of(fn<void*(*)(void*,unsigned)>(boot.meta.method_get_param)(m,i));
  void *v=nullptr;
  if(t=="Holoholo.Rpc.PokemonProto"&&c.pokemon)v=c.pokemon;
  else if(t=="System.String"&&!c.text.empty())v=fn<void*(*)(const char*)>(boot.runtime.string_new)(c.text.c_str());
  else if(c.contest&&t==class_name(klass(c.contest)))v=c.contest;
  else if(c.stop&&t==class_name(klass(c.stop)))v=c.stop;
  require(v,"Showcase signature");pack.slots[i]=v;
 }
}
void *call_bound(const Bound &b,void *self,const ArgCtx &c){
 ArgPack pack;build_args(b.m,c,pack);
 return invoke(b.m,b.is_static?nullptr:self,pack.slots.empty()?nullptr:pack.slots.data());
}

void open_game(){
 if(game.open&&game.service)return;
 Root svc=resolve("Niantic.Holoholo.Contests","IContestService");
 if(!svc)svc=resolve("Niantic.Holoholo.Contests","ContestService");
 require(bool(svc),"Contest service unavailable");
 void *k=klass(svc.get());void *util=cls("Niantic.Holoholo.Contests","ContestUtils");
 game.all=bind(k,"GetAllPokestopsWithContests",PGR_GAME_BATCH_SHOWCASE_CPP_GET_ALL_POKESTOPS_RVA);
 game.nearest=bind(k,"GetNearestPokestopsWithContests",PGR_GAME_BATCH_SHOWCASE_CPP_GET_NEAREST_POKESTOPS_RVA);
 game.best=bind(k,"SelectBestEligiblePokemonInInventory",PGR_GAME_BATCH_SHOWCASE_CPP_SELECT_BEST_POKEMON_RVA);
 game.fits=bind(k,"PokemonFitsContestFocusesV2",PGR_GAME_BATCH_SHOWCASE_CPP_FITS_FOCUSES_RVA);
 game.enter=bind(k,"EnterPokemonInContest",PGR_GAME_BATCH_SHOWCASE_CPP_ENTER_POKEMON_RVA);
 game.limit=bind(k,"get_HasReachedPlayerEntryLimit",PGR_GAME_BATCH_SHOWCASE_CPP_ENTRY_LIMIT_RVA);
 game.active=bind(util,"DetermineActiveContest",PGR_GAME_BATCH_SHOWCASE_CPP_DETERMINE_ACTIVE_RVA);
 game.fort_id=bind(util,"GetFortIdFromContestId",PGR_GAME_BATCH_SHOWCASE_CPP_FORT_ID_FROM_CONTEST_RVA);
 require(!game.all.is_static&&!game.nearest.is_static&&!game.best.is_static&&!game.fits.is_static&&
         !game.enter.is_static&&!game.limit.is_static&&game.active.is_static&&game.fort_id.is_static,
         "Showcase service method static/instance mismatch");
 try{game.buddy=resolve("Niantic.Holoholo.Buddy","IBuddyPokemonService");}catch(const Failure&){game.buddy.reset();}
 game.service=std::move(svc);game.open=true;
}

uint64_t buddy_id_from_object(void *o){
 if(!o)return 0;
 void *k=klass(o);
 for(const char *name:{"BuddyPokemonId","id_"}){
  void *f=find_field(k,name);if(!f)continue;
  if(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))!="System.UInt64")continue;
  uint64_t id=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&id);if(id)return id;
 }
 for(const char *name:{"get_BuddyPokemonId","get_Id"}){
  void *m=find_method(k,name,0);if(!m)continue;
  if(typename_of(fn<void*(*)(void*)>(boot.meta.method_get_return_type)(m))!="System.UInt64")continue;
  void *v=invoke(m,o);if(v){uint64_t id=boxed<uint64_t>(v,"System.UInt64");if(id)return id;}
 }
 return 0;
}
uint64_t active_buddy_id(){
 if(!game.buddy)return 0;
 try{
  void *service=game.buddy.get(),*k=klass(service);
  if(void *has=find_method(k,"get_HasBuddy",0)){
   void *value=invoke(has,service);
   if(!boxed<bool>(value,"System.Boolean"))return 0;
  }
  for(const char *name:{"get_Pokemon","get_BuddyPokemon"}){
   if(void *m=find_method(k,name,0)){
    Root pokemon(invoke(m,service));uint64_t id=buddy_id_from_object(pokemon.get());if(id)return id;
   }
  }
  return buddy_id_from_object(service);
 }catch(const Failure&){return 0;}
}

// --- Permission / events ------------------------------------------------------------------------
struct Permission {Config cfg;bool valid=false,ok=false,coords=false;double lat=0,lon=0;};
Permission permission(){
 Permission p;auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
 if(!tr||!tr->sample||!tr->get_string||!tr->get_bool||!tr->get_double)return p;
 PgrRuntimeTransportSample a{},z{};char text[512]{};uint32_t len=0;int live=0,ready=0,hl=0,ho=0;double lat=0,lon=0;
 if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return p;
 Config c;const bool have=!tr->get_string(33,text,sizeof(text),&len)&&parse(text,len,c);
 tr->get_bool(9,&live);tr->get_bool(16,&ready);
 const bool got=!tr->get_double(0,&lat,&hl)&&!tr->get_double(1,&lon,&ho)&&hl==1&&ho==1&&std::fabs(lat)<=90&&std::fabs(lon)<=180;
 if(tr->sample(&z)||!z.snapshot_fresh||z.snapshot_seq!=a.snapshot_seq)return p;
 if(have)p.cfg=c;
 p.valid=have;p.ok=have&&live&&ready&&c.mode!=0;p.coords=got;p.lat=lat;p.lon=lon;
 return p;
}
void emit(const char *kind,const std::string &json){
 auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
 PgrRuntimeTransportString a[]={{kind,uint32_t(strlen(kind))},{json.c_str(),uint32_t(json.size())}};
 if(tr)tr->emit(19,nullptr,0,a,2);
}

// --- Session ------------------------------------------------------------------------------------
struct Stop {std::string fort_id,contest_id;double lat=0,lon=0;Root fort;};
struct Session {
 uint64_t token=0,started=0,next=0,since=0,seen_hop=0,hop_at=0,hop_wait=0,travel_deadline=0,travel_seq=0;
 std::string phase,message,account,sending_contest;
 std::vector<Stop> stops;size_t index=0;
 int attempts=0,completed=0,skipped=0,day_key=0;bool canceled=false,pending=false,scanned=false,hop_sent=false,travelling=false,anchored=false;
 double anchor_lat=0,anchor_lon=0;Root promise,sending;uint64_t sending_id=0;
};
Session ses;
bool active(){return ses.phase=="scanning"||ses.phase=="ready"||ses.phase=="running";}
void publish(const std::string &phase,const std::string &message,const std::string &extra=""){
 ses.phase=phase;ses.message=message;
 const uint64_t now=clock_ms();
 emit("batch-showcase","{\"kind\":\"batch-showcase\",\"token\":"+std::to_string(ses.token)+",\"phase\":\""+phase+"\",\"message\":\""+escape(message)+
  "\",\"total\":"+std::to_string(ses.stops.size())+",\"completed\":"+std::to_string(ses.completed)+",\"skipped\":"+std::to_string(ses.skipped)+
  ",\"elapsedMs\":"+std::to_string(ses.started?now-ses.started:0)+",\"attempts\":"+std::to_string(ses.attempts)+extra+"}");
}
void finish(const char *phase,const std::string &message){ses.promise.reset();ses.sending.reset();ses.pending=false;publish(phase,message);}

size_t array_length(void *a){size_t n=0;memcpy(&n,static_cast<char*>(a)+0x18,sizeof(n));return n;}
void collect(void *list,std::vector<Root> &out){
 if(!list)return;
 void *k=klass(list);const std::string name=class_name(k);
 if(name.find("[]")!=std::string::npos){
  const size_t n=std::min<size_t>(array_length(list),kMaxStops);
  for(size_t i=0;i<n;i++){void *e=nullptr;memcpy(&e,static_cast<char*>(list)+0x20+i*8,sizeof(e));if(e)out.emplace_back(e);}
  return;
 }
 require(name.find("System.Collections.Generic.List")==0,"Showcase stop list type");
 const int n=boxed<int>(invoke(find_method(k,"get_Count",0),list),"System.Int32");require(n>=0&&n<=5000,"Showcase stop count");
 for(int i=0;i<n&&out.size()<kMaxStops;i++){void *args[]={&i};void *e=invoke(find_method(k,"get_Item",1),list,args);if(e)out.emplace_back(e);}
}
double distance(const Permission &p,const Stop &s){return distance_m(p.lat,p.lon,s.lat,s.lon);}

void scan(const Permission &p){
 open_game();
 ses.stops.clear();ses.index=0;
 if(!ses.anchored){ses.anchored=true;ses.anchor_lat=p.lat;ses.anchor_lon=p.lon;}
 ArgCtx none;
 Root found(call_bound(p.cfg.scope==0?game.nearest:game.all,game.service.get(),none));
 std::vector<Root> raw;collect(found.get(),raw);
 for(auto &r:raw){
  void *fort=r.get();if(!fort)continue;
  if(void *data=find_method(klass(fort),"get_FortData",0)?invoke(find_method(klass(fort),"get_FortData",0),fort):nullptr)fort=data;
  Stop s;s.lat=member_double(fort,"Latitude");s.lon=member_double(fort,"Longitude");s.fort_id=member_string(fort,"FortId");
  s.contest_id=member_string(fort,"ContestId");
  if(!s.contest_id.empty()){
   ArgCtx context;context.text=s.contest_id;
   Root resolved(call_bound(game.fort_id,nullptr,context));
   if(resolved)s.fort_id=string(resolved.get());
  }
  if(s.fort_id.empty()||!in_scope(p.cfg,ses.anchor_lat,ses.anchor_lon,s.lat,s.lon))continue;
  s.fort=Root(fort);ses.stops.push_back(std::move(s));
 }
 std::sort(ses.stops.begin(),ses.stops.end(),[&](const Stop &a,const Stop &b){return distance(p,a)<distance(p,b);});
 ses.scanned=true;
}

bool authorized(const Permission &p){return p.valid&&p.ok&&p.cfg.token==ses.token&&p.cfg.mode==2&&!ses.canceled;}

// Re-reads the inventory row right before the call; everything here can change between ticks.
Facts gather(void *pokemon){
 Facts f;require(pokemon&&klass(pokemon)==cls("Holoholo.Rpc","PokemonProto"),"Pokemon identity");
 f.id=field<uint64_t>(pokemon,"id_","System.UInt64");
 f.is_egg=field<bool>(pokemon,"isEgg_","System.Boolean");f.favorite=field<bool>(pokemon,"favorite_","System.Boolean");
 f.unavailable=field<bool>(pokemon,"isBad_","System.Boolean");
 f.deployed=!string(field<void*>(pokemon,"deployedFortId_","System.String")).empty();
 f.in_gym=!string(field<void*>(pokemon,"deployedStationId_","System.String")).empty();
 void *contest_info_field=find_field(klass(pokemon),"pokemonContestInfo_");
 require(contest_info_field,"Pokemon contest state unavailable");
 void *contest_info_type=fn<void*(*)(void*)>(boot.meta.field_get_type)(contest_info_field);
 require(typename_of(contest_info_type)=="Holoholo.Rpc.PokemonContestInfoProto","Pokemon contest state type");
 void *contest_info_class=fn<void*(*)(void*)>(boot.meta.class_from_type)(contest_info_type);
 require(contest_info_class&&!fn<bool(*)(void*)>(boot.meta.class_is_valuetype)(contest_info_class),"Pokemon contest state reference");
 void *contest_info=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(pokemon,contest_info_field,&contest_info);
 if(contest_info){
  void *contest_id_field=find_field(klass(contest_info),"ContestId");
  require(contest_id_field&&typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(contest_id_field))=="System.String","Pokemon contest ID unavailable");
  void *contest_id=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(contest_info,contest_id_field,&contest_id);
  f.entered=!string(contest_id).empty();
 }
 f.buddy=f.id&&active_buddy_id()==f.id;
 f.restricted=restricted.count(f.id)!=0;
 return f;
}

void travel(const Permission &p,const Stop &s,double d){
 ++ses.travel_seq;char buf[96];
 std::snprintf(buf,sizeof(buf),",\"travel\":%llu,\"latitude\":%.7f,\"longitude\":%.7f",(unsigned long long)ses.travel_seq,s.lat,s.lon);
 publish("running","Walking to a showcase stop ("+std::to_string(int(d))+" m)",buf);
 ses.travelling=true;ses.travel_deadline=clock_ms()+uint64_t(d/0.8*1000)+kTravelSlackMs;(void)p;
}

int result_status(void *o,int depth=0){
 if(!o)return -1;
 void *k=klass(o);
 const std::string type=class_name(k);
 if(fn<bool(*)(void*)>(boot.meta.class_is_enum)(k)) {
  if(type.find("EnterPokemonResultStatus")==std::string::npos)return -1;
  return enum_value(o);
 }
 if(depth>=2)return -1;
 for(const char *name:{"get_Result","get_Value"}){
  if(void *m=find_method(k,name,0)){
   const std::string result_type=typename_of(fn<void*(*)(void*)>(boot.meta.method_get_return_type)(m));
   if(result_type.find("EnterPokemonResultStatus")!=std::string::npos)
    return enum_value(invoke(m,o));
   int v=result_status(invoke(m,o),depth+1);if(v>=0)return v;
  }
 }
 for(const char *name:{"result_","Result","value_","Value"}){
  if(void *f=find_field(k,name)){void *v=nullptr;void *t=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);
   void *fk=fn<void*(*)(void*)>(boot.meta.class_from_type)(t);
   if(fk&&fn<bool(*)(void*)>(boot.meta.class_is_enum)(fk)&&
      typename_of(t).find("EnterPokemonResultStatus")!=std::string::npos) {
    int e=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&e);return e;
   }
   if(fk&&!fn<bool(*)(void*)>(boot.meta.class_is_valuetype)(fk)){
    fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);int r=result_status(v,depth+1);if(r>=0)return r;
   }
  }
 }
 return -1;
}
bool promise_failed(Root &promise){
 if(!promise)return false;
 void *f=find_field(klass(promise.get()),"errorCalled");if(!f)return false;
 require(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))=="System.Boolean","Showcase promise error flag");
 bool v=false;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(promise.get(),f,&v);return v;
}
bool promise_pending(Root &promise){
 if(!promise)return false;
 void *k=klass(promise.get());
 if(void *m=find_method(k,"get_IsCompleted",0))
  return !boxed<bool>(invoke(m,promise.get()),"System.Boolean");
 for(const char *name:{"completeCalled","isCompleted","completed"}){
  if(void *f=find_field(k,name)){
   require(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))=="System.Boolean","Showcase promise completion flag");
   bool done=false;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(promise.get(),f,&done);return !done;
  }
 }
 return false;
}
std::string entered_contest(uint64_t id){
 Root bag=resolve("Niantic.Holoholo","IPokemonBag");require(bool(bag),"Pokemon storage unavailable");
 void *m=find_method(klass(bag.get()),"GetPokemon",1);require(m,"Pokemon lookup unavailable");
 void *args[]={&id};Root pokemon(invoke(m,bag.get(),args));if(!pokemon)return {};
 void *info_field=find_field(klass(pokemon.get()),"pokemonContestInfo_");require(info_field,"Pokemon contest state unavailable");
 void *info=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(pokemon.get(),info_field,&info);if(!info)return {};
 void *id_field=find_field(klass(info),"ContestId");require(id_field,"Pokemon contest ID unavailable");
 void *contest_id=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(info,id_field,&contest_id);
 return string(contest_id);
}

void next_stop(){++ses.index;ses.travelling=false;}

void run_step(const Permission &p){
 const uint64_t now=clock_ms();
 if(!p.coords)return;
 if(p.cfg.day_key!=ses.day_key){finish("done","The day changed; start again to use today's attempts");return;}
 if(!slots_left(p.cfg,ses.completed)){finish("done","Showcase limit reached ("+std::to_string(std::min(p.cfg.max_showcases,kMaxShowcases))+" active)");return;}
 if(!attempts_left(p.cfg,ses.attempts)){finish("done","Daily attempt cap reached");return;}
 if(ses.hop_sent){
  if(p.cfg.hop_seq>ses.seen_hop){ses.seen_hop=p.cfg.hop_seq;ses.hop_sent=false;ses.hop_at=now;ses.scanned=false;ses.travelling=false;
   publish("running","Timezone changed"+(p.cfg.zone.empty()?std::string():" ("+p.cfg.zone+")")+"; looking for showcases");}
  else if(now>ses.hop_wait)finish("done","No further timezone to visit");
  return;
 }
 if(ses.hop_at&&now<ses.hop_at+kHopSettleMs)return;
 if(!ses.scanned){scan(p);ses.hop_at=0;return;}
 if(ses.index>=ses.stops.size()){
  ses.hop_sent=true;ses.hop_wait=now+kHopWaitMs;ses.seen_hop=p.cfg.hop_seq;ses.stops.clear();ses.index=0;
  publish("running","No more showcases here; moving to the next timezone",",\"hop\":true");return;
 }
 if(now<ses.next)return;
 Stop &s=ses.stops[ses.index];
 const double d=distance(p,s);
 if(d>kEnterRangeM){
  if(!ses.travelling||now>ses.travel_deadline){
   if(ses.travelling){++ses.skipped;next_stop();publish("running","Could not reach a showcase stop; skipping it");return;}
   travel(p,s,d);
  }
  return;
 }
 ses.travelling=false;
 open_game();
 if(boxed<bool>(call_bound(game.limit,game.service.get(),ArgCtx()),"System.Boolean")){finish("done","Player entry limit reached");return;}
 ArgCtx ctx;ctx.stop=s.fort.get();ctx.text=s.contest_id.empty()?s.fort_id:s.contest_id;
 Root contest(call_bound(game.active,nullptr,ctx));
 if(!contest){++ses.skipped;next_stop();publish("running","Stop has no active showcase; skipped");return;}
 ctx.contest=contest.get();
 Root best(call_bound(game.best,game.service.get(),ctx));
 if(!best){++ses.skipped;next_stop();publish("running","No eligible Pokemon for this showcase; skipped");return;}
 ctx.pokemon=best.get();
 if(!boxed<bool>(call_bound(game.fits,game.service.get(),ctx),"System.Boolean")){++ses.skipped;next_stop();publish("running","Best Pokemon no longer fits the showcase; skipped");return;}
 Facts f=gather(best.get());
 if(const char *why=reject_reason(f)){++ses.skipped;next_stop();publish("running",std::string("Skipped: ")+why);return;}
 if(!authorized(permission()))return;
 ses.sending=Root(best.get());ses.sending_id=f.id;ses.sending_contest=s.contest_id;ses.since=now;ses.next=now+kPaceMs;
 ++ses.attempts;ses.pending=true;
 ses.promise=Root(call_bound(game.enter,game.service.get(),ctx));
 publish("running","Entering a Pokemon in a showcase");
}

void poll_entry(const Permission &p){
 const uint64_t now=clock_ms();
 if(promise_failed(ses.promise)){finish("error","Showcase entry declined by the game; stopped");return;}
 if(promise_pending(ses.promise)){require(now<ses.since+kConfirmMs,"showcase entry not confirmed; check the stop");return;}
 int status=result_status(ses.promise.get());
 if(status<0){
  const std::string current_contest=entered_contest(ses.sending_id);
  if(!current_contest.empty()&&(ses.sending_contest.empty()||current_contest==ses.sending_contest))status=kSuccess;
 }
 if(status<0){require(now<ses.since+kConfirmMs,"showcase entry not confirmed; check the stop");return;}
 ses.promise.reset();ses.pending=false;
 switch(classify(status)){
  case Outcome::Entered:++ses.completed;next_stop();publish(ses.canceled?"stopped":"running","Entered a showcase");break;
  case Outcome::Approach:ses.travelling=false;publish("running","Out of range; moving closer");break;
  case Outcome::SkipStop:++ses.skipped;next_stop();publish("running","Showcase is full; skipped");break;
  case Outcome::SkipPokemon:restricted.insert(ses.sending_id);++ses.skipped;next_stop();
   publish("running","Pokemon cannot enter this showcase; skipped");break;
  case Outcome::StopRun:finish("done","Player entry limit reached");break;
  default:finish("error","Unexpected showcase result "+std::to_string(status));break;
 }
 (void)p;
}

void begin(const Permission &p){
 const uint64_t now=clock_ms();
 Session fresh;fresh.token=p.cfg.token;fresh.started=now;fresh.day_key=p.cfg.day_key;fresh.seen_hop=p.cfg.hop_seq;ses=std::move(fresh);
 open_game();
 Root player=resolve("Niantic.Holoholo","IPlayerService");
 if(player){void *m=find_method(klass(player.get()),"get_PlayerId",0);if(m)ses.account=string(invoke(m,player.get()));}
 publish("scanning","Looking for showcases");
}
} // namespace

void pgr_showcase_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 try{
  auto p=permission();
  // Stop can arrive before the first tick of a session; acknowledge that token so Java does not wait for a drain.
  if(p.valid&&p.cfg.mode==0&&p.cfg.token&&p.cfg.token!=ses.token&&!ses.pending){ses=Session{};ses.token=p.cfg.token;publish("stopped","Auto Showcase Enter stopped");}
  if(!initialized){
   if(!p.ok)return;
   auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);
   require(api&&api->snapshot(&boot)==0,"runtime bootstrap");md=metadata;require(md,"shared metadata");owner=tid;initialized=true;
  }
  require(fn<void*(*)()>(boot.runtime.thread_current)()!=nullptr,"owner not attached");
  if(ses.token&&active()){
   if(!p.ok||p.cfg.token!=ses.token||p.cfg.mode==0)ses.canceled=true;
   Root player=resolve("Niantic.Holoholo","IPlayerService");
   if(!player||string(invoke(find_method(klass(player.get()),"get_PlayerId",0),player.get()))!=ses.account)ses.canceled=true;
  }
  if(ses.pending){poll_entry(p);return;}
  if(ses.canceled&&active()){finish("stopped","Auto Showcase Enter stopped");return;}
  if(!p.ok)return;
  // Yield to the other inventory automations; they own the Unity thread's pacing while they run.
  if(pgr_evolve_transfer_busy()||pgr_evolution_busy()||pgr_purify_busy())return;
  if(p.cfg.token!=ses.token){begin(p);return;}
  if(!active())return;
  if(ses.phase=="scanning"){
   if(!p.coords)return;
   if(!ses.scanned){scan(p);return;}
   if(p.cfg.mode==2){ses.started=clock_ms();publish("running","Starting showcase entries");}
   else publish("ready",ses.stops.empty()?"No showcases nearby":"Found "+std::to_string(ses.stops.size())+" showcase stop(s)");
   return;
  }
  if(ses.phase=="ready"){if(p.cfg.mode==2){ses.started=clock_ms();publish("running","Starting showcase entries");}return;}
  if(ses.phase=="running"&&authorized(p))run_step(p);
 }catch(const Failure &e){
  ses.promise.reset();ses.sending.reset();ses.pending=false;if(ses.token)publish("error",e.where);
 }catch(...){
  ses.promise.reset();ses.sending.reset();ses.pending=false;if(ses.token)publish("error","Auto Showcase Enter stopped after an unexpected error");
 }
}
void pgr_showcase_stop(uint64_t tid){
 if(!initialized||tid!=owner||tid!=uint64_t(gettid()))return;
 ses.canceled=true;ses.promise.reset();ses.sending.reset();ses.pending=false;game=Game{};
 if(ses.token)publish("stopped","Session ended; start again to continue");
}
bool pgr_showcase_busy(){return ses.pending||active();}
