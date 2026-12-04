#include "scene_cache.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include <dlfcn.h>
#include <time.h>
#include <unistd.h>
#include <atomic>
#include <cstdint>
#include <mutex>
#include <cstring>

namespace {
PgrBootBinding boot{};
bool ready=false;
void *type_get_object=nullptr,*alive_method=nullptr,*cached_class=nullptr;
uintptr_t handle=0;
uint64_t next_find=0,generation=0;
std::atomic<pid_t> owner{0};
constexpr uint64_t kRetryMs=500;

uint64_t clock_ms(){timespec t{};return clock_gettime(CLOCK_BOOTTIME,&t)?0:uint64_t(t.tv_sec)*1000+uint64_t(t.tv_nsec)/1000000;}
template<class F>F fn(void *p){return reinterpret_cast<F>(p);}
void *invoke(void *method,void **args){
 void *exception=nullptr;
 void *value=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(method,nullptr,args,&exception);
 return exception?nullptr:value;
}
// Unity owner thread in practice; the lock only keeps a stray early caller from racing the one-time setup.
std::mutex prepare_lock;
bool prepare(){
 std::lock_guard<std::mutex> lock(prepare_lock);
 if(ready)return true;
 const auto *api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));
 boot.version=1;boot.size=sizeof(boot);
 if(!api||api->snapshot(&boot)!=0||!boot.handle||!boot.runtime.runtime_invoke||!boot.runtime.gchandle_new||
    !boot.runtime.gchandle_get_target||!boot.runtime.gchandle_free||!boot.runtime.object_unbox||
    !boot.meta.class_get_type||!boot.meta.class_get_method_from_name)return false;
 type_get_object=dlsym(boot.handle,"il2cpp_type_get_object");
 const auto *meta=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));
 if(!type_get_object||!meta)return false;
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space="UnityEngine";q.name="Object";q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult out{};
 if(meta->resolve_class(&q,&out)!=0||!out.klass)return false;
 // UnityEngine.Object's implicit bool conversion: false once the native object is destroyed.
 alive_method=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(const_cast<void*>(out.klass),"op_Implicit",1);
 if(!alive_method)return false;
 return ready=true;
}
bool alive(void *object){
 if(!object)return false;
 void *args[]={object};
 void *boxed=invoke(alive_method,args);
 if(!boxed)return false;
 const void *value=fn<void*(*)(void*)>(boot.runtime.object_unbox)(boxed);
 return value&&*static_cast<const uint8_t*>(value)!=0;
}
void forget(){if(handle){fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(handle);handle=0;}}
void *search(void *map_class,void *find_method){
 void *type=fn<void*(*)(void*)>(boot.meta.class_get_type)(map_class);
 if(!type)return nullptr;
 void *type_object=fn<void*(*)(void*)>(type_get_object)(type);
 if(!type_object)return nullptr;
 // Conservative stack scanning keeps the Type object alive for the call.
 void *args[]={type_object};
 return invoke(find_method,args);
}
}  // namespace

namespace { uint64_t g_pulse=0,g_claimed=0; }
void pgr_scene_cache_pulse(){++g_pulse;}
bool pgr_scene_cache_claim(){if(!g_pulse)return true;if(g_claimed==g_pulse)return false;g_claimed=g_pulse;return true;}
void pgr_scene_cache_mark(){g_claimed=g_pulse;}

void *pgr_scene_cache_find_all_method(){
 static bool looked=false;static void *found=nullptr;
 if(looked||!prepare())return found;
 looked=true;
 const auto *meta=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space="UnityEngine";q.name="Object";q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult out{};
 if(!meta||meta->resolve_class(&q,&out)!=0||!out.klass)return nullptr;
 const auto sym=[](const char *name){return dlsym(boot.handle,name);};
 void *methods=sym("il2cpp_class_get_methods"),*name=sym("il2cpp_method_get_name"),*count=sym("il2cpp_method_get_param_count"),
      *generic=sym("il2cpp_method_is_generic"),*param=sym("il2cpp_method_get_param"),*from_type=sym("il2cpp_class_from_type"),
      *class_name=sym("il2cpp_class_get_name");
 if(!methods||!name||!count||!generic||!param||!from_type||!class_name)return nullptr;
 // The non-generic two-argument overload whose first parameter is System.Type (the generic ones share the name).
 void *iter=nullptr;
 while(void *m=fn<void*(*)(void*,void**)>(methods)(const_cast<void*>(out.klass),&iter)){
  const char *n=fn<const char*(*)(void*)>(name)(m);
  if(!n||std::strcmp(n,"FindObjectsByType")||fn<uint32_t(*)(void*)>(count)(m)!=2||fn<bool(*)(void*)>(generic)(m))continue;
  void *first=fn<void*(*)(void*,uint32_t)>(param)(m,0),*second=fn<void*(*)(void*,uint32_t)>(param)(m,1);
  void *fk=first?fn<void*(*)(void*)>(from_type)(first):nullptr,*sk=second?fn<void*(*)(void*)>(from_type)(second):nullptr;
  const char *fn_=fk?fn<const char*(*)(void*)>(class_name)(fk):nullptr,*sn=sk?fn<const char*(*)(void*)>(class_name)(sk):nullptr;
  if(fn_&&sn&&!std::strcmp(fn_,"Type")&&!std::strcmp(sn,"FindObjectsSortMode")){found=m;break;}
 }
 return found;
}

unsigned long long pgr_scene_cache_generation(){return generation;}

void *pgr_scene_cache_shared_base(void *a, void *b){
 if(!a||!b||!prepare())return nullptr;
 void *parent=dlsym(boot.handle,"il2cpp_class_get_parent"),*name=dlsym(boot.handle,"il2cpp_class_get_name"),
      *space=dlsym(boot.handle,"il2cpp_class_get_namespace");
 if(!parent||!name||!space)return nullptr;
 const auto up=[&](void *k){return fn<void*(*)(void*)>(parent)(k);};
 for(void *x=a;x;x=up(x)){
  const char *ns=fn<const char*(*)(void*)>(space)(x);
  if(ns&&!std::strncmp(ns,"UnityEngine",11))return nullptr;  // reached Unity's own classes: too broad
  for(void *y=b;y;y=up(y))if(x==y)return x;
 }
 return nullptr;
}

int pgr_scene_cache_map(void *map_class, void *find_method, void **out){
 if(out)*out=nullptr;
 if(!out||!map_class||!find_method||!prepare())return 0;
 const pid_t tid=gettid();
 pid_t none=0;
 // Not the thread that owns the cache: answer directly and leave the cache alone.
 if(!owner.compare_exchange_strong(none,tid)&&none!=tid){*out=search(map_class,find_method);return 1;}
 if(handle){
  if(cached_class==map_class){
   void *object=fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(handle);
   if(alive(object)){*out=object;return 1;}
  }
  forget();next_find=0;++generation;  // destroyed with its scene: look for the new one now
 }
 const uint64_t now=clock_ms();
 if(now<next_find)return 1;
 void *found=search(map_class,find_method);
 if(!found||!alive(found)){next_find=now+kRetryMs;return 1;}
 handle=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(found,0);
 cached_class=map_class;++generation;
 // Without a handle nothing is cached; the caller still gets this answer.
 *out=found;return 1;
}
