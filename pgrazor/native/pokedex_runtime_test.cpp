// Runs the production Pokedex reader against a small mocked runtime: overload choice, unknown states, roots.
#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <map>
#include <set>
#include <vector>
extern "C" void *fixture_symbol(void *,const char *);
#define dlsym fixture_symbol
#include "pokedex.cpp"
#undef dlsym
namespace {
struct K {std::string name;};
struct M {std::string name,ret;std::vector<std::string> params;uint32_t flags;};
struct O {K *type;uint8_t value=0;};
std::map<std::string,K> classes;std::map<uintptr_t,void*> handles;uintptr_t next_handle=1;
K *type(const std::string &n){return &classes.emplace(n,K{n}).first->second;}
std::vector<M> methods;std::set<int> owned;PgrBootBinding binding{};PgrSharedMetadataOutput metadata{};
O map_object,container,dex,answer;M find{"find","",{},0},get_container{"container","",{},0},resolve_service{"resolve","",{},0};
bool on_map=true,registered=true,throws=false,has_class=true;int calls=0;
uintptr_t gc_new(void *o,int){handles[++next_handle]=o;return next_handle;}void *gc_get(uintptr_t h){return handles.at(h);}void gc_free(uintptr_t h){assert(handles.erase(h)==1);}
void *object_class(void *o){return static_cast<O*>(o)->type;}void *same(void *k){return k;}void *unbox(void *o){return &static_cast<O*>(o)->value;}
char *type_text(void *k){return strdup(static_cast<K*>(k)->name.c_str());}
const char *method_name(void *m){return static_cast<M*>(m)->name.c_str();}uint32_t method_params(void *m){return uint32_t(static_cast<M*>(m)->params.size());}
void *next_method(void*,void **iter){auto i=reinterpret_cast<uintptr_t>(*iter);if(i>=methods.size())return nullptr;*iter=reinterpret_cast<void*>(i+1);return &methods[i];}
void *method_param(void *m,uint32_t i){return type(static_cast<M*>(m)->params.at(i));}void *method_return(void *m){return type(static_cast<M*>(m)->ret);}
uint32_t method_flags(void *m,uint32_t*){return static_cast<M*>(m)->flags;}
void *invoke_fixture(void *m,void *o,void **args,void **ex){
 *ex=nullptr;if(m==&get_container)return &container;
 if(m==&resolve_service){assert(static_cast<K*>(args[0])->name=="Niantic.Holoholo.IPokedex");return registered?&dex:nullptr;}
 auto *method=static_cast<M*>(m);assert(o==&dex&&method->name=="HasCaptured"&&method->params[0]=="System.Int32");++calls;
 if(throws){*ex=&answer;return nullptr;}
 answer.type=type("System.Boolean");answer.value=owned.count(*static_cast<int*>(args[0]))!=0;return &answer;
}
int resolve_class(const PgrMetaClassQuery *q,PgrMetaClassResult *out){if(!has_class)return -1;out->klass=type(std::string(q->name_space)+"."+q->name);return 0;}
int snapshot(PgrBootBinding *out){*out=binding;return 0;}
PgrMetaApi meta_api{};PgrBootApi boot_api{};
int ask(int species,const char *expected_reason=nullptr){
 std::string why;const int r=pgr_pokedex_registered(species,&metadata,&why);assert(handles.empty());
 if(expected_reason&&why!=expected_reason){std::printf("reason: %s\n",why.c_str());assert(false);}
 return r;
}
}
void *fixture_symbol(void*,const char *n){
 const std::string s=n;
 if(s=="il2cpp_class_get_methods")return reinterpret_cast<void*>(next_method);if(s=="il2cpp_method_get_param")return reinterpret_cast<void*>(method_param);
 if(s=="il2cpp_method_get_return_type")return reinterpret_cast<void*>(method_return);if(s=="il2cpp_method_get_flags")return reinterpret_cast<void*>(method_flags);
 if(s=="il2cpp_type_get_object")return reinterpret_cast<void*>(same);return nullptr;
}
const void *pgrazor_runtime_bootstrap_api(uint32_t){return &boot_api;}const void *pgrazor_runtime_metadata_api(uint32_t){return &meta_api;}
int pgr_scene_cache_map(void*,void*,void **out){*out=on_map?&map_object:nullptr;return 1;}
int main(){
 #define BIND(group,name,value) binding.group.name=reinterpret_cast<void*>(value)
 BIND(runtime,gchandle_new,gc_new);BIND(runtime,gchandle_get_target,gc_get);BIND(runtime,gchandle_free,gc_free);BIND(runtime,object_get_class,object_class);BIND(runtime,runtime_invoke,invoke_fixture);BIND(runtime,object_unbox,unbox);
 BIND(meta,class_get_type,same);BIND(meta,type_get_name,type_text);BIND(meta,mem_free,free);BIND(meta,method_get_name,method_name);BIND(meta,method_get_param_count,method_params);
 #undef BIND
 meta_api.resolve_class=resolve_class;boot_api.snapshot=snapshot;
 metadata.opt_handles[H_IL_MAP]=type("Map");metadata.opt_handles[H_IL_FIND_M]=&find;metadata.opt_handles[H_IL_CONTAINER_M]=&get_container;metadata.opt_handles[H_IL_RESOLVE_M]=&resolve_service;
 dex.type=type("Niantic.Holoholo.Internal.PokedexImpl");owned={1,25};
 const M wrong{"HasCaptured","System.Boolean",{"Niantic.Holoholo.PokemonTempEvoReference"},0x1e6},right{"HasCaptured","System.Boolean",{"System.Int32"},0x1e6};
 // A build without the exact method answers unknown and never calls a look-alike.
 has_class=false;assert(ask(1,"IPokedex")==-1);has_class=true;
 methods={wrong};assert(ask(1,"Pokedex method unavailable")==-1);
 methods={wrong,{"HasCaptured","System.Int32",{"System.Int32"},0x1e6}};assert(ask(1,"Pokedex method unavailable")==-1);
 methods={{"HasCaptured","System.Boolean",{"System.Int32"},0x1f6}};assert(ask(1,"Pokedex method is static")==-1);
 methods={right,right};assert(ask(1,"Pokedex method is ambiguous")==-1);assert(calls==0);
 // The temporary-evolution overload comes first, as it can in the game.
 methods={wrong,right};assert(ask(1)==1&&ask(25)==1&&ask(2)==0&&calls==3);
 assert(ask(0,"Pokedex request")==-1);
 on_map=false;assert(ask(1,"map not open")==-1);on_map=true;
 registered=false;assert(ask(1,"Pokedex service unavailable")==-1);registered=true;
 dex.type=type("Other.Pokedex");assert(ask(1,"Pokedex service unavailable")==-1);dex.type=type("Niantic.Holoholo.Internal.PokedexImpl");
 throws=true;assert(ask(1,"Pokedex read failed")==-1);throws=false;assert(ask(1)==1);
 std::puts("PASS Pokedex reader: exact overload, unknown states with a reason and root cleanup");
}
