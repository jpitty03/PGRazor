#include "showcase.h"
#include "showcase_policy.h"
#include "scene_cache.h"
#include "shared_metadata.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "vgp_results.h"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <map>
#include <set>
#include <string>
#include <time.h>
#include <unistd.h>
#include <vector>

// Showcase Hunter, through the game's own Showcase services (Niantic.Holoholo.Contests), one request at
// a time:
//   scan job:  ContestRpcService.GetEnteredContests(false) (the Showcases already entered) ->
//              ContestService.GetNearestPokestopsWithContests (the loaded map only) -> per PokéStop:
//              GetContestData(fortId) -> ContestUtils.DetermineActiveContest -> GetContestEntriesOut
//              (leaderboard: TotalEntries and the Rank 3 row) -> SelectBestEligiblePokemonInInventory
//              (the game's own pick) -> showcase_policy decide -> one "found" event.
//   enter job: the player is at the PokéStop (Java moved there) -> the same reads again, fresh ->
//              decide -> ContestService.EnterPokemonInContest -> EnterPokemonResult.Status.
// Requests are the game's own service calls; promises are read with the shared promise observer (feature
// 30) and every response class is checked before a field is read. An entry whose outcome stays unknown
// ends the session: nothing is retried. Optional: the client points estimate, the one ContestService
// method shaped Single(PokemonProto, ContestProto), found by signature, not by its obfuscated name. It
// is unverified against server scores, so Java offers it as an opt-in.
// Managed objects are rooted while held. Everything is resolved by name with reflection; no hooks.
namespace {
using namespace pgr_showcase;
using namespace pgr_shared_meta;

struct Failure {std::string where;};
void require(bool ok,const std::string &where){if(!ok)throw Failure{where};}
template<class F>F fn(const void *p){require(p!=nullptr,"missing runtime export");return reinterpret_cast<F>(const_cast<void*>(p));}

PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
uint64_t owner=0,finished_token=0;bool busy=false,ready=false;

int64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return int64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
int64_t epoch_ms(){timespec t{};clock_gettime(CLOCK_REALTIME,&t);return int64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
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
std::string class_name(void *o){const char *n=fn<const char*(*)(void*)>(exp("class_get_name"))(klass(o));return n?n:"?";}
void identity(void *o,void *k,const char *what){require(o&&klass(o)==k,std::string(what)+" identity");}
bool assignable(void *base,void *k){return fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(base,k);}
std::string typename_of(void *type){char *p=fn<char*(*)(void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
void *raw_field(void *o,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);return f;}
void *field_info(void *o,const char *name,const char *type){
 void *f=raw_field(o,name);require(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))==type,name);return f;
}
template<class T>T field(void *o,const char *name,const char *type){T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,field_info(o,name,type),&v);return v;}
// A Score-like number: Double or Single, whichever the field is.
double number(void *o,const char *name){
 void *f=raw_field(o,name);const std::string t=typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 if(t=="System.Double"){double v=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
 require(t=="System.Single",name);float v=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;
}
Root reference(void *o,const char *name){
 void *f=raw_field(o,name);
 void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 require(k&&!fn<bool(*)(void*)>(boot.meta.class_is_valuetype)(k),name);
 void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return Root(v);
}
// An enum field's value, after checking the field is an enum.
int32_t enum_value(void *o,const char *name){
 void *f=raw_field(o,name);void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 require(k&&fn<bool(*)(void*)>(exp("class_is_enum"))(k),name);
 int32_t v=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;
}
// The name of the enum literal held in o.<name> (Status codes, RankingStandard).
std::string enum_name(void *o,const char *name){
 const int32_t value=enum_value(o,name);
 void *f=raw_field(o,name);void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 void *iter=nullptr;
 while(void *ef=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(k,&iter)){
  if((fn<int(*)(void*)>(boot.meta.field_get_flags)(ef)&0x8050)!=0x8050)continue;
  int32_t n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(ef,&n);
  if(n==value)return fn<const char*(*)(void*)>(exp("field_get_name"))(ef);
 }
 return "Unknown "+std::to_string(value);
}
int literal(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)==0x8050,name);int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);return n;}
void *method(void *k,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);require(fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==unsigned(count),name);return m;}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(klass(o),name,n),o,args);}
template<class T>T boxed(void *o,const char *type){require(o&&typename_of(fn<void*(*)(void*)>(boot.meta.class_get_type)(klass(o)))==type,type);T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");std::memcpy(&v,p,sizeof(v));return v;}
std::string string(void *o){if(!o)return {};require(klass(o)==cls("System","String"),"string identity");int n=fn<int(*)(void*)>(exp("string_length"))(o);require(n>=0&&n<=512,"string bound");auto p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(o);std::string s;for(int i=0;i<n;i++){if(p[i]>127)return "<non-ascii>";s+=char(p[i]);}return s;}
Root new_string(const std::string &s){return Root(fn<void*(*)(const char*)>(boot.runtime.string_new)(s.c_str()));}
void *h(unsigned id){require(md&&md->opt_handles[id],"shared metadata handle");return const_cast<void*>(md->opt_handles[id]);}
Root type_object(void *k){return Root(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k)));}
Root resolve(void *contract){
 Root map(pgr_scene_map(h(H_IL_MAP),h(H_IL_FIND_M)));if(!map)return {};
 Root container(invoke(h(H_IL_CONTAINER_M),map.get()));if(!container)return {};
 Root target=type_object(contract);void *resolve_args[]={target.get()};return Root(invoke(h(H_IL_RESOLVE_M),container.get(),resolve_args));
}
void *virtual_call(Root &o,void *m,void **args=nullptr){void *v=fn<void*(*)(void*,void*)>(exp("object_get_virtual_method"))(o.get(),m);require(v,"virtual method");return invoke(v,o.get(),args);}
int count(Root &list,int cap){int n=boxed<int>(call(list.get(),"get_Count"),"System.Int32");require(n>=0&&n<=cap,"collection bound");return n;}
Root item(Root &list,int index){void *args[]={&index};return Root(call(list.get(),"get_Item",1,args));}

// --- Transport ------------------------------------------------------------------------------
const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}
struct Permission {bool coherent=false,empty=false,valid=false,foreground=false,map_ready=false,coords=false;double lat=0,lon=0;Command command;};
Permission read_permission(){
 Permission p;auto tr=transport();
 if(!tr||!tr->sample||!tr->get_string||!tr->get_bool||!tr->get_double)return p;
 PgrRuntimeTransportSample a{},z{};if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return p;
 static char raw[1280];std::memset(raw,0,sizeof(raw));uint32_t n=0;int fg=0,map=0,hl=0,ho=0;double lat=0,lon=0;
 if(tr->get_string(12,raw,sizeof(raw),&n)||n>=sizeof(raw))return p;
 if(tr->get_bool(3,&fg)||tr->get_bool(16,&map)||tr->get_double(0,&lat,&hl)||tr->get_double(1,&lon,&ho))return p;
 if(tr->sample(&z)||!z.snapshot_fresh||z.fault||a.snapshot_seq!=z.snapshot_seq)return p;
 p.coherent=true;p.foreground=fg==1;p.map_ready=map==1;
 p.coords=hl==1&&ho==1&&lat>=-90&&lat<=90&&lon>=-180&&lon<=180;p.lat=lat;p.lon=lon;
 if(!n){p.empty=true;return p;}
 p.valid=parse_command(raw,n,p.command);
 return p;
}

// --- Session --------------------------------------------------------------------------------
enum class Stage {Idle,Arrive,Entered,Stops,Data,Board,Submit};
enum class Request {None,Entered,Data,Board,Enter};
const char *stage_name(Stage s){
 switch(s){case Stage::Arrive:return "arrive";case Stage::Entered:return "entered";case Stage::Stops:return "stops";case Stage::Data:return "data";
  case Stage::Board:return "board";case Stage::Submit:return "submit";default:return "idle";}
}
constexpr int64_t kStepMs=250,kPauseMs=400,kReadTimeoutMs=20000,kWriteTimeoutMs=20000;
constexpr int64_t kArriveSettleMs=3000,kArriveTimeoutMs=30000;
constexpr double kNearM=40;
constexpr int kNearestStops=30,kLeaderboardEnd=9;

struct Stop {std::string fort;double lat=0,lon=0,distance=0;};
struct Session {
 bool active=false;
 Command command;
 uint64_t job=0,last_done=0;
 std::string account;
 Root player,service,rpc;void *score=nullptr;
 Stage stage=Stage::Idle;Request request=Request::None;Root promise;
 int64_t sent=0,next=0,stage_ms=0,mark=0,last_step=0,last_emit=0;
 std::set<std::string> entered;std::set<uint64_t> entered_pokemon;bool limit=false;
 // Stop asked while an entry was in flight: no further request; the entry's outcome is still read.
 bool stopping=false;
 std::vector<Stop> stops;size_t cursor=0;
 Root contest,metric,pick;std::string contest_id;
 int scanned=0,qualifying=0;
 std::string phase,message;
};
Session session;

std::string quote(const std::string &s){std::string o="\"";for(unsigned char c:s){if(c=='"'||c=='\\')o+='\\';if(c>=32)o+=char(c);}return o+"\"";}
std::string num(double v,int digits){char b[48];std::snprintf(b,sizeof(b),"%.*f",digits,v);return b;}
void emit(const std::string &json){
 auto tr=transport();if(!tr||!tr->emit)return;
 PgrRuntimeTransportString s[]={{"showcase",8},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,s,2);
}
std::string head(const char *phase){return "{\"token\":"+quote(std::to_string(session.command.token))+",\"phase\":"+quote(phase)+",\"job\":"+std::to_string(session.job);}
void status(const char *phase,const std::string &message){
 if(!session.command.token)return;
 emit(head(phase)+",\"message\":"+quote(message)+"}");
 session.phase=phase;session.message=message;session.last_emit=clock_ms();
}
void diag(const std::string &detail){if(session.command.token)emit(head("diagnostic")+",\"detail\":"+quote(detail)+"}");}
void enter(Stage s,int64_t now){session.stage=s;session.stage_ms=now;session.mark=now;}
// Ends the job with this result; the session waits for Java's next job.
void report(const char *result,const std::string &message,const std::string &extra=""){
 emit(head("result")+",\"result\":"+quote(result)+",\"message\":"+quote(message)+extra+"}");
 session.message=message;session.phase="result";session.last_emit=clock_ms();
 session.last_done=session.job;session.stage=Stage::Idle;session.request=Request::None;
 session.contest.reset();session.metric.reset();session.pick.reset();
}
void finish(const char *phase,const std::string &message){
 if(session.command.token){finished_token=std::max(finished_token,session.command.token);status(phase,message);}
 session=Session{};
}

// The one ContestService method shaped Single(PokemonProto, ContestProto): the client points estimate.
void *score_method(void *k){
 void *iter=nullptr,*found=nullptr;int matches=0;
 while(void *m=fn<void*(*)(void*,void**)>(exp("class_get_methods"))(k,&iter)){
  if(fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=2)continue;
  uint32_t iflags=0;if(fn<uint32_t(*)(void*,uint32_t*)>(exp("method_get_flags"))(m,&iflags)&0x10)continue;
  if(typename_of(fn<void*(*)(void*)>(boot.meta.method_get_return_type)(m))!="System.Single")continue;
  auto param=fn<void*(*)(void*,unsigned)>(exp("method_get_param"));
  if(typename_of(param(m,0))!="Holoholo.Rpc.PokemonProto"||typename_of(param(m,1))!="Holoholo.Rpc.ContestProto")continue;
  found=m;++matches;
 }
 return matches==1?found:nullptr;
}
void init_services(){
 session.player=resolve(cls("Niantic.Holoholo","IPlayerService"));require(bool(session.player),"Player service unavailable");
 session.account=string(call(session.player.get(),"get_PlayerId"));require(!session.account.empty(),"Account identity unavailable");
 session.service=resolve(cls("Niantic.Holoholo.Contests","IContestService"));
 session.rpc=resolve(cls("Niantic.Holoholo.Contests","IContestRpcService"));
 require(session.service&&session.rpc,"Showcase services unavailable");
 identity(session.service.get(),cls("Niantic.Holoholo.Contests","ContestService"),"Showcase service");
 require(assignable(cls("Niantic.Holoholo.Contests","IContestRpcService"),klass(session.rpc.get())),"Showcase request service identity");
 if(session.command.estimate){
  session.score=score_method(klass(session.service.get()));
  if(!session.score)diag("no unique points estimate method; full leaderboards are skipped");
 }
}
void check_account(){require(string(call(session.player.get(),"get_PlayerId"))==session.account,"Account changed");}

void submit(Request r,void *o,const char *name,int n,void **args){
 session.request=r;session.sent=clock_ms();
 session.promise=Root(call(o,name,n,args));
 require(bool(session.promise),r==Request::Enter?"Entry outcome unknown; not retried":"Request not sent");
}

// --- Reads ----------------------------------------------------------------------------------
void read_entered(Root &r){
 identity(r.get(),cls("Holoholo.Rpc","GetEnteredContestOutProto"),"Entered Showcases response");
 require(enum_name(r.get(),"Status")=="Success","Your entered Showcases are unavailable");
 session.entered.clear();session.entered_pokemon.clear();
 Root rows=reference(r.get(),"ContestInfo");
 if(rows){
  const int n=count(rows,200);
  for(int i=0;i<n;i++){
   Root info=item(rows,i);identity(info.get(),cls("Holoholo.Rpc","ContestInfoProto"),"Entered Showcase");
   session.entered.insert(string(field<void*>(info.get(),"ContestId","System.String")));
   session.entered_pokemon.insert(field<uint64_t>(info.get(),"PokemonId","System.UInt64"));
  }
 }
 session.limit=boxed<bool>(call(session.service.get(),"get_HasReachedPlayerEntryLimit"),"System.Boolean");
}
// The PokéStops with a Showcase that the game has loaded, nearest first.
void list_stops(const Permission &p){
 session.stops.clear();session.cursor=0;
 int amount=kNearestStops;void *args[]={&amount};
 Root rows(call(session.service.get(),"GetNearestPokestopsWithContests",1,args));
 if(!rows)return;
 void *enumerable=cls("System.Collections","IEnumerable");
 require(assignable(enumerable,klass(rows.get())),"Unexpected Showcase PokéStop list: "+class_name(rows.get()));
 Root it(virtual_call(rows,method(enumerable,"GetEnumerator",0)));require(bool(it),"Showcase PokéStop list");
 void *fort_class=cls("Holoholo.Rpc","PokemonFortProto");int n=0;
 try{
  while(boxed<bool>(virtual_call(it,h(H_INC_M_MOVE)),"System.Boolean")){
   require(++n<=200,"Showcase PokéStop list bound");
   Root stop(virtual_call(it,h(H_INC_M_CURRENT)));if(!stop)continue;
   Root fort(call(stop.get(),"get_FortData"));identity(fort.get(),fort_class,"PokéStop");
   Stop s;s.fort=string(field<void*>(fort.get(),"FortId","System.String"));
   if(s.fort.empty()||s.fort.size()>kFortMax||!std::all_of(s.fort.begin(),s.fort.end(),fort_char))continue;
   s.lat=field<double>(fort.get(),"Latitude","System.Double");s.lon=field<double>(fort.get(),"Longitude","System.Double");
   s.distance=p.coords?distance_m(p.lat,p.lon,s.lat,s.lon):0;
   if(std::none_of(session.stops.begin(),session.stops.end(),[&](const Stop &o){return o.fort==s.fort;}))session.stops.push_back(s);
  }
  virtual_call(it,h(H_INC_M_DISPOSE));
 }catch(...){try{virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){}throw;}
 std::sort(session.stops.begin(),session.stops.end(),[](const Stop &a,const Stop &b){return a.distance<b.distance;});
}
// The Showcase running now at the PokéStop, or null (with why).
bool active_contest(Root &r,std::string &why){
 identity(r.get(),cls("Holoholo.Rpc","GetContestDataOutProto"),"Showcase data response");
 const std::string st=enum_name(r.get(),"Status");
 if(st!="Success"){why="Showcase data: "+st;return false;}
 Root incident=reference(r.get(),"ContestIncident");if(!incident){why="No Showcase here";return false;}
 identity(incident.get(),cls("Holoholo.Rpc","ClientContestIncidentProto"),"Showcase incident");
 Root list=reference(incident.get(),"Contests");if(!list){why="No Showcase here";return false;}
 static void *determine=nullptr;
 if(!determine){
  void *m=method(cls("Niantic.Holoholo.Contests","ContestUtils"),"DetermineActiveContest",2);
  uint32_t iflags=0;require(fn<uint32_t(*)(void*,uint32_t*)>(exp("method_get_flags"))(m,&iflags)&0x10,"DetermineActiveContest static");
  determine=m;
 }
 void *list_class=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*,unsigned)>(exp("method_get_param"))(determine,0));
 require(list_class&&assignable(list_class,klass(list.get())),"Showcase list type");
 int64_t now=epoch_ms();void *args[]={list.get(),&now};
 Root contest(invoke(determine,nullptr,args));
 if(!contest){why="No Showcase running now";return false;}
 identity(contest.get(),cls("Holoholo.Rpc","ContestProto"),"Showcase");
 session.contest_id=string(field<void*>(contest.get(),"ContestId","System.String"));
 require(!session.contest_id.empty()&&session.contest_id!="<non-ascii>","Showcase id");
 session.metric=reference(contest.get(),"Metric");
 identity(session.metric.get(),cls("Holoholo.Rpc","ContestMetricProto"),"Showcase metric");
 session.contest=std::move(contest);
 return true;
}
// top: the scores of ranks 1 to 3 that were returned, "1:812.40;2:790.10" (for display).
Board read_board(Root &r,std::string &top){
 Board b;top.clear();
 identity(r.get(),cls("Holoholo.Rpc","GetPokemonSizeLeaderboardEntryOutProto"),"Leaderboard response");
 b.lower_wins=enum_name(session.metric.get(),"RankingStandard")=="Min";
 const std::string st=enum_name(r.get(),"Status");
 if(st!="Success"){diag("leaderboard: "+st);return b;}
 b.known=true;b.total=field<int32_t>(r.get(),"TotalEntries","System.Int32");
 Root rows=reference(r.get(),"ContestEntries");
 if(rows){
  const int n=count(rows,100);
  double score[4]{};bool seen[4]{};
  for(int i=0;i<n;i++){
   Root e=item(rows,i);identity(e.get(),cls("Holoholo.Rpc","ContestEntryProto"),"Leaderboard entry");
   const int32_t rank=field<int32_t>(e.get(),"Rank","System.Int32");
   if(rank<1||rank>3||seen[rank])continue;
   seen[rank]=true;score[rank]=number(e.get(),"Score");
  }
  if(seen[3]){b.has_third=true;b.third=score[3];}
  for(int k=1;k<=3;k++)if(seen[k])top+=(top.empty()?"":";")+std::to_string(k)+":"+num(score[k],2);
 }
 return b;
}
// The game's own best eligible pick for the Showcase, kept rooted in session.pick.
Candidate candidate(int32_t &dex,int32_t &cp){
 Candidate c;dex=0;cp=0;session.pick.reset();
 void *args[]={session.contest.get()};
 Root pick(call(session.service.get(),"SelectBestEligiblePokemonInInventory",1,args));
 if(!pick)return c;
 identity(pick.get(),cls("Holoholo.Rpc","PokemonProto"),"Pokémon");
 c.present=true;
 dex=field<int32_t>(pick.get(),"pokemonId_","System.Int32");cp=field<int32_t>(pick.get(),"cp_","System.Int32");
 const bool favorite=field<bool>(pick.get(),"favorite_","System.Boolean");
 const bool defending=!string(field<void*>(pick.get(),"deployedFortId_","System.String")).empty();
 c.protected_pick=defending||(favorite&&!session.command.favorites);
 // Entering a Pokémon that is already in another Showcase would move it out of that one.
 c.elsewhere=session.entered_pokemon.count(field<uint64_t>(pick.get(),"id_","System.UInt64"))!=0;
 if(session.command.estimate&&session.score){
  void *sargs[]={pick.get(),session.contest.get()};
  const float v=boxed<float>(invoke(session.score,session.service.get(),sargs),"System.Single");
  if(std::isfinite(v)&&v>=0){c.has_estimate=true;c.estimate=v;}
 }
 session.pick=std::move(pick);
 return c;
}

// --- Steps ----------------------------------------------------------------------------------
const Stop &current_stop(){return session.stops[session.cursor];}
std::string stop_fields(const Stop &s){
 return ",\"fort\":"+quote(s.fort)+",\"lat\":"+num(s.lat,6)+",\"lon\":"+num(s.lon,6)+",\"distance\":"+std::to_string(int(s.distance));
}
void found(const Stop &s,const std::string &decision,const std::string &why,const std::string &extra=""){
 ++session.scanned;if(decision=="enter")++session.qualifying;
 emit(head("found")+stop_fields(s)+",\"decision\":"+quote(decision)+",\"message\":"+quote(why)+extra+"}");
}
void next_stop(int64_t now){++session.cursor;session.next=now+kPauseMs;enter(Stage::Data,now);}

void start_job(const Permission &p,int64_t now){
 session.command=p.command;session.job=p.command.job;
 session.stops.clear();session.cursor=0;session.scanned=session.qualifying=0;session.request=Request::None;
 if(session.command.kind==kEnter){
  Stop s;s.fort=session.command.fort;s.lat=session.command.lat;s.lon=session.command.lon;session.stops.push_back(s);
  enter(Stage::Arrive,now);status("arriving","Arriving at the Showcase PokéStop");
 }else{enter(Stage::Entered,now);status("scanning","Checking your entered Showcases");}
}
void step_arrive(const Permission &p,int64_t now){
 const double d=p.coords?distance_m(p.lat,p.lon,session.command.lat,session.command.lon):1e9;
 if(d>kNearM||!p.map_ready){
  session.mark=now;
  if(now-session.stage_ms>kArriveTimeoutMs)report("failed","Not at the Showcase PokéStop");
  return;
 }
 if(now-session.mark<kArriveSettleMs)return;
 enter(Stage::Entered,now);
}
void advance(const Permission &p,int64_t now){
 switch(session.stage){
  case Stage::Arrive:step_arrive(p,now);return;
  case Stage::Entered:{bool ranking=false;void *args[]={&ranking};submit(Request::Entered,session.rpc.get(),"GetEnteredContests",1,args);return;}
  case Stage::Stops:
   list_stops(p);
   if(session.stops.empty()){report("scanned","No Showcases on the loaded map");return;}
   status("scanning","Checking "+std::to_string(session.stops.size())+" Showcase PokéStops");
   enter(Stage::Data,now);return;
  case Stage::Data:{
   if(session.cursor>=session.stops.size()){
    report("scanned",std::to_string(session.scanned)+" Showcases checked, "+std::to_string(session.qualifying)+" would place in the top 3",
           ",\"limit\":"+std::string(session.limit?"true":"false"));return;
   }
   Root fort=new_string(current_stop().fort);void *args[]={fort.get()};
   submit(Request::Data,session.rpc.get(),"GetContestData",1,args);return;
  }
  case Stage::Board:{
   Root id=new_string(session.contest_id);int start=0,end=kLeaderboardEnd;void *args[]={id.get(),&start,&end,session.metric.get()};
   submit(Request::Board,session.rpc.get(),"GetContestEntriesOut",4,args);return;
  }
  case Stage::Submit:{
   // Last checks before the one write: same session, same account, a fresh pick.
   const Permission q=read_permission();
   require(q.valid&&q.command.running&&q.command.token==session.command.token&&q.command.job==session.job&&q.foreground,"Stopped before the entry");
   check_account();
   require(bool(session.pick)&&bool(session.contest),"Showcase pick unavailable");
   const uint64_t id=field<uint64_t>(session.pick.get(),"id_","System.UInt64");require(id!=0,"Pokémon id");
   Root contest=new_string(session.contest_id);int32_t from=literal(cls("Holoholo.Rpc","EntryPointForContestEntry"),"SuggestedFromContestPage");
   uint64_t pokemon=id;void *args[]={contest.get(),&pokemon,&from};
   status("entering","Entering the Showcase");
   submit(Request::Enter,session.service.get(),"EnterPokemonInContest",3,args);return;
  }
  default:return;
 }
}
// One resolved (or failed) request. ok=false: the promise failed or timed out.
void resolved(bool ok,Root &r,int64_t now){
 const Request req=session.request;session.request=Request::None;session.next=now+kPauseMs;
 switch(req){
  case Request::Entered:
   require(ok,"Your entered Showcases are unavailable");
   read_entered(r);
   if(session.command.kind==kEnter){
    if(session.limit){report("limit","You have reached the Showcase entry limit");return;}
    enter(Stage::Data,now);
   }else enter(Stage::Stops,now);
   return;
  case Request::Data:{
   std::string why;
   if(!ok){why="Showcase data unavailable";}
   else if(active_contest(r,why)){enter(Stage::Board,now);return;}
   if(session.command.kind==kEnter){report("skipped",why);return;}
   found(current_stop(),"none",why);next_stop(now);return;
  }
  case Request::Board:{
   std::string top;Board b;if(ok)b=read_board(r,top);
   int32_t dex=0,cp=0;Candidate c=candidate(dex,cp);
   const bool entered=session.entered.count(session.contest_id)!=0;
   const Decision d=decide(entered,b,c,session.command.min_score);
   const std::string extra=",\"total\":"+std::to_string(b.known?b.total:-1)+
    ",\"lower\":"+(b.lower_wins?"true":"false")+",\"dex\":"+std::to_string(dex)+",\"cp\":"+std::to_string(cp)+
    ",\"estimate\":"+(c.has_estimate?num(c.estimate,2):std::string("-1"))+",\"contest\":"+quote(session.contest_id)+",\"top\":"+quote(top);
   if(session.command.kind==kEnter){
    if(d!=Decision::Enter){report("skipped",decision_name(d),",\"decision\":"+quote(decision_name(d))+extra);return;}
    enter(Stage::Submit,now);return;
   }
   found(current_stop(),decision_name(d),"",extra);
   session.contest.reset();session.metric.reset();session.pick.reset();
   next_stop(now);return;
  }
  case Request::Enter:{
   require(ok,"Entry outcome unknown; check the game before restarting");
   require(class_name(r.get())=="EnterPokemonResult","Entry result identity");
   const std::string st=enum_name(r.get(),"Status");
   // Stopping: one terminal event carries the outcome, so Java never moves on to another Showcase.
   if(session.stopping){
    finish("stopped",st=="SUCCESS"?"Stopped after entering the Showcase":st=="PLAYER_LIMIT_REACHED"?"Stopped: you have reached the Showcase entry limit"
                                   :"Stopped: the game refused the entry: "+st);
    return;
   }
   if(st=="SUCCESS"){session.entered.insert(session.contest_id);report("entered","Entered the Showcase",",\"contest\":"+quote(session.contest_id));return;}
   if(st=="PLAYER_LIMIT_REACHED"){report("limit","You have reached the Showcase entry limit");return;}
   report("failed","The game refused the entry: "+st);
   return;
  }
  default:return;
 }
}
void poll(int64_t now){
 auto api=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));require(api&&api->poll,"Promise observer unavailable");
 PgrVgpResultsResult out{};const int rc=api->poll(session.promise.get(),PGR_VR_PHASE_ENCOUNTER,owner,&out);
 Root r;r.h=out.value_handle;
 if(rc==PGR_VR_PENDING){
  const int64_t limit=session.request==Request::Enter?kWriteTimeoutMs:kReadTimeoutMs;
  if(now-session.sent<limit)return;
  session.promise.reset();
  // A write whose outcome is unknown is never retried; the session ends.
  require(session.request!=Request::Enter,"Entry outcome unknown; check the game before restarting");
  diag(std::string("request timed out at ")+stage_name(session.stage));
  resolved(false,r,now);return;
 }
 session.promise.reset();
 require(rc>=0,"Request result unreadable");
 resolved(rc==PGR_VR_DONE&&bool(r),r,now);
}
void step(const Permission &p,int64_t now){
 if(session.promise){poll(now);return;}
 if(now-session.last_step<kStepMs||now<session.next)return;
 session.last_step=now;
 if(session.stage==Stage::Idle)return;
 if(now-session.last_emit>=10000&&!session.phase.empty())status(session.phase.c_str(),session.message);
 advance(p,now);
}

bool entry_pending(){return session.promise&&session.request==Request::Enter;}

}  // namespace

bool pgr_showcase_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 const bool working=session.active&&session.stage!=Stage::Idle;
 if(busy||!tid||tid!=uint64_t(gettid()))return working;
 if(owner&&owner!=tid)return working;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 owner=tid;md=metadata;
 const int64_t now=clock_ms();
 // An entry already sent has its own path on every tick: it is observed to its outcome (or its 20 s
 // timeout, which ends the session) whatever the transport or the account says, so no new run can read
 // the entered Showcases while the server may still commit it. A stop request, an account change or an
 // unreadable account only latches stopping: no new work starts once the entry is answered.
 if(entry_pending()||session.stopping){
  try{
   if(entry_pending()&&!session.stopping){
    bool stop=false;
    const Permission p=read_permission();
    if(p.coherent)stop=p.empty||!p.valid||p.command.token!=session.command.token||!p.command.running||!p.foreground;
    try{stop=stop||string(call(session.player.get(),"get_PlayerId"))!=session.account;}catch(const Failure&){stop=true;}
    if(stop){session.stopping=true;status("stopping","Stopping once the entry in progress is answered");}
   }
   if(entry_pending())poll(now);
   if(session.stopping&&!entry_pending())finish("stopped","Stopped");
  }catch(const Failure &f){finish("error","Showcase Hunter stopped: "+f.where);}
  catch(...){finish("error","Showcase Hunter stopped: native failure");}
  return session.active&&(session.stopping||session.stage!=Stage::Idle);
 }
 // New work needs a coherent snapshot, this session's command, the foreground and the same account.
 const Permission p=read_permission();
 if(!p.coherent)return working;
 if(!session.active){
  if(!p.valid||!p.command.running||p.command.token<=finished_token||!p.foreground)return false;
  session=Session{};session.active=true;session.command=p.command;
 }
 try{
  if(p.empty||!p.valid||p.command.token!=session.command.token||!p.command.running){finish("stopped","Stopped");return false;}
  if(!p.foreground){finish("stopped","Stopped: the game left the foreground");return false;}
  require(md!=nullptr,"Shared metadata unavailable");
  if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
  if(!session.service){init_services();status("ready","Showcase Hunter ready");}
  check_account();
  if(!session.promise&&session.stage==Stage::Idle&&p.command.job>session.last_done)start_job(p,now);
  step(p,now);
 }catch(const Failure &f){
  diag(std::string(stage_name(session.stage))+": "+f.where);
  finish("error","Showcase Hunter stopped: "+f.where);
 }catch(...){finish("error","Showcase Hunter stopped: native failure");}
 return session.active&&session.stage!=Stage::Idle;
}
void pgr_showcase_stop(uint64_t){if(session.active)finish("stopped","Stopped");}
