// Exercise the real command, managed response and confirmation path with an in-memory player.
#include "scene_cache.h"
#include <cassert>
#include <cstdio>
#include <cstring>
#include <string>

namespace {
int player, container, map_obj, promise, response, team, result, joins, roots;
bool complete;
std::u16string identity=u"first";
std::string input, output;
void *same(void *p){return p;}
int length(void *){return int(identity.size());}
void *lookup(void *,const char *name){
 if(!strcmp(name,"il2cpp_type_get_object"))return reinterpret_cast<void*>(same);
 assert(!strcmp(name,"il2cpp_string_length"));return reinterpret_cast<void*>(length);
}
}
#define pgr_scene_map(k,m) (&map_obj)
#define dlsym lookup
#include "trainer_level.cpp"
#undef dlsym
#undef pgr_scene_map

namespace {
PgrMetaApi meta{};
PgrRuntimeTransportApi transport{};
PgrVgpResultsApi results{};
PgrSharedMetadataOutput handles{};
uintptr_t root(void *p,int){assert(p);++roots;return reinterpret_cast<uintptr_t>(p);}
void *target(uintptr_t p){return reinterpret_cast<void*>(p);}
void release(uintptr_t p){assert(p&&roots>0);--roots;}
const char16_t *chars(void *){return identity.data();}
void *member(void *,const char *name){return const_cast<char*>(name);}
void *method(void *o,const char *name,int){return member(o,name);}
int flags(void *){return 0x8050;}
void value(void *field,void *out){
 std::string name=static_cast<char*>(field);
 int n=name=="Unset"?0:name=="Blue"?1:name=="Red"?2:name=="Yellow"?3:name=="Success"?7:-1;
 assert(n>=0);*static_cast<int*>(out)=n;
}
void status_field(void *o,void *field,void *out){
 assert(o==&response&&!strcmp(static_cast<char*>(field),"Status"));*static_cast<int*>(out)=result;
}
void *managed(void *m,void *self,void **args,void **){
 if(self==&map_obj)return &container;
 if(self==&container)return &player;
 assert(self==&player);
 std::string name=static_cast<char*>(m);
 if(name=="get_PlayerId")return &identity;
 if(name=="GetPlayerTeam")return &team;
 assert(name=="SetPlayerTeam"&&team==0&&*static_cast<int*>(args[0])==2);
 ++joins;return &promise;
}
void step(const std::string &cmd){
 input=cmd;output.clear();static uint64_t now=50000;now+=1100;team_tick(now);
 assert(roots==(team_promise.h?1:0));
}
}
const void *pgrazor_runtime_bootstrap_api(uint32_t){return nullptr;}
const void *pgrazor_runtime_transport_api(uint32_t){return &transport;}
const void *pgrazor_runtime_metadata_api(uint32_t){return &meta;}
const void *pgrazor_vgp_results_api(uint32_t){return &results;}
int main(){
 md=&handles;
 for(auto &slot:handles.opt_handles)slot=&player;
 meta.resolve_class=[](const PgrMetaClassQuery *q,PgrMetaClassResult *out){
  out->klass=!strcmp(q->name,"SetPlayerTeamOutProto")?&response:&player;return 0;
 };
 transport.sample=[](PgrRuntimeTransportSample *a){a->snapshot_fresh=1;return 0;};
 transport.get_bool=[](uint32_t,int *out){*out=1;return 0;};
 transport.get_string=[](uint32_t slot,char *s,uint32_t cap,uint32_t *n){
  assert(slot==12&&input.size()<cap);*n=input.size();memcpy(s,input.data(),*n);return 0;
 };
 transport.emit=[](uint32_t op,const int64_t *,uint32_t,const PgrRuntimeTransportString *s,uint32_t count){
  assert(op==19&&count==2&&std::string(s[0].ptr,s[0].len)=="trainer-team");
  output.assign(s[1].ptr,s[1].len);return 0;
 };
 results.poll=[](void *p,uint32_t phase,uint64_t,PgrVgpResultsResult *out)->int{
  assert(p==&promise&&phase==PGR_VR_PHASE_ENCOUNTER);
  if(!complete)return PGR_VR_PENDING;
  out->value_handle=root(&response,0);return PGR_VR_DONE;
 };
#define BIND(key,f) boot.key=reinterpret_cast<void*>(f)
 BIND(runtime.gchandle_new,root);BIND(runtime.gchandle_free,release);BIND(runtime.gchandle_get_target,target);
 BIND(runtime.object_get_class,same);BIND(runtime.runtime_invoke,managed);BIND(runtime.object_unbox,same);
 BIND(runtime.string_chars,chars);BIND(runtime.field_static_get_value,value);BIND(runtime.field_get_value,status_field);
 BIND(meta.class_get_type,same);BIND(meta.class_from_type,same);BIND(meta.class_get_field_from_name,member);
 BIND(meta.field_get_type,same);BIND(meta.field_get_flags,flags);BIND(meta.class_get_method_from_name,method);
#undef BIND
 team=1;step("TM1|1|READ");assert(output=="1|BLUE"&&!joins);
 team=0;step("TM1|2|READ");assert(output=="2|UNSET");
 step("TM1|2|RED");step("TM1|2|RED");assert(output.empty()&&joins==1);
 complete=true;result=7;step("TM1|2|RED");assert(output.empty()&&!roots);
 team=2;step("TM1|2|RED");assert(output=="2|RED"&&joins==1);
 team=0;step("TM1|3|READ");step("TM1|3|RED");result=3;team=2;
 step("TM1|3|RED");assert(output=="3|ERROR|team join declined"&&joins==2);
 team=0;step("TM1|4|READ");identity=u"second";step("TM1|4|RED");
 assert(output.find("4|ERROR")==0&&joins==2);
 step("TM1|5|READ");step("TM1|5|RED");assert(roots==1);step("");assert(!roots);
 puts("PASS trainer team runtime: existing, pending, delayed profile, rejected, switched account and canceled");
}
