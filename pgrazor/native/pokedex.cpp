#include "pokedex.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "scene_cache.h"
#include "shared_metadata.h"
#include <cstring>
#include <dlfcn.h>
#include <unistd.h>
// Niantic.Holoholo.IPokedex.HasCaptured(Int32) from the map container. It reads the entry already held by
// the client and sends nothing. The class, name and full signature are checked at runtime; a game build
// without exactly this method leaves every answer unknown.
namespace {
using namespace pgr_shared_meta;
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
PgrBootBinding boot{};
template<class F>F fn(const void *p){require(p,"missing runtime export");return reinterpret_cast<F>(const_cast<void*>(p));}
void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
struct Root {
 uintptr_t h=0;
 explicit Root(void *v){if(v){h=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(v,0);require(h,"GC root");}}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;
 ~Root(){if(h)reinterpret_cast<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);}
 void *get()const{return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
};
void *klass(void *o){require(o,"null object");return fn<void*(*)(void*)>(boot.runtime.object_get_class)(o);}
void *cls(const char *ns,const char *name){
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api,"metadata API");
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space=ns;q.name=name;q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult out{};require(api->resolve_class(&q,&out)==0&&out.klass,name);return const_cast<void*>(out.klass);
}
std::string type_name(const void *type){
 char *p=fn<char*(*)(const void*)>(boot.meta.type_get_name)(type);require(p,"type name");
 std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;
}
void *invoke(void *m,void *o,void **args=nullptr){
 void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);
 require(!ex,"Pokedex read failed");return v;
}
// HasCaptured also takes a PokemonTempEvoReference, so a lookup by name and argument count is not enough.
void *captured_method(void *k){
 void *iter=nullptr,*found=nullptr;
 while(void *m=fn<void*(*)(void*,void**)>(exp("class_get_methods"))(k,&iter)){
  const char *name=fn<const char*(*)(void*)>(boot.meta.method_get_name)(m);
  if(!name||std::strcmp(name,"HasCaptured")||fn<uint32_t(*)(void*)>(boot.meta.method_get_param_count)(m)!=1)continue;
  if(type_name(fn<const void*(*)(void*,uint32_t)>(exp("method_get_param"))(m,0))!="System.Int32"
     ||type_name(fn<const void*(*)(void*)>(exp("method_get_return_type"))(m))!="System.Boolean")continue;
  uint32_t iflags=0;require(!(fn<uint32_t(*)(void*,uint32_t*)>(exp("method_get_flags"))(m,&iflags)&0x10),"Pokedex method is static");
  require(!found,"Pokedex method is ambiguous");found=m;
 }
 require(found,"Pokedex method unavailable");return found;
}
int read(int species,const PgrSharedMetadataOutput *md){
 require(species>0&&md,"Pokedex request");
 auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));require(api&&api->snapshot(&boot)==0,"runtime bootstrap");
 auto h=[&](unsigned id){void *p=const_cast<void*>(md->opt_handles[id]);require(p,"map services unavailable");return p;};
 static void *contract=nullptr,*concrete=nullptr,*captured=nullptr;
 if(!captured){
  contract=cls("Niantic.Holoholo","IPokedex");concrete=cls("Niantic.Holoholo.Internal","PokedexImpl");
  captured=captured_method(concrete);
 }
 Root map(pgr_scene_map(h(H_IL_MAP),h(H_IL_FIND_M)));require(map.get(),"map not open");
 Root container(invoke(h(H_IL_CONTAINER_M),map.get()));require(container.get(),"map services unavailable");
 Root type(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(contract)));
 void *resolve_args[]={type.get()};Root dex(invoke(h(H_IL_RESOLVE_M),container.get(),resolve_args));
 require(dex.get()&&klass(dex.get())==concrete,"Pokedex service unavailable");
 void *args[]={&species};void *result=invoke(captured,dex.get(),args);
 require(type_name(fn<const void*(*)(void*)>(boot.meta.class_get_type)(klass(result)))=="System.Boolean","Pokedex answer type");
 const void *raw=fn<const void*(*)(void*)>(boot.runtime.object_unbox)(result);require(raw,"Pokedex answer");
 uint8_t value=0;std::memcpy(&value,raw,1);require(value<=1,"Pokedex answer");return value;
}
} // namespace

int pgr_pokedex_registered(int species,const PgrSharedMetadataOutput *metadata,std::string *why){
 try{return read(species,metadata);}
 catch(const Failure &e){if(why)*why=e.where;}
 return -1;
}
