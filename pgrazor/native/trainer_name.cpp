#include "trainer_name.h"
#include "hook_engine.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "trainer_name_policy.h"

#include <dlfcn.h>

#include <atomic>
#include <mutex>
#include <string>
#include <time.h>

// The account's own name is the only value this module recognises. A UnityEngine.UI.Text that receives
// exactly that string is rewritten before it is stored, so everything else (friend lists, battle
// banners, chat) keeps the original text. Nothing here changes account data or preferences; the real
// name arrives per session in transport slot 27 and is never written back anywhere.
//
// The native core is compiled with exceptions and RTTI disabled, so install reports a failure string
// and every hook path forwards to the game unless it can prove it is safe.
namespace {

namespace policy = pgr_trainer_name;

template<class F>F fn(const void *p){return reinterpret_cast<F>(const_cast<void*>(p));}

const PgrRuntimeTransportApi *transport(){
  return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(PGR_TRANSPORT_API_VERSION));
}

constexpr uint32_t kSlot=27;
constexpr uint64_t kInstallRetryMs=5000,kFailureReportMs=60000;

PgrBootBinding boot{};
using StringLengthFn=int32_t(*)(void*);
StringLengthFn string_length=nullptr;
void *set_text_method=nullptr,*get_text_method=nullptr;
std::atomic<void*> set_text_original{nullptr};
std::atomic<bool> installed{false},live{false};
uint64_t last_install_ms=0,last_failure_ms=0;
std::string last_failure;

struct Entry {uintptr_t handle=0;bool used=false;std::string applied;};
std::mutex mu;
Entry registry[32];
policy::Policy current;
bool policy_seen=false;

uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}

void report(const char *phase,const std::string &message){
  auto tr=transport();if(!tr)return;
  std::string payload="{\"phase\":\"";
  payload+=phase;payload+="\",\"message\":\"";
  payload+=message;payload+="\"}";
  PgrRuntimeTransportString s[]={{"trainer-name",12},{payload.c_str(),uint32_t(payload.size())}};
  tr->emit(19,nullptr,0,s,2);
}

void report_failure(const std::string &where){
  const uint64_t now=clock_ms();
  if(where==last_failure&&now-last_failure_ms<kFailureReportMs)return;
  last_failure=where;last_failure_ms=now;
  report("warning","Trainer name display unavailable: "+where);
}

bool read_policy(policy::Policy &out){
  auto tr=transport();if(!tr)return false;
  PgrRuntimeTransportSample sample{};
  if(tr->sample(&sample)!=PGR_TRANSPORT_OK||!sample.snapshot_fresh||sample.fault)return false;
  char buf[768]{};uint32_t length=0;
  if(tr->get_string(kSlot,buf,sizeof(buf),&length)!=PGR_TRANSPORT_OK)return false;
  return policy::parse(buf,length,out);
}

bool matches(void *value,const std::u16string &name){
  if(!value||name.empty()||!string_length)return false;
  const int32_t length=string_length(value);
  if(length<0||size_t(length)!=name.size())return false;
  const auto *chars=static_cast<const uint16_t*>(fn<void*(*)(void*)>(boot.runtime.string_chars)(value));
  return chars&&policy::same_text(chars,size_t(length),name);
}

void remember(void *self,const std::string &applied){
  if(!live.load(std::memory_order_acquire))return;
  std::lock_guard<std::mutex> lock(mu);
  for(auto &entry:registry)if(entry.used){
    if(fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(entry.handle)==self){entry.applied=applied;return;}
  }
  for(auto &entry:registry)if(!entry.used){
    const uintptr_t handle=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(self,0);
    if(!handle)return;
    entry.handle=handle;entry.used=true;entry.applied=applied;return;
  }
}

void hook_set_text(void *self,void *value,const void *method) noexcept {
  void *target=set_text_original.load(std::memory_order_acquire);
  if(!target)return;  // install is swapping the entry point; no original to forward to yet
  auto original=reinterpret_cast<void(*)(void*,void*,const void*)>(target);
  policy::Policy snapshot;
  bool known=false;
  {
    std::lock_guard<std::mutex> lock(mu);
    if(live.load(std::memory_order_acquire)&&!current.real16.empty()){
      snapshot=current;known=true;
    }
  }
  if(!known||!matches(value,snapshot.real16)){original(self,value,method);return;}
  if(!snapshot.active){original(self,value,method);remember(self,snapshot.real);return;}
  const std::string applied=policy::effective(snapshot);
  void *replacement=fn<void*(*)(const char*)>(boot.runtime.string_new)(applied.c_str());
  if(replacement)original(self,replacement,method);
  else original(self,value,method);
  remember(self,replacement?applied:snapshot.real);
}

bool read_text(void *self,std::string &out){
  if(!get_text_method)return false;
  void *exception=nullptr;
  void *value=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(
      get_text_method,self,nullptr,&exception);
  if(exception||!value||!string_length)return false;
  const int32_t length=string_length(value);
  if(length<0||size_t(length)>policy::kMaxText)return false;
  if(length==0){out.clear();return true;}
  const auto *chars=static_cast<const uint16_t*>(fn<void*(*)(void*)>(boot.runtime.string_chars)(value));
  if(!chars)return false;
  out=policy::from_utf16(chars,size_t(length));
  return true;
}

void apply_registry(const std::string &effective,const std::string &real){
  struct Item {uintptr_t handle;std::string applied;};
  Item items[32];size_t count=0;
  {
    std::lock_guard<std::mutex> lock(mu);
    for(const auto &entry:registry)if(entry.used){items[count].handle=entry.handle;items[count].applied=entry.applied;++count;}
  }
  for(size_t i=0;i<count;i++){
    const uintptr_t handle=items[i].handle;
    void *self=fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(handle);
    if(!self)continue;
    std::string shown;
    if(!read_text(self,shown))continue;
    if(shown==effective){
      std::lock_guard<std::mutex> lock(mu);
      for(auto &entry:registry)if(entry.used&&entry.handle==handle){entry.applied=effective;break;}
      continue;
    }
    if(!policy::reapply_allowed(shown,items[i].applied,real))continue;
    void *replacement=fn<void*(*)(const char*)>(boot.runtime.string_new)(effective.c_str());
    if(!replacement)continue;
    self=fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(handle);
    if(!self)continue;
    void *original=set_text_original.load(std::memory_order_acquire);
    if(!original)continue;
    reinterpret_cast<void(*)(void*,void*,const void*)>(original)(self,replacement,set_text_method);
    std::lock_guard<std::mutex> lock(mu);
    for(auto &entry:registry)if(entry.used&&entry.handle==handle){entry.applied=effective;break;}
  }
}

const char *install(){
  const auto *api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(PGR_BOOT_API_VERSION));
  if(!api||!api->snapshot)return "runtime bootstrap API";
  boot.version=PGR_BOOT_BINDING_VERSION;boot.size=sizeof(boot);
  if(api->snapshot(&boot)!=PGR_BOOT_OK)return "runtime bootstrap";
  if(!boot.handle)return "runtime handle";
  string_length=reinterpret_cast<StringLengthFn>(dlsym(boot.handle,"il2cpp_string_length"));
  if(!string_length)return "il2cpp_string_length";

  const auto *md=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(PGR_MD_API_VERSION));
  if(!md||!md->resolve_class||!md->validate_method||!md->validate_code)return "metadata API";

  PgrMetaClassQuery class_query{};
  class_query.version=PGR_MD_QUERY_VERSION;class_query.size=sizeof(class_query);
  class_query.name_space="UnityEngine.UI";class_query.name="Text";
  class_query.canonical_match=PGR_MD_MATCH_EXACT;
  PgrMetaClassResult class_result{};
  if(md->resolve_class(&class_query,&class_result)!=PGR_MD_OK||!class_result.klass)
    return "UnityEngine.UI.Text";
  void *text=const_cast<void*>(class_result.klass);

  PgrMetaMethodQuery query{};
  query.version=PGR_MD_QUERY_VERSION;query.size=sizeof(query);
  query.owner=text;query.name="set_text";
  query.return_type="System.Void";query.return_match=PGR_MD_MATCH_EXACT;
  query.param_count=1;query.param_types[0]="System.String";query.param_match[0]=PGR_MD_MATCH_EXACT;
  query.is_static=0;
  PgrMetaMethodResult result{};
  if(md->validate_method(&query,&result)!=PGR_MD_OK||!result.method)return "set_text descriptor";

  // MethodInfo's first word is the compiled entry point (the same read account_host uses).
  const void *code=nullptr;
  std::memcpy(&code,result.method,sizeof(code));
  const uintptr_t base=reinterpret_cast<uintptr_t>(boot.module_base);
  if(!code||!base||reinterpret_cast<uintptr_t>(code)<base||
     reinterpret_cast<uintptr_t>(code)>=base+boot.module_size)return "set_text code range";
  PgrMetaCodeQuery code_query{};
  code_query.version=PGR_MD_QUERY_VERSION;code_query.size=sizeof(code_query);
  code_query.address=code;code_query.length=64;
  if(md->validate_code(&code_query)!=PGR_MD_OK)return "set_text code";

  void *get_text=fn<void*(*)(const void*,const char*,int)>(boot.meta.class_get_method_from_name)(text,"get_text",0);
  if(!get_text||fn<uint32_t(*)(const void*)>(boot.meta.method_get_param_count)(get_text)!=0)
    return "get_text descriptor";

  set_text_method=const_cast<void*>(result.method);get_text_method=get_text;
  void *original=nullptr;
  if(pgrazor_hook(const_cast<void*>(code),reinterpret_cast<void*>(&hook_set_text),&original)!=0||!original)
    return "set_text hook";
  set_text_original.store(original,std::memory_order_release);
  installed.store(true,std::memory_order_release);
  live.store(true,std::memory_order_release);
  report("ready","Trainer name display override ready");
  return nullptr;
}

}  // namespace

void pgr_trainer_name_tick(uint64_t){
  policy::Policy next;
  if(!read_policy(next))return;  // a stale/malformed snapshot keeps the last applied display

  bool changed=false;
  {
    std::lock_guard<std::mutex> lock(mu);
    changed=!policy_seen||current.hide!=next.hide||current.custom!=next.custom||current.real!=next.real;
    current=next;policy_seen=true;
  }

  if(!installed.load(std::memory_order_acquire)){
    const uint64_t now=clock_ms();
    if(now-last_install_ms<kInstallRetryMs)return;
    last_install_ms=now;
    const char *failure=install();
    if(failure){report_failure(failure);return;}
  }

  if(changed){
    const std::string effective=policy::effective(next);
    apply_registry(effective,next.real);
  }
}

void pgr_trainer_name_stop(uint64_t){
  live.store(false,std::memory_order_release);
  std::lock_guard<std::mutex> lock(mu);
  for(auto &entry:registry)if(entry.used){
    if(boot.runtime.gchandle_free)fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(entry.handle);
    entry=Entry{};
  }
  policy_seen=false;current=policy::Policy{};
}
