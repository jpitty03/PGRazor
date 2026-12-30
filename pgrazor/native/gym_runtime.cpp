#include "game_bindings.h"
#include "scene_cache.h"
#include "gym_automation.h"
#include "automation_map.h"
#include "gym_feed_binding.h"
#include "batch_evolution_policy.h"
#include "shared_metadata.h"
#include "runtime_bootstrap.h"
#include "runtime_transport.h"
#include "vgp_results.h"
#include "inventory_host.h"
#include "runtime_metadata.h"
#include <android/log.h>
#include <dlfcn.h>
#include <unistd.h>
#include <time.h>
#include <cstring>
#include <algorithm>
#include <set>
#include <map>
#include <utility>
#include <atomic>
#include <cmath>
int pgrazor_hook(void *address,void *replacement,void **original);  // hook_engine.h, without its Dobby include for the tests
namespace {
using namespace pgr_shared_meta;
using namespace pgr_gym;
struct Failure {const char *where;};
struct UnsentRequest {const char *where;};
void require_unsent(bool ok,const char *where){if(!ok)throw UnsentRequest{where};}
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
bool remote_hold=false,allow_neutral=false;std::string won_fort;
PgrGymDeployNote deploy_note;
void note_deploy(const std::string &fort,int outcome){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);deploy_note.fort=fort;deploy_note.outcome=outcome;deploy_note.at=uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
bool initialized=false,busy=false,paused=false;uint64_t owner=0,next_scan=0;
// A timed-out gym request (often the game's connection stalling) pauses for this long only.
constexpr uint64_t kTimeoutResumeMs=60000;uint64_t resume_at=0;
std::string status,spin_status,account;History history;std::map<std::string,uint64_t> inspected;std::map<uint64_t,uint64_t> reserved;
uint64_t clock_ms(clockid_t c=CLOCK_BOOTTIME){timespec t{};clock_gettime(c,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
template<class F>F fn(void *p){require(p,"missing runtime export");return reinterpret_cast<F>(p);}
void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
void event(const std::string &message,int result=0,int dust=0,bool spin=false){
 std::string &last=spin?spin_status:status;
 if(message==last&&result==0&&dust==0)return;last=message;
 const char *kind=spin?"gym-spin":"gym-automation";
 __android_log_print(ANDROID_LOG_INFO,"PGRazorGym","%s result=%d dust=%d",message.c_str(),result,dust);
 const auto *tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
 std::string json=std::string("{\"kind\":\"")+kind+"\",\"message\":\""+message+"\",\"result\":"+std::to_string(result)+",\"dust\":"+std::to_string(dust)+"}";
 // Use the existing host diagnostic event action; no gameplay pointer crosses it.
 if(tr){PgrRuntimeTransportString strings[]={{kind,uint32_t(strlen(kind))},{json.c_str(),uint32_t(json.size())}};if(tr->emit(19,nullptr,0,strings,2)!=0)paused=true;}
}
// Automatic remote feeding shows its progress in the same status line. Until it has been quiet for a few seconds,
// messages that only say there is nothing to do nearby are left out.
uint64_t remote_active_until=0;
void idle_event(const std::string &message){if(clock_ms()>=remote_active_until)event(message);}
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
void *field_info(void *k,const char *name,const char *type){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);
 auto ft=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);require(typename_of(ft)==type,name);
 require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),"instance field required");return f;
}
template<class T>T field(void *o,const char *name,const char *type){T value{};auto f=field_info(klass(o),name,type);fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&value);return value;}
template<class T>void put(void *o,const char *name,const char *type,T value){auto f=field_info(klass(o),name,type);fn<void(*)(void*,void*,void*)>(boot.runtime.field_set_value)(o,f,&value);}
void putref(void *o,const char *name,const char *type,void *value){auto f=field_info(klass(o),name,type);fn<void(*)(void*,void*,void*)>(exp("field_set_value_object"))(o,f,value);}
void *method(void *k,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);require(fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==unsigned(count),name);return m;}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(klass(o),name,n),o,args);}
template<class T>T boxed(void *o,const char *type){require(o&&typename_of(fn<void*(*)(void*)>(boot.meta.class_get_type)(klass(o)))==type,type);T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");memcpy(&v,p,sizeof(v));return v;}
std::string string(void *o){if(!o)return {};require(klass(o)==cls("System","String"),"string identity");int n=fn<int(*)(void*)>(exp("string_length"))(o);require(n>=0&&n<=512,"string bound");auto p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(o);std::string s;for(int i=0;i<n;i++){if(p[i]>127)return "<non-ascii>";s+=char(p[i]);}return s;}
// A tag name as UTF-8; empty when it is missing or malformed, which matches no tag.
std::string tag_name(void *o){
 if(!o||klass(o)!=cls("System","String"))return {};
 int n=fn<int(*)(void*)>(exp("string_length"))(o);if(n<1||n>512)return {};
 auto p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(o);std::string s;
 for(int i=0;i<n;i++){uint32_t c=p[i];
  if(c>=0xd800&&c<=0xdbff&&i+1<n&&p[i+1]>=0xdc00&&p[i+1]<=0xdfff)c=0x10000+((c-0xd800)<<10)+(p[++i]-0xdc00);
  else if(c>=0xd800&&c<=0xdfff)return {};
  if(c<0x80)s+=char(c);
  else if(c<0x800){s+=char(0xc0|(c>>6));s+=char(0x80|(c&63));}
  else if(c<0x10000){s+=char(0xe0|(c>>12));s+=char(0x80|((c>>6)&63));s+=char(0x80|(c&63));}
  else{s+=char(0xf0|(c>>18));s+=char(0x80|((c>>12)&63));s+=char(0x80|((c>>6)&63));s+=char(0x80|(c&63));}
 }
 return s;
}
void *h(unsigned id){return const_cast<void*>(md->opt_handles[id]);}
Root type_object(void *k){return Root(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k)));}
Root resolve(void *contract){
 Root map(pgr_scene_map(h(H_IL_MAP),h(H_IL_FIND_M)));if(!map)return {};
 Root container(invoke(h(H_IL_CONTAINER_M),map.get()));if(!container)return {};
 Root target=type_object(contract);void *resolve_args[]={target.get()};return Root(invoke(h(H_IL_RESOLVE_M),container.get(),resolve_args));
}
Root resolve(const char *ns,const char *name){return resolve(cls(ns,name));}
int literal(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)==0x8050,name);int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);return n;}
int result_value(void *o){auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),"Result");require(f,"Result");int n=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&n);return n;}
bool success(void *o){auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),"Result");require(f,"Result");auto k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));return result_value(o)==literal(k,"Success");}
// A response's Result as words, e.g. ErrorFortIsFull -> "gym full", ErrorNotInRange -> "not in range";
// the number when the enum has no literal for it.
std::string result_words(void *o){
 auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),"Result");require(f,"Result");
 void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));const int n=result_value(o);
 auto fields=fn<void*(*)(void*,void**)>(exp("class_get_fields"));auto name_of=fn<const char*(*)(void*)>(exp("field_get_name"));
 std::string name;void *iter=nullptr;
 for(int i=0;i<256;i++){void *e=fields(k,&iter);if(!e)break;if((fn<int(*)(void*)>(boot.meta.field_get_flags)(e)&0x8050)!=0x8050)continue;
  int v=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(e,&v);if(v==n){const char *s=name_of(e);if(s)name=s;break;}}
 if(name=="ErrorFortIsFull")return "gym full";
 if(name.empty())return "result "+std::to_string(n);
 if(name.rfind("Error",0)==0)name.erase(0,5);
 std::string words;for(char c:name){if(c>='A'&&c<='Z'){if(!words.empty())words+=' ';words+=char(c-'A'+'a');}else words+=c;}
 return words;
}
int count(Root &list,int cap){int n=boxed<int>(call(list.get(),"get_Count"),"System.Int32");require(n>=0&&n<=cap,"collection bound");return n;}
Root item(Root &list,int index){void *args[]={&index};return Root(call(list.get(),"get_Item",1,args));}
struct Permission {Settings settings;std::string config;double lat=0,lon=0;uint64_t seq=0;bool allowed=false,valid_config=false,game_ready=false;};
Permission permission(){Permission p;auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));if(!tr)return p;
 PgrRuntimeTransportSample a{},z{};if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return p;
 char text[kMaxConfig+1]{};uint32_t len=0;int active=0,ready=0,map=0,has=0;
 if(tr->get_string(8,text,sizeof(text),&len)||len>kMaxConfig||!parse(text,len,p.settings))return p;p.config.assign(text,len);
 tr->get_bool(3,&active);tr->get_bool(16,&ready);tr->get_bool(38,&map);
 bool coords=tr->get_double(0,&p.lat,&has)==0&&has;has=0;coords=(tr->get_double(1,&p.lon,&has)==0&&has)&&coords;
 if(tr->sample(&z)||!z.snapshot_fresh||z.snapshot_seq!=a.snapshot_seq)return p;p.seq=a.snapshot_seq;p.valid_config=true;
 p.game_ready=pgr_automation_map_ready(active&&ready,map!=0);
 p.allowed=p.game_ready&&coords&&(p.settings.deploy||p.settings.feed||p.settings.spin)&&std::isfinite(distance(p.lat,p.lon,p.lat,p.lon));return p;
}
void *virtual_call(Root &o,void *m,void **args=nullptr){void *v=fn<void*(*)(void*,void*)>(exp("object_get_virtual_method"))(o.get(),m);require(v,"virtual method");return invoke(v,o.get(),args);}
Root fort(Root &gym){void *m=fn<void*(*)(void*,void*)>(exp("object_get_virtual_method"))(gym.get(),h(H_VGP_M_FORT));return Root(invoke(m,gym.get()));}
bool gym_valid(Root &gym,const Permission &p,std::string *why=nullptr,double *meters=nullptr,bool for_deploy=false,bool for_spin=false){
 auto reject=[why](const char *reason){if(why)*why=reason;return false;};
 if(!gym||klass(gym.get())!=cls("Niantic.Holoholo.Gym","MapGym"))return reject("gym identity");
 void *obj=gym.get();void *alive_args[]={obj};if(!boxed<bool>(invoke(const_cast<void*>(md->methods[5]),nullptr,alive_args),"System.Boolean"))return reject("inactive gym object");
 Root f=fort(gym);if(!f)return reject("missing gym data");
 double d=distance(p.lat,p.lon,field<double>(f.get(),"Latitude","System.Double"),field<double>(f.get(),"Longitude","System.Double"));if(meters)*meters=d;
 if(!within_interaction_range(d))return reject("outside 80m");
 // Auto Gym: a neutral gym (no team) is claimed by placing a defender in it.
 if(!for_spin&&!boxed<bool>(call(gym.get(),"get_IsFriendly"),"System.Boolean")&&
    !(allow_neutral&&boxed<bool>(call(gym.get(),"get_IsNeutral"),"System.Boolean")))return reject("not friendly");
 if(boxed<bool>(call(gym.get(),"get_InGymState"),"System.Boolean"))return reject("gym screen open");
 if(!field<bool>(f.get(),"Enabled","System.Boolean"))return reject("gym disabled");
 if(for_spin){
  if(boxed<bool>(virtual_call(gym,h(H_VGP_M_COOLING)),"System.Boolean"))return reject("disc cooldown");
  return true;
 }
 // The raw Closed flag is not a reliable action gate on loaded gyms.
 // Let the typed server response decide closure; deployment attempts retain
 // their ten-minute retry budget. Deployment lockouts remain placement-only.
 bool placement=for_deploy||!p.settings.feed;
 // The gym Auto Gym just won: its map data still shows the battle (IsInBattle) and lock timers for a
 // while, so placing is left to the server.
 const bool winner=placement&&!won_fort.empty()&&string(field<void*>(f.get(),"FortId","System.String"))==won_fort;
 if(!winner&&field<bool>(f.get(),"IsInBattle","System.Boolean"))return reject("gym under attack");
 if(placement){
  const int64_t wall=int64_t(clock_ms(CLOCK_REALTIME));
  if(!winner){
   const int64_t any=field<int64_t>(f.get(),"DeployLockoutEndMs","System.Int64"),team=field<int64_t>(f.get(),"SameTeamDeployLockoutEndMs","System.Int64");
   if(any>wall||team>wall){
    // Which lockout and how long it has left, for the log (the reason is shown once per gym read).
    if(why)*why=std::string(team>wall?"same-team":"")+(team>wall&&any>wall?" + ":"")+(any>wall?"deploy":"")+" lockout, "+std::to_string((std::max(any,team)-wall+999)/1000)+"s left";
    return false;
   }
  }
 }
 Root raid(field<void*>(f.get(),"RaidInfo","Holoholo.Rpc.RaidInfoProto"));
 if(raid){int64_t start=0,end=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(raid.get(),h(H_MP_BATTLE),&start);fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(raid.get(),h(H_MP_END),&end);auto wall=int64_t(clock_ms(CLOCK_REALTIME));if(start<=wall&&end>wall)return reject("active raid");}
 return true;
}
struct Pending {Root gym,promise,keeper,reflection,details,enumerator,bag,gm,buddy;std::string id,config;uint64_t since=0,defender=0;int phase=0,scanned=0,last_item=0,stock_before=0;bool canceled=false,await_stock=false,stock_seen=false;
 bool no_match=false,defender_tagged=false;
 int defender_species=0;
 std::vector<uint64_t> tags;std::vector<Defender> candidates;};
Pending pending;
// Defenders already counted for the cooldown (placed by automation, or seen by the manual watcher).
std::set<uint64_t> placed;
std::map<uint64_t,int64_t> observed_deployments;
void note_placed(uint64_t id){if(placed.size()>=256)placed.clear();placed.insert(id);}
Defender candidate(Root&);
// The typed SendRpc uses the game's RPC handler. Inventory is re-read before
// each action; no synthetic removal, berry decrement or reward is applied.
bool spin_bag_room(){
 Root bag=resolve("Niantic.Holoholo","IItemBag"),player=resolve("Niantic.Holoholo","IPlayerService");
 if(!bag||!player)return false;
 int total=boxed<int>(invoke(h(H_VGP_M_TOTAL_ITEMS),bag.get()),"System.Int32");
 int maximum=boxed<int>(invoke(h(H_VGP_M_MAX_ITEMS),player.get()),"System.Int32");
 return total>=0&&maximum>0&&total<maximum;
}
Root send(Root &request,const char *out_name,const char *rpc_name,Root &reflection){
 Root bag=resolve("Niantic.Holoholo","IItemBag");require(bool(bag),"item bag unavailable");
 Root rpc(field<void*>(bag.get(),PGR_GAME_GYM_RUNTIME_CPP_ERHP_NAME,"Niantic.Holoholo.Rpc.IRpcHandler"));require(bool(rpc),"RPC unavailable");
 void *open=method(klass(rpc.get()),"SendRpc",5);require(fn<bool(*)(void*)>(boot.meta.method_is_generic)(open),"generic RPC");
 Root reflected(fn<void*(*)(void*,void*)>(exp("method_get_object"))(open,klass(rpc.get())));
 Root types(fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(cls("System","Type"),2));
 void *ks[]={klass(request.get()),cls("Holoholo.Rpc",out_name)};
 for(int i=0;i<2;i++){Root t=type_object(ks[i]);void **slot=reinterpret_cast<void**>(static_cast<char*>(types.get())+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types.get(),slot,t.get());}
 void *args[]={types.get()};reflection=Root(call(reflected.get(),"MakeGenericMethod",1,args));
 void *closed=fn<void*(*)(void*)>(exp("method_get_from_reflection"))(reflection.get());require(closed&&fn<bool(*)(void*)>(boot.meta.method_is_inflated)(closed),"closed RPC");
 auto p=permission();require_unsent(p.allowed,"map readiness changed");
 require_unsent(p.config==pending.config,"settings changed");
 require_unsent(gym_valid(pending.gym,p,nullptr,nullptr,!strcmp(rpc_name,"GymDeploy"),!strcmp(rpc_name,"FortSearch")),"gym eligibility changed");
 // Deployment and disc spin retain their typed RPC paths. Feeding uses the item-bag service.
 if(!strcmp(rpc_name,"GymDeploy")){
  uint64_t id=field<uint64_t>(request.get(),"PokemonId","System.UInt64");void *a[]={&id};Root pokemon(call(pending.bag.get(),"GetPokemon",1,a));require(bool(pokemon),"defender inventory changed");
  auto c=candidate(pokemon);require_unsent(c.id==id&&c.can_place(p.settings.fallback),"defender eligibility changed");
  pending.defender_tagged=c.tagged;pending.defender_species=c.species;
 }
 if(!strcmp(rpc_name,"FortSearch"))require(p.settings.spin&&spin_bag_room(),"spin bag full or disabled");
 put(request.get(),"PlayerLatDegrees","System.Double",p.lat);put(request.get(),"PlayerLngDegrees","System.Double",p.lon);
 auto final_permission=permission();require_unsent(final_permission.allowed,"map readiness changed before request");
 require_unsent(final_permission.config==pending.config,"settings changed before request");
 require_unsent(gym_valid(pending.gym,final_permission,nullptr,nullptr,!strcmp(rpc_name,"GymDeploy"),!strcmp(rpc_name,"FortSearch")),"gym eligibility changed before request");
 int id=literal(cls("Holoholo.Rpc","Method"),rpc_name),zero=0,timeout=10000;void *rpc_args[]={&id,request.get(),&zero,&timeout,&zero};
 if(!strcmp(rpc_name,"FortSearch"))require(history.spin_attempt(pending.id,clock_ms()),"spin already attempted");
 if(!strcmp(rpc_name,"GymDeploy"))reserved[pending.defender]=clock_ms()+1800000;
 return Root(invoke(closed,rpc.get(),rpc_args));
}
Root request(const char *name){Root r(fn<void*(*)(void*)>(boot.runtime.object_new)(cls("Holoholo.Rpc",name)));require(bool(r),"request allocation");call(r.get(),".ctor");return r;}
void validate_bindings(){
 for(const char *name:{"GymDeployProto","GymFeedPokemonProto"}){
  void *k=cls("Holoholo.Rpc",name);method(k,".ctor",0);
  field_info(k,!strcmp(name,"GymDeployProto")?"FortId":"GymId","System.String");field_info(k,"PokemonId","System.UInt64");
  field_info(k,"PlayerLatDegrees","System.Double");field_info(k,"PlayerLngDegrees","System.Double");
 }
 field_info(cls("Holoholo.Rpc","GymFeedPokemonProto"),"Item","Holoholo.Rpc.Item");field_info(cls("Holoholo.Rpc","GymFeedPokemonProto"),"StartingQuantity","System.Int32");
 for(const char *name:{"GymDeployOutProto","GymFeedPokemonOutProto"}){
  void *k=cls("Holoholo.Rpc",name);auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,"Result");require(f,"gym Result");
  auto ek=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));require(fn<bool(*)(void*)>(boot.meta.class_is_enum)(ek),"gym result enum");literal(ek,"Success");
  field_info(k,"GymStatusAndDefenders","Holoholo.Rpc.GymStatusAndDefendersProto");
 }
 literal(cls("Holoholo.Rpc","Method"),"GymDeploy");literal(cls("Holoholo.Rpc","Method"),"GymFeedPokemon");
 field_info(cls("Holoholo.Rpc","GymFeedPokemonOutProto"),"StardustAwarded","System.Int32");
 field_info(cls("Holoholo.Rpc","GymFeedPokemonOutProto"),"CooldownComplete","System.Int64");
 field_info(cls("Holoholo.Rpc","GymDefenderProto"),"MotivatedPokemon","Holoholo.Rpc.MotivatedPokemonProto");
 field_info(cls("Holoholo.Rpc","MotivatedPokemonProto"),"Pokemon","Holoholo.Rpc.PokemonProto");
 method(cls("Niantic.Holoholo.Gym","MapGym"),"GetGymDetailsFromServer",0);
 field_info(cls("Holoholo.Rpc","PokemonFortProto"),"GymDisplay","Holoholo.Rpc.GymDisplayProto");
 field_info(cls("Holoholo.Rpc","GymDisplayProto"),"SlotsAvailable","System.Int32");
 Root bag=resolve("Niantic.Holoholo","IItemBag");require(bool(bag),"item bag not ready");field_info(klass(bag.get()),PGR_GAME_GYM_RUNTIME_CPP_ERHP_NAME,"Niantic.Holoholo.Rpc.IRpcHandler");
 event("Gym request bindings validated");
}
void clear_pending(){
 if(pending.enumerator){try{virtual_call(pending.enumerator,h(H_INC_M_DISPOSE));}catch(...) {}}
 pending=Pending{};
}
// A read-only/no-action result is temporary, not a minute-long exclusion.
// Keep action history intact: refreshing details must never bypass feed/deploy limits.
void retry_no_action(uint64_t now,uint64_t delay=5000){
 if(!pending.id.empty())inspected[pending.id]=now+delay;
 clear_pending();next_scan=now+delay;
}
// Only used for gates rejected before invoking SendRpc. Never retry an
// outstanding request whose outcome may still mutate inventory or a gym.
void recover_unsent(const char *reason){
 if(pending.promise){paused=true;clear_pending();event("Paused: outstanding gym request");return;}
 retry_no_action(clock_ms(),1500);event(std::string("Waiting: ")+reason);
}

Root reference(void*,const char*,const char*);
std::vector<Defender> defenders(){
 require(bool(pending.details),"gym details missing");
 Root rows=reference(pending.details.get(),"GymDefender","Niantic.Protobuf.Collections.RepeatedField");
 // Canonical IL2CPP generic names use a backtick; the runtime helper below uses
 // the live type descriptor rather than assuming a collection memory layout.
 std::vector<Defender> result;int n=count(rows,6);
 for(int i=0;i<n;i++){Root row=item(rows,i);Root motivated(field<void*>(row.get(),"MotivatedPokemon","Holoholo.Rpc.MotivatedPokemonProto"));Root pokemon(field<void*>(motivated.get(),"Pokemon","Holoholo.Rpc.PokemonProto"));
  Defender d;d.id=field<uint64_t>(pokemon.get(),"id_","System.UInt64");d.species=field<int>(pokemon.get(),"pokemonId_","System.Int32");
  if(field<int64_t>(motivated.get(),"FeedCooldownDurationMillis","System.Int64")>0)history.refuse(d.id,clock_ms());result.push_back(d);}
 return result;
}
// References to generic collections are checked structurally through reference
// type + exact generic name prefix. Each element is then checked before reading.
Root reference(void *o,const char *name,const char *prefix){
 auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);
 void *ft=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(ft);
 require(k&&!fn<bool(*)(void*)>(boot.meta.class_is_valuetype)(k)&&typename_of(ft).find(prefix)==0,name);
 void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return Root(v);
}
// Game 0.437.0 returns gym details as Niantic.Holoholo.PromiseKeeper`1, which holds the
// Niantic.Promises promise in its "promise" field. Poll that inner promise and keep the
// keeper rooted until the request finishes; older games return the promise directly.
void request_gym_details(){
 Root p(call(pending.gym.get(),"GetGymDetailsFromServer"));require(bool(p),"gym details promise");
 void *k=klass(p.get());
 if(std::string(fn<const char*(*)(void*)>(exp("class_get_namespace"))(k))=="Niantic.Holoholo"&&std::string(fn<const char*(*)(void*)>(exp("class_get_name"))(k))=="PromiseKeeper`1"){
  Root inner=reference(p.get(),"promise","Niantic.Promises.IPromise");require(bool(inner),"gym details inner promise");
  pending.keeper=std::move(p);pending.promise=std::move(inner);
 }else pending.promise=std::move(p);
}
Defender candidate(Root &pokemon){
 Defender d;require(klass(pokemon.get())==cls("Holoholo.Rpc","PokemonProto"),"Pokemon identity");
 d.id=field<uint64_t>(pokemon.get(),"id_","System.UInt64");d.species=field<int>(pokemon.get(),"pokemonId_","System.Int32");d.cp=field<int>(pokemon.get(),"cp_","System.Int32");
 auto held=reserved.find(d.id);if(held!=reserved.end()){if(held->second>clock_ms())return d;reserved.erase(held);}
 if(!d.id||field<bool>(pokemon.get(),"isEgg_","System.Boolean")||field<bool>(pokemon.get(),"isBad_","System.Boolean")||field<bool>(pokemon.get(),"isComponent_","System.Boolean")||field<bool>(pokemon.get(),"isFusion_","System.Boolean")||field<bool>(pokemon.get(),"isActivelyTraining_","System.Boolean"))return d;
 d.favorite=field<bool>(pokemon.get(),"favorite_","System.Boolean");
 if(d.favorite&&pending.tags.empty())return d;
 if(field<int>(pokemon.get(),"stamina_","System.Int32")<=0||field<int>(pokemon.get(),"stamina_","System.Int32")!=field<int>(pokemon.get(),"maxStamina_","System.Int32")||!string(field<void*>(pokemon.get(),"deployedFortId_","System.String")).empty()||!string(field<void*>(pokemon.get(),"deployedStationId_","System.String")).empty())return d;
 void *buddy_args[]={&d.id};if(boxed<bool>(call(pending.buddy.get(),"GetIsBuddy",1,buddy_args),"System.Boolean"))return d;
 void *gm_args[]={pending.gm.get()};if(!boxed<bool>(call(pokemon.get(),"IsMarkedAsDeployable",1,gm_args),"System.Boolean"))return d;
 gm_args[0]=pending.gm.get();if(boxed<bool>(call(pokemon.get(),"IsLegendary",1,gm_args),"System.Boolean"))return d;
 gm_args[0]=pending.gm.get();if(boxed<bool>(call(pokemon.get(),"IsMythic",1,gm_args),"System.Boolean"))return d;
 Root tags=reference(pokemon.get(),"pokemonTagIds_","Niantic.Protobuf.Collections.RepeatedField");int n=count(tags,1000);
 for(int i=0;i<n;i++){Root v=item(tags,i);uint64_t id=boxed<uint64_t>(v.get(),"System.UInt64");if(std::find(pending.tags.begin(),pending.tags.end(),id)!=pending.tags.end())d.tagged=true;}
 d.protected_fallback=boxed<bool>(call(pokemon.get(),"get_IsShinyPokemon"),"System.Boolean")||field<bool>(pokemon.get(),"isLucky_","System.Boolean")||field<int>(pokemon.get(),"individualAttack_","System.Int32")+field<int>(pokemon.get(),"individualDefense_","System.Int32")+field<int>(pokemon.get(),"individualStamina_","System.Int32")>=41;
 d.eligible=true;return d;
}
bool prepare_selection(const Settings &settings){
 const std::string wanted=pgr_evolution::normalize_tag(settings.tag);
 Root tags=resolve("Niantic.Holoholo.Tagging","ITaggingRpcService");if(!tags)return false;
 Root ready(call(tags.get(),"WaitForTagCacheInitialized"));if(!ready||!field<bool>(ready.get(),"completeCalled","System.Boolean")||field<bool>(ready.get(),"errorCalled","System.Boolean"))return false;
 int n=boxed<int>(call(tags.get(),"get_NumberOfTags"),"System.Int32");require(n>=0&&n<=1000,"tag count");
 for(int i=0;i<n;i++){void *args[]={&i};Root row(call(tags.get(),"GetCachedTagToPokemonBindingForIndex",1,args));if(!row)continue;
  Root tag(field<void*>(row.get(),"TagProto","Holoholo.Rpc.PokemonTagProto"));if(!tag)continue;
  if(pgr_evolution::normalize_tag(tag_name(field<void*>(tag.get(),"Name","System.String")))==wanted)pending.tags.push_back(field<uint64_t>(tag.get(),"Id","System.UInt64"));}
 pending.bag=resolve("Niantic.Holoholo","IPokemonBag");if(!pending.bag)return false;
 pending.gm=reference(pending.bag.get(),PGR_GAME_GYM_RUNTIME_CPP_ERIK_NAME,"IGameMasterData");pending.buddy=resolve("Niantic.Holoholo.Buddy","IBuddyPokemonService");if(!pending.gm||!pending.buddy)return false;
 Root all(call(pending.bag.get(),"get_AllPokemon"));pending.enumerator=Root(virtual_call(all,h(H_INC_M_ENUMERATE)));require(bool(pending.enumerator),"inventory enumerator");pending.phase=4;return true;
}
bool snapshot_valid(const Permission &p){
 if(!p.allowed||p.config!=pending.config||!gym_valid(pending.gym,p))return false;
 Root fresh=fort(pending.gym),reported(field<void*>(pending.details.get(),"PokemonFortProto","Holoholo.Rpc.PokemonFortProto"));
 return fresh&&reported&&string(field<void*>(fresh.get(),"FortId","System.String"))==pending.id&&string(field<void*>(reported.get(),"FortId","System.String"))==pending.id&&field<int>(fresh.get(),"Team","System.Int32")==field<int>(reported.get(),"Team","System.Int32");
}
// Best effort only, independent of cooldown accounting and retries.
void report_placement(const std::string &gym,uint64_t id,int species,int64_t at){
 if(gym.empty()||!id||species<=0||at<=0)return;
 std::string escaped;
 for(unsigned char c:gym){if(c<32)return;if(c=='"'||c=='\\')escaped+='\\';escaped+=char(c);}
 std::string body="{\"gym\":\""+escaped+"\",\"id\":\""+std::to_string(id)+"\",\"species\":"+std::to_string(species)+",\"at\":"+std::to_string(at)+"}";
 auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
 PgrRuntimeTransportString args[]={{"gym-placement",13},{body.c_str(),uint32_t(body.size())}};
 if(tr)tr->emit(19,nullptr,0,args,2);
}
std::string placement_source(){
 std::string source=pending.defender_tagged?" (tagged)":" (lowest CP fallback)";
 if(pending.defender_species>0)source+=" #"+std::to_string(pending.defender_species);
 return source;
}
void issue_deploy(uint64_t id,const Permission &p){
 void *args[]={&id};Root pokemon(call(pending.bag.get(),"GetPokemon",1,args));if(!pokemon)return;
 auto d=candidate(pokemon);std::vector<int> species;for(auto r:defenders())species.push_back(r.species);
 if(choose({d},species,p.settings.fallback)!=id||!snapshot_valid(p))return;
 Root req=request("GymDeployProto");Root fid(fn<void*(*)(const char*)>(boot.runtime.string_new)(pending.id.c_str()));
 putref(req.get(),"FortId","System.String",fid.get());put(req.get(),"PokemonId","System.UInt64",id);put(req.get(),"PlayerLatDegrees","System.Double",p.lat);put(req.get(),"PlayerLngDegrees","System.Double",p.lon);
 if(!history.deploy_attempt(pending.id,clock_ms()))return;pending.phase=2;pending.since=clock_ms();pending.defender=id;observed_deployments.erase(id);note_placed(id);
 pending.promise=send(req,"GymDeployOutProto","GymDeploy",pending.reflection);require(bool(pending.promise),"deployment outcome unknown");event("Deploying defender"+placement_source());
}
// quiet: a placement reason is on show, so reaching the reserves is not announced over it.
bool issue_feed(const Permission &p,bool quiet=false){
 Root bag=resolve("Niantic.Holoholo","IItemBag");if(!bag)return false;
 int nanab=703,razz=701;void *na[]={&nanab},*ra[]={&razz};int ns=boxed<int>(call(bag.get(),"GetItemCount",1,na),"System.Int32"),rs=boxed<int>(call(bag.get(),"GetItemCount",1,ra),"System.Int32");
 int chosen=berry(ns,rs,p.settings);if(!chosen){if(!quiet)event("Berry reserves reached");return false;}
 uint64_t id=0;for(auto d:defenders())if(history.feed_allowed(d.id,clock_ms())){id=d.id;break;}if(!id)return false;
 Root fid(fn<void*(*)(const char*)>(boot.runtime.string_new)(pending.id.c_str()));
 void *feed=pgr_gym_feed::resolve(boot,bag.get());require(feed,"Gym item-bag feeding contract unavailable");
 if(!snapshot_valid(p)||!gym_valid(pending.gym,p))return false;
 void *stock_args[]={&chosen};int current=boxed<int>(call(bag.get(),"GetItemCount",1,stock_args),"System.Int32");
 if(current<=(chosen==703?p.settings.nanab:p.settings.razz))return false;
 if(!history.feed_attempt(id,clock_ms()))return false;
 pending.last_item=chosen;pending.stock_before=current;pending.stock_seen=false;
 pending.phase=3;pending.since=clock_ms();pending.defender=id;
 void *args[]={&chosen,&id,fid.get()};
 pending.promise=Root(invoke(feed,bag.get(),args));require(bool(pending.promise),"feeding outcome unknown");
 // The game may update its cache synchronously, before a badge/reward UI opens.
 try{int after=boxed<int>(call(bag.get(),"GetItemCount",1,stock_args),"System.Int32");pgr_gym_feed::observe_stock(pending.stock_seen,current,after);}catch(...){}
 event("Feeding gym defender");return true;
}
void cooldown(const char *label){const auto *t=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));PgrRuntimeTransportString s{label,uint32_t(strlen(label))};if(t&&t->emit(17,nullptr,0,&s,1)!=0)paused=true;}
void finish_no_match(uint64_t now){
 // Preserve this gym's inspection deadline even if we fed berries after the miss.
 clear_pending();next_scan=now+1500;
}
void act(const Permission &p){
 if(!snapshot_valid(p)){retry_no_action(clock_ms(),1500);return;}auto rows=defenders();
 std::string skip;  // why no defender is placed here, logged once per gym read
 if(p.settings.deploy){
  if(pending.no_match)skip="no eligible defender for this gym";
  else if(rows.size()>=6)skip="gym full";
  else if(!history.deploy_allowed(pending.id,clock_ms()))skip="tried here in the last 10 min";
  else if(!gym_valid(pending.gym,p,&skip,nullptr,true)){if(skip.empty())skip="gym not usable";}
  else{
   if(!prepare_selection(p.settings)){event("Waiting for defender inventory and tags");retry_no_action(clock_ms());return;}
   event("Selecting gym defender");return;
  }
  idle_event("No placement: "+skip+" ("+std::to_string(rows.size())+"/6)");
 }
 if(p.settings.feed&&!rows.empty()&&issue_feed(p,!skip.empty()))return;
 if(pending.no_match){finish_no_match(clock_ms());return;}
 if(skip.empty()&&status!="Berry reserves reached")idle_event("No eligible gym action; retrying shortly");
 // A placement lockout (set by the server when a teammate places a defender) is read again the moment it ends.
 uint64_t delay=5000;
 if(skip.find("lockout")!=std::string::npos){
  Root f=fort(pending.gym);const int64_t wall=int64_t(clock_ms(CLOCK_REALTIME));
  const int64_t end=f?std::max(field<int64_t>(f.get(),"DeployLockoutEndMs","System.Int64"),field<int64_t>(f.get(),"SameTeamDeployLockoutEndMs","System.Int64")):0;
  if(end>wall)delay=uint64_t(std::min<int64_t>(5000,std::max<int64_t>(300,end-wall+300)));
 }
 retry_no_action(clock_ms(),delay);
}
// A miss belongs to this gym's roster. Keep feeding it if requested, but let
// another nearby gym take priority without waiting for this one's next check.
void no_match(const Permission &p,uint64_t now){
 pending.no_match=true;
 inspected[pending.id]=now+kNoMatchMs;
 note_deploy(pending.id,-2);
 if(choose(pending.candidates,{},p.settings.fallback))event("No eligible defender: matching species already in this gym");
 else if(pending.tags.empty())event("Defender tag not found");
 else event("No eligible defender in storage for this gym");
 if(p.settings.feed&&issue_feed(p,true))return;
 finish_no_match(now);
}
// Free slots the map shows for a gym (its GymDisplay), or -1 when unknown.
int open_slots(Root &gym){
 Root f=fort(gym);if(!f)return -1;
 Root display(field<void*>(f.get(),"GymDisplay","Holoholo.Rpc.GymDisplayProto"));if(!display)return -1;
 int n=field<int>(display.get(),"SlotsAvailable","System.Int32");return n>=0&&n<=6?n:-1;
}
// A nearby friendly gym with a free slot that a defender can be placed in now, other than skip. Placing a
// defender comes before feeding berries anywhere.
// The loaded gyms. Listing them is a full scene search, so one result serves every reader within the same
// quarter second (a scan asks twice), and the unsorted search is used when the game has it.
uintptr_t kept=0;uint64_t kept_at=0;  // a plain handle: nothing to run at exit
// Called at the top of every tick, so the list is never held past the scan that asked for it.
void release_gyms(bool force=false){
 if(!kept)return;
 const uint64_t now=force?0:clock_ms();
 if(force||now<kept_at||now-kept_at>=250){fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(kept);kept=0;}
}
Root list_gyms(){
 const uint64_t at=clock_ms();
 if(kept&&at>=kept_at&&at-kept_at<250){void *array=fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(kept);if(array)return Root(array);}
 if(kept){fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(kept);kept=0;}
 Root type=type_object(cls("Niantic.Holoholo.Gym","MapGym"));int32_t unsorted=0;void *args[]={type.get(),&unsorted};
 void *fast=pgr_scene_find_all_method();
 Root found(invoke(fast?fast:h(H_VGP_M_FIND_ALL),nullptr,args));if(!found)return Root();
 kept=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(found.get(),0);kept_at=at;return found;
}
bool find_open_gym(const Permission &p,uint64_t now,const std::string &skip,Root *out,std::string *out_id){
 if(!p.settings.deploy)return false;
 Root gyms=list_gyms();if(!gyms)return false;
 size_t n=fn<size_t(*)(void*)>(exp("array_length"))(gyms.get());require(n<=2048,"gym array bound");
 for(size_t i=0;i<n;i++){Root gym(*reinterpret_cast<void**>(static_cast<char*>(gyms.get())+32+i*8));
  if(!gym_valid(gym,p,nullptr,nullptr,true))continue;
  Root f=fort(gym);std::string id=string(field<void*>(f.get(),"FortId","System.String"));
  if(id.empty()||id==skip||inspected.count(id)||!deploy_first(p.settings,open_slots(gym),history.deploy_allowed(id,now)))continue;
  *out=std::move(gym);*out_id=id;return true;
 }
 return false;
}
bool observe_feed_stock(int stock,uint64_t now){
 pgr_gym_feed::observe_stock(pending.stock_seen,pending.stock_before,stock);
 if(pending.stock_seen){pending.await_stock=false;event("Berry inventory synchronized");return true;}
 if(now-pending.since>5000)event("Waiting for berry inventory update; will resume when synchronized");
 return false;
}
void poll(const Permission &p){
 auto now=clock_ms();if(paused||p.config!=pending.config||!p.allowed)pending.canceled=true;
 // Opening a manual gym screen cancels discovery, not an inventory mutation.
 // Release read-only details immediately; its UI-owned promise may never finish.
 if(pending.phase==1&&(pending.canceled||now-pending.since>15000)){
  retry_no_action(now,1500);event("Waiting to refresh gym details");return;
 }
 if(pending.phase==4){
  if(pending.canceled||!snapshot_valid(p)){retry_no_action(now,1500);return;}
  unsigned steps=0;while(steps++<128){bool more=boxed<bool>(virtual_call(pending.enumerator,h(H_INC_M_MOVE)),"System.Boolean");if(!more){
    virtual_call(pending.enumerator,h(H_INC_M_DISPOSE));pending.enumerator.reset();std::vector<int> species;for(auto d:defenders())species.push_back(d.species);
    uint64_t id=choose(pending.candidates,species,p.settings.fallback);pending.phase=0;
    if(!id){no_match(p,now);return;}
    issue_deploy(id,p);
    if(!pending.promise){if(p.settings.feed&&issue_feed(p))return;if(status!="Berry reserves reached")event("No eligible defender; retrying shortly");retry_no_action(now,10000);}return;
   }
   require(++pending.scanned<=25000,"inventory capacity bound");Root pokemon(virtual_call(pending.enumerator,h(H_INC_M_CURRENT)));if(pokemon)pending.candidates.push_back(candidate(pokemon));
  }return;
 }
 if(pending.phase==5){
  // An accepted feed still needs its inventory acknowledgement even after manual UI entry.
  if(pending.await_stock){Root bag=resolve("Niantic.Holoholo","IItemBag");int stock=pending.stock_before;
   if(bag){void *a[]={&pending.last_item};stock=boxed<int>(call(bag.get(),"GetItemCount",1,a),"System.Int32");}
   if(!observe_feed_stock(stock,now))return;}
  if(pending.canceled){clear_pending();return;}
  // Feeding a gym with no room for a defender: move on as soon as a nearby gym has a free slot.
  static uint64_t open_check=0;
  if(p.settings.deploy&&now>=open_check&&(pending.no_match||defenders().size()>=6||!history.deploy_allowed(pending.id,now))){
   if(pgr_scene_claim()){
    open_check=now+3000;Root open;std::string open_id;
    if(find_open_gym(p,now,pending.id,&open,&open_id)){clear_pending();next_scan=now;event("Gym with a free slot nearby; placing a defender first");return;}
   }
  }
  if(now<next_scan)return;
  act(p);return;}
 if(now-pending.since>15000){paused=true;resume_at=now+kTimeoutResumeMs;event("Paused: gym request timed out; resuming in 1 minute");clear_pending();return;}
 auto vr=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));PgrVgpResultsResult out{};int rc=vr->poll(pending.promise.get(),1,owner,&out);if(!rc)return;
 if(rc!=PGR_VR_DONE){
  if(rc<0&&pending.promise){void *k=klass(pending.promise.get());auto nm=fn<const char*(*)(void*)>(exp("class_get_name"));auto ns=fn<const char*(*)(void*)>(exp("class_get_namespace"));
   __android_log_print(ANDROID_LOG_INFO,"PGRazorGym","Gym request unreadable: phase=%d rc=%d promise=%s.%s",pending.phase,rc,ns(k),nm(k));}
  if(pending.phase==3)history.refuse(pending.defender,now);if(pending.phase==2)note_deploy(pending.id,-1);event("Gym request rejected",rc);clear_pending();next_scan=now+10000;return;}
 Root response;response.h=out.value_handle;
 pending.promise.reset();pending.reflection.reset();
 if(pending.canceled){clear_pending();return;}
 if(pending.phase==6){
  require(response&&klass(response.get())==cls("Holoholo.Rpc","FortSearchOutProto"),"spin response identity");
  bool ok=success(response.get());int result=result_value(response.get());
  int64_t deadline=field<int64_t>(response.get(),"CooldownComplete","System.Int64");
  const int64_t wall=int64_t(clock_ms(CLOCK_REALTIME));
  if(deadline>wall){require(deadline-wall<=86400000,"invalid spin cooldown");history.spin_until(pending.id,now+uint64_t(deadline-wall));
   void *args[]={&deadline};virtual_call(pending.gym,h(H_VGP_M_COOLDOWN),args);
  }
  event(ok?"Gym spun":"Gym spin declined",result,0,true);
  if(ok)cooldown("Gym disc spin");
  clear_pending();next_scan=now+1500;return;
 }
 if(pending.phase==1){
  require(response&&klass(response.get())==cls("Niantic.Holoholo","MapPlaceDetails"),"gym details response identity");Root gd=reference(response.get(),"GymDetails","Niantic.Holoholo");
  pending.details=Root(field<void*>(gd.get(),"Status","Holoholo.Rpc.GymStatusAndDefendersProto"));act(p);return;
 }
 const char *name=pending.phase==2?"GymDeployOutProto":"GymFeedPokemonOutProto";require(response&&klass(response.get())==cls("Holoholo.Rpc",name),"gym response identity");
 bool ok=success(response.get());int result=result_value(response.get());int dust=pending.phase==3?field<int>(response.get(),"StardustAwarded","System.Int32"):0;
 if(pending.phase==2){
  note_deploy(pending.id,ok?1:-1);
  if(ok){
   event("Defender deployed"+placement_source(),result);cooldown("Gym defender deployed");
   report_placement(pending.id,pending.defender,pending.defender_species,int64_t(clock_ms(CLOCK_REALTIME)));
  }
  else{
   // What this attempt was based on, so a refusal shows whether the gym read was out of date.
   std::string seen;try{seen=", saw "+std::to_string(defenders().size())+" defenders";const int open=open_slots(pending.gym);if(open>=0)seen+=", map showed "+std::to_string(open)+" free";}catch(const Failure&){}
   event("Deployment declined: "+result_words(response.get())+seen+placement_source(),result);reserved.erase(pending.defender);
  }
 }
 else{event(ok?"Gym berry accepted":"Gym berry declined: "+result_words(response.get()),result,ok?dust:0);if(ok)cooldown("Gym berry feeding");else history.refuse(pending.defender,now);}
 if(!ok){clear_pending();next_scan=now+10000;return;}
 pending.details=Root(field<void*>(response.get(),"GymStatusAndDefenders","Holoholo.Rpc.GymStatusAndDefendersProto"));require(bool(pending.details),"missing updated gym details");
 pending.await_stock=pending.phase==3&&!pending.stock_seen;pending.since=now;
 // Respect the server's next-feed deadline as well as a conservative interval.
 // The inventory delta must also arrive before another berry is attempted.
 next_scan=now+1500;
 if(pending.phase==3){int64_t deadline=field<int64_t>(response.get(),"CooldownComplete","System.Int64");int64_t wall=int64_t(clock_ms(CLOCK_REALTIME));
  if(deadline>wall){require(deadline-wall<=1800000,"invalid feed cooldown");next_scan=std::max(next_scan,now+uint64_t(deadline-wall));}}
 pending.phase=5;
}
void issue_spin(const Permission &p){
 Root f=fort(pending.gym);Root req=request("FortSearchProto");
 Root id(fn<void*(*)(const char*)>(boot.runtime.string_new)(pending.id.c_str()));
 putref(req.get(),"Id","System.String",id.get());
 put(req.get(),"PlayerLatDegrees","System.Double",p.lat);put(req.get(),"PlayerLngDegrees","System.Double",p.lon);
 put(req.get(),"FortLatDegrees","System.Double",field<double>(f.get(),"Latitude","System.Double"));
 put(req.get(),"FortLngDegrees","System.Double",field<double>(f.get(),"Longitude","System.Double"));
 pending.phase=6;pending.since=clock_ms();
 pending.promise=send(req,"FortSearchOutProto","FortSearch",pending.reflection);
 require(bool(pending.promise),"spin outcome unknown");event("Spinning gym disc",0,0,true);
}
// Whether a berry above the reserves is in the bag; read locally, without a server request.
bool berry_available(const Permission &p){
 Root bag=resolve("Niantic.Holoholo","IItemBag");if(!bag)return true;  // unknown: let the gym read decide
 int nanab=703,razz=701;void *na[]={&nanab},*ra[]={&razz};
 return berry(boxed<int>(call(bag.get(),"GetItemCount",1,na),"System.Int32"),boxed<int>(call(bag.get(),"GetItemCount",1,ra),"System.Int32"),p.settings)!=0;
}
void discover(const Permission &p){
 auto now=clock_ms();for(auto it=inspected.begin();it!=inspected.end();)if(it->second<=now)it=inspected.erase(it);else ++it;
 // Placing a defender comes before feeding: read a nearby gym with a free slot first.
 {Root open;std::string open_id;
  if(inspected.size()<512&&find_open_gym(p,now,std::string(),&open,&open_id)){
   pending.gym=std::move(open);pending.id=open_id;pending.config=p.config;pending.phase=1;pending.since=clock_ms();
   inspected[open_id]=now+60000;
   request_gym_details();event("Reading nearby gym with a free slot");return;
  }}
 Root gyms=list_gyms();if(!gyms)return;
 size_t n=fn<size_t(*)(void*)>(exp("array_length"))(gyms.get());require(n<=2048,"gym array bound");
 std::string nearest_reason;double nearest=1e30;bool nearby_waiting=false,reserves_held=false;int can_feed=-1;  // -1: not read yet
 for(size_t i=0;i<n;i++){Root gym(*reinterpret_cast<void**>(static_cast<char*>(gyms.get())+32+i*8));std::string why;double meters=1e30;
  if(p.settings.spin&&gym_valid(gym,p,nullptr,nullptr,false,true)){
   Root sf=fort(gym);std::string sid=string(field<void*>(sf.get(),"FortId","System.String"));
   if(history.spin_allowed(sid,now)){
    if(spin_bag_room()){
     pending.gym=std::move(gym);pending.id=sid;pending.config=p.config;issue_spin(p);return;
    }else event("Bag full; gym spin waiting",0,0,true);
   }
  }
  if(!p.settings.deploy&&!p.settings.feed)continue;
  if(!gym_valid(gym,p,&why,&meters)){if(meters<nearest){nearest=meters;nearest_reason=why;}continue;}
  Root f=fort(gym);std::string id=string(field<void*>(f.get(),"FortId","System.String"));if(id.empty())continue;
  if(inspected.count(id)){nearby_waiting=true;continue;}if(inspected.size()>=512)continue;
  if(!p.settings.feed&&!history.deploy_allowed(id,clock_ms()))continue;
  // With the berries at their reserves, a gym is read only when a defender might still go in; otherwise
  // the read would end in "Berry reserves reached" and repeat every few seconds.
  if(p.settings.feed){
   if(can_feed<0)can_feed=berry_available(p)?1:0;
   if(!can_feed&&!(p.settings.deploy&&open_slots(gym)!=0&&history.deploy_allowed(id,now))){reserves_held=true;continue;}
  }
  pending.gym=std::move(gym);pending.id=id;pending.config=p.config;pending.phase=1;pending.since=clock_ms();
  inspected[id]=now+60000;
  request_gym_details();idle_event("Reading nearby friendly gym");return;
 }if(p.settings.spin&&!p.settings.deploy&&!p.settings.feed){if(spin_status!="Bag full; gym spin waiting"&&spin_status!="Gym spun")event("Waiting for a nearby gym disc",0,0,true);}
 else if(reserves_held)idle_event("Berry reserves reached");
 else if(nearby_waiting){if(status!="Berry reserves reached")idle_event("Waiting to recheck nearby gym");}else if(!nearest_reason.empty())idle_event("Nearest gym: "+nearest_reason+" ("+std::to_string(int(nearest))+"m)");else idle_event("Waiting for a friendly gym within 80m");
}
// A defender placed by hand in the game's own gym screen counts toward the cooldown too. While a gym is
// open, its defenders are read once a second; one of the player's own whose DeployMs is under 3 minutes
// old and that was not placed by automation is recorded once. Opening a gym that already holds an older
// defender of the player's records nothing.
// While a gym is still loading, get_GymDefenders hands back an empty array instead of its list. Reading
// that as a list failed and switched this off for the session, so only the first placement counted (user
// report, and the Pixel log of 2026-12-09). A failure now pauses the watch for 30 s instead, and is logged.
uint64_t manual_at=0,manual_retry=0;
void manual_log(const std::string &message){
 const auto *tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));if(!tr)return;
 static const char kind[]="gym-manual";PgrRuntimeTransportString strings[]={{kind,uint32_t(sizeof(kind)-1)},{message.c_str(),uint32_t(message.size())}};tr->emit(19,nullptr,0,strings,2);
}
void watch_manual(){
 const uint64_t now=clock_ms();if(now<manual_retry||(manual_at&&now>=manual_at&&now-manual_at<1000))return;
 if(!pgr_scene_claim())return;manual_at=now;
 try{
  Root rc=resolve("Niantic.Holoholo.Gym","IGymRootController");
  if(!rc||!boxed<bool>(call(rc.get(),"get_IsActive"),"System.Boolean"))return;
  Root list(call(rc.get(),"get_GymDefenders"));if(!list)return;
  const bool array=!fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(klass(list.get()),"get_Count",0);
  int n=0;if(array){const size_t len=fn<size_t(*)(void*)>(exp("array_length"))(list.get());require(len<=6,"collection bound");n=int(len);}else n=count(list,6);
  const int64_t wall=int64_t(clock_ms(CLOCK_REALTIME));Root bag;
  for(int i=0;i<n;i++){
   Root row=array?Root(*reinterpret_cast<void**>(static_cast<char*>(list.get())+32+size_t(i)*8)):item(list,i);if(!row)continue;require(klass(row.get())==cls("Holoholo.Rpc","GymDefenderProto"),"gym defender identity");
   Root motivated(field<void*>(row.get(),"MotivatedPokemon","Holoholo.Rpc.MotivatedPokemonProto"));if(!motivated)continue;
   const int64_t at=field<int64_t>(motivated.get(),"DeployMs","System.Int64");if(at<=0||at>wall+60000||wall-at>180000)continue;
   Root pokemon(field<void*>(motivated.get(),"Pokemon","Holoholo.Rpc.PokemonProto"));if(!pokemon)continue;
   uint64_t id=field<uint64_t>(pokemon.get(),"id_","System.UInt64");if(!id)continue;
   const auto previous=observed_deployments.find(id);
   if(previous!=observed_deployments.end()&&previous->second>=at)continue;
   if(!bag){bag=resolve("Niantic.Holoholo","IPokemonBag");if(!bag)return;}
   void *args[]={&id};if(!call(bag.get(),"GetPokemon",1,args))continue;  // someone else's defender
   // The first read may confirm an automatic placement already counted for cooldown.
   const bool counted=placed.count(id)&&previous==observed_deployments.end();
   if(observed_deployments.size()>=256)observed_deployments.clear();
   observed_deployments[id]=at;
   if(!counted){
   note_placed(id);
   __android_log_print(ANDROID_LOG_INFO,"PGRazorGym","Manual defender placement recorded (placed %llds ago)",(long long)((wall-at)/1000));
   cooldown("Gym defender deployed");
   manual_log("Placement counted for cooldown ("+std::to_string((wall-at)/1000)+" s ago)");
   }
   try{report_placement(string(call(rc.get(),"get_FortId")),id,field<int>(pokemon.get(),"pokemonId_","System.Int32"),at);}
   catch(const Failure&){/* Optional panel fields must not pause the watcher. */}
  }
 }catch(const Failure &f){
  manual_retry=now+30000;
  __android_log_print(ANDROID_LOG_WARN,"PGRazorGym","Manual placement watch paused: %s",f.where);
  manual_log(std::string("Placement check paused 30 s: ")+f.where);
 }
}
// A gym disc spun by hand counts toward the cooldown too. PokéStop spins are counted by quick_spin's result
// hook; the gym screen hands its own spinner state (GymApproachSpinnerState) each FortSearch result, so that
// handler is hooked here. A successful result is noted by the hook and recorded on the next tick. Automation's
// own spins go straight to the RPC and never reach this state, so they are not counted twice.
using SpinResult=void(*)(void*,void*,const void*);
std::atomic<void*> orig_spin{nullptr};
std::atomic<uint32_t> manual_spins{0};
void *spin_out_class=nullptr,*spin_result_field=nullptr;int spin_success=1;bool spin_hook_tried=false;
void hook_spin(void *self,void *proto,const void *m){
 bool counted=false;
 if(proto&&reinterpret_cast<void*(*)(void*)>(boot.runtime.object_get_class)(proto)==spin_out_class){
  int n=0;reinterpret_cast<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(proto,spin_result_field,&n);counted=n==spin_success;
 }
 reinterpret_cast<SpinResult>(orig_spin.load(std::memory_order_acquire))(self,proto,m);
 if(counted)manual_spins.fetch_add(1,std::memory_order_relaxed);
}
void install_spin_hook(){
 spin_hook_tried=true;  // one try a session; gym automation runs either way
 try{
  void *k=cls("Niantic.Holoholo.Gym.Approach","GymApproachSpinnerState");
  const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api&&api->validate_method,"metadata validate");
  static const uint8_t bytes[]=PGR_GAME_GYM_RUNTIME_CPP_SPIN_RESULT_BYTES;static_assert(sizeof(bytes)==24,"24-byte prologue");
  PgrMetaMethodQuery q{};q.version=1;q.size=sizeof(q);q.owner=k;q.name=PGR_GAME_GYM_RUNTIME_CPP_SPIN_RESULT_NAME;q.return_type="System.Void";q.return_match=PGR_MD_MATCH_EXACT;
  q.param_count=1;q.expected_code=static_cast<const char*>(boot.module_base)+PGR_GAME_GYM_RUNTIME_CPP_SPIN_RESULT_RVA;q.prologue=bytes;q.prologue_len=24;
  PgrMetaMethodResult r{};require(api->validate_method(&q,&r)==0&&r.code,"gym spin result handler");
  spin_out_class=cls("Holoholo.Rpc","FortSearchOutProto");
  spin_result_field=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(spin_out_class,"Result");require(spin_result_field,"spin Result");
  spin_success=literal(fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(spin_result_field)),"Success");
  void *o=nullptr;require(pgrazor_hook(const_cast<void*>(r.code),reinterpret_cast<void*>(hook_spin),&o)==0&&o,"gym spin hook");
  orig_spin.store(o,std::memory_order_release);
  __android_log_print(ANDROID_LOG_INFO,"PGRazorGym","Manual gym spin watch ready");
 }catch(const Failure &f){
  __android_log_print(ANDROID_LOG_WARN,"PGRazorGym","Manual gym spin watch unavailable: %s",f.where);
  manual_log(std::string("Spin check unavailable: ")+f.where);
 }
}
void record_manual_spins(){
 uint32_t n=manual_spins.exchange(0,std::memory_order_relaxed);if(n>16)n=16;
 for(;n;--n){__android_log_print(ANDROID_LOG_INFO,"PGRazorGym","Manual gym spin recorded");cooldown("Gym disc spin");manual_log("Spin counted for cooldown");}
}
}
void pgr_gym_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}} guard;
 release_gyms();
 try{
  auto p=permission();if(remote_hold)p.allowed=false;if(p.valid_config&&!p.settings.deploy&&!p.settings.feed&&!p.settings.spin){paused=false;resume_at=0;}
  if(paused&&resume_at&&clock_ms()>=resume_at){paused=false;resume_at=0;}
  if(!initialized){if(!(p.allowed||p.game_ready)||paused)return;auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"runtime bootstrap");md=metadata;require(md,"shared metadata");owner=tid;validate_bindings();initialized=true;}
  require(fn<void*(*)()>(boot.runtime.thread_current)()!=nullptr,"owner not attached");
  if(!spin_hook_tried)install_spin_hook();
  record_manual_spins();
  if(p.game_ready&&!pending.phase)watch_manual();
  if(p.allowed){
   // The account check walks the scene to find the player service: once a second, not every frame.
   static uint64_t account_checked=0;static bool account_ok=false;const uint64_t checked_at=clock_ms();
   if(!account_checked||checked_at-account_checked>=1000||checked_at<account_checked){
    account_checked=checked_at;account_ok=false;
    Root player=resolve("Niantic.Holoholo","IPlayerService");if(!player){if(pending.phase)pending.canceled=true;return;}std::string id=string(call(player.get(),"get_PlayerId"));if(id.empty())return;
    if(account!=id){clear_pending();account=id;history=History{};inspected.clear();reserved.clear();}
    account_ok=true;
   }else if(!account_ok)return;
  }
  if(pending.phase){poll(p);return;}
  if(paused)return;if(!p.allowed&&remote_hold)return;if(!p.allowed){event(p.settings.deploy||p.settings.feed||p.settings.spin?"Waiting for map readiness":"Off");return;}
  auto now=clock_ms();if(now<next_scan)return;
  if(!pgr_scene_claim())return;  // another scene search already ran this frame: next frame
  next_scan=now+3000;
  discover(p);
 }catch(const UnsentRequest &e){recover_unsent(e.where);}catch(const Failure &e){paused=true;clear_pending();event(std::string("Paused: ")+e.where);}catch(...){paused=true;clear_pending();event("Paused: gym automation failure");}
}
void pgr_gym_stop(uint64_t tid){if(initialized&&tid==owner&&tid==uint64_t(gettid())){clear_pending();release_gyms(true);paused=true;}}

void pgr_gym_remote_hold(bool hold){remote_hold=hold;}
void pgr_gym_remote_status(const std::string &message,int dust,bool feeding){remote_active_until=feeding?clock_ms()+5000:0;event(message,0,dust);}
void pgr_gym_allow_neutral(bool allow){allow_neutral=allow;if(!allow)won_fort.clear();}
void pgr_gym_battle_won(const char *fort_id){won_fort=fort_id?fort_id:"";}
PgrGymDeployNote pgr_gym_last_deploy(){return deploy_note;}
pgr_gym::History *pgr_gym_remote_history(const std::string &player){
 if(player.empty()||pending.phase)return nullptr;
 if(account!=player){account=player;history=History{};inspected.clear();reserved.clear();}
 return &history;
}
