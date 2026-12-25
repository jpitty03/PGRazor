#include "batch_purify.h"
#include "batch_purify_policy.h"
#include "batch_evolution.h"
#include "evolve_transfer.h"
#include "pvp_keep.h"
#include "pvp_rank.h"
#include "scene_cache.h"
#include "shared_metadata.h"
#include "runtime_bootstrap.h"
#include "runtime_transport.h"
#include "vgp_results.h"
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
// Mass Purify (transport slot 32, "P1|...") and Auto-Purify (slot 33, "AP1|...") on the Unity owner thread.
// Shadow state is read from the verified PokemonProto getters or PokemonDisplayProto.Alignment; optional
// ShadowAttributesProto values refine cost estimates when present. Tag removal is not implemented and is refused.
namespace {
using namespace pgr_shared_meta;
using pgr_purify::Facts;
// Verified Pokemon GO 0.441.2 layouts (also stored in schema/game/0.441.2.json).
constexpr size_t kPokemonShadowOffset=PGR_GAME_BATCH_PURIFY_CPP_POKEMON_SHADOW_OFFSET;
constexpr size_t kShadowDustOffset=PGR_GAME_BATCH_PURIFY_CPP_SHADOW_PURIFICATION_STARDUST_OFFSET;
constexpr size_t kShadowCandyOffset=PGR_GAME_BATCH_PURIFY_CPP_SHADOW_PURIFICATION_CANDY_OFFSET;
static_assert(kPokemonShadowOffset==0x118,"PokemonProto shadow_ offset");
static_assert(kShadowDustOffset==0x10,"ShadowAttributesProto stardust cost offset");
static_assert(kShadowCandyOffset==0x14,"ShadowAttributesProto candy cost offset");
static_assert(PGR_GAME_BATCH_PURIFY_CPP_SHADOW_PURIFIED_MOVE_OFFSET==0x18,"ShadowAttributesProto purified move offset");
static_assert(PGR_GAME_BATCH_PURIFY_CPP_SHADOW_SHADOW_MOVE_OFFSET==0x1C,"ShadowAttributesProto shadow move offset");
constexpr int kPurifySuccess=1;
constexpr int kPurifyErrorPokemonNotShadow=6;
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
// MethodInfo* is not a code pointer. Ask il2cpp_debug_get_method_info for the native entry address.
uintptr_t native_entry(void *method){
 if(!method)return 0;
 auto debug=reinterpret_cast<bool(*)(void*,void*)>(boot.meta.debug_get_method_info);
 if(!debug)return 0;
 void *info[3]={nullptr,nullptr,nullptr};
 return debug(method,info)&&info[0]?reinterpret_cast<uintptr_t>(info[0]):0;
}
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
 pgr_purify::BatchConfig b;bool have_batch=!tr->get_string(32,text,sizeof(text),&len)&&pgr_purify::parse_batch(text,len,b);
 if(have_batch)p.batch=b;
 pgr_purify::AutoConfig ap;len=0;bool have_auto=!tr->get_string(33,text,sizeof(text),&len)&&pgr_purify::parse_auto(text,len,ap);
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
 void *pokemon_class=nullptr,*shadow_class=nullptr,*purify=nullptr,*shadow_getter=nullptr,*shadow_field=nullptr;
 void *dust_getter=nullptr,*candy_getter=nullptr,*dust_field=nullptr,*candy_field=nullptr;
 std::string cost_dust,cost_candy;bool dust_getter_used=false,candy_getter_used=false;
 bool open=false;
};
Env env;
// Unconfirmed purify ids -> time they were sent. Entries expire so a timed-out run never hides a
// Shadow Pokemon from future bag-wide scans; scan also re-verifies each against live Shadow state.
std::map<uint64_t,uint64_t> uncertain;
constexpr uint64_t kUncertainMs=60000;
void mark_uncertain(uint64_t id){uncertain[id]=clock_ms();}
void clear_uncertain(uint64_t id){uncertain.erase(id);}
bool uncertain_active(uint64_t id){
 auto it=uncertain.find(id);if(it==uncertain.end())return false;
 const uint64_t now=clock_ms();
 if(now>=it->second&&now-it->second<kUncertainMs)return true;
 uncertain.erase(it);return false;
}

const char *shadow_field_path="none";
bool read_cost_box(void *box,int64_t &out){
 if(!box)return false;
 try{
  std::string type=typename_of(fn<void*(*)(void*)>(boot.meta.class_get_type)(klass(box)));
  if(type=="System.Int32"){out=boxed<int>(box,"System.Int32");return true;}
  if(type=="System.UInt32"){out=static_cast<int64_t>(boxed<unsigned>(box,"System.UInt32"));return true;}
 }catch(const Failure&){}
 return false;
}
// Reads PurificationStardustNeeded / PurificationCandyNeeded from ShadowAttributesProto.
// The properties are uint in 0.441.2; accept Int32/UInt32 getters and fields, then the verified offsets.
bool read_cost(void *o,const char *base,size_t fallback_offset,int64_t &out,bool &getter,std::string &chosen){
 out=-1;getter=false;chosen.clear();
 if(!o||!base)return false;
 void *k=nullptr;try{k=klass(o);}catch(const Failure&){return false;}
 try{
  std::string get="get_";get+=base;
  if(void *m=find_method(k,get.c_str(),0)){
   try{
    void *box=invoke(m,o);
    if(read_cost_box(box,out)){getter=true;chosen=get;return true;}
   }catch(const Failure &e){
    __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","%s getter failed: %s; trying field/offset fallback",base,e.where);
   }
  }
 }catch(const Failure &e){
  __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","%s getter lookup failed: %s; trying field/offset fallback",base,e.where);
 }
 try{
  std::string names[2]={base,std::string(1,char(tolower(base[0])))+(base+1)+"_"};
  for(auto &n:names){
   void *f=find_field(k,n.c_str());if(!f)continue;
   if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
   std::string type=typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
   if(type!="System.Int32"&&type!="System.UInt32")continue;
   uint32_t raw=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&raw);
   out=type=="System.Int32"?static_cast<int64_t>(static_cast<int32_t>(raw)):static_cast<int64_t>(raw);
   getter=false;chosen=n;return true;
  }
 }catch(const Failure &e){
  __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","%s field reflection failed: %s; using offset +0x%zx",base,e.where,fallback_offset);
 }
 // Verified 0.441.2 ShadowAttributesProto layout, read only after the caller checks the object type:
 // +0x10 PurificationStardustNeeded, +0x14 PurificationCandyNeeded, +0x18 purified move, +0x1C shadow move.
 uint32_t value=0;memcpy(&value,static_cast<const char*>(o)+fallback_offset,sizeof(value));
 out=static_cast<int64_t>(value);getter=false;chosen="offset";return true;
}
// The PokemonProto field that holds a ShadowAttributesProto, found by its type or the shadow_ name.
// Only accepts shadow_ when its verified 0.441.2 offset is +0x118.
// Scans every loaded IL2CPP image; PokemonProto/ShadowAttributesProto can live in any
// user or holo-protos assembly depending on the game build and load order.
void *class_in_all_images(const char *ns,const char *name){
 if(!boot.meta.domain_get||!boot.meta.domain_get_assemblies||!boot.meta.assembly_get_image||!boot.meta.class_from_name)return nullptr;
 void *domain=fn<void*(*)()>(boot.meta.domain_get)();if(!domain)return nullptr;
 size_t count=0;
 auto assemblies=static_cast<void**>(fn<void*(*)(void*,size_t*)>(boot.meta.domain_get_assemblies)(domain,&count));
 if(!assemblies||!count||count>1024)return nullptr;
 for(size_t i=0;i<count;i++){
  void *assembly=assemblies[i];if(!assembly)continue;
  void *image=nullptr;try{image=fn<void*(*)(void*)>(boot.meta.assembly_get_image)(assembly);}catch(const Failure&){image=nullptr;}
  if(!image)continue;
  void *found=nullptr;
  try{found=fn<void*(*)(void*,const char*,const char*)>(boot.meta.class_from_name)(image,ns,name);}catch(const Failure&){found=nullptr;}
  if(found)return found;
 }
 return nullptr;
}
void *pokemon_proto_class(){
 static void *cached=nullptr;if(cached)return cached;
 void *k=nullptr;
 try{k=class_in_all_images("Holoholo.Rpc","PokemonProto");}catch(const Failure&){k=nullptr;}
 if(!k){try{k=cls("Holoholo.Rpc","PokemonProto");}catch(const Failure&){k=nullptr;}}
 if(k)cached=k;
 return k;
}
void *shadow_attributes_class(){
 static void *cached=nullptr;if(cached)return cached;
 void *k=nullptr;
 try{k=class_in_all_images("Holoholo.Rpc","ShadowAttributesProto");}catch(const Failure&){k=nullptr;}
 if(!k){try{k=cls("Holoholo.Rpc","ShadowAttributesProto");}catch(const Failure&){k=nullptr;}}
 if(k)cached=k;
 return k;
}
std::string object_type_name(void *o){
 if(!o)return "null";
 try{return typename_of(fn<void*(*)(void*)>(boot.meta.class_get_type)(klass(o)));}catch(const Failure&){return "unknown";}
}
bool object_is_class(void *o,const char *canonical,void *expected_class){
 if(!o)return false;
 void *k=nullptr;try{k=klass(o);}catch(const Failure&){return false;}
 if(expected_class&&k==expected_class)return true;
 try{
  std::string name=typename_of(fn<void*(*)(void*)>(boot.meta.class_get_type)(k));
  return canonical&&name==canonical;
 }catch(const Failure&){return false;}
}
// The PokemonProto field that holds a ShadowAttributesProto. The exact shadow_ field at the
// verified 0.441.2 offset (+0x118) is trusted first; a type-matched or parent field is only a
// fallback and its runtime object is validated in shadow_attributes().
void *shadow_field_of(void *pokemon_class){
 if(!pokemon_class)return nullptr;
 void *root=pokemon_class;
 auto get_parent=reinterpret_cast<void*(*)(void*)>(dlsym(boot.handle,"il2cpp_class_get_parent"));
 auto field_name=reinterpret_cast<const char*(*)(void*)>(dlsym(boot.handle,"il2cpp_field_get_name"));
 void *k=pokemon_class;
 void *candidate=nullptr;const char *candidate_path="none";
 for(unsigned depth=0;k&&depth<16;depth++){
  try{
   auto next=fn<void*(*)(void*,void**)>(exp("class_get_fields"));
   void *it=nullptr;
   while(void *f=next(k,&it)){
    try{
     if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
     const char *name=field_name?field_name(f):nullptr;
     if(name&&std::strcmp(name,"shadow_")==0){
      const size_t offset=fn<size_t(*)(void*)>(boot.meta.field_get_offset)(f);
      if(offset==kPokemonShadowOffset){shadow_field_path=depth?"parent_shadow_@0x118":"shadow_@0x118";return f;}
      continue;  // Only the verified +0x118 shadow_ field is trusted by name.
     }
     if(!candidate){
      std::string field_type=typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
      if(field_type.find("ShadowAttributesProto")!=std::string::npos){
       candidate=f;candidate_path=depth?"parent_type:ShadowAttributesProto":"type:ShadowAttributesProto";
      }
     }
    }catch(const Failure&){}
   }
  }catch(const Failure&){}
  if(!get_parent)break;
  try{k=get_parent(k);}catch(const Failure&){k=nullptr;}
 }
 if(candidate){shadow_field_path=candidate_path;return candidate;}
 try{
  void *fallback=find_field(root,"shadow_");
  if(fallback&&!(fn<int(*)(void*)>(boot.meta.field_get_flags)(fallback)&0x10)){
   const size_t offset=fn<size_t(*)(void*)>(boot.meta.field_get_offset)(fallback);
   if(offset==kPokemonShadowOffset){shadow_field_path="find_field_shadow_@0x118";return fallback;}
  }
 }catch(const Failure&){}
 shadow_field_path="none";
 return nullptr;
}
// Finds get_Shadow on PokemonProto or its parents and prefers the method at the verified native entry.
void *shadow_getter_of(void *pokemon_class,uintptr_t preferred){
 if(!pokemon_class)return nullptr;
 try{
  auto next=fn<void*(*)(void*,void**)>(exp("class_get_methods"));
  auto get_parent=reinterpret_cast<void*(*)(void*)>(dlsym(boot.handle,"il2cpp_class_get_parent"));
  void *k=pokemon_class,*fallback=nullptr;
  for(unsigned depth=0;k&&depth<16;depth++){
   void *it=nullptr;
   while(void *m=next(k,&it)){
    const char *name=fn<const char*(*)(void*)>(boot.meta.method_get_name)(m);
    if(!name||std::strcmp(name,"get_Shadow")!=0||
       fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=0)continue;
    if(preferred&&native_entry(m)==preferred)return m;
    if(!fallback)fallback=m;
   }
   if(!get_parent)break;
   k=get_parent(k);
  }
  return fallback;
 }catch(const Failure&){return nullptr;}
}
// Zero-argument PokemonProto boolean getter preferred at its verified native entry, then by name.
void *pokemon_method_at(void *pokemon_class,const char *name,uint64_t rva){
 const uintptr_t base=reinterpret_cast<uintptr_t>(boot.module_base);
 if(!pokemon_class||!base||!rva||rva>=boot.module_size||base>UINTPTR_MAX-rva)return nullptr;
 const uintptr_t expected=base+static_cast<uintptr_t>(rva);
 auto next=fn<void*(*)(void*,void**)>(exp("class_get_methods"));
 auto get_parent=reinterpret_cast<void*(*)(void*)>(dlsym(boot.handle,"il2cpp_class_get_parent"));
 for(void *k=pokemon_class;k;k=get_parent?get_parent(k):nullptr){
  void *it=nullptr;
  while(void *m=next(k,&it)){
   const char *method_name=fn<const char*(*)(void*)>(boot.meta.method_get_name)(m);
   if(!method_name||std::strcmp(method_name,name)!=0||
      fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=0)continue;
   if(native_entry(m)==expected)return m;
  }
  if(!get_parent)break;
 }
 return nullptr;
}
bool pokemon_boolean(void *pokemon,const char *name,uint64_t rva,bool &value){
 if(!pokemon)return false;
 void *m=pokemon_method_at(klass(pokemon),name,rva);
 if(!m)m=find_method(klass(pokemon),name,0);
 if(!m)return false;
 auto get_virtual=reinterpret_cast<void*(*)(void*,void*)>(dlsym(boot.handle,"il2cpp_object_get_virtual_method"));
 if(get_virtual){void *resolved=get_virtual(pokemon,m);if(resolved)m=resolved;}
 try{
  void *boxed_value=invoke(m,pokemon);
  if(!boxed_value||typename_of(fn<void*(*)(void*)>(boot.meta.class_get_type)(klass(boxed_value)))!="System.Boolean")return false;
  value=boxed<bool>(boxed_value,"System.Boolean");return true;
 }catch(const Failure&){return false;}
}
// PokemonDisplayProto.Alignment: 1 = Shadow, 2 = Purified, -1 when unreadable.
int pokemon_alignment(void *pokemon){
 if(!pokemon)return -1;
 try{
  void *field=find_field(klass(pokemon),"pokemonDisplay_");
  if(!field||(fn<int(*)(void*)>(boot.meta.field_get_flags)(field)&0x10))return -1;
  if(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(field))!="Holoholo.Rpc.PokemonDisplayProto")return -1;
  void *display=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(pokemon,field,&display);
  if(!display||klass(display)!=cls("Holoholo.Rpc","PokemonDisplayProto"))return -1;
  return enum_field(display,"Alignment");
 }catch(const Failure&){return -1;}
}
bool shadow_state(void *pokemon){
 bool value=false;
 return (pokemon_boolean(pokemon,"get_IsShadowPokemon",0,value)&&value)
     ||pokemon_alignment(pokemon)==1;
}
bool deployed_field(void *pokemon,const char *name){
 try{
  void *field=find_field(klass(pokemon),name);
  if(!field||(fn<int(*)(void*)>(boot.meta.field_get_flags)(field)&0x10)||
     typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(field))!="System.String")return false;
  void *value=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(pokemon,field,&value);
  return !string(value).empty();
 }catch(const Failure&){return false;}
}
void open_env(){
 static bool diagnostics_logged=false;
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
 void *pk=nullptr;
 try{pk=pokemon_proto_class();}catch(const Failure &e){
  __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","PokemonProto class lookup failed: %s",e.where);
 }
 require(pk,"Purify unavailable: Holoholo.Rpc.PokemonProto class not found in loaded images");
 env.pokemon_class=pk;
 void *shadow_cls=nullptr;
 try{shadow_cls=shadow_attributes_class();}catch(const Failure &e){
  __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","ShadowAttributesProto class lookup failed: %s; using type-name guard and offsets",e.where);
 }
 env.shadow_class=shadow_cls;
 const uintptr_t base=reinterpret_cast<uintptr_t>(boot.module_base);
 const uintptr_t rva=static_cast<uintptr_t>(PGR_GAME_BATCH_PURIFY_CPP_POKEMON_GET_SHADOW_RVA);
 const bool rva_ok=base&&rva<boot.module_size&&rva<=UINTPTR_MAX-base;
 const uintptr_t preferred=rva_ok?base+rva:0;
 try{env.shadow_getter=shadow_getter_of(pk,preferred);}catch(const Failure&){env.shadow_getter=nullptr;}
 if(!env.shadow_getter&&pk){try{env.shadow_getter=find_method(pk,"get_Shadow",0);}catch(const Failure&){}}
 try{env.shadow_field=shadow_field_of(pk);}catch(const Failure&){env.shadow_field=nullptr;}
 uintptr_t getter_entry=0;
 if(env.shadow_getter){
  bool keep=true;
  try{
   std::string return_type=typename_of(fn<void*(*)(void*)>(boot.meta.method_get_return_type)(env.shadow_getter));
   if(return_type.find("ShadowAttributesProto")==std::string::npos){
    __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","PokemonProto.get_Shadow return type mismatch (%s); using shadow_ field/offset fallback",return_type.c_str());
    keep=false;
   }
  }catch(const Failure &e){
   __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","PokemonProto.get_Shadow return type lookup failed: %s; using shadow_ field/offset fallback",e.where);
   keep=false;
  }
  if(keep){
   getter_entry=native_entry(env.shadow_getter);
   if(preferred&&getter_entry!=preferred){
    __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","PokemonProto.get_Shadow RVA mismatch entry=0x%llx expected=0x%llx (actual==base+rva check failed, non-fatal); clearing getter and using shadow_ field/offset fallback at +0x%zx",
        static_cast<unsigned long long>(getter_entry),static_cast<unsigned long long>(preferred),kPokemonShadowOffset);
    keep=false;
   }
  }
  if(!keep)env.shadow_getter=nullptr;
 }
 // ShadowAttributesProto getters/fields, with verified 0.441.2 field offsets +0x10/+0x14 fallback.
 if(shadow_cls){
  try{env.dust_getter=find_method(shadow_cls,"get_PurificationStardustNeeded",0);}catch(const Failure&){env.dust_getter=nullptr;}
  try{env.candy_getter=find_method(shadow_cls,"get_PurificationCandyNeeded",0);}catch(const Failure&){env.candy_getter=nullptr;}
  const char *dust_fields[]={"PurificationStardustNeeded","purificationStardustNeeded_"};
  const char *candy_fields[]={"PurificationCandyNeeded","purificationCandyNeeded_"};
  for(const char *name:dust_fields){try{void *f=find_field(shadow_cls,name);if(f&&!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)){env.dust_field=f;break;}}catch(const Failure&){}}
  for(const char *name:candy_fields){try{void *f=find_field(shadow_cls,name);if(f&&!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)){env.candy_field=f;break;}}catch(const Failure&){}}
 }
 if(!diagnostics_logged){
  diagnostics_logged=true;
  __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify",
      "Shadow lookup ready (getter=%p getter_resolved=%d getter_entry=0x%llx preferred=0x%llx field=%p field_resolved=%d field_path=%s shadow_offset=0x%zx dust_getter_resolved=%d dust_field_resolved=%d dust_offset=0x%zx candy_getter_resolved=%d candy_field_resolved=%d candy_offset=0x%zx pokemon_class=%p shadow_class=%p rva=0x%llx module_base=%p module_size=0x%llx)",
      env.shadow_getter,env.shadow_getter?1:0,static_cast<unsigned long long>(getter_entry),
      static_cast<unsigned long long>(preferred),env.shadow_field,env.shadow_field?1:0,shadow_field_path,kPokemonShadowOffset,
      env.dust_getter?1:0,env.dust_field?1:0,kShadowDustOffset,
      env.candy_getter?1:0,env.candy_field?1:0,kShadowCandyOffset,
      env.pokemon_class,env.shadow_class,
      static_cast<unsigned long long>(rva),boot.module_base,static_cast<unsigned long long>(boot.module_size));
 }
 env.account=string(call(env.player.get(),"get_PlayerId"));
 env.open=true;
}
int64_t dust_stock(){return boxed<int>(call(env.iap.get(),"get_Stardusts"),"System.Int32");}
int64_t candy_stock(int family){void *a[]={&family};return boxed<int>(call(env.player.get(),"GetCandyCountForPokemonFamily",1,a),"System.Int32");}
Root pokemon(uint64_t id){void *a[]={&id};return Root(call(env.bag.get(),"GetPokemon",1,a));}

struct Rules {bool skip_high_iv=true,skip_pvp=true,skip_costume=true;uint64_t tag_id=0;int64_t min_dust=0,min_candy=0;};
bool has_tag(Root &p,uint64_t tag_id){
 Root tags=reference(p.get(),"pokemonTagIds_","Niantic.Protobuf.Collections.RepeatedField");int n=count(tags,1000);
 for(int i=0;i<n;i++){Root v=item(tags,i);if(boxed<uint64_t>(v.get(),"System.UInt64")==tag_id)return true;}return false;
}
bool valid_shadow_pointer(const void *pointer){
 const uintptr_t value=reinterpret_cast<uintptr_t>(pointer);
 // User-space LP64 heap pointer, 8-byte aligned (il2cpp object header) and not inside libil2cpp's mapping.
 constexpr uintptr_t kMinUserAddress=0x10000;
 constexpr uintptr_t kMaxUserAddress=0x0000800000000000ULL;
 if(value<kMinUserAddress||value>=kMaxUserAddress||(value&7u)!=0)return false;
 const uintptr_t base=reinterpret_cast<uintptr_t>(boot.module_base);
 const uint64_t size=boot.module_size;
 if(base&&size&&value>=base&&static_cast<uint64_t>(value-base)<size)return false;
 return true;
}
struct ShadowProbe {
 bool getter_null=false,getter_failed=false;
 bool field_tried=false,field_null=false,field_failed=false;
 bool offset_null=false,offset_rejected=false;
 bool wrong_type=false;
 const char *path="none";
 std::string observed_type="none";
 void *offset_raw=nullptr;
};
Root shadow_attributes(void *pokemon,ShadowProbe *probe=nullptr){
 if(!pokemon)return {};
 auto take=[&](void *raw,const char *path)->Root{
  if(!raw)return {};
  if(probe)probe->path=path;
  if(!valid_shadow_pointer(raw)){
   if(probe){if(path&&std::strcmp(path,"offset")==0)probe->offset_rejected=true;else probe->wrong_type=true;probe->observed_type="invalid-pointer";}
   __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","Ignoring invalid shadow_ pointer %p via %s",raw,path?path:"unknown");
   return {};
  }
  if(!object_is_class(raw,"Holoholo.Rpc.ShadowAttributesProto",shadow_attributes_class())){
   if(probe){probe->wrong_type=true;probe->observed_type=object_type_name(raw);}
   __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","Ignoring non-ShadowAttributesProto object %s via %s",
       probe?probe->observed_type.c_str():"unknown",path?path:"unknown");
   return {};
  }
  return Root(raw);
 };
 if(env.shadow_getter){
  void *method=env.shadow_getter;
  auto get_virtual=reinterpret_cast<void*(*)(void*,void*)>(dlsym(boot.handle,"il2cpp_object_get_virtual_method"));
  if(get_virtual){void *resolved=get_virtual(pokemon,method);if(resolved)method=resolved;}
  try{
   void *raw=invoke(method,pokemon);
   if(!raw){if(probe)probe->getter_null=true;}
   else{Root shadow=take(raw,"getter");if(shadow)return shadow;}
  }catch(const Failure &e){
   if(probe)probe->getter_failed=true;
   __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","PokemonProto.get_Shadow failed: %s; using shadow_ field/offset fallback",e.where);
  }
 }
 if(env.shadow_field){
  if(probe)probe->field_tried=true;
  try{
   void *raw=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(pokemon,env.shadow_field,&raw);
   if(!raw){if(probe)probe->field_null=true;}
   else{Root shadow=take(raw,"field");if(shadow)return shadow;}
  }catch(const Failure &e){
   if(probe)probe->field_failed=true;
   __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","PokemonProto.shadow_ field read failed: %s; using offset",e.where);
  }
 }
 // Verified 0.441.2 fallback: PokemonProto.shadow_ at +0x118, read only for a non-null PokemonProto.
 void *raw=nullptr;memcpy(&raw,static_cast<const char*>(pokemon)+kPokemonShadowOffset,sizeof(raw));
 if(probe)probe->offset_raw=raw;
 if(!raw){if(probe)probe->offset_null=true;return {};}
 Root shadow=take(raw,"offset");if(shadow)return shadow;
 if(probe)probe->offset_rejected=true;
 return {};
}
struct GatherSkip {bool filtered=false,wrong_type=false;std::string wrong_type_name;};
// Gathers the facts the policy needs. Cheap flags are read for every Pokemon; costs, costume and PvP
// only for Shadow Pokemon that no cheap rule has rejected yet.
Facts gather(Root &p,const Rules &rules,GatherSkip *skip=nullptr){
 Facts f;require(bool(p),"Pokemon no longer available");
 if(!object_is_class(p.get(),"Holoholo.Rpc.PokemonProto",pokemon_proto_class())){
  std::string actual=object_type_name(p.get());
  __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","Skipping object: expected Holoholo.Rpc.PokemonProto, got %s",actual.c_str());
  if(skip){skip->wrong_type=true;skip->wrong_type_name=actual;skip->filtered=true;}
  f.shadow=false;return f;
 }
 f.id=field<uint64_t>(p.get(),"id_","System.UInt64");f.uncertain=uncertain_active(f.id);
 f.species=field<int>(p.get(),"pokemonId_","System.Int32");
 f.tagged=!rules.tag_id||has_tag(p,rules.tag_id);
 f.is_egg=field<bool>(p.get(),"isEgg_","System.Boolean");f.favorite=field<bool>(p.get(),"favorite_","System.Boolean");
 f.unavailable=field<bool>(p.get(),"isBad_","System.Boolean");f.component=field<bool>(p.get(),"isComponent_","System.Boolean");
 f.fused=field<bool>(p.get(),"isFusion_","System.Boolean");f.training=field<bool>(p.get(),"isActivelyTraining_","System.Boolean");
 f.escrow=field<bool>(p.get(),"inEscrow_","System.Boolean");
 bool deployed=false;
 f.deployed=(pokemon_boolean(p.get(),"get_IsDeployed",0,deployed)&&deployed)||
     deployed_field(p.get(),"deployedFortId_")||deployed_field(p.get(),"deployedStationId_");
 const int alignment=pokemon_alignment(p.get());
 bool purified=false,shadow_value=false;
 f.purified=(pokemon_boolean(p.get(),"get_IsPurifiedPokemon",0,purified)&&purified)||alignment==2;
 f.shadow=(pokemon_boolean(p.get(),"get_IsShadowPokemon",0,shadow_value)&&shadow_value)||alignment==1;
 if(!f.shadow||f.is_egg||!f.id)return f;
 if(!p.get()){if(skip)skip->filtered=true;f.shadow=false;return f;}
 ShadowProbe probe;
 Root shadow=shadow_attributes(p.get(),&probe);
 bool valid_shadow=false;
 if(shadow){
  try{valid_shadow=object_is_class(shadow.get(),"Holoholo.Rpc.ShadowAttributesProto",shadow_attributes_class());}catch(const Failure&){}
 }
 if(!shadow||!valid_shadow){
  static uint64_t last_shadow_warn_ms=0;
  const uint64_t now=clock_ms();
  if(!last_shadow_warn_ms||now<last_shadow_warn_ms||now-last_shadow_warn_ms>=5000){
   last_shadow_warn_ms=now;
   std::string class_name="unknown";
   try{class_name=typename_of(fn<void*(*)(void*)>(boot.meta.class_get_type)(klass(p.get())));}catch(const Failure&){}
   const char *getter_state=!env.shadow_getter?"absent":probe.getter_failed?"error":probe.getter_null?"null":"returned";
   const char *field_state=!env.shadow_field?"absent":probe.field_failed?"error":probe.field_null?"null":"returned";
   const char *offset_state=probe.offset_rejected?"rejected":probe.offset_null?"null":"read";
   __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify",
       "ShadowAttributesProto unavailable id=%llu pokemon=%p class=%s shadow=%p path=%s getter=%s field=%s field_path=%s offset_0x%zx_raw=%p offset=%s; using getter/alignment state and zero cost estimates",
       (unsigned long long)f.id,p.get(),class_name.c_str(),shadow.get(),probe.path,getter_state,field_state,
       shadow_field_path,kPokemonShadowOffset,probe.offset_raw,offset_state);
  }
 }
 void *buddy_args[]={&f.id};f.buddy=boxed<bool>(call(env.buddy.get(),"GetIsBuddy",1,buddy_args),"System.Boolean");
 void *gm_args[]={env.gm.get()};f.family=enum_box(call(p.get(),"GetFamilyId",1,gm_args));
 f.attack=field<int>(p.get(),"individualAttack_","System.Int32");f.defense=field<int>(p.get(),"individualDefense_","System.Int32");f.stamina=field<int>(p.get(),"individualStamina_","System.Int32");
 if(valid_shadow){
  int64_t dust=-1,candy=-1;bool g1=false,g2=false;std::string n1,n2;
  const bool has_dust=read_cost(shadow.get(),"PurificationStardustNeeded",kShadowDustOffset,dust,g1,n1)&&dust>=0&&dust<=pgr_purify::kMaxReserve;
  const bool has_candy=read_cost(shadow.get(),"PurificationCandyNeeded",kShadowCandyOffset,candy,g2,n2)&&candy>=0&&candy<=pgr_purify::kMaxReserve;
  if(has_dust)f.dust_cost=dust;
  if(has_candy)f.candy_cost=candy;
 }
 if(f.dust_cost<0||f.candy_cost<0){
  if(rules.min_dust==0&&rules.min_candy==0){
   f.dust_cost=f.candy_cost=0;f.costs_known=false;
   __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","Purify cost unreadable id=%llu; costs_known=false, game validates resources",(unsigned long long)f.id);
  }else{
   __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","Purify cost unavailable id=%llu with nonzero reserve",(unsigned long long)f.id);
   f.dust_cost=-1;f.candy_cost=-1;
  }
 }
 if(rules.skip_costume){
  f.costume=true;  // unreadable counts as protected
  try{void *display=field<void*>(p.get(),"pokemonDisplay_","Holoholo.Rpc.PokemonDisplayProto");if(display)f.costume=enum_field(display,"Costume")!=0;}catch(const Failure&){}
 }
 if(rules.skip_pvp){
  f.pvp_keep=true;  // unavailable PvP data counts as protected
  if(pgr_pvp_keep){char text[96]{};f.pvp_keep=pgr_pvp_keep(p.get(),f.attack,f.defense,f.stamina,f.species,owner,text,sizeof(text))!=0;}
 }
 return f;
}
bool same(const Facts &a,const Facts &b){return a.id==b.id&&a.family==b.family&&a.dust_cost==b.dust_cost&&a.candy_cost==b.candy_cost&&a.costs_known==b.costs_known;}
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
// Reads PurifyPokemonOutProto.Types.Status from a completed promise. Returns -1 when
// the response is still pending or its class/status field is not readable.
int purify_response_status(void *response){
 if(!response)return -1;
 std::string class_name="unknown",detail="class mismatch";
 try{
  void *k=klass(response);
  class_name=typename_of(fn<void*(*)(void*)>(boot.meta.class_get_type)(k));
  if(class_name.find("Purify")!=std::string::npos){
   const char *names[]={"status_","Status","status","result_","Result","result"};
   detail="status field missing";
   for(const char *name:names){
    void *f=find_field(k,name);if(!f)continue;
    if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
    void *ft=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);
    std::string type=typename_of(ft);
    detail="unexpected status field type";
    void *fk=fn<void*(*)(void*)>(boot.meta.class_from_type)(ft);
    const bool is_enum=fk&&fn<bool(*)(void*)>(boot.meta.class_is_enum)(fk);
    if(type!="System.Int32"&&!is_enum&&type.find("Status")==std::string::npos&&type.find("Result")==std::string::npos)continue;
    int value=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(response,f,&value);
    return value;
   }
   // Fallback for renamed backing fields: take a Status/Result enum, or the only enum field.
   detail="no Status/Result enum field";
   auto next=fn<void*(*)(void*,void**)>(exp("class_get_fields"));
   void *it=nullptr,*first_enum=nullptr;int enum_count=0;
   while(void *f=next(k,&it)){
    if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
    void *ft=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);
    std::string type=typename_of(ft);
    if(type.find("Status")!=std::string::npos||type.find("Result")!=std::string::npos){
     int value=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(response,f,&value);
     return value;
    }
    void *fk=fn<void*(*)(void*)>(boot.meta.class_from_type)(ft);
    if(fk&&fn<bool(*)(void*)>(boot.meta.class_is_enum)(fk)){if(!first_enum)first_enum=f;++enum_count;}
   }
   if(enum_count==1&&first_enum){
    int value=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(response,first_enum,&value);
    return value;
   }
  }
 }catch(const Failure &e){
  __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","PurifyPokemonOutProto status read failed: class=%s where=%s",class_name.c_str(),e.where);
  return -1;
 }
 static uint64_t last_status_warn=0;
 const uint64_t now=clock_ms();
 if(!last_status_warn||now<last_status_warn||now-last_status_warn>=5000){
  last_status_warn=now;
  __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","PurifyPokemonOutProto status unreadable: class=%s status=-1 detail=%s",class_name.c_str(),detail.c_str());
 }
 return -1;
}
int purify_promise_status(Root &promise){
 if(!promise)return -1;
 auto vr=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));
 if(!vr||!vr->poll)return -1;
 PgrVgpResultsResult out{};int rc=vr->poll(promise.get(),1,owner,&out);
 Root response;response.h=out.value_handle;
 if(rc!=PGR_VR_DONE||!response)return -1;
 return purify_response_status(response.get());
}
// Confirmed once the bag shows the Pokemon is no longer Shadow.
bool purified_now(uint64_t id){
 Root p=pokemon(id);if(!p)return false;
 return !shadow_state(p.get());
}
// Species name lookup for the bag-wide purifiable preview: bundled PvPoke table first (game names),
// then #<dexId> when the species is unnamed or unknown.
std::string species_name_for_dex(int dex){
 if(dex<=0)return "#0";
 const int n=pgr_pvp::species_count();
 for(int i=0;i<n;++i){
  if(pgr_pvp::species_dex(i)==dex&&pgr_pvp::species_base(i)){
   const char *name=pgr_pvp::species_name(i);if(name&&*name)return name;
  }
 }
 for(int i=0;i<n;++i){
  if(pgr_pvp::species_dex(i)==dex){
   const char *name=pgr_pvp::species_name(i);if(name&&*name)return name;
  }
 }
 return "#"+std::to_string(dex);
}
std::string purified_label(const Facts &f){
 std::string name=species_name_for_dex(f.species);
 if(f.attack>=0&&f.defense>=0&&f.stamina>=0)
  name+=" (IV "+std::to_string(f.attack)+"/"+std::to_string(f.defense)+"/"+std::to_string(f.stamina)+")";
 return name;
}
// Expire timed-out unconfirmed ids and re-verify the rest against live Shadow state on scan.
void refresh_uncertain(){
 const uint64_t now=clock_ms();
 for(auto it=uncertain.begin();it!=uncertain.end();){
  bool keep=now>=it->second&&now-it->second<kUncertainMs;
  if(keep){try{if(purified_now(it->first))keep=false;}catch(const Failure&){}}
  if(!keep){it=uncertain.erase(it);continue;}
  ++it;
 }
}

// ---------- Mass Purify ----------
struct Batch {
 uint64_t token=0,tag_id=0,started=0,last_event=0,next=0,since=0;
 std::string tag,account,phase="idle";
 pgr_purify::BatchConfig cfg;Rules rules;
 Root rows,hold,promise;int total_rows=0,scan_index=0,index=0,skipped=0,non_shadow_skipped=0,filtered_skipped=0,completed=0;
 int64_t dust_cost=0,candy_cost=0;pgr_purify::Budget budget;bool costs_known=true;
 std::vector<Facts> candidates;std::set<uint64_t> seen;std::vector<std::string> details;
 std::vector<std::string> purified;
 struct NameSummary {int count=0;int64_t dust=0,candy=0;};
 std::map<std::string,NameSummary> purifiable_by_name;
 std::map<std::string,std::vector<std::string>> skipped_by_name;
 int skipped_reason_count=0;
 Facts sending;bool pending=false,canceled=false;
};
Batch batch;
constexpr size_t kMaxSkipReasons=8,kMaxReasonsPerName=4,kMaxPurifiablePreview=6,kMaxBlockedPreview=4;
bool exact_cost_shortfall(const std::string &why){
 return why.find("short by ")!=std::string::npos||why.find("Insufficient candy/dust")!=std::string::npos;
}
void add_skip_reason(const std::string &name,const std::string &why){
 if(name.empty()||why.empty()||why=="Not a Shadow Pokemon")return;
 ++batch.skipped_reason_count;
 auto it=batch.skipped_by_name.find(name);
 if(it==batch.skipped_by_name.end()){
  if(batch.skipped_by_name.size()>=kMaxSkipReasons)return;
  it=batch.skipped_by_name.emplace(name,std::vector<std::string>{}).first;
 }
 std::vector<std::string> &list=it->second;
 if(std::find(list.begin(),list.end(),why)==list.end()&&list.size()<kMaxReasonsPerName)list.push_back(why);
}
std::string join_reasons(const std::vector<std::string> &list){
 std::string out;for(const auto &why:list){if(!out.empty())out+="; ";out+=why;}
 return out;
}
std::string filter_reasons(const std::vector<std::string> &list,bool exact_cost){
 std::string out;
 for(const auto &why:list){
  if(exact_cost_shortfall(why)!=exact_cost)continue;
  if(!out.empty())out+="; ";
  out+=why;
 }
 return out;
}
std::string batch_preview_text(){
 std::string out="Purifiable ("+std::to_string(batch.candidates.size());
 if(batch.costs_known)out+=", dust "+std::to_string(batch.dust_cost)+", candy "+std::to_string(batch.candy_cost);
 out+=")";
 if(batch.purifiable_by_name.empty())out+=": none";
 else{
  out+=": ";bool first=true;size_t shown=0;
  for(const auto &kv:batch.purifiable_by_name){
   if(shown>=kMaxPurifiablePreview)break;
   if(!first)out+=", ";
   first=false;
   out+=kv.first+" x"+std::to_string(kv.second.count);
   ++shown;
  }
  if(batch.purifiable_by_name.size()>shown)
   out+=" and "+std::to_string(batch.purifiable_by_name.size()-shown)+" more";
 }
 std::vector<std::pair<std::string,std::string>> blocked,skips;
 for(const auto &kv:batch.skipped_by_name){
  const std::string low=filter_reasons(kv.second,true);
  const std::string other=filter_reasons(kv.second,false);
  if(!low.empty()&&batch.costs_known){
   blocked.emplace_back(kv.first,low);
   if(!other.empty())skips.emplace_back(kv.first,other);
  }else if(!low.empty()||!other.empty())skips.emplace_back(kv.first,join_reasons(kv.second));
 }
 size_t blocked_shown=0;
 if(!blocked.empty()){
  out+="; Blocked/Low candy or dust ("+std::to_string(blocked.size())+"): ";
  bool first=true;
  for(const auto &entry:blocked){
   if(blocked_shown>=kMaxBlockedPreview)break;
   if(!first)out+=", ";
   first=false;
   out+=entry.first+" ("+entry.second+")";
   ++blocked_shown;
  }
  if(blocked.size()>blocked_shown)
   out+=" and "+std::to_string(blocked.size()-blocked_shown)+" more";
 }
 if(batch.skipped>0||batch.non_shadow_skipped>0||!skips.empty()){
  out+="; Skipped ("+std::to_string(batch.skipped)+"): ";
  bool first=true;size_t shown=0;
  if(batch.non_shadow_skipped>0){out+=std::to_string(batch.non_shadow_skipped)+" non-Shadow";first=false;}
  for(const auto &entry:skips){
   if(shown>=kMaxSkipReasons)break;
   if(!first)out+=", ";
   first=false;
   out+=entry.first+" ("+entry.second+")";
   ++shown;
  }
  if(first)out+="other entries";
  const size_t shown_reasons=shown+blocked_shown;
  if(batch.skipped_reason_count>int(shown_reasons))
   out+=", and "+std::to_string(size_t(batch.skipped_reason_count)-shown_reasons)+" more";
 }
 return out;
}
std::string batch_preview_names_json(){
 std::string out="[";
 bool first=true;
 for(const auto &kv:batch.purifiable_by_name){
  if(!first)out+=",";first=false;
  out+="\""+escape(kv.first)+"\"";
 }
 return out+"]";
}
void publish(const std::string &phase,const std::string &message){
 batch.phase=phase;batch.last_event=clock_ms();
 std::string j="{\"kind\":\"batch-purify\",\"token\":"+std::to_string(batch.token)+",\"phase\":\""+phase+"\",\"message\":\""+escape(message)+"\",\"total\":"+std::to_string(batch.candidates.size())
  +",\"completed\":"+std::to_string(batch.completed)+",\"skipped\":"+std::to_string(batch.skipped)
  +",\"shadowNullSkipped\":"+std::to_string(batch.non_shadow_skipped)
  +",\"filteredSkipped\":"+std::to_string(batch.filtered_skipped)
  +",\"elapsedMs\":"+std::to_string(batch.started?clock_ms()-batch.started:0);
 if(batch.costs_known)j+=",\"dustCost\":"+std::to_string(batch.dust_cost)+",\"candyCost\":"+std::to_string(batch.candy_cost);
 j+=",\"purified_list\":[";
 bool first=true;
 for(const auto &name:batch.purified){
  if(!first)j+=",";first=false;
  j+="\""+escape(name)+"\"";
 }
 j+="],\"purifiable\":[";
 first=true;
 for(const auto &kv:batch.purifiable_by_name){
  if(!first)j+=",";first=false;
  j+="{\"name\":\""+escape(kv.first)+"\",\"count\":"+std::to_string(kv.second.count)
    +",\"dustCost\":"+std::to_string(kv.second.dust)+",\"candyCost\":"+std::to_string(kv.second.candy)+"}";
 }
 j+="],\"skipReasons\":[";
 first=true;size_t skip_entries=0;
 for(const auto &kv:batch.skipped_by_name){
  if(skip_entries>=kMaxSkipReasons)break;
  if(!first)j+=",";first=false;
  j+="{\"name\":\""+escape(kv.first)+"\",\"reason\":\""+escape(join_reasons(kv.second))+"\"}";
  ++skip_entries;
 }
 j+="]}";
 __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","%s",j.c_str());emit("batch-purify",j);
}
bool active(){return batch.phase=="scanning"||batch.phase=="ready"||batch.phase=="running";}
void prepare(const pgr_purify::BatchConfig &cmd){
 batch=Batch{};batch.token=cmd.token;batch.cfg=cmd;batch.tag=cmd.tag;
 batch.rules={cmd.skip_high_iv,cmd.skip_pvp,cmd.skip_costume,0,cmd.min_dust,cmd.min_candy};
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
  void *pk=pokemon_proto_class();require(pk,"PokemonProto class not found");
  batch.hold=Root(fn<void*(*)(void*,uintptr_t)>(exp("array_new"))(pk,uintptr_t(n)));require(bool(batch.hold),"storage copy");
  int zero=0;void *args[]={batch.hold.get(),&zero};invoke(method(k,"CopyTo",2),all.get(),args);batch.total_rows=n;
 }
 publish("scanning","Checking Shadow Pokemon, Stardust and candy");
}
Root row_at(int i){
 Root row;
 if(batch.rules.tag_id){row=item(batch.rows,i);}
 else{
  void *p=nullptr;memcpy(&p,static_cast<char*>(batch.hold.get())+0x20+size_t(i)*8,sizeof(p));
  row=Root(p);
 }
 if(!row.get())return row;
 if(!object_is_class(row.get(),"Holoholo.Rpc.PokemonProto",pokemon_proto_class())){
  __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","Preview skip index=%d: expected Holoholo.Rpc.PokemonProto in %s row, got %s",
      i,batch.rules.tag_id?"tagged":"untagged",object_type_name(row.get()).c_str());
  return Root();
 }
 return row;
}
void scan(){
 if(batch.scan_index==0)refresh_uncertain();
 const int64_t dust=dust_stock();
 int end=std::min(batch.scan_index+kScanStep,batch.total_rows);
 for(;batch.scan_index<end;++batch.scan_index){
  if(batch.rules.tag_id&&count(batch.rows,25000)!=batch.total_rows)throw Failure{"tag changed while scanning; preview again"};
  Root row=row_at(batch.scan_index);
  if(!row){++batch.filtered_skipped;++batch.skipped;
   __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","Preview skip index=%d: null or non-PokemonProto entry",batch.scan_index);continue;}
  GatherSkip skip;Facts f=gather(row,batch.rules,&skip);
  const std::string name=species_name_for_dex(f.species);
  if(skip.wrong_type||skip.filtered){
   ++batch.filtered_skipped;++batch.skipped;
   const char *why=skip.wrong_type?"not PokemonProto":"filtered";
   add_skip_reason(name,why);
   __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","Preview skip id=%llu name=%s %s",(unsigned long long)f.id,name.c_str(),why);continue;
  }
  if(!f.shadow&&!batch.rules.tag_id){
   // Untagged bag-wide scan: normal non-Shadow Pokemon stay non-fatal skips without
   // adding per-species skip reasons that would flood the preview modal.
   ++batch.filtered_skipped;++batch.skipped;++batch.non_shadow_skipped;
   continue;
  }
  const char *verdict_reason=verdict(f,batch.rules);
  if(verdict_reason&&std::strcmp(verdict_reason,"Not a Shadow Pokemon")==0){
   ++batch.filtered_skipped;++batch.skipped;++batch.non_shadow_skipped;
   continue;
  }
  std::string why=verdict_reason?verdict_reason:"";
  if(why.empty()&&!batch.seen.insert(f.id).second)why="Duplicate tag entry";
  if(why.empty()&&int(batch.candidates.size())>=batch.cfg.max_purify)why="Above preview limit";
  if(why.empty()){
   const int64_t candy=candy_stock(f.family);
   if(!batch.budget.reserve(f,dust,candy,batch.cfg.min_dust,batch.cfg.min_candy)){
    why=(batch.costs_known&&f.costs_known)
        ? pgr_purify::reserve_shortfall_reason(f,batch.budget,dust,candy,batch.cfg.min_dust,batch.cfg.min_candy)
        : "Stardust or candy would fall below the reserve";
   }
  }
  if(!why.empty()){
   ++batch.filtered_skipped;++batch.skipped;
   add_skip_reason(name,why);
   if(batch.details.size()<24)batch.details.push_back(name+": "+why);
   __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","Preview skip id=%llu name=%s %s",(unsigned long long)f.id,name.c_str(),why.c_str());continue;
  }
  batch.candidates.push_back(f);
  if(f.costs_known){batch.dust_cost+=f.dust_cost;batch.candy_cost+=f.candy_cost;}
  else batch.costs_known=false;
  Batch::NameSummary &summary=batch.purifiable_by_name[name];
  ++summary.count;
  if(f.costs_known){summary.dust+=f.dust_cost;summary.candy+=f.candy_cost;}
 }
 if(batch.scan_index>=batch.total_rows){
  batch.rows.reset();batch.hold.reset();
  std::string summary=batch_preview_text();
  if(!batch.costs_known)summary+="; some purification costs are unavailable and the game will validate resources";
  const std::string names=batch_preview_names_json();
  __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","BagScan purifiable=%s candidates=%d skipped=%d costsKnown=%d details=%s",
      names.c_str(),int(batch.candidates.size()),batch.skipped,batch.costs_known?1:0,summary.c_str());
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
 const std::string expected_name=species_name_for_dex(expected.species);
 auto skip=[&](const std::string &name,const std::string &why){
  add_skip_reason(name,why);publish("running","Skipped "+name+": "+why);
 };
 if(!current){++batch.skipped;skip(expected_name,"changed or unavailable");return;}
 if(!object_is_class(current.get(),"Holoholo.Rpc.PokemonProto",pokemon_proto_class())){
  std::string actual=object_type_name(current.get());++batch.filtered_skipped;++batch.skipped;
  __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","Execute skip id=%llu name=%s: expected Holoholo.Rpc.PokemonProto, got %s",
      (unsigned long long)expected.id,expected_name.c_str(),actual.c_str());
  skip(expected_name,"not PokemonProto (got "+actual+")");return;
 }
 GatherSkip skip_info;Facts fresh=gather(current,batch.rules,&skip_info);
 const std::string name=species_name_for_dex(fresh.species);
 if(skip_info.wrong_type||skip_info.filtered){
  ++batch.filtered_skipped;++batch.skipped;
  const char *why=skip_info.wrong_type?"not PokemonProto":"filtered";
  __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","Execute skip id=%llu name=%s %s",(unsigned long long)expected.id,name.c_str(),why);
  skip(name,why);return;
 }
 const char *verdict_reason=verdict(fresh,batch.rules);
 if(verdict_reason||!same(expected,fresh)){
  ++batch.filtered_skipped;++batch.skipped;
  if(verdict_reason){
   if(std::strcmp(verdict_reason,"Not a Shadow Pokemon")==0)++batch.non_shadow_skipped;
   __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","Execute skip id=%llu name=%s %s",
       (unsigned long long)expected.id,name.c_str(),verdict_reason);
   skip(name,verdict_reason);
  }else skip(name,"changed or unavailable");
  return;
 }
 const int64_t dust=dust_stock(),candy=candy_stock(fresh.family);
 pgr_purify::Budget one;
 if(!one.reserve(fresh,dust,candy,batch.cfg.min_dust,batch.cfg.min_candy)){
  ++batch.filtered_skipped;++batch.skipped;
  const std::string why=pgr_purify::reserve_shortfall_reason(fresh,one,dust,candy,batch.cfg.min_dust,batch.cfg.min_candy);
  __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","Execute skip id=%llu name=%s %s",
      (unsigned long long)expected.id,name.c_str(),why.c_str());
  skip(name,why);return;
 }
 if(!authorized(permission()))return;
 batch.sending=fresh;batch.since=clock_ms();batch.next=batch.since+kPaceMs;mark_uncertain(fresh.id);
 batch.promise=send_purify(current);batch.pending=true;publish("running","Purifying Shadow Pokemon");
}
void poll_request(){
 const std::string name=species_name_for_dex(batch.sending.species);
 if(promise_failed(batch.promise)){clear_uncertain(batch.sending.id);batch.promise.reset();batch.pending=false;++batch.skipped;publish("error","Purify declined by the game for "+name+"; batch stopped");return;}
 const int purify_status=purify_promise_status(batch.promise);
 if(purify_status==kPurifyErrorPokemonNotShadow){
  __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","PurifyPokemonOutProto status=%d ErrorPokemonNotShadow; non-fatal skip id=%llu name=%s",
      purify_status,(unsigned long long)batch.sending.id,name.c_str());
  clear_uncertain(batch.sending.id);batch.promise.reset();batch.pending=false;++batch.skipped;++batch.non_shadow_skipped;
  const std::string reason=pgr_purify::purify_status_reason(purify_status);
  add_skip_reason(name,reason);publish("running","Skipped "+name+": "+reason);return;
 }
 if(purify_status>0&&purify_status!=kPurifySuccess&&purify_status!=kPurifyErrorPokemonNotShadow){
  __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","PurifyPokemonOutProto status=%d error; skip id=%llu name=%s",
      purify_status,(unsigned long long)batch.sending.id,name.c_str());
  clear_uncertain(batch.sending.id);batch.promise.reset();batch.pending=false;++batch.skipped;
  const std::string reason=pgr_purify::purify_status_reason(purify_status);
  add_skip_reason(name,reason);publish("running","Skipped "+name+": "+reason);return;
 }
 if(purify_status==kPurifySuccess&&purified_now(batch.sending.id)){
  const std::string label=purified_label(batch.sending);
  constexpr size_t kMaxPurified=500;
  if(batch.purified.size()<kMaxPurified)batch.purified.push_back(label);
  clear_uncertain(batch.sending.id);batch.promise.reset();batch.pending=false;++batch.completed;
  publish(batch.canceled?"stopped":"running",
      batch.canceled?("Stopped after the in-flight purify: "+label):("Purify confirmed in inventory: "+label));return;
 }
 if(clock_ms()>=batch.since+kConfirmMs){
  bool shadow=true;
  try{Root p=pokemon(batch.sending.id);if(p)shadow=shadow_state(p.get());}catch(const Failure&){}
  __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","Purify timeout id=%llu purify_status=%d shadow_state=%d",
      (unsigned long long)batch.sending.id,purify_status,shadow?1:0);
  require(false,"purify not confirmed; inspect Pokemon before retrying");
 }
}

// ---------- Auto-Purify ----------
struct Auto {
 uint64_t next=0,since=0,id=0;std::string status,account;Root hold,promise;int total=0,index=0;bool pending=false,faulted=false;Facts sending;
};
Auto autop;
void auto_status(const std::string &phase,const std::string &message,const std::string &purified={}){
 if(autop.status==phase+message)return;autop.status=phase+message;
 std::string j="{\"kind\":\"auto-purify\",\"phase\":\""+phase+"\",\"message\":\""+escape(message)+"\"";
 if(!purified.empty())j+=",\"purified_list\":[\""+escape(purified)+"\"]";
 j+="}";emit("auto-purify",j);
}
void auto_reset(){autop.hold.reset();autop.promise.reset();autop.pending=false;autop.total=autop.index=0;autop.sending=Facts{};}
void auto_tick(const Permission &p){
 const uint64_t now=clock_ms();
 if(!p.auto_ok){if(!autop.pending)auto_reset();autop.faulted=autop.faulted&&p.autop.allowed;return;}
 if(autop.faulted){if(now<autop.next)return;autop.faulted=false;}
 if(autop.pending){
  if(promise_failed(autop.promise)){clear_uncertain(autop.id);auto_reset();autop.next=now+kAutoFaultMs;auto_status("error","Auto-purify declined by the game; retrying later");return;}
  const int purify_status=purify_promise_status(autop.promise);
  const std::string name=species_name_for_dex(autop.sending.species);
  if(purify_status==kPurifyErrorPokemonNotShadow){
   __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","PurifyPokemonOutProto status=%d ErrorPokemonNotShadow; non-fatal auto skip id=%llu name=%s",
       purify_status,(unsigned long long)autop.id,name.c_str());
   clear_uncertain(autop.id);auto_reset();autop.next=now+kPaceMs*2;
   auto_status("running","Skipped "+name+": "+pgr_purify::purify_status_reason(purify_status));return;
  }
  if(purify_status>0&&purify_status!=kPurifySuccess&&purify_status!=kPurifyErrorPokemonNotShadow){
   __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","PurifyPokemonOutProto status=%d error; skip auto id=%llu name=%s",
       purify_status,(unsigned long long)autop.id,name.c_str());
   clear_uncertain(autop.id);auto_reset();autop.next=now+kPaceMs*2;
   auto_status("running","Skipped "+name+": "+pgr_purify::purify_status_reason(purify_status));return;
  }
  if(purify_status==kPurifySuccess&&purified_now(autop.id)){
   const std::string label=purified_label(autop.sending);
   clear_uncertain(autop.id);auto_reset();autop.next=now+kPaceMs*2;
   auto_status("running","Auto-purified "+label,label);return;
  }
  if(now>=autop.since+kConfirmMs){
   bool shadow=true;
   try{Root p=pokemon(autop.id);if(p)shadow=shadow_state(p.get());}catch(const Failure&){}
   __android_log_print(ANDROID_LOG_WARN,"PGRazorPurify","Auto-purify timeout id=%llu purify_status=%d shadow_state=%d",
       (unsigned long long)autop.id,purify_status,shadow?1:0);
   require(false,"auto-purify not confirmed; inspect Pokemon");
  }
  return;
 }
 if(now<autop.next||pgr_evolve_transfer_busy()||pgr_evolution_busy())return;
 open_env();
 if(autop.account!=env.account){autop.account=env.account;auto_reset();}
 Rules rules{p.autop.skip_high_iv,p.autop.skip_pvp,true,0,p.autop.min_dust,p.autop.min_candy};
 if(!autop.hold){
  Root all(call(env.bag.get(),"get_AllPokemon"));require(bool(all),"Pokemon storage list unavailable");
  void *k=klass(all.get());const int n=boxed<int>(invoke(method(k,"get_Count",0),all.get()),"System.Int32");require(n>=0&&n<=30000,"Pokemon storage size");
  autop.hold=Root(fn<void*(*)(void*,uintptr_t)>(exp("array_new"))(pokemon_proto_class(),uintptr_t(n)));require(bool(autop.hold),"storage copy");
  int zero=0;void *args[]={autop.hold.get(),&zero};invoke(method(k,"CopyTo",2),all.get(),args);autop.total=n;autop.index=0;
 }
 const int64_t dust=dust_stock();
 int end=std::min(autop.index+kAutoScanStep,autop.total);
 for(;autop.index<end;++autop.index){
  void *raw=nullptr;memcpy(&raw,static_cast<char*>(autop.hold.get())+0x20+size_t(autop.index)*8,sizeof(raw));
  if(!raw)continue;
  if(!object_is_class(raw,"Holoholo.Rpc.PokemonProto",pokemon_proto_class())){
   std::string actual=object_type_name(raw);
   static uint64_t last_auto_mismatch=0;const uint64_t now_ms=clock_ms();
   if(!last_auto_mismatch||now_ms<last_auto_mismatch||now_ms-last_auto_mismatch>=5000){
    last_auto_mismatch=now_ms;
    __android_log_print(ANDROID_LOG_INFO,"PGRazorPurify","Auto preview skip index=%d: expected Holoholo.Rpc.PokemonProto, got %s",autop.index,actual.c_str());
   }
   continue;
  }
  Root row(raw);Facts f=gather(row,rules);
  if(!f.shadow||verdict(f,rules))continue;
  pgr_purify::Budget one;if(!one.reserve(f,dust,candy_stock(f.family),p.autop.min_dust,p.autop.min_candy))continue;
  if(!permission().auto_ok)return;
  autop.id=f.id;autop.sending=f;autop.since=now;mark_uncertain(f.id);
  autop.promise=send_purify(row);autop.pending=true;auto_status("running","Auto-purifying "+species_name_for_dex(f.species));return;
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
   if(p.batch.mode==2&&batch.phase=="ready"){
    batch.started=clock_ms();
    batch.purifiable_by_name.clear();batch.skipped_by_name.clear();batch.skipped_reason_count=0;batch.details.clear();batch.purified.clear();
    publish("running","Starting batch");
   }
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
