#include "batch_purify.h"
#include "batch_purify_policy.h"
#include "batch_evolution.h"
#include "evolve_transfer.h"
#include "pvp_keep.h"
#include "scene_cache.h"
#include "shared_metadata.h"
#include "runtime_bootstrap.h"
#include "runtime_transport.h"
#include <android/log.h>
#include <dlfcn.h>
#include <unistd.h>
#include <time.h>
#include <algorithm>
#include <cctype>
#include <cstring>
#include <map>
#include <set>
#include <string>
#include <vector>
// Mass Purify (transport slot 31, "P1|...") and Auto-Purify (slot 32, "AP1|...") on the Unity owner thread.
// Every game symbol is resolved by name at run time. When one is missing the feature reports an explicit
// error instead of guessing: IPokemonBag.PurifyPokemon(PokemonProto), the ShadowAttributesProto reference on
// PokemonProto with its PurificationStardustNeeded / PurificationCandyNeeded values, IIapService.get_Stardusts
// and IPlayerService.GetCandyCountForPokemonFamily. Tag removal is not implemented and is refused.
namespace {
using namespace pgr_shared_meta;
using pgr_purify::Facts;
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
bool initialized=false,busy=false;uint64_t owner=0;
const char *managed_context="managed call failed";
constexpr uint64_t kPaceMs=1500,kConfirmMs=15000,kAutoIdleMs=10000,kAutoFaultMs=60000;
constexpr int kScanStep=8,kAutoScanStep=64;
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
void *find_field(void *k,const char *name){return fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);}
void *field_info(void *k,const char *name,const char *type){
 void *f=find_field(k,name);require(f,name);
 require(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))==type,name);
 require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),"instance field required");return f;
}
template<class T>T field(void *o,const char *name,const char *type){T value{};auto f=field_info(klass(o),name,type);fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&value);return value;}
void *find_method(void *k,const char *name,int count){
 void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);
 return m&&fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==unsigned(count)?m:nullptr;
}
void *method(void *k,const char *name,int count){void *m=find_method(k,name,count);require(m,name);return m;}
void *invoke(void *m,void *o,void **args=nullptr){
 void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);
 if(ex){char detail[512]{};auto format=reinterpret_cast<void(*)(void*,char*,int)>(dlsym(boot.handle,"il2cpp_format_exception"));if(format)format(ex,detail,sizeof(detail));
  __android_log_print(ANDROID_LOG_ERROR,"PGRazorPurify","%s: %s",managed_context,detail);throw Failure{managed_context};}
 return v;
}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(klass(o),name,n),o,args);}
template<class T>T boxed(void *o,const char *type){require(o&&typename_of(fn<void*(*)(void*)>(boot.meta.class_get_type)(klass(o)))==type,type);T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");memcpy(&v,p,sizeof(v));return v;}
std::string string(void *o){
 if(!o)return {};require(klass(o)==cls("System","String"),"string identity");int n=fn<int(*)(void*)>(exp("string_length"))(o);require(n>=0&&n<=512,"string bound");
 auto p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(o);std::string s;
 for(int i=0;i<n;i++){uint32_t c=p[i];if(c>=0xd800&&c<=0xdbff){require(i+1<n&&p[i+1]>=0xdc00&&p[i+1]<=0xdfff,"invalid UTF16");c=0x10000+((c-0xd800)<<10)+(p[++i]-0xdc00);}else require(c<0xdc00||c>0xdfff,"invalid UTF16");
 if(c<128)s+=char(c);else if(c<2048){s+=char(0xc0|(c>>6));s+=char(0x80|(c&63));}else if(c<65536){s+=char(0xe0|(c>>12));s+=char(0x80|((c>>6)&63));s+=char(0x80|(c&63));}else{s+=char(0xf0|(c>>18));s+=char(0x80|((c>>12)&63));s+=char(0x80|((c>>6)&63));s+=char(0x80|(c&63));}}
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
int count(Root &list,int cap){int n=boxed<int>(call(list.get(),"get_Count"),"System.Int32");require(n>=0&&n<=cap,"collection bound");return n;}
Root item(Root &list,int index){void *args[]={&index};return Root(call(list.get(),"get_Item",1,args));}
Root reference(void *o,const char *name,const char *prefix){
 auto f=find_field(klass(o),name);require(f,name);
 void *ft=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(ft);
 require(k&&!fn<bool(*)(void*)>(boot.meta.class_is_valuetype)(k)&&typename_of(ft).find(prefix)==0,name);
 void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return Root(v);
}
int enum_field(void *o,const char *name){
 auto f=find_field(klass(o),name);require(f,name);auto k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 require(k&&fn<bool(*)(void*)>(boot.meta.class_is_enum)(k),name);int v=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;
}
int enum_box(void *o){require(o&&fn<bool(*)(void*)>(boot.meta.class_is_enum)(klass(o)),"enum return");int v=0;memcpy(&v,fn<void*(*)(void*)>(boot.runtime.object_unbox)(o),4);return v;}
std::string escape(const std::string &s){std::string out;for(unsigned char c:s){if(c=='"'||c=='\\')out+='\\';if(c>=32)out+=char(c);}return out;}

struct Permission {
 pgr_purify::BatchConfig batch;pgr_purify::AutoConfig autop;
 bool valid=false,batch_ok=false,auto_ok=false;
};
Permission permission(){
 Permission p;auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));if(!tr)return p;
 PgrRuntimeTransportSample a{},z{};char text[512]{};uint32_t len=0;int live=0,ready=0;
 if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return p;
 pgr_purify::BatchConfig b;bool have_batch=!tr->get_string(31,text,sizeof(text),&len)&&pgr_purify::parse_batch(text,len,b);
 if(have_batch)p.batch=b;
 pgr_purify::AutoConfig ap;len=0;bool have_auto=!tr->get_string(32,text,sizeof(text),&len)&&pgr_purify::parse_auto(text,len,ap);
 if(have_auto)p.autop=ap;
 tr->get_bool(9,&live);tr->get_bool(16,&ready);
 if(tr->sample(&z)||!z.snapshot_fresh||z.snapshot_seq!=a.snapshot_seq)return p;
 p.valid=true;p.batch_ok=have_batch&&live&&ready&&p.batch.mode!=0;p.auto_ok=have_auto&&live&&ready&&p.autop.allowed;
 return p;
}
void emit(const char *kind,const std::string &json){
 auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
 PgrRuntimeTransportString a[]={{kind,uint32_t(strlen(kind))},{json.c_str(),uint32_t(json.size())}};
 if(tr)tr->emit(19,nullptr,0,a,2);
}

// Game services and symbols shared by both features.
struct Env {
 Root bag,gm,buddy,player,iap;std::string account;
 void *purify=nullptr,*shadow_getter=nullptr,*shadow_field=nullptr;std::string cost_dust,cost_candy;bool dust_getter=false,candy_getter=false;
 bool open=false;
};
Env env;
std::set<uint64_t> uncertain;

// Reads an int32 that the game exposes as a property getter, a protobuf property field or the _ backing field.
bool read_cost(void *o,const char *base,size_t fallback_offset,int64_t &out,bool &getter,std::string &chosen){
 std::string names[2]={base,std::string(1,char(tolower(base[0])))+(base+1)+"_"};
 void *k=klass(o);
 std::string get="get_";get+=base;
 if(void *m=find_method(k,get.c_str(),0)){void *box=invoke(m,o);if(box){out=boxed<int>(box,"System.Int32");getter=true;chosen=get;return true;}}
 for(auto &n:names){
  void *f=find_field(k,n.c_str());if(!f)continue;
  if(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))!="System.Int32"||(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10))continue;
  int v=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);out=v;getter=false;chosen=n;return true;
 }
 // Use the verified 0.441.1 ShadowAttributesProto layout if reflection omits its cost members.
 int32_t value=0;memcpy(&value,static_cast<const char*>(o)+fallback_offset,sizeof(value));
 out=value;getter=false;chosen="offset";return true;
}
// The PokemonProto field that holds a ShadowAttributesProto, found by its type rather than a guessed name.
void *shadow_field_of(void *pokemon_class){
 auto next=fn<void*(*)(void*,void**)>(exp("class_get_fields"));void *it=nullptr;
 while(void *f=next(pokemon_class,&it)){
  if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
  void *t=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);
  if(typename_of(t)=="Holoholo.Rpc.ShadowAttributesProto")return f;
 }
 return nullptr;
}
void open_env(){
 if(env.open&&env.bag&&env.player)return;
 env=Env{};
 env.bag=resolve("Niantic.Holoholo","IPokemonBag");env.player=resolve("Niantic.Holoholo","IPlayerService");
 env.buddy=resolve("Niantic.Holoholo.Buddy","IBuddyPokemonService");env.gm=resolve("","IGameMasterData");
 try{env.iap=resolve("Niantic.Holoholo.Storefront","IIapService");}catch(const Failure&){}
 require(env.bag&&env.player&&env.buddy&&env.gm,"Purify unavailable: inventory services not found");
 require(bool(env.iap),"Purify unavailable: IIapService (Stardust balance) not found");
 require(find_method(klass(env.iap.get()),"get_Stardusts",0),"Purify unavailable: IIapService.get_Stardusts not found");
 require(find_method(klass(env.player.get()),"GetCandyCountForPokemonFamily",1),"Purify unavailable: IPlayerService.GetCandyCountForPokemonFamily not found");
 env.purify=find_method(klass(env.bag.get()),"PurifyPokemon",1);
 require(env.purify,"Purify unavailable: IPokemonBag.PurifyPokemon(PokemonProto) not found");
 require(typename_of(fn<void*(*)(void*,unsigned)>(boot.meta.method_get_param)(env.purify,0))=="Holoholo.Rpc.PokemonProto","Purify unavailable: PurifyPokemon parameter is not PokemonProto");
 void *pk=cls("Holoholo.Rpc","PokemonProto");
 env.shadow_getter=find_method(pk,"get_Shadow",0);
 if(env.shadow_getter){
  require(typename_of(fn<void*(*)(void*)>(boot.meta.method_get_return_type)(env.shadow_getter))=="Holoholo.Rpc.ShadowAttributesProto","PokemonProto.get_Shadow return type mismatch");
  const uintptr_t base=reinterpret_cast<uintptr_t>(boot.module_base);
  const uintptr_t rva=static_cast<uintptr_t>(PGR_GAME_BATCH_PURIFY_CPP_POKEMON_GET_SHADOW_RVA);
  require(base&&rva<boot.module_size&&base<=UINTPTR_MAX-rva,"PokemonProto.get_Shadow RVA out of range");
  uintptr_t actual=0;memcpy(&actual,env.shadow_getter,sizeof(actual));
  require(actual==base+rva,"PokemonProto.get_Shadow moved; update the game profile");
 }
 env.shadow_field=shadow_field_of(pk);
 require(env.shadow_getter||env.shadow_field,"Purify unavailable: PokemonProto has no ShadowAttributesProto reference");
 cls("Holoholo.Rpc","ShadowAttributesProto");
 env.account=string(call(env.player.get(),"get_PlayerId"));
 env.open=true;
}
int64_t dust_stock(){return boxed<int>(call(env.iap.get(),"get_Stardusts"),"System.Int32");}
int64_t candy_stock(int family){void *a[]={&family};return boxed<int>(call(env.player.get(),"GetCandyCountForPokemonFamily",1,a),"System.Int32");}
Root pokemon(uint64_t id){void *a[]={&id};return Root(call(env.bag.get(),"GetPokemon",1,a));}

struct Rules {bool skip_high_iv=true,skip_pvp=true,skip_costume=true;uint64_t tag_id=0;};
bool has_tag(Root &p,uint64_t tag_id){
 Root tags=reference(p.get(),"pokemonTagIds_","Niantic.Protobuf.Collections.RepeatedField");int n=count(tags,1000);
 for(int i=0;i<n;i++){Root v=item(tags,i);if(boxed<uint64_t>(v.get(),"System.UInt64")==tag_id)return true;}return false;
}
Root shadow_attributes(void *pokemon){
 if(env.shadow_getter){
  try{Root shadow(invoke(env.shadow_getter,pokemon));if(shadow)return shadow;}
  catch(const Failure&){if(!env.shadow_field)throw;}
 }
 if(!env.shadow_field)return {};
 void *raw=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(pokemon,env.shadow_field,&raw);return Root(raw);
}
// Gathers the facts the policy needs. Cheap flags are read for every Pokemon; costs, costume and PvP
// only for Shadow Pokemon that no cheap rule has rejected yet.
Facts gather(Root &p,const Rules &rules){
 Facts f;require(bool(p),"Pokemon no longer available");require(klass(p.get())==cls("Holoholo.Rpc","PokemonProto"),"Pokemon identity");
 f.id=field<uint64_t>(p.get(),"id_","System.UInt64");f.uncertain=uncertain.count(f.id)!=0;
 f.tagged=!rules.tag_id||has_tag(p,rules.tag_id);
 f.is_egg=field<bool>(p.get(),"isEgg_","System.Boolean");f.favorite=field<bool>(p.get(),"favorite_","System.Boolean");
 f.unavailable=field<bool>(p.get(),"isBad_","System.Boolean");f.component=field<bool>(p.get(),"isComponent_","System.Boolean");
 f.fused=field<bool>(p.get(),"isFusion_","System.Boolean");f.training=field<bool>(p.get(),"isActivelyTraining_","System.Boolean");
 f.escrow=field<bool>(p.get(),"inEscrow_","System.Boolean");
 f.deployed=!string(field<void*>(p.get(),"deployedFortId_","System.String")).empty()||!string(field<void*>(p.get(),"deployedStationId_","System.String")).empty();
 f.purified=boxed<bool>(call(p.get(),"get_IsPurifiedPokemon"),"System.Boolean");
 f.shadow=boxed<bool>(call(p.get(),"get_IsShadowPokemon"),"System.Boolean");
 if(!f.shadow||f.is_egg||!f.id)return f;
 Root shadow=shadow_attributes(p.get());
 if(!shadow){f.shadow=false;return f;}
 void *buddy_args[]={&f.id};f.buddy=boxed<bool>(call(env.buddy.get(),"GetIsBuddy",1,buddy_args),"System.Boolean");
 void *gm_args[]={env.gm.get()};f.family=enum_box(call(p.get(),"GetFamilyId",1,gm_args));
 f.attack=field<int>(p.get(),"individualAttack_","System.Int32");f.defense=field<int>(p.get(),"individualDefense_","System.Int32");f.stamina=field<int>(p.get(),"individualStamina_","System.Int32");
 require(klass(shadow.get())==cls("Holoholo.Rpc","ShadowAttributesProto"),"Shadow attributes identity");
 int64_t dust=-1,candy=-1;bool g1=false,g2=false;std::string n1,n2;
 if(read_cost(shadow.get(),"PurificationStardustNeeded",0x10,dust,g1,n1)&&dust>=0&&dust<=pgr_purify::kMaxReserve)f.dust_cost=dust;
 if(read_cost(shadow.get(),"PurificationCandyNeeded",0x14,candy,g2,n2)&&candy>=0&&candy<=pgr_purify::kMaxReserve)f.candy_cost=candy;
 if(rules.skip_costume){
  f.costume=true;  // unreadable counts as protected
  try{void *display=field<void*>(p.get(),"pokemonDisplay_","Holoholo.Rpc.PokemonDisplayProto");if(display)f.costume=enum_field(display,"Costume")!=0;}catch(const Failure&){}
 }
 if(rules.skip_pvp){
  f.pvp_keep=true;  // unavailable PvP data counts as protected
  if(pgr_pvp_keep){char text[96]{};int species=field<int>(p.get(),"pokemonId_","System.Int32");f.pvp_keep=pgr_pvp_keep(p.get(),f.attack,f.defense,f.stamina,species,owner,text,sizeof(text))!=0;}
 }
 return f;
}
bool same(const Facts &a,const Facts &b){return a.id==b.id&&a.family==b.family&&a.dust_cost==b.dust_cost&&a.candy_cost==b.candy_cost;}
const char *verdict(const Facts &f,const Rules &r){return pgr_purify::reject_reason(f,r.skip_high_iv,r.skip_pvp,r.skip_costume);}

// Sends one purify request and returns the (possibly null) promise the game gave back.
Root send_purify(Root &p){
 const char *previous=managed_context;managed_context="Purify request failed in the game";
 void *args[]={p.get()};void *v=nullptr;
 try{v=invoke(env.purify,env.bag.get(),args);}catch(...){managed_context=previous;throw;}
 managed_context=previous;return Root(v);
}
bool promise_failed(Root &promise){
 if(!promise)return false;
 void *f=find_field(klass(promise.get()),"errorCalled");if(!f)return false;
 bool v=false;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(promise.get(),f,&v);return v;
}
// Confirmed once the bag shows the Pokemon is no longer Shadow.
bool purified_now(uint64_t id){
 Root p=pokemon(id);if(!p)return false;
 return !boxed<bool>(call(p.get(),"get_IsShadowPokemon"),"System.Boolean");
}

// ---------- Mass Purify ----------
struct Batch {
 uint64_t token=0,tag_id=0,started=0,last_event=0,next=0,since=0;
 std::string tag,account,phase="idle";
 pgr_purify::BatchConfig cfg;Rules rules;
 Root rows,hold,promise;int total_rows=0,scan_index=0,index=0,skipped=0,completed=0;
 int64_t dust_cost=0,candy_cost=0;pgr_purify::Budget budget;
 std::vector<Facts> candidates;std::set<uint64_t> seen;std::vector<std::string> details;
 Facts sending;bool pending=false,canceled=false;
};
Batch batch;
void publish(const std::string &phase,const std::string &message){
 batch.phase=phase;batch.last_event=clock_ms();
 std::string j="{\"kind\":\"batch-purify\",\"token\":"+std::to_string(batch.token)+",\"phase\":\""+phase+"\",\"message\":\""+escape(message)+"\",\"total\":"+std::to_string(batch.candidates.size())
  +",\"completed\":"+std::to_string(batch.completed)+",\"skipped\":"+std::to_string(batch.skipped)+",\"elapsedMs\":"+std::to_string(batch.started?clock_ms()-batch.started:0)
  +",\"dustCost\":"+std::to_string(batch.dust_cost)+",\"candyCost\":"+std::to_string(batch.candy_cost)+"}";
 __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","%s",j.c_str());emit("batch-purify",j);
}
bool active(){return batch.phase=="scanning"||batch.phase=="ready"||batch.phase=="running";}
void prepare(const pgr_purify::BatchConfig &cmd){
 batch=Batch{};batch.token=cmd.token;batch.cfg=cmd;batch.tag=cmd.tag;
 batch.rules={cmd.skip_high_iv,cmd.skip_pvp,cmd.skip_costume,0};
 require(!cmd.remove_tag,"Tag removal after purify is not implemented; turn off Remove tag");
 open_env();batch.account=env.account;
 if(!cmd.tag.empty()){
  Root tags=resolve("Niantic.Holoholo.Tagging","ITaggingRpcService");require(bool(tags),"tag service unavailable");
  Root ready(call(tags.get(),"WaitForTagCacheInitialized"));
  require(ready&&field<bool>(ready.get(),"completeCalled","System.Boolean")&&!field<bool>(ready.get(),"errorCalled","System.Boolean"),"tag cache not ready; preview again");
  int n=boxed<int>(call(tags.get(),"get_NumberOfTags"),"System.Int32");require(n>=0&&n<=1000,"tag count");
  for(int i=0;i<n;i++){
   void *a[]={&i};Root row(call(tags.get(),"GetCachedTagToPokemonBindingForIndex",1,a));if(!row)continue;
   Root tag(field<void*>(row.get(),"TagProto","Holoholo.Rpc.PokemonTagProto"));
   if(pgr_evolution::normalize_tag(string(field<void*>(tag.get(),"Name","System.String")))!=pgr_evolution::normalize_tag(cmd.tag))continue;
   require(!batch.rows,"multiple tags share this name");
   batch.tag_id=field<uint64_t>(tag.get(),"Id","System.UInt64");batch.rows=reference(row.get(),"PokemonProtos","System.Collections.Generic.List");
  }
  require(bool(batch.rows),"tag not found; create it in Pokemon storage first");
  batch.rules.tag_id=batch.tag_id;batch.total_rows=count(batch.rows,25000);
 }else{
  Root all(call(env.bag.get(),"get_AllPokemon"));require(bool(all),"Pokemon storage list unavailable");
  void *k=klass(all.get());const int n=boxed<int>(invoke(method(k,"get_Count",0),all.get()),"System.Int32");require(n>=0&&n<=30000,"Pokemon storage size");
  void *pk=cls("Holoholo.Rpc","PokemonProto");
  batch.hold=Root(fn<void*(*)(void*,uintptr_t)>(exp("array_new"))(pk,uintptr_t(n)));require(bool(batch.hold),"storage copy");
  int zero=0;void *args[]={batch.hold.get(),&zero};invoke(method(k,"CopyTo",2),all.get(),args);batch.total_rows=n;
 }
 publish("scanning","Checking Shadow Pokemon, Stardust and candy");
}
Root row_at(int i){
 if(batch.rules.tag_id)return item(batch.rows,i);
 void *p=nullptr;memcpy(&p,static_cast<char*>(batch.hold.get())+0x20+size_t(i)*8,sizeof(p));
 return Root(p&&klass(p)==cls("Holoholo.Rpc","PokemonProto")?p:nullptr);
}
void scan(){
 const int64_t dust=dust_stock();
 int end=std::min(batch.scan_index+kScanStep,batch.total_rows);
 for(;batch.scan_index<end&&int(batch.candidates.size())<batch.cfg.max_purify;++batch.scan_index){
  if(batch.rules.tag_id&&count(batch.rows,25000)!=batch.total_rows)throw Failure{"tag changed while scanning; preview again"};
  Root row=row_at(batch.scan_index);if(!row)continue;
  Facts f=gather(row,batch.rules);
  if(!f.shadow&&!batch.rules.tag_id)continue;  // an untagged scan only considers Shadow Pokemon
  const char *why=verdict(f,batch.rules);
  if(!why&&!batch.seen.insert(f.id).second)why="Duplicate tag entry";
  if(!why&&!batch.budget.reserve(f,dust,candy_stock(f.family),batch.cfg.min_dust,batch.cfg.min_candy))why="Stardust or candy would fall below the reserve";
  if(why){
   ++batch.skipped;std::string label="#"+std::to_string(f.family);
   if(batch.details.size()<12)batch.details.push_back(label+": "+why);
   __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","Preview skip id=%llu %s",(unsigned long long)f.id,why);continue;
  }
  batch.candidates.push_back(f);batch.dust_cost+=f.dust_cost;batch.candy_cost+=f.candy_cost;
 }
 if(batch.scan_index>=batch.total_rows||int(batch.candidates.size())>=batch.cfg.max_purify){
  batch.rows.reset();batch.hold.reset();
  std::string summary=batch.candidates.empty()?"No eligible Shadow Pokemon with available resources":"Preview ready; each Pokemon will be purified once";
  for(const auto &d:batch.details)summary+="; Skipped "+d;
  publish("ready",summary);
 }else if(clock_ms()>batch.last_event+1000)publish("scanning","Checking Shadow Pokemon, Stardust and candy");
}
bool authorized(const Permission &p){
 return p.valid&&p.batch_ok&&p.batch.token==batch.token&&p.batch.tag==batch.tag&&p.batch.mode==2&&!p.batch.remove_tag&&!batch.canceled;
}
void start_request(){
 if(pgr_evolve_transfer_busy()||pgr_evolution_busy())return;
 if(batch.index>=int(batch.candidates.size())){publish("done","Batch complete");return;}
 Facts expected=batch.candidates[batch.index++];Root current=pokemon(expected.id);
 if(!current){++batch.skipped;publish("running","Skipped changed or unavailable Pokemon");return;}
 Facts fresh=gather(current,batch.rules);
 if(verdict(fresh,batch.rules)||!same(expected,fresh)){++batch.skipped;publish("running","Skipped changed or unavailable Pokemon");return;}
 pgr_purify::Budget one;
 if(!one.reserve(fresh,dust_stock(),candy_stock(fresh.family),batch.cfg.min_dust,batch.cfg.min_candy)){++batch.skipped;publish("running","Skipped: Stardust or candy would fall below the reserve");return;}
 if(!authorized(permission()))return;
 batch.sending=fresh;batch.since=clock_ms();batch.next=batch.since+kPaceMs;uncertain.insert(fresh.id);
 batch.promise=send_purify(current);batch.pending=true;publish("running","Purifying Shadow Pokemon");
}
void poll_request(){
 if(promise_failed(batch.promise)){uncertain.erase(batch.sending.id);batch.promise.reset();batch.pending=false;++batch.skipped;publish("error","Purify declined by the game; batch stopped");return;}
 if(purified_now(batch.sending.id)){
  uncertain.erase(batch.sending.id);batch.promise.reset();batch.pending=false;++batch.completed;
  publish(batch.canceled?"stopped":"running",batch.canceled?"Stopped after the in-flight purify":"Purify confirmed in inventory");return;
 }
 require(clock_ms()<batch.since+kConfirmMs,"purify not confirmed; inspect Pokemon before retrying");
}

// ---------- Auto-Purify ----------
struct Auto {
 uint64_t next=0,since=0,id=0;std::string status,account;Root hold,promise;int total=0,index=0;bool pending=false,faulted=false;
};
Auto autop;
void auto_status(const std::string &phase,const std::string &message){
 if(autop.status==phase+message)return;autop.status=phase+message;
 emit("auto-purify","{\"kind\":\"auto-purify\",\"phase\":\""+phase+"\",\"message\":\""+escape(message)+"\"}");
}
void auto_reset(){autop.hold.reset();autop.promise.reset();autop.pending=false;autop.total=autop.index=0;}
void auto_tick(const Permission &p){
 const uint64_t now=clock_ms();
 if(!p.auto_ok){if(!autop.pending)auto_reset();autop.faulted=autop.faulted&&p.autop.allowed;return;}
 if(autop.faulted){if(now<autop.next)return;autop.faulted=false;}
 if(autop.pending){
  if(promise_failed(autop.promise)){uncertain.erase(autop.id);auto_reset();autop.next=now+kAutoFaultMs;auto_status("error","Auto-purify declined by the game; retrying later");return;}
  if(purified_now(autop.id)){uncertain.erase(autop.id);auto_reset();autop.next=now+kPaceMs*2;auto_status("running","Purified a Shadow Pokemon");return;}
  require(now<autop.since+kConfirmMs,"auto-purify not confirmed; inspect Pokemon");return;
 }
 if(now<autop.next||pgr_evolve_transfer_busy()||pgr_evolution_busy())return;
 open_env();
 if(autop.account!=env.account){autop.account=env.account;auto_reset();}
 Rules rules{p.autop.skip_high_iv,p.autop.skip_pvp,true,0};
 if(!autop.hold){
  Root all(call(env.bag.get(),"get_AllPokemon"));require(bool(all),"Pokemon storage list unavailable");
  void *k=klass(all.get());const int n=boxed<int>(invoke(method(k,"get_Count",0),all.get()),"System.Int32");require(n>=0&&n<=30000,"Pokemon storage size");
  autop.hold=Root(fn<void*(*)(void*,uintptr_t)>(exp("array_new"))(cls("Holoholo.Rpc","PokemonProto"),uintptr_t(n)));require(bool(autop.hold),"storage copy");
  int zero=0;void *args[]={autop.hold.get(),&zero};invoke(method(k,"CopyTo",2),all.get(),args);autop.total=n;autop.index=0;
 }
 const int64_t dust=dust_stock();
 int end=std::min(autop.index+kAutoScanStep,autop.total);
 for(;autop.index<end;++autop.index){
  void *raw=nullptr;memcpy(&raw,static_cast<char*>(autop.hold.get())+0x20+size_t(autop.index)*8,sizeof(raw));
  if(!raw||klass(raw)!=cls("Holoholo.Rpc","PokemonProto"))continue;
  Root row(raw);Facts f=gather(row,rules);
  if(!f.shadow||verdict(f,rules))continue;
  pgr_purify::Budget one;if(!one.reserve(f,dust,candy_stock(f.family),p.autop.min_dust,p.autop.min_candy))continue;
  if(!permission().auto_ok)return;
  autop.id=f.id;autop.since=now;uncertain.insert(f.id);
  autop.promise=send_purify(row);autop.pending=true;auto_status("running","Auto-purifying a Shadow Pokemon");return;
 }
 if(autop.index>=autop.total){auto_reset();autop.next=now+kAutoIdleMs;auto_status("idle","No eligible Shadow Pokemon to purify");}
}
} // namespace

void pgr_purify_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 bool in_auto=false;
 try{
  auto p=permission();
  // Stop can arrive before the first preview tick; acknowledge that token so Java does not wait for a drain.
  if(p.valid&&p.batch.mode==0&&p.batch.token&&p.batch.token!=batch.token&&!batch.pending){batch=Batch{};batch.token=p.batch.token;publish("stopped","Batch stopped");}
  if(!initialized){
   if(!p.batch_ok&&!p.auto_ok)return;
   auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);
   require(api&&api->snapshot(&boot)==0,"runtime bootstrap");md=metadata;require(md,"shared metadata");owner=tid;initialized=true;
  }
  require(fn<void*(*)()>(boot.runtime.thread_current)()!=nullptr,"owner not attached");
  if(batch.token&&active()){
   if(!p.batch_ok||p.batch.token!=batch.token||p.batch.tag!=batch.tag||p.batch.mode==0)batch.canceled=true;
   Root player=resolve("Niantic.Holoholo","IPlayerService");if(!player||string(call(player.get(),"get_PlayerId"))!=batch.account)batch.canceled=true;
  }
  if(batch.pending){poll_request();return;}
  if(batch.canceled&&active())publish("stopped","Batch stopped; preview again to continue");
  if(p.batch_ok&&p.batch.token!=batch.token){
   if(p.batch.mode==1&&!pgr_evolve_transfer_busy()&&!pgr_evolution_busy())prepare(p.batch);
   return;
  }
  if(p.batch_ok&&!batch.canceled&&active()){
   if(batch.phase=="scanning"){scan();return;}
   if(p.batch.mode==2&&batch.phase=="ready"){batch.started=clock_ms();publish("running","Starting batch");}
   if(batch.phase=="running"&&authorized(p)&&clock_ms()>=batch.next)start_request();
   return;
  }
  in_auto=true;
  if(!batch.pending&&!active())auto_tick(p);
 }catch(const Failure &e){
  if(in_auto){auto_reset();autop.faulted=true;autop.next=clock_ms()+kAutoFaultMs;auto_status("error",e.where);}
  else{batch.promise.reset();batch.pending=false;publish("error",e.where);}
 }catch(...){
  if(in_auto){auto_reset();autop.faulted=true;autop.next=clock_ms()+kAutoFaultMs;auto_status("error","Auto-purify stopped after an unexpected error");}
  else{batch.promise.reset();batch.pending=false;publish("error","Purify engine stopped after an unexpected error");}
 }
}
void pgr_purify_stop(uint64_t tid){
 if(!initialized||tid!=owner||tid!=uint64_t(gettid()))return;
 batch.canceled=true;batch.promise.reset();batch.pending=false;auto_reset();autop.account.clear();
 publish("stopped","Session ended; preview again to continue");
}
bool pgr_purify_busy(){return batch.pending||batch.phase=="running"||autop.pending;}
