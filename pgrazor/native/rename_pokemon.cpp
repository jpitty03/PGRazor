#include "rename_pokemon.h"
#include "rename_policy.h"
#include "pokemon_dump.h"
#include "pvp_keep.h"
#include "runtime_bootstrap.h"
#include "runtime_transport.h"
#include "scene_cache.h"
#include "shared_metadata.h"
#include <android/log.h>
#include <cstring>
#include <dlfcn.h>
#include <map>
#include <string>
#include <time.h>
#include <unistd.h>
// Java (RenamePokemon) decides the names and the pace. This side does one command at a time: it checks that
// the Pokemon still has the old name, asks the game's own bag to rename it, and reports the result only after
// the bag shows the new name. It never retries. Storage clean-up (CleanupPokemon) uses the same slot to put a tag
// on Pokemon or to take it off.
namespace {
using namespace pgr_shared_meta;
using pgr_rename::Command;
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
bool initialized=false;uint64_t owner=0;
constexpr int kSlot=32,kRankTries=5;
constexpr uint64_t kAnswerMs=20000,kConfirmMs=10000;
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
std::string typename_of(void *type){char *p=fn<char*(*)(void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);for(size_t pos=0;(pos=s.find("`1<",pos))!=std::string::npos;)s.erase(pos,2);return s;}
void *field_of(void *o,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);return f;}
void *type_of(void *f){return fn<void*(*)(void*)>(boot.meta.field_get_type)(f);}
template<class T>T field(void *o,const char *name,const char *type){T v{};void *f=field_of(o,name);require(typename_of(type_of(f))==type,name);fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
void *method(void *k,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);require(fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==unsigned(count),name);return m;}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);if(ex){char detail[512]{};auto format=reinterpret_cast<void(*)(void*,char*,int)>(dlsym(boot.handle,"il2cpp_format_exception"));if(format)format(ex,detail,sizeof(detail));__android_log_print(ANDROID_LOG_ERROR,"PGRazorRename","%s: %s","rename",detail);throw Failure{"rename"};}return v;}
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
void *new_string(const std::string &s){void *v=fn<void*(*)(const char*)>(boot.runtime.string_new)(s.c_str());require(v,"name text");return v;}

Root bag(){Root b=resolve("Niantic.Holoholo","IPokemonBag");require(bool(b),"Pokemon storage unavailable");return b;}
Root find(Root &storage,uint64_t id){void *a[]={&id};Root p(call(storage.get(),"GetPokemon",1,a));if(p)require(klass(p.get())==cls("Holoholo.Rpc","PokemonProto"),"Pokemon identity");return p;}
std::string nickname(Root &p){return string(field<void*>(p.get(),"nickname_","System.String"));}

struct Work {Command cmd;Root promise;uint64_t since=0;size_t next=0;int tries=0;std::string rows;bool confirming=false,busy=false;Root tag;uint64_t tag_id=0;std::vector<uint64_t> changed;int step=0;} work;
uint64_t last_token=0,last_number=0;

void emit(const std::string &json){
 auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
 const char kind[]="pokemon-rename";PgrRuntimeTransportString a[]={{kind,sizeof(kind)-1},{json.c_str(),uint32_t(json.size())}};
 if(!tr||tr->emit(19,nullptr,0,a,2))__android_log_print(ANDROID_LOG_WARN,"PGRazorRename","result not sent");
}
std::string head(){return "{\"token\":"+std::to_string(work.cmd.token)+",\"number\":"+std::to_string(work.cmd.number);}
void finish(const char *result,const std::string &message){
 const std::string json=head()+",\"result\":\""+result+"\",\"message\":"+pgr_pokemon_dump_json_string(message)+"}";
 work=Work{};emit(json);
}

// "Success" or the game's reason. The answer is the Result enum itself, or a response with a Result field.
std::string answer(){
 void *o=work.promise.get(),*f=field_of(o,"completedValue"),*k=fn<void*(*)(void*)>(boot.meta.class_from_type)(type_of(f));require(k,"rename answer");
 int code=0;Root response;
 if(fn<bool(*)(void*)>(boot.meta.class_is_valuetype)(k)){
  require(fn<bool(*)(void*)>(boot.meta.class_is_enum)(k),"rename answer type");
  fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&code);
 }else{
  void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);require(v,"empty rename answer");response=Root(v);
  void *r=field_of(v,"Result");k=fn<void*(*)(void*)>(boot.meta.class_from_type)(type_of(r));require(k&&fn<bool(*)(void*)>(boot.meta.class_is_enum)(k),"rename result type");
  fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(response.get(),r,&code);
 }
 auto next_field=fn<void*(*)(void*,void**)>(exp("class_get_fields"));auto name_of=fn<const char*(*)(void*)>(exp("field_get_name"));void *iter=nullptr;
 while(void *l=next_field(k,&iter)){
  if((fn<int(*)(void*)>(boot.meta.field_get_flags)(l)&0x8050)!=0x8050)continue;
  int v=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(l,&v);if(v==code)return name_of(l);
 }
 return "result "+std::to_string(code);
}

void start(){
 Root storage=bag();Root p=find(storage,work.cmd.ids[0]);
 if(!p){finish("skipped","No longer in storage");return;}
 if(field<bool>(p.get(),"isEgg_","System.Boolean")){finish("skipped","Egg");return;}
 if(nickname(p)!=work.cmd.from){finish("skipped","The name changed since the preview");return;}
 Root name(new_string(work.cmd.to));void *args[]={p.get(),name.get()};
 work.promise=Root(call(storage.get(),"NicknamePokemon",2,args));require(bool(work.promise),"The rename was sent without an answer. Check this Pokemon");
 work.since=clock_ms();
}
void poll(){
 if(!work.confirming){
  require(!field<bool>(work.promise.get(),"errorCalled","System.Boolean"),"The game could not send the rename");
  if(!field<bool>(work.promise.get(),"completeCalled","System.Boolean")){require(clock_ms()<work.since+kAnswerMs,"No answer to the rename. Check this Pokemon");return;}
  const std::string result=answer();
  if(result!="Success"){finish("error","The game refused the name ("+result+")");return;}
  work.promise.reset();work.confirming=true;work.since=clock_ms();
 }
 Root storage=bag();Root p=find(storage,work.cmd.ids[0]);
 if(p&&nickname(p)==work.cmd.to){finish("done","");return;}
 require(clock_ms()<work.since+kConfirmMs,"Storage does not show the new name. Check this Pokemon");
}
// One Pokemon per tick: a rank costs a pass over all IV combinations for each evolution and league.
void ranks(){
 if(work.next<work.cmd.ids.size()){
  const uint64_t id=work.cmd.ids[work.next++];Root storage=bag();Root p=find(storage,id);PgrPvpBest best{};
  // Left out when it cannot be checked, so that Storage clean-up keeps it.
  const bool known=p&&pgr_pvp_iv_ranks&&pgr_pvp_iv_ranks(p.get(),field<int>(p.get(),"individualAttack_","System.Int32"),field<int>(p.get(),"individualDefense_","System.Int32"),field<int>(p.get(),"individualStamina_","System.Int32"),owner,&best);
  if(!known){if(p&&pgr_pvp_iv_ranks&&++work.tries<kRankTries)work.next--;else work.tries=0;return;}
  work.tries=0;
  work.rows+=(work.rows.empty()?"\"":",\"")+std::to_string(id)+"\":["+std::to_string(best.rank[0])+","+std::to_string(best.rank[1])+"]";
  return;
 }
 const std::string json=head()+",\"result\":\"ranks\",\"ranks\":{"+work.rows+"}}";work=Work{};emit(json);
}
// ---- tags: the game's own tag service, one request for up to kMaxRanks Pokemon
constexpr const char *kChanges="System.Collections.Generic.List<Niantic.Holoholo.Tagging.PokemonTagChanges>",*kTags="System.Collections.Generic.List<Holoholo.Rpc.PokemonTagProto>";
Root tag_service(){Root s=resolve("Niantic.Holoholo.Tagging","ITaggingRpcService");require(bool(s),"The game's tags are not ready. Open Pokemon storage once");return s;}
template<class T>T unbox(void *o){require(o,"empty tag answer");return *static_cast<T*>(fn<void*(*)(void*)>(boot.runtime.object_unbox)(o));}
bool finished(Root &promise,const char *failed,const char *late){
 require(!field<bool>(promise.get(),"errorCalled","System.Boolean"),failed);
 if(field<bool>(promise.get(),"completeCalled","System.Boolean"))return true;
 require(clock_ms()<work.since+kAnswerMs,late);return false;
}
Root find_tag(Root &service,const std::string &name){
 const int n=unbox<int>(call(service.get(),"get_NumberOfTags"));require(n>=0&&n<=1000,"tag count");
 for(int i=0;i<n;i++){
  void *a[]={&i};Root row(call(service.get(),"GetCachedTagToPokemonBindingForIndex",1,a));if(!row)continue;
  Root tag(field<void*>(row.get(),"TagProto","Holoholo.Rpc.PokemonTagProto"));
  if(tag&&string(field<void*>(tag.get(),"Name","System.String"))==name)return tag;
 }
 return {};
}
bool has_tag(Root &p,uint64_t tag){
 Root list(field<void*>(p.get(),"pokemonTagIds_","Niantic.Protobuf.Collections.RepeatedField<System.UInt64>"));if(!list)return false;
 const int n=field<int>(list.get(),"count","System.Int32");require(n>=0&&n<=256,"tags of a Pokemon");if(!n)return false;
 void *slots=field<void*>(list.get(),"array","System.UInt64[]");require(slots&&fn<size_t(*)(void*)>(exp("array_length"))(slots)>=size_t(n),"tag list of a Pokemon");
 for(int i=0;i<n;i++){uint64_t v;memcpy(&v,static_cast<char*>(slots)+0x20+size_t(i)*8,8);if(v==tag)return true;}
 return false;
}
Root instance(void *k){Root v(fn<void*(*)(void*)>(boot.runtime.object_new)(k));require(bool(v),"tag request");call(v.get(),".ctor");return v;}
Root list_of(void *type,const char *name){require(typename_of(type)==name,"tag list type");return instance(fn<void*(*)(void*)>(boot.meta.class_from_type)(type));}
void put_reference(void *o,const char *name,const char *type,void *value){
 void *f=field_of(o,name);require(typename_of(type_of(f))==type,name);fn<void(*)(void*,void*,void*)>(exp("field_set_value_object"))(o,f,value);
}
int tag_color(const char *want){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(cls("Holoholo.Rpc","PokemonTagColor"),want);require(f,"tag color");
 int v=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&v);return v;
}
void done_tagging(){
 const std::string json=head()+",\"result\":\"done\",\"changed\":"+std::to_string(work.changed.size())+"}";work=Work{};emit(json);
}
void send_tags(Root &service){
 Root storage=bag();void *set=method(klass(service.get()),"SetPokemonTags",1);
 require(typename_of(fn<void*(*)(void*)>(boot.meta.method_get_return_type)(set))=="Niantic.Promises.IPromise<System.Boolean>","tag answer type");
 Root changes=list_of(fn<void*(*)(void*,unsigned)>(boot.meta.method_get_param)(set,0),kChanges);
 for(uint64_t id:work.cmd.ids){
  Root p=find(storage,id);
  if(!p||field<bool>(p.get(),"isEgg_","System.Boolean")||has_tag(p,work.tag_id)==work.cmd.add)continue;
  // The player may have made it a favorite since the list was made.
  if(work.cmd.add&&field<bool>(p.get(),"favorite_","System.Boolean"))continue;
  Root change=instance(cls("Niantic.Holoholo.Tagging","PokemonTagChanges"));put_reference(change.get(),"PokemonProto","Holoholo.Rpc.PokemonProto",p.get());
  for(bool add:{true,false}){
   const char *name=add?"TagsToAdd":"TagsToRemove";Root list=list_of(type_of(field_of(change.get(),name)),kTags);
   if(add==work.cmd.add){void *a[]={work.tag.get()};call(list.get(),"Add",1,a);}
   put_reference(change.get(),name,kTags,list.get());
  }
  void *a[]={change.get()};call(changes.get(),"Add",1,a);work.changed.push_back(id);
 }
 if(work.changed.empty()){done_tagging();return;}
 void *args[]={changes.get()};work.promise=Root(invoke(set,service.get(),args));work.since=clock_ms();work.step=3;
 require(bool(work.promise),"The tags were sent without an answer. Look at the tag in storage");
}
void tags(){
 Root service=tag_service();
 switch(work.step){
  case 0:{
   require(unbox<bool>(call(service.get(),"get_TagFeatureIsAvailable")),"Tags are not available on this account yet");
   Root ready(call(service.get(),"WaitForTagCacheInitialized"));
   require(ready&&field<bool>(ready.get(),"completeCalled","System.Boolean")&&!field<bool>(ready.get(),"errorCalled","System.Boolean"),"The game's tags are not ready. Open Pokemon storage once");
   work.tag=find_tag(service,work.cmd.to);
   if(!work.tag){
    if(!work.cmd.add){done_tagging();return;}
    require(unbox<int>(call(service.get(),"get_NumberOfTags"))<unbox<int>(call(service.get(),"get_MaximumNumberOfTags")),"You have no free tag. Delete one in storage first");
    Root name(new_string(work.cmd.to));int color=tag_color("Orange");void *a[]={name.get(),&color};
    work.promise=Root(call(service.get(),"AddTag",2,a));require(bool(work.promise),"The game did not make the tag");work.since=clock_ms();work.step=1;return;
   }
   work.step=2;return;
  }
  case 1:  // the new tag
   if(work.promise){if(!finished(work.promise,"The game refused the new tag","No answer to the new tag"))return;work.promise.reset();work.since=clock_ms();}
   work.tag=find_tag(service,work.cmd.to);
   if(work.tag)work.step=2;else require(clock_ms()<work.since+kConfirmMs,"The new tag does not show in the game");
   return;
  case 2:
   work.tag_id=field<uint64_t>(work.tag.get(),"Id","System.UInt64");require(work.tag_id,"tag id");send_tags(service);return;
  case 3:
   if(!finished(work.promise,"The game could not change the tags","No answer to the tags. Look at the tag in storage"))return;
   require(field<bool>(work.promise.get(),"completedValue","System.Boolean"),"The game refused the tags");
   work.promise.reset();work.since=clock_ms();work.step=4;return;
  default:{
   Root storage=bag();bool all=true;
   for(uint64_t id:work.changed){Root p=find(storage,id);if(p&&has_tag(p,work.tag_id)!=work.cmd.add){all=false;break;}}
   if(all)done_tagging();else require(clock_ms()<work.since+kConfirmMs,"Storage does not show the tags. Look at the tag in storage");
  }
 }
}
bool command(Command &cmd){
 auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));if(!tr)return false;
 PgrRuntimeTransportSample a{};char text[1200]{};uint32_t len=0;int ready=0;
 if(tr->sample(&a)||!a.snapshot_fresh||a.fault||tr->get_string(kSlot,text,sizeof(text),&len)||!len||!pgr_rename::parse(text,len,cmd))return false;
 tr->get_bool(16,&ready);return ready;  // itemAccessAllowed: the game is open and the storage is loaded
}
} // namespace

void pgr_rename_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 try{
  if(!work.busy){
   Command cmd;if(!command(cmd)||(cmd.token==last_token&&cmd.number<=last_number))return;
   if(!initialized){
    auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);
    require(api&&api->snapshot(&boot)==0,"runtime bootstrap");md=metadata;require(md,"shared metadata");owner=tid;initialized=true;
   }
   last_token=cmd.token;last_number=cmd.number;work=Work{};work.cmd=cmd;work.busy=true;
   if(cmd.kind=='N')start();
   return;
  }
  if(work.cmd.kind=='N')poll();else if(work.cmd.kind=='T')tags();else ranks();
 }catch(const Failure &e){finish("error",e.where);}catch(...){finish("error","Rename stopped after an unexpected error");}
}
