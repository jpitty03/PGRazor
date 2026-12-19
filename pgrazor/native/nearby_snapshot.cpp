#include "nearby_snapshot.h"
#include "scene_cache.h"
#include "nearby_policy.h"
#include "game_bindings.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include <cstring>
#include <cmath>
#include <cstdio>
#include <dlfcn.h>
#include <map>
#include <string>
#include <time.h>
#include <unistd.h>
#include <utility>
#include <vector>
// Nearby Pokemon reader (see nearby_snapshot.h). Runs on the proven Unity owner thread from the encounter
// host tick. Calls only read-only managed members: FindObjectsOfType, get_Destroyed, get_EncounterId,
// get_PokemonId, get_PokemonDisplay, get_Cp and the three IV getters, plus field reads.
namespace {
extern "C" int pgr_map_requested_catch(void*,int,uint64_t);
using namespace pgr_nearby;
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
PgrBootBinding boot{};
bool initialized=false,busy=false,faulted=false;uint64_t owner=0;
uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
template<class F>F fn(const void *p){require(p,"missing runtime export");return reinterpret_cast<F>(const_cast<void*>(p));}
void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
// A temporary GC root, released when it goes out of scope (always before the event is published).
struct Root {
 uintptr_t h=0;
 Root()=default;explicit Root(void *v){if(v){h=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(v,0);require(h,"GC root");}}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;
 ~Root(){if(h)fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);}
 void *get()const{return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
 explicit operator bool()const{return get()!=nullptr;}
};
void *klass(void *o){require(o,"null object");return fn<void*(*)(void*)>(boot.runtime.object_get_class)(o);}
void *cls(const char *ns,const char *name){
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api,"metadata API");
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space=ns;q.name=name;q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult out{};require(api->resolve_class(&q,&out)==0,name);return const_cast<void*>(out.klass);
}
std::string typename_of(void *type){char *p=fn<char*(*)(void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
// Instance methods and fields, resolved once per class and verified (parameter count, field type).
std::map<std::pair<void*,std::string>,void*> methods,fields;
void *method(void *k,const char *name,int count){
 auto key=std::make_pair(k,std::string(name));auto it=methods.find(key);if(it!=methods.end())return it->second;
 void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);
 require(fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==unsigned(count),name);return methods[key]=m;
}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name){return invoke(method(klass(o),name,0),o);}
template<class T>T unbox(void *o){require(o,"null result");T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");std::memcpy(&v,p,sizeof(v));return v;}
template<class T>T at(void *o,size_t off){T v{};std::memcpy(&v,static_cast<char*>(o)+off,sizeof(v));return v;}
// type == nullptr: the field must be an enum (read as its int32 value).
void *field_info(void *k,const char *name,const char *type){
 auto key=std::make_pair(k,std::string(name));auto it=fields.find(key);if(it!=fields.end())return it->second;
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);
 require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);  // not static
 void *t=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);
 if(type)require(typename_of(t)==type,name);
 else{void *ek=fn<void*(*)(void*)>(boot.meta.class_from_type)(t);require(ek&&fn<bool(*)(void*)>(exp("class_is_enum"))(ek),name);}
 return fields[key]=f;
}
template<class T>T field(void *o,const char *name,const char *type){T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,field_info(klass(o),name,type),&v);return v;}
int32_t enum_field(void *o,const char *name){int32_t v=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,field_info(klass(o),name,nullptr),&v);return v;}
// The name of an enum field's value, read from the game's own enum.
std::string enum_name(void *o,const char *name){
 void *f=field_info(klass(o),name,nullptr);void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 int value=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&value);void *iter=nullptr;
 while(auto e=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(k,&iter)){
  if((fn<int(*)(void*)>(boot.meta.field_get_flags)(e)&0x8050)!=0x8050)continue;int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(e,&n);
  if(n==value)return fn<const char*(*)(void*)>(exp("field_get_name"))(e);}
 return "Unknown";
}
Root type_object(void *k){return Root(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k)));}
// The offset of the one instance field of this type on WildMapPokemon (its names change with the game).
size_t offset_by_type(void *wild_class,const char *type){
 void *iter=nullptr;int found=0;size_t offset=0;
 while(auto f=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(wild_class,&iter)){
  if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
  if(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))!=type)continue;
  offset=fn<size_t(*)(void*)>(exp("field_get_offset"))(f);++found;
 }
 require(found==1&&offset>=0x10&&offset<0x1000,type);return offset;
}
const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}

bool configured(Command &c){
 c=Command{};auto tr=transport();PgrRuntimeTransportSample a{};char s[96];uint32_t n=0;
 if(!tr||tr->sample(&a)||!a.snapshot_fresh||a.fault||tr->get_string(28,s,sizeof(s),&n)||n>sizeof(s))return false;
 return parse_command(s,n,c);
}

struct State {
 uint64_t session=0,seq=0,next=0,stopped_session=0;std::string last_error;
 bool finder_unsorted=false;void *wild_class=nullptr,*finder=nullptr,*get_id=nullptr,*get_destroyed=nullptr,*int64_class=nullptr;size_t proto_offset=0,response_offset=0;
} st;

void emit(const char *kind,const std::string &json){
 auto tr=transport();if(!tr)return;
 PgrRuntimeTransportString s[]={{kind,uint32_t(std::strlen(kind))},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,s,2);
}
void publish(Status status,bool complete,const std::string &message,const std::vector<Row> &rows){
 emit("nearby",snapshot_json(st.session,++st.seq,status,complete,message,rows));
}
// Logged once per distinct problem (the snapshots themselves are not logged).
void report(const std::string &message){
 if(message==st.last_error)return;st.last_error=message;
 emit("nearby-status","{\"session\":"+std::to_string(st.session)+",\"message\":"+quote(message)+"}");
}

void resolve(){
 if(st.wild_class)return;
 void *wild=cls("Niantic.Holoholo.Map","WildMapPokemon");
 // The unsorted search when the game has it (same active objects, cheaper); else FindObjectsOfType(Type, false).
 st.finder=pgr_scene_find_all_method();st.finder_unsorted=st.finder!=nullptr;
 if(!st.finder)st.finder=method(cls("UnityEngine","Object"),"FindObjectsOfType",2);
 st.get_id=method(wild,"get_EncounterId",0);st.get_destroyed=method(wild,"get_Destroyed",0);
 st.proto_offset=offset_by_type(wild,"Holoholo.Rpc.WildPokemonProto");
 st.response_offset=offset_by_type(wild,"Holoholo.Rpc.EncounterOutProto");
 st.wild_class=wild;
}

// Display values are optional: a missing or changed field leaves them unknown.
void read_display(void *pokemon,Row &r){
 try{
  Root display(call(pokemon,"get_PokemonDisplay"));if(!display)return;
  r.form=enum_field(display.get(),"Form");r.has_form=true;
  r.costume=enum_field(display.get(),"Costume");r.has_costume=true;
  r.gender=enum_field(display.get(),"Gender");r.has_gender=true;
 }catch(const Failure&){r.has_form=r.has_costume=r.has_gender=false;}
}
// This account's own cached encounter answer, if the game holds a successful one for this same ID.
void read_own(void *wild,Row &r){
 void *raw=at<void*>(wild,st.response_offset);if(!raw)return;
 try{
  Root response(raw);
  if(enum_name(response.get(),"Status")!="EncounterSuccess")return;
  Root proto(field<void*>(response.get(),"Pokemon","Holoholo.Rpc.WildPokemonProto"));if(!proto)return;
  if(field<uint64_t>(proto.get(),"EncounterId","System.UInt64")!=r.id)return;
  Root pokemon(field<void*>(proto.get(),"Pokemon","Holoholo.Rpc.PokemonProto"));if(!pokemon)return;
  if(unbox<int32_t>(call(pokemon.get(),"get_PokemonId"))!=r.species)return;
  Root display(call(pokemon.get(),"get_PokemonDisplay"));if(!display)return;
  const bool shiny=field<uint8_t>(display.get(),"Shiny","System.Boolean")!=0;
  set_details(r,unbox<int32_t>(call(pokemon.get(),"get_Cp")),unbox<int32_t>(call(pokemon.get(),"get_IndividualAttack")),
              unbox<int32_t>(call(pokemon.get(),"get_IndividualDefense")),unbox<int32_t>(call(pokemon.get(),"get_IndividualStamina")),shiny);
  try{
   r.multiplier=field<float>(pokemon.get(),PGR_GAME_QUICKBALL_METADATA_H_CPMULTIPLIER__NAME,"System.Single")+
      field<float>(pokemon.get(),PGR_GAME_QUICKBALL_METADATA_H_ADDITIONALCPMULTIPLIER__NAME,"System.Single");
  }catch(const Failure&){}
 }catch(const Failure&){r.has_cp=r.has_iv=r.has_shiny=false;}
}
// The map Pokemon's own despawn time (MapPokemon.DespawnTime, a nullable Int64 of epoch ms) when the map
// proto has none. Kept only when it is plausible against the wall clock; anything else stays unknown.
int64_t despawn_time(void *wild){
 try{
  if(!st.int64_class)st.int64_class=cls("System","Int64");
  void *boxed=call(wild,"get_DespawnTime");if(!boxed||klass(boxed)!=st.int64_class)return 0;
  const int64_t v=unbox<int64_t>(boxed);
  timespec wall{};clock_gettime(CLOCK_REALTIME,&wall);const int64_t now=int64_t(wall.tv_sec)*1000+wall.tv_nsec/1000000;
  return plausible_expiry(v,now)?v:0;
 }catch(const Failure&){return 0;}
}
// One wild Pokemon. False = not a displayable sighting (gone, not filled in yet); a Failure = could not be read.
bool read_row(void *wild,Row &r){
 if(unbox<bool>(invoke(st.get_destroyed,wild)))return false;
 r.id=unbox<uint64_t>(invoke(st.get_id,wild));if(!r.id)return false;
 Root proto(at<void*>(wild,st.proto_offset));if(!proto)return false;
 r.lat=field<double>(proto.get(),"Latitude","System.Double");r.lon=field<double>(proto.get(),"Longitude","System.Double");
 if(!valid_position(r.lat,r.lon))return false;
 Root pokemon(field<void*>(proto.get(),"Pokemon","Holoholo.Rpc.PokemonProto"));if(!pokemon)return false;
 r.species=unbox<int32_t>(call(pokemon.get(),"get_PokemonId"));if(r.species<1||r.species>2000)return false;
 try{r.expires_ms=expiry_ms(field<int64_t>(proto.get(),"LastModifiedMs","System.Int64"),field<int32_t>(proto.get(),"TimeTillHiddenMs","System.Int32"));}
 catch(const Failure&){r.expires_ms=0;}
 if(!r.expires_ms)r.expires_ms=despawn_time(wild);
 read_display(pokemon.get(),r);
 read_own(wild,r);
 return true;
}

uint64_t last_request=0;
void requested_catch(const Command &c,uint64_t tid){
 if(!c.request||c.request==last_request)return;
 last_request=c.request;
 int accepted=0;
 try{
  Root type=type_object(st.wild_class);bool inactive=false;int32_t unsorted=0;
  void *args[]={type.get(),st.finder_unsorted?static_cast<void*>(&unsorted):static_cast<void*>(&inactive)};
  Root list(invoke(st.finder,nullptr,args));
  if(list){
   uintptr_t n=at<uintptr_t>(list.get(),0x18);
   if(n<=kMaxObjects)for(uintptr_t i=0;i<n;i++){
    void *p=at<void*>(list.get(),0x20+i*8);
    if(!p||klass(p)!=st.wild_class)continue;
    Root wild(p);
    if(!unbox<bool>(invoke(st.get_destroyed,wild.get()))&&
       unbox<uint64_t>(invoke(st.get_id,wild.get()))==c.encounter){
     accepted=pgr_map_requested_catch(wild.get(),c.action,tid);break;
    }
   }
  }
 }catch(...){}
 emit("aod-catch-request","{\"request\":"+std::to_string(c.request)+",\"accepted\":"+(accepted?"true":"false")+"}");
}
void snapshot(uint64_t now){
 resolve();
 std::vector<Row> rows;bool complete=true;
 {
  Root type=type_object(st.wild_class);bool inactive=false;int32_t unsorted=0;
  void *args[]={type.get(),st.finder_unsorted?static_cast<void*>(&unsorted):static_cast<void*>(&inactive)};
  Root list(invoke(st.finder,nullptr,args));require(bool(list),"map Pokemon list");
  const uintptr_t n=at<uintptr_t>(list.get(),0x18);require(n<=kMaxObjects,"map Pokemon count");
  for(uintptr_t i=0;i<n;++i){
   if(rows.size()>=kMaxRows||clock_ms()-now>kTimeBudgetMs){complete=false;break;}
   void *p=at<void*>(list.get(),0x20+i*8);  // re-read from the rooted array each time
   if(!p||klass(p)!=st.wild_class)continue;
   Root wild(p);Row r;
   try{if(read_row(wild.get(),r))rows.push_back(r);}
   catch(const Failure&){complete=false;}
  }
 }  // every temporary root is released here, before anything is published
 publish(rows.empty()?(complete?Status::Empty:Status::Unavailable):Status::Ready,complete,
         complete?"":"Some loaded Pokémon could not be read",rows);
}
}  // namespace

// Publish only the selected account's successful encounter response.
extern "C" void pgr_aod_pokemon_details(uint64_t id,void *raw){
 try{
  if(!raw||enum_name(raw,"Status")!="EncounterSuccess")return;
  Root proto(field<void*>(raw,"Pokemon","Holoholo.Rpc.WildPokemonProto"));if(!proto)return;
  if(field<uint64_t>(proto.get(),"EncounterId","System.UInt64")!=id)return;
  Root pokemon(field<void*>(proto.get(),"Pokemon","Holoholo.Rpc.PokemonProto"));if(!pokemon)return;
  Row r;r.id=id;
  set_details(r,unbox<int32_t>(call(pokemon.get(),"get_Cp")),unbox<int32_t>(call(pokemon.get(),"get_IndividualAttack")),
    unbox<int32_t>(call(pokemon.get(),"get_IndividualDefense")),unbox<int32_t>(call(pokemon.get(),"get_IndividualStamina")),false);
  try{
   r.multiplier=field<float>(pokemon.get(),PGR_GAME_QUICKBALL_METADATA_H_CPMULTIPLIER__NAME,"System.Single")+
      field<float>(pokemon.get(),PGR_GAME_QUICKBALL_METADATA_H_ADDITIONALCPMULTIPLIER__NAME,"System.Single");
  }catch(const Failure&){}
  std::string json="{\"id\":"+quote(std::to_string(id));
  if(r.has_iv)json+=",\"attack\":"+std::to_string(r.attack)+",\"defense\":"+std::to_string(r.defense)+",\"stamina\":"+std::to_string(r.stamina);
  if(r.multiplier>0&&std::isfinite(r.multiplier)){
   char value[40];std::snprintf(value,sizeof(value),",\"multiplier\":%.8f",double(r.multiplier));json+=value;
  }
  emit("aod-pokemon-details",json+"}");
 }catch(...){}
}

void pgr_nearby_tick(uint64_t tid,const PgrSharedMetadataOutput *){
 if(busy||faulted||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 Command c;
 if(!configured(c)||!c.on){st.next=0;return;}
 const uint64_t now=clock_ms();
 if(c.session!=st.session){st.session=c.session;st.seq=0;st.next=0;st.last_error.clear();}
 if(c.session==st.stopped_session||now<st.next)return;
 if(!pgr_scene_claim())return;  // another scene search already ran this frame: next frame
 st.next=now+kIntervalMs;
 try{
  if(!initialized){
   auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);
   require(api&&api->snapshot(&boot)==0,"runtime unavailable");owner=tid;initialized=true;
  }
  require(fn<void*(*)()>(boot.runtime.thread_current)()!=nullptr,"owner thread not attached");
  resolve();
  requested_catch(c,tid);
  snapshot(now);
  st.last_error.clear();
 }catch(const Failure &f){
  // Unsupported metadata or an unreadable list: say so, and stop reading for this session only.
  st.stopped_session=c.session;
  const std::string message=std::string("Nearby unavailable: ")+f.where;
  publish(Status::Unavailable,false,message,{});report(message);
 }catch(...){faulted=true;publish(Status::Unavailable,false,"Nearby stopped after an unexpected error",{});report("Nearby stopped after an unexpected error");}
}

void pgr_nearby_stop(uint64_t tid){
 if(!initialized||tid!=owner||tid!=uint64_t(gettid()))return;
 st.next=0;st.seq=0;st.session=0;st.stopped_session=0;st.last_error.clear();
}
