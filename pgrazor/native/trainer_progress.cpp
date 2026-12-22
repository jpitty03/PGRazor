#include "trainer_progress.h"
#include "pokemon_dump.h"
#include "runtime_bootstrap.h"
#include "runtime_transport.h"
#include "scene_cache.h"
#include "shared_metadata.h"
#include "trainer_progress_policy.h"
#include <android/log.h>
#include <cmath>
#include <cstring>
#include <dlfcn.h>
#include <map>
#include <string>
#include <unistd.h>
#include <vector>
// One read of the trainer's statistics, medal goals and Pokedex per command. Read-only: it uses what the game
// already holds and sends no request. The Pokedex is read a part per tick, so the game does not stutter.
namespace {
using namespace pgr_shared_meta;
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
bool initialized=false;uint64_t owner=0;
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
std::string typename_of(void *type){char *p=fn<char*(*)(void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);for(size_t pos=0;(pos=s.find("`1<",pos))!=std::string::npos;)s.erase(pos,2);return s;}
void *field_of(void *o,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);return f;}
void *type_of(void *f){return fn<void*(*)(void*)>(boot.meta.field_get_type)(f);}
template<class T>T field(void *o,const char *name,const char *type){T v{};void *f=field_of(o,name);require(typename_of(type_of(f))==type,name);fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
void *method(void *k,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);require(fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==unsigned(count),name);return m;}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);if(ex){char detail[512]{};auto format=reinterpret_cast<void(*)(void*,char*,int)>(dlsym(boot.handle,"il2cpp_format_exception"));if(format)format(ex,detail,sizeof(detail));__android_log_print(ANDROID_LOG_ERROR,"PGRazorProgress","%s",detail);throw Failure{"The game could not answer"};}return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(klass(o),name,n),o,args);}
std::string string(void *o){
 if(!o)return {};require(klass(o)==cls("System","String"),"string identity");int n=fn<int(*)(void*)>(exp("string_length"))(o);require(n>=0&&n<=512,"string bound");auto p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(o);std::string s;
 for(int i=0;i<n;i++){uint32_t c=p[i];if(c>=0xd800&&c<=0xdbff){require(i+1<n&&p[i+1]>=0xdc00&&p[i+1]<=0xdfff,"invalid UTF16");c=0x10000+((c-0xd800)<<10)+(p[++i]-0xdc00);}else require(c<0xdc00||c>0xdfff,"invalid UTF16");
 if(c<128)s+=char(c);else if(c<2048){s+=char(0xc0|(c>>6));s+=char(0x80|(c&63));}else if(c<65536){s+=char(0xe0|(c>>12));s+=char(0x80|((c>>6)&63));s+=char(0x80|(c&63));}else{s+=char(0xf0|(c>>18));s+=char(0x80|((c>>12)&63));s+=char(0x80|((c>>6)&63));s+=char(0x80|(c&63));}}
 return s;
}
void *h(unsigned id){return const_cast<void*>(md->opt_handles[id]);}
Root type_object(void *k){return Root(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k)));}
Root resolve(void *contract){
 Root map(pgr_scene_map(h(H_IL_MAP),h(H_IL_FIND_M)));if(!map)return {};
 Root container(invoke(h(H_IL_CONTAINER_M),map.get()));if(!container)return {};
 Root target=type_object(contract);void *resolve_args[]={target.get()};return Root(invoke(h(H_IL_RESOLVE_M),container.get(),resolve_args));
}
Root resolve(const char *ns,const char *name){return resolve(cls(ns,name));}

template<class T>T unbox(void *o){require(o,"empty answer");T v{};memcpy(&v,fn<void*(*)(void*)>(boot.runtime.object_unbox)(o),sizeof(v));return v;}
template<class T>T value_of(void *o,void *f){T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
bool is_static(void *f){return fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10;}

constexpr int kSlot=32,kLastSpecies=1025,kSpeciesPerTick=60;
struct Work {uint64_t token=0;std::string json,dex;Root pokedex;void *seen=nullptr,*caught=nullptr,*shiny=nullptr,*lucky=nullptr;int next=0;} work;
uint64_t last_token=0;

void emit(const std::string &json){
 auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
 const char kind[]="trainer-progress";PgrRuntimeTransportString a[]={{kind,sizeof(kind)-1},{json.c_str(),uint32_t(json.size())}};
 if(!tr||tr->emit(19,nullptr,0,a,2))__android_log_print(ANDROID_LOG_WARN,"PGRazorProgress","result not sent");
}
void fail(const char *why){
 const std::string json="{\"token\":"+std::to_string(work.token)+",\"error\":"+pgr_pokemon_dump_json_string(why)+"}";work=Work{};emit(json);
}
// The numbers of a protobuf RepeatedField<int32>.
std::vector<int> ints(void *list){
 std::vector<int> out;if(!list)return out;
 const int n=field<int>(list,"count","System.Int32");require(n>=0&&n<=256,"number list");if(!n)return out;
 void *slots=field<void*>(list,"array","System.Int32[]");require(slots&&fn<size_t(*)(void*)>(exp("array_length"))(slots)>=size_t(n),"number list");
 out.resize(size_t(n));memcpy(out.data(),static_cast<char*>(slots)+0x20,size_t(n)*4);return out;
}
std::string array(const std::vector<int> &v){std::string s="[";for(size_t i=0;i<v.size();i++)s+=(i?",":"")+std::to_string(v[i]);return s+"]";}

// Every counter of the statistics by its own name, so Java decides which one belongs to which medal.
std::string statistics(){
 Root player=resolve("Niantic.Holoholo","IPlayerService");require(bool(player),"The player is not ready yet");
 Root stats(call(player.get(),"get_PlayerStats"));require(bool(stats),"The game has no statistics yet");
 auto next_field=fn<void*(*)(void*,void**)>(exp("class_get_fields"));auto name_of=fn<const char*(*)(void*)>(exp("field_get_name"));
 std::string out;void *iter=nullptr;
 while(void *f=next_field(klass(stats.get()),&iter)){
  if(is_static(f))continue;
  const std::string type=typename_of(type_of(f)),name=name_of(f);std::string value;
  if(type=="System.Int32")value=std::to_string(value_of<int>(stats.get(),f));
  else if(type=="System.Int64")value=std::to_string(value_of<int64_t>(stats.get(),f));
  else if(type=="System.Single"){const float v=value_of<float>(stats.get(),f);if(!std::isfinite(v))continue;value=std::to_string(v);}
  else if(name=="NumPokemonCaughtByType"&&type=="Niantic.Protobuf.Collections.RepeatedField<System.Int32>")value=array(ints(value_of<void*>(stats.get(),f)));
  else continue;
  out+=(out.empty()?"":",")+pgr_pokemon_dump_json_string(name)+":"+value;
 }
 require(!out.empty(),"The game has no statistics yet");return "{"+out+"}";
}
// The Game Master's settings of one medal, or null. The table is Type -> key -> message (see form_costume.cpp).
Root medal_table(){
 Root gm=resolve("","IGameMasterData");require(gm&&unbox<bool>(call(gm.get(),"get_IsReady")),"The game data is not ready yet");
 auto fields=fn<void*(*)(void*,void**)>(exp("class_get_fields"));auto parent=fn<void*(*)(void*)>(exp("class_get_parent"));
 for(void *k=klass(gm.get());k;k=parent(k)){
  void *iter=nullptr;
  while(void *f=fields(k,&iter)){
   if(is_static(f)||typename_of(type_of(f)).rfind("Niantic.Holoholo.Collections.DefaultDictionary",0)!=0||typename_of(type_of(f)).find("<System.Type,")==std::string::npos)continue;
   Root table(value_of<void*>(gm.get(),f));require(bool(table),"medal settings");
   Root type=type_object(cls("Holoholo.Rpc","BadgeSettingsProto"));void *inner=nullptr;void *a[]={type.get(),&inner};
   if(unbox<bool>(call(table.get(),"TryGetValue",2,a))&&inner)return Root(inner);
   return {};
  }
 }
 return {};
}
std::string medals(){
 Root table=medal_table(),service=resolve("Niantic.Holoholo.Badges","IBadgeService");require(bool(table),"The game has no medal goals yet");
 void *ids=cls("Holoholo.Rpc","HoloBadgeType"),*number=cls("System","Int32");
 auto next_field=fn<void*(*)(void*,void**)>(exp("class_get_fields"));auto name_of=fn<const char*(*)(void*)>(exp("field_get_name"));
 std::string out;void *iter=nullptr;
 while(void *f=next_field(ids,&iter)){
  if((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)!=0x8050)continue;
  int id=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&id);
  if(!pgr_progress::lasting_medal(id))continue;
  void *settings=nullptr;
  for(void *k:{ids,number}){
   Root key(fn<void*(*)(void*,void*)>(boot.runtime.value_box)(k,&id));void *a[]={key.get(),&settings};
   if(unbox<bool>(call(table.get(),"TryGetValue",2,a))&&settings)break;
   settings=nullptr;
  }
  if(!settings)continue;
  Root row(settings);const std::vector<int> goals=ints(field<void*>(row.get(),"Targets","Niantic.Protobuf.Collections.RepeatedField<System.Int32>"));
  int rank=-1;if(service){void *a[]={&id};rank=unbox<int>(call(service.get(),"GetPlayerBadgeRank",1,a));}
  out+=(out.empty()?"":",")+std::string("{\"id\":")+std::to_string(id)+",\"name\":"+pgr_pokemon_dump_json_string(name_of(f))+",\"rank\":"+std::to_string(rank)+",\"goals\":"+array(goals)+"}";
 }
 require(!out.empty(),"The game has no medal goals yet");return "["+out+"]";
}
// The one-number overload of a Pokedex question.
void *asks(void *k,const char *name){
 auto next=fn<void*(*)(void*,void**)>(exp("class_get_methods"));auto name_of=fn<const char*(*)(void*)>(exp("method_get_name"));
 for(void *c=k;c;c=fn<void*(*)(void*)>(exp("class_get_parent"))(c)){
  void *iter=nullptr;
  while(void *m=next(c,&iter)){
   if(strcmp(name_of(m),name)||fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=1)continue;
   if(typename_of(fn<void*(*)(void*,unsigned)>(boot.meta.method_get_param)(m,0))!="System.Int32")continue;
   require(typename_of(fn<void*(*)(void*)>(boot.meta.method_get_return_type)(m))=="System.Boolean",name);return m;
  }
 }
 throw Failure{name};
}
void start(){
 work.json=",\"stats\":"+statistics()+",\"medals\":"+medals();
 work.pokedex=resolve("Niantic.Holoholo","IPokedex");require(bool(work.pokedex),"The Pokedex is not ready yet");
 void *k=klass(work.pokedex.get());
 work.seen=asks(k,"HasEncountered");work.caught=asks(k,"HasCaptured");work.shiny=asks(k,"HasShinyCaptured");work.lucky=asks(k,"HasLuckyCaptured");
 work.next=1;
}
void species(){
 for(int i=0;i<kSpeciesPerTick&&work.next<=kLastSpecies;i++,work.next++){
  int id=work.next;void *a[]={&id};
  auto ask=[&](void *m){return unbox<bool>(invoke(m,work.pokedex.get(),a));};
  const bool caught=ask(work.caught);
  work.dex+=pgr_progress::dex_mark(caught||ask(work.seen),caught,caught&&ask(work.shiny),caught&&ask(work.lucky));
 }
 if(work.next<=kLastSpecies)return;
 const std::string json="{\"token\":"+std::to_string(work.token)+work.json+",\"dex\":\""+work.dex+"\"}";work=Work{};emit(json);
}
uint64_t command(){
 auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));if(!tr)return 0;
 PgrRuntimeTransportSample a{};char text[1200]{};uint32_t len=0;int live=0,ready=0;
 if(tr->sample(&a)||!a.snapshot_fresh||a.fault||tr->get_string(kSlot,text,sizeof(text),&len))return 0;
 tr->get_bool(9,&live);tr->get_bool(16,&ready);return live&&ready?pgr_progress::parse(text,len):0;
}
} // namespace

void pgr_trainer_progress_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 try{
  if(work.token){species();return;}
  const uint64_t token=command();if(!token||token==last_token)return;
  last_token=token;work.token=token;
  if(!initialized){
   auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);
   require(api&&api->snapshot(&boot)==0,"runtime bootstrap");md=metadata;require(md,"shared metadata");owner=tid;initialized=true;
  }
  start();
 }catch(const Failure &e){fail(e.where);}catch(...){fail("The read stopped after an unexpected error");}
}
