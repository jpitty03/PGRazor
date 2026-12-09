#include "trainer_level.h"
#include "scene_cache.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "shared_metadata.h"
#include <cstring>
#include <dlfcn.h>
#include <string>
#include <time.h>
#include <unistd.h>
namespace {
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(void *p){require(p,"missing runtime export");return reinterpret_cast<F>(p);}
PgrBootBinding boot{};bool ready=false,busy=false;uint64_t owner=0;
const PgrSharedMetadataOutput *md=nullptr;
int level=-1;uint64_t next_read=0;std::string note;
uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
void *klass(void *o){require(o,"null object");return fn<void*(*)(void*)>(boot.runtime.object_get_class)(o);}
std::string typename_of(const void *type){char *p=fn<char*(*)(const void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
template<class T>T field(void *o,const char *name,const char *type){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);
 require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);
 require(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))==type,name);
 T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(klass(o),name,0);require(m,name);return invoke(m,o);}
template<class T>T unbox(void *o){require(o,"boxed value");T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");std::memcpy(&v,p,sizeof(v));return v;}
struct Root {
 uintptr_t h=0;
 Root()=default;explicit Root(void *v){if(v)h=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(v,0);}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;
 ~Root(){if(h)fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);}
 void *get()const{return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
};
void *handle(unsigned id){require(md,"metadata");void *p=const_cast<void*>(md->opt_handles[id]);require(p,"game services");return p;}
void *class_of(const char *ns,const char *name){
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api,"metadata API");
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space=ns;q.name=name;q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult r{};require(api->resolve_class(&q,&r)==0,name);return const_cast<void*>(r.klass);
}
// IPlayerService from the game's service container, as heal.cpp resolves services.
void *player_service(){
 using namespace pgr_shared_meta;
 Root map(pgr_scene_map(handle(H_IL_MAP),handle(H_IL_FIND_M)));if(!map.get())return nullptr;
 Root container(invoke(handle(H_IL_CONTAINER_M),map.get()));if(!container.get())return nullptr;
 Root target(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(class_of("Niantic.Holoholo","IPlayerService"))));
 void *args[]={target.get()};
 return invoke(handle(H_IL_RESOLVE_M),container.get(),args);
}
int read_level(std::string &why){
 Root player(player_service());if(!player.get()){why="player service unavailable";return -1;}
 try{
  if(void *progress=call(player.get(),"get_LevelProgress")){const int n=unbox<int>(call(progress,"get_CurrLevel"));if(n>=1&&n<=100){why="level progress";return n;}}
 }catch(const Failure &f){why=f.where;}
 try{
  if(void *stats=call(player.get(),"get_PlayerStats")){const int n=field<int>(stats,"Level","System.Int32");if(n>=1&&n<=100){why="player stats";return n;}}
 }catch(const Failure &f){why+=std::string(why.empty()?"":", ")+f.where;}
 if(why.empty())why="no level";
 return -1;
}
void send(int n){
 auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));if(!tr)return;
 const std::string s=std::to_string(n);PgrRuntimeTransportString strings[]={{"trainer-level",13},{s.c_str(),uint32_t(s.size())}};
 tr->emit(19,nullptr,0,strings,2);
}
}  // namespace

void pgr_trainer_level_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid)||clock_ms()<next_read)return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;owner=tid;md=metadata;
 next_read=clock_ms()+10000;
 std::string why;int n=-1;
 try{
  if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
  n=read_level(why);
 }catch(const Failure &f){why=f.where;}catch(...){why="native failure";}
 note=why;
 if(n!=level){level=n;if(n>0)send(n);}
}
int pgr_trainer_level(){return level;}
const char *pgr_trainer_level_note(){return note.c_str();}
