#include "trainer_level.h"
#include "trainer_team.h"
#include "vgp_results.h"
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
 void reset(){if(h)fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);h=0;}
 ~Root(){reset();}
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

using trainer_team::Team;
int literal(void *k,const char *name){
 require(k,"enum");
 auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);
 require((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)==0x8050,name);
 int v=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&v);return v;
}
struct TeamValues {
 int unset,red,blue,yellow;
 explicit TeamValues(void *k):unset(literal(k,"Unset")),red(literal(k,"Red")),blue(literal(k,"Blue")),yellow(literal(k,"Yellow")){
  require(unset!=red&&unset!=blue&&unset!=yellow&&red!=blue&&red!=yellow&&blue!=yellow,"team enum");
 }
 Team read(int n)const{
  return n==red?Team::Red:n==blue?Team::Blue:n==yellow?Team::Yellow:n==unset?Team::Unset:Team::Unknown;
 }
 int value(Team team)const{
  require(team==Team::Red||team==Team::Blue||team==Team::Yellow,"team choice");
  return team==Team::Red?red:team==Team::Blue?blue:yellow;
 }
};
std::u16string player_id(void *player){
 Root id(call(player,"get_PlayerId"));require(id.get(),"trainer identity");
 int n=fn<int(*)(void*)>(exp("string_length"))(id.get());require(n>0&&n<=256,"trainer identity");
 auto chars=fn<const char16_t*(*)(void*)>(boot.runtime.string_chars)(id.get());require(chars,"trainer identity");
 return {chars,size_t(n)};
}
bool successful_join(void *response){
 require(response&&klass(response)==class_of("Holoholo.Rpc","SetPlayerTeamOutProto"),"team response");
 auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(response),"Status");require(f,"team status");
 auto type=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);require(type,"team status type");
 auto k=fn<void*(*)(void*)>(boot.meta.class_from_type)(type);
 int success=literal(k,"Success"),status=0;
 fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(response,f,&status);
 return status==success;
}
trainer_team::Check check;
Root team_promise;
uint64_t next_team=0,team_since=0,last_reply=0;
std::string outcome;
void team_tick(uint64_t now){
 next_team=now+250;
 auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
 PgrRuntimeTransportSample a{},z{};char raw[64]{};uint32_t n=0;int foreground=0,access=0;
 if(!tr||tr->sample(&a)||!a.snapshot_fresh||a.fault||tr->get_bool(3,&foreground)||!foreground||
    tr->get_bool(16,&access)||!access||tr->get_string(12,raw,sizeof(raw),&n)||n>=sizeof(raw)||
    tr->sample(&z)||!z.snapshot_fresh||z.fault||z.snapshot_seq!=a.snapshot_seq){
  if(team_promise.h&&now-team_since>30000)team_promise.reset();
  return;
 }
 auto cmd=trainer_team::parse(std::string(raw,n));
 if(!cmd.token){
  if(team_promise.h){team_promise.reset();outcome="ERROR";}
  return;
 }
 if(cmd.token<check.token)return;
 if(cmd.token>check.token){
  team_promise.reset();outcome.clear();last_reply=0;
 }
 try{
  if(cmd.token>check.token||outcome.empty()||(outcome=="UNSET"&&cmd.choice!=Team::Unknown)){
   Root player(player_service());require(player.get(),"trainer service");
   const auto id=player_id(player.get());
   static const TeamValues teams(class_of("Holoholo.Rpc","Team"));
   Team live=teams.read(unbox<int>(call(player.get(),"GetPlayerTeam")));
   if(cmd.token>check.token){
    require(check.observe(cmd,id,live),"team unavailable");
    outcome=trainer_team::label(live);
   }else if(check.submitted==Team::Unknown){
    require(check.join(cmd,id,live),"trainer or team changed");
    auto method=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(klass(player.get()),"SetPlayerTeam",1);
    require(method,"team join unavailable");
    int team=teams.value(cmd.choice);void *args[]={&team};
    Root promise(invoke(method,player.get(),args));require(promise.get(),"team join");
    team_promise.h=promise.h;promise.h=0;team_since=now;last_reply=0;outcome.clear();
   }else{
    require(check.player==id&&cmd.choice==check.submitted&&now-team_since<25000,"team confirmation");
    if(team_promise.h){
     auto vr=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));require(vr&&team_promise.get(),"team reply");
     PgrVgpResultsResult out{};
     int rc=vr->poll(team_promise.get(),PGR_VR_PHASE_ENCOUNTER,owner,&out);
     if(rc==PGR_VR_PENDING)return;
     require(rc==PGR_VR_DONE,"team join rejected");
     Root response;response.h=out.value_handle;team_promise.reset();
     require(successful_join(response.get()),"team join declined");
     check.accepted=true;
    }
    if(check.confirmed(id,live))outcome=trainer_team::label(live);
   }
  }
 }catch(const Failure &failure){
  team_promise.reset();check.token=cmd.token;last_reply=0;
  outcome=std::string("ERROR|")+failure.where;
 }catch(...){team_promise.reset();check.token=cmd.token;outcome="ERROR";last_reply=0;}
 if(outcome.empty()||(last_reply&&now-last_reply<1000))return;
 std::string result=std::to_string(cmd.token)+"|"+outcome;
 PgrRuntimeTransportString strings[]={{"trainer-team",12},{result.c_str(),uint32_t(result.size())}};
 tr->emit(19,nullptr,0,strings,2);last_reply=now;
}
}  // namespace

void pgr_trainer_level_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 const uint64_t now=clock_ms();
 if(busy||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid)||(now<next_read&&now<next_team))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;owner=tid;md=metadata;
 const bool read_due=now>=next_read;
 if(read_due)next_read=now+10000;
 if(!ready&&!read_due)return;
 if(!ready)next_team=next_read;
 std::string why;int n=-1;
 try{
  if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
  if(read_due||now>=next_team)team_tick(now);
  if(!read_due)return;
  n=read_level(why);
 }catch(const Failure &f){why=f.where;}catch(...){why="native failure";}
 note=why;
 if(n!=level){level=n;if(n>0)send(n);}
}
int pgr_trainer_level(){return level;}
const char *pgr_trainer_level_note(){return note.c_str();}
