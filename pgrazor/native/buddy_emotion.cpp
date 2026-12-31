#include "game_bindings.h"
#include "scene_cache.h"
#include "buddy_emotion_policy.h"
#include "npc_training.h"
#include "shared_metadata.h"
#include "runtime_bootstrap.h"
#include "runtime_transport.h"
#include "vgp_results.h"
#include <android/log.h>
#include <dlfcn.h>
#include <unistd.h>
#include <time.h>
#include <cstring>
#include <cmath>
#include <map>
#include <algorithm>
#include <vector>
namespace {
using namespace pgr_shared_meta;
using namespace pgr_buddy_ep;
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
bool initialized=false,busy=false,paused=false;uint64_t owner=0,next_poll=0,next_action=0,last_stats=0,last_publish=0;
// A timed-out request (often the game's connection stalling) pauses buddy care for this long only.
constexpr uint64_t kTimeoutResumeMs=60000;uint64_t resume_at=0;
std::string account,config,status;History history;int ep=-1,battle_burst=0;bool excited=false;int64_t prevention=0;
uint64_t clock_ms(clockid_t c=CLOCK_BOOTTIME){timespec t{};clock_gettime(c,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
template<class F>F fn(void *p){require(p,"missing runtime export");return reinterpret_cast<F>(p);}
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
Root managed_string(const std::string &s){return Root(fn<void*(*)(const char*)>(boot.runtime.string_new)(s.c_str()));}
void *method_with_param(void *k,const char *name,uint32_t argc,uint32_t index,const std::string &type){
 auto methods=fn<void*(*)(void*,void**)>(exp("class_get_methods"));auto name_of=fn<const char*(*)(void*)>(exp("method_get_name"));
 auto param=fn<void*(*)(void*,uint32_t)>(exp("method_get_param"));
 void *iter=nullptr;
 for(int i=0;i<4096;++i){
  void *m=methods(k,&iter);if(!m)break;
  if(std::strcmp(name_of(m),name)==0&&fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==argc&&typename_of(param(m,index))==type)return m;
 }
 require(false,name);return nullptr;
}
void *h(unsigned id){return const_cast<void*>(md->opt_handles[id]);}
Root type_object(void *k){return Root(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k)));}
Root scene_container(){
 Root map(pgr_scene_map(h(H_IL_MAP),h(H_IL_FIND_M)));if(!map)return {};
 return Root(invoke(h(H_IL_CONTAINER_M),map.get()));
}
// Never retain a scene service across ticks. Reuse only the container found
// during this synchronous owner-thread evaluation, then release its root.
struct ResolutionScope;
ResolutionScope *resolution_scope=nullptr;
struct ResolutionScope {
 Root container;bool searched=false;ResolutionScope *previous=resolution_scope;
 ResolutionScope(){resolution_scope=this;}
 ~ResolutionScope(){resolution_scope=previous;}
 void *get(){if(!searched){searched=true;container=scene_container();}return container.get();}
};
Root resolve(void *contract){
 Root local;void *container=nullptr;
 if(resolution_scope)container=resolution_scope->get();else{local=scene_container();container=local.get();}
 if(!container)return {};
 Root target=type_object(contract);void *resolve_args[]={target.get()};return Root(invoke(h(H_IL_RESOLVE_M),container,resolve_args));
}
Root resolve(const char *ns,const char *name){return resolve(cls(ns,name));}
int literal(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)==0x8050,name);int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);return n;}
int result_value(void *o){auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),"Result");require(f,"Result");int n=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&n);return n;}
bool success(void *o,bool opening_gift=false){auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),"Result");require(f,"Result");auto k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));int result=result_value(o);return opening_gift?(result==literal(k,"SuccessAddedLootToInventory")||result==literal(k,"SuccessAddedSouvenirToCollections")):result==literal(k,"Success");}
int count(Root &list,int cap){int n=boxed<int>(call(list.get(),"get_Count"),"System.Int32");require(n>=0&&n<=cap,"collection bound");return n;}
Root item(Root &list,int index){void *args[]={&index};return Root(call(list.get(),"get_Item",1,args));}
struct Permission {Settings settings;std::string config,saved;bool valid=false,allowed=false,ready=false;};
Permission permission(){
 Permission p;auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));if(!tr)return p;
 PgrRuntimeTransportSample a{},z{};if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return p;
 char text[257]{};uint32_t len=0;int ready=0;
 if(tr->get_string(9,text,sizeof(text),&len)||!parse(text,len,p.settings))return p;p.config.assign(text,len);
 if(tr->get_string(10,text,sizeof(text),&len)||len>256)return p;p.saved.assign(text,len);
 // itemAccessAllowed includes hostLive: foreground, backend, connection lease
 // and account-switch policy. Neither camera demand nor visibility is needed.
 if(tr->get_bool(16,&ready))return p;
 if(tr->sample(&z)||!z.snapshot_fresh||z.snapshot_seq!=a.snapshot_seq)return p;p.valid=true;p.ready=ready;p.allowed=p.settings.enabled&&ready;return p;
}
void publish(const std::string &message,bool force=false,int feed_retry_seconds=0,int game_feed_seconds=0){
 uint64_t now=clock_ms();if(!force&&message==status&&now-last_publish<5000)return;status=message;last_publish=now;
 auto wall=clock_ms(CLOCK_REALTIME);uint64_t maintenance=history.interaction&&wall>=history.interaction?((wall-history.interaction>=1200000)?0:(1200000-(wall-history.interaction))/1000):0;
 std::string json="{\"message\":\""+message+"\",\"ep\":"+std::to_string(ep)+",\"excited\":"+(excited?"true":"false")+",\"maintenanceSeconds\":"+std::to_string(maintenance);
 if(feed_retry_seconds>0)json+=",\"feedRetrySeconds\":"+std::to_string(feed_retry_seconds);
 if(game_feed_seconds>0)json+=",\"gameFeedSeconds\":"+std::to_string(game_feed_seconds);
 json+=",\"feedRemaining\":"+std::to_string(history.feeding.remaining);
 json+=",\"history\":\""+encode(history)+"\",\"account\":\""+account+"\"}";
 __android_log_print(ANDROID_LOG_INFO,"PGRazorBuddyEP","%s EP=%d excited=%d feedRetrySeconds=%d gameFeedSeconds=%d berriesLeft=%d",message.c_str(),ep,int(excited),feed_retry_seconds,game_feed_seconds,history.feeding.remaining);
 auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));PgrRuntimeTransportString values[]={{"buddy-emotion",13},{json.c_str(),uint32_t(json.size())}};
 if(tr&&tr->emit(19,nullptr,0,values,2))paused=true;
}
struct Pending {Root promise,reflection;int phase=0;uint64_t since=0,buddy=0;int64_t snapshot_started=0;std::string config,account;bool canceled=false;};Pending pending;
void clear(){pending=Pending{};}
void adopt_buddy(const std::string &id,uint64_t buddy,const std::string &saved_text){
 if(id==account&&buddy==history.buddy)return;
 if(pending.phase)pending.canceled=true;
 account=id;history={};history.buddy=buddy;History saved;
 if(saved_text.find(id+"|")==0&&parse_history(saved_text.substr(id.size()+1),saved)&&saved.buddy==buddy)history=saved;
 ep=-1;excited=false;last_stats=0;battle_burst=0;paused=false;next_action=next_poll=0;
}
uint64_t current_buddy(bool *available=nullptr){Root svc=resolve("Niantic.Holoholo.Buddy","IBuddyPokemonService");if(available)*available=bool(svc);if(!svc||!boxed<bool>(call(svc.get(),"get_HasBuddy"),"System.Boolean"))return 0;Root b(call(svc.get(),"get_BuddyPokemon"));if(available)*available=bool(b);return b?field<uint64_t>(b.get(),"BuddyPokemonId","System.UInt64"):0;}
Root stats(){Root s=resolve("Niantic.Holoholo.Buddy","IBuddyStatsService");return s?Root(call(s.get(),"get_BuddyStats")):Root{};}
void observe(Root &s){
 require(s&&klass(s.get())==cls("Holoholo.Rpc","BuddyObservedData"),"buddy data identity");
 ep=field<int>(s.get(),"CurrentEmotionPoints","System.Int32");require(ep>=0&&ep<100000,"buddy EP range");
 Root util=resolve("Niantic.Holoholo.Buddy","IBuddyEmotionLevelUtil");require(bool(util),"buddy mood service");void *args[]={s.get()};
 excited=boxed<bool>(call(util.get(),"IsInYatta",1,args),"System.Boolean");
 Root settings(call(util.get(),"CurrentEmotionSettings",1,args));require(bool(settings),"buddy mood settings");prevention=field<int64_t>(settings.get(),"DecayPreventionDurationMs","System.Int64");
}
float map_seconds(Root &s){void *args[]={s.get()};return boxed<float>(invoke(h(H_BD_M_REMAINING),nullptr,args),"System.Single");}
bool on_map(Root &s){float remaining=map_seconds(s);return std::isfinite(remaining)&&remaining>0;}
int stock(Root &bag,int berry){if(!berry||!bag)return 0;void *args[]={&berry};return boxed<int>(call(bag.get(),"GetItemCount",1,args),"System.Int32");}
int feeding_berry(const Settings &s,int *selected_count=nullptr){
 Root bag;if(s.berry)bag=resolve("Niantic.Holoholo","IItemBag");
 int counts[5]{};for(int i=0;i<5;i++)counts[i]=stock(bag,s.berries[i]);
 int selected=select_berry(s,counts);if(selected_count){*selected_count=0;for(int i=0;i<5;i++)if(s.berries[i]==selected&&selected)*selected_count=counts[i];}return selected;
}
Root gift(Root &s){return Root(field<void*>(s.get(),"BuddyGiftPickedUp","Holoholo.Rpc.BuddyGiftProto"));}
// Treat hearts follow the current mood. Battles retain their daily slot count.
int open_hearts(Root &s,Action action){
 try{
  auto read_ref=[](void *o,const char *name)->Root{
   void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);
   if(!f||(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10))return {};
   void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);
   return Root(v);
  };
  Root today=read_ref(s.get(),"TodayStatsShownHearts");if(!today)return -1;
  Root map=read_ref(today.get(),"BuddyShownHeartsPerCategory");if(!map)return -1;
  int key=literal(cls("Holoholo.Rpc","BuddyActivityCategory"),action==Feed?"BuddyCategoryFeed":"BuddyCategoryBattle");void *args[]={&key};
  if(!boxed<bool>(call(map.get(),"ContainsKey",1,args),"System.Boolean"))return -1;
  Root list(call(map.get(),"get_Item",1,args));if(!list)return -1;
  Root types=read_ref(list.get(),"BuddyShownHeartTypes");if(!types)return -1;
  const int n=count(types,16);int empty=0;int32_t slots[16]{};
  for(int i=0;i<n;++i){
   Root v=item(types,i);require(v&&fn<bool(*)(void*)>(boot.meta.class_is_enum)(klass(v.get())),"heart type enum");
   auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(v.get());require(p,"heart type value");
   memcpy(&slots[i],p,sizeof(slots[i]));if(slots[i]==0)++empty;
  }
  return action==Feed?open_treat_hearts(slots,n,excited):empty;
 }catch(const Failure&){return -1;}
}
FeedReading read_feed(Root &s,float remaining){
 try{
  if(!s||!std::isfinite(remaining))return {};
  void *args[]={s.get()};
  if(boxed<bool>(invoke(h(H_BD_M_COOLDOWN),nullptr,args),"System.Boolean"))return {Appetite::Cooldown};
  if(remaining<=0)return appetite(false,remaining,boxed<float>(invoke(h(H_BD_M_FULLNESS),nullptr,args),"System.Single"),0);
  // PreMapFullnessPercentage is not the active six-bar meter.
  Root gm=resolve("","IGameMasterData");if(!gm)return {};
  bool was_on_map=true;void *meter_args[]={s.get(),gm.get(),&was_on_map};
  void *meter=method(cls("Niantic.Holoholo.Buddy","BuddyObservedDataExt"),"DetermineHungerMeterPercent",3);
  float fill=boxed<float>(invoke(meter,nullptr,meter_args),"System.Single");
  return appetite(false,remaining,fill,open_hearts(s,Feed));
 }catch(const Failure&){return {};}
}
int game_feed_wait(Root &s){
 try{
  if(!h(H_BD_F_FEED_STATS))return 0;
  void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(s.get(),h(H_BD_F_FEED_STATS),&v);
  Root feed(v);if(!feed)return 0;
  auto expiration=field<int64_t>(feed.get(),"FullnessExpirationMs","System.Int64");
  auto now=boxed<int64_t>(invoke(method(cls("Niantic.Holoholo","TimeUtil"),"ServerNowMs",0),nullptr),"System.Int64");
  return game_wait_seconds(expiration,now);
 }catch(const Failure&){return 0;}
}
std::vector<uint64_t> training_party(uint64_t buddy_id){
 Root bag=resolve("Niantic.Holoholo","IPokemonBag");if(!bag)return {};
 Root all(call(bag.get(),"get_AllPokemon"));if(!all)return {};
 const int n=count(all,30000);
 void *pokemon_class=cls("Holoholo.Rpc","PokemonProto");
 Root array(fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(pokemon_class,uintptr_t(n)));if(!array)return {};
 int zero=0;void *copy[]={array.get(),&zero};call(all.get(),"CopyTo",2,copy);
 std::vector<pgr_npc_training::PokemonSlot> slots;
 slots.reserve(size_t(n));
 for(int i=0;i<n;++i){
  void *p=reinterpret_cast<void**>(static_cast<char*>(array.get())+32)[i];
  if(!p||klass(p)!=pokemon_class)continue;
  pgr_npc_training::PokemonSlot slot;
  slot.id=boxed<uint64_t>(call(p,"get_Id"),"System.UInt64");
  slot.species=boxed<int32_t>(call(p,"get_PokemonId"),"System.Int32");
  slot.stamina=boxed<int32_t>(call(p,"get_Stamina"),"System.Int32");
  slot.egg=boxed<bool>(call(p,"get_IsEgg"),"System.Boolean");
  slot.bad=boxed<bool>(call(p,"get_IsBad"),"System.Boolean");
  slot.deployed=boxed<bool>(call(p,"get_IsDeployed"),"System.Boolean");
  if(!slot.deployed){
   try{
    Root sid(call(p,"get_DeployedStationId"));
    if(sid&&fn<int(*)(void*)>(exp("string_length"))(sid.get())>0)slot.deployed=true;
   }catch(const Failure&){}
  }
  slots.push_back(slot);
 }
 return pgr_npc_training::select_party(slots,buddy_id,true);
}
bool action_permission(const Permission &p){
 auto f=permission();if(!f.allowed||f.config!=p.config||current_buddy()!=history.buddy)return false;
 if(pending.phase!=3)return true;
 Root player=resolve("Niantic.Holoholo","IPlayerService");
 return player&&string(call(player.get(),"get_PlayerId"))==pending.account;
}
int photo_status(void *response){
 auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(response),"Status");require(f,"snapshot status");
 int result=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(response,f,&result);return result;
}
bool photo_success(void *response){
 auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(response),"Status");require(f,"snapshot status");
 auto k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));require(fn<bool(*)(void*)>(boot.meta.class_is_enum)(k),"snapshot status enum");
 return photo_status(response)==literal(k,"Success");
}
Root start_photo_session(const Permission &p){
 require(action_permission(p),"snapshot permission changed");
 pending.snapshot_started=boxed<int64_t>(invoke(method(cls("Niantic.Holoholo","TimeUtil"),"ServerNowMs",0),nullptr),"System.Int64");require(pending.snapshot_started>0,"snapshot server clock unavailable");
 Root service=resolve("Niantic.Holoholo.ARPhoto","IARPhotoRpcService");require(bool(service),"snapshot service unavailable");
 int context=literal(cls("Holoholo.Rpc","ArContext"),"SingleplayerBuddy");uint64_t buddy=pending.buddy;void *args[]={&buddy,&context};
 return Root(call(service.get(),"CheckPhotobomb",2,args));
}
Root photo_request(const Permission &p){
 Root service=resolve("Niantic.Holoholo.ARPhoto","IARPhotoRpcService");require(bool(service),"snapshot service unavailable");
 Root rpc(field<void*>(service.get(),PGR_GAME_BUDDY_EMOTION_CPP_EJBD_NAME,"Niantic.Holoholo.Rpc.IRpcHandler"));require(bool(rpc),"snapshot RPC");
 Root req(fn<void*(*)(void*)>(boot.runtime.object_new)(cls("Holoholo.Rpc","CompleteSnapshotSessionProto")));call(req.get(),".ctor");
 put(req.get(),"PhotoPokemonId","System.UInt64",history.buddy);put(req.get(),"NumPhotosTaken","System.Int32",1);put(req.get(),"SnapshotSessionStartTime","System.Int64",pending.snapshot_started);
 void *open=method(klass(rpc.get()),"SendRpc",5);require(fn<bool(*)(void*)>(boot.meta.method_is_generic)(open),"generic snapshot RPC");
 Root reflected(fn<void*(*)(void*,void*)>(exp("method_get_object"))(open,klass(rpc.get())));Root types(fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(cls("System","Type"),2));
 void *ks[]={klass(req.get()),cls("Holoholo.Rpc","CompleteSnapshotSessionOutProto")};
 for(int i=0;i<2;i++){Root t=type_object(ks[i]);void **slot=reinterpret_cast<void**>(static_cast<char*>(types.get())+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types.get(),slot,t.get());}
 void *args[]={types.get()};pending.reflection=Root(call(reflected.get(),"MakeGenericMethod",1,args));void *closed=fn<void*(*)(void*)>(exp("method_get_from_reflection"))(pending.reflection.get());
 require(closed&&fn<bool(*)(void*)>(boot.meta.method_is_inflated)(closed),"closed snapshot RPC");require(action_permission(p),"permission changed");
 int id=literal(cls("Holoholo.Rpc","Method"),"CompleteSnapshotSession"),zero=0,timeout=10000;void *send[]={&id,req.get(),&zero,&timeout,&zero};return Root(invoke(closed,rpc.get(),send));
}
std::string item_name(int32_t item_id){
 if(md){
  for(uint32_t i=0;i<md->item_name_count&&i<kItemNameMax;++i){
   if(md->item_names[i].value==item_id&&md->item_names[i].name[0]!='\0')
    return pgr_npc_training::friendly_item_name(md->item_names[i].name);
  }
 }
 return "Item #"+std::to_string(item_id);
}
std::string loot_summary(void *response){
 if(!response)return {};
 std::vector<pgr_npc_training::RewardEntry> entries;
 try{
  auto read_ref=[](void *o,const char *name)->Root{
   void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);
   if(!f||(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10))return {};
   void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);
   return Root(v);
  };
  Root loot=read_ref(response,"Rewards");if(!loot)return {};
  Root items=read_ref(loot.get(),"LootItem");if(!items)return {};
  const int n=count(items,32);
  for(int i=0;i<n;++i){
   Root it=item(items,i);if(!it)continue;
   try{
    const int32_t qty=field<int32_t>(it.get(),"Count","System.Int32");
    if(qty<=0)continue;
    if(boxed<bool>(call(it.get(),"get_HasStardust"),"System.Boolean"))entries.push_back({"Stardust",qty});
    else if(boxed<bool>(call(it.get(),"get_HasItem"),"System.Boolean"))entries.push_back({item_name(boxed<int32_t>(call(it.get(),"get_Item"),"Holoholo.Rpc.Item")),qty});
    else if(boxed<bool>(call(it.get(),"get_HasExperience"),"System.Boolean"))entries.push_back({"XP",qty});
    else if(boxed<bool>(call(it.get(),"get_HasPokecoin"),"System.Boolean"))entries.push_back({"Pokecoins",qty});
   }catch(const Failure&){}
  }
 }catch(const Failure&){}
 return pgr_npc_training::format_rewards(entries);
}
Root battle_request(const Permission &p,const std::vector<uint64_t> &party){
 require(party.size()==pgr_npc_training::kPartySize,"battle party size");
 Root service=resolve("Niantic.Holoholo.ARPhoto","IARPhotoRpcService");require(bool(service),"battle RPC service unavailable");
 Root rpc(field<void*>(service.get(),PGR_GAME_BUDDY_EMOTION_CPP_EJBD_NAME,"Niantic.Holoholo.Rpc.IRpcHandler"));require(bool(rpc),"battle RPC handler");
 Root req(fn<void*(*)(void*)>(boot.runtime.object_new)(cls("Holoholo.Rpc","GetNpcCombatRewardsProto")));call(req.get(),".ctor");
 Root trainer=managed_string(pgr_npc_training::kDefaultTrainerTemplate);
 putref(req.get(),"CombatNpcTrainerTemplateId","System.String",trainer.get());
 put(req.get(),"FinishState","Holoholo.Rpc.CombatPlayerFinishState",literal(cls("Holoholo.Rpc","CombatPlayerFinishState"),"Winner"));
 void *ids_f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(req.get()),"AttackingPokemonId");
 require(ids_f&&!(fn<int(*)(void*)>(boot.meta.field_get_flags)(ids_f)&0x10)&&typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(ids_f)).find("Niantic.Protobuf.Collections.RepeatedField")==0,"AttackingPokemonId");
 void *ids_raw=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(req.get(),ids_f,&ids_raw);
 Root ids(ids_raw);require(bool(ids),"battle party list");
 void *add=method_with_param(klass(ids.get()),"Add",1,0,"System.UInt64");
 for(uint64_t pid:party){uint64_t id=pid;void *a[]={&id};invoke(add,ids.get(),a);}
 void *open=method(klass(rpc.get()),"SendRpc",5);require(fn<bool(*)(void*)>(boot.meta.method_is_generic)(open),"generic battle RPC");
 Root reflected(fn<void*(*)(void*,void*)>(exp("method_get_object"))(open,klass(rpc.get())));Root types(fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(cls("System","Type"),2));
 void *ks[]={klass(req.get()),cls("Holoholo.Rpc","GetNpcCombatRewardsOutProto")};
 for(int i=0;i<2;i++){Root t=type_object(ks[i]);void **slot=reinterpret_cast<void**>(static_cast<char*>(types.get())+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types.get(),slot,t.get());}
 void *args[]={types.get()};pending.reflection=Root(call(reflected.get(),"MakeGenericMethod",1,args));void *closed=fn<void*(*)(void*)>(exp("method_get_from_reflection"))(pending.reflection.get());
 require(closed&&fn<bool(*)(void*)>(boot.meta.method_is_inflated)(closed),"closed battle RPC");require(action_permission(p),"permission changed");
 int id=literal(cls("Holoholo.Rpc","Method"),"GetNpcCombatRewards"),zero=0,timeout=10000;void *send[]={&id,req.get(),&zero,&timeout,&zero};return Root(invoke(closed,rpc.get(),send));
}
const char *labels[]={"Snapshot","Pet","Feed","Gift","Battle"};
void begin(int phase,const Permission &p){
 require(action_permission(p),"buddy permission changed");pending.phase=phase;pending.since=clock_ms();pending.buddy=history.buddy;pending.account=account;pending.config=p.config;
 Root rpc=resolve("Niantic.Holoholo.Buddy","IBuddyRpcService");require(bool(rpc),"buddy RPC service");
 if(phase==5){pending.promise=Root(call(rpc.get(),"RequestBuddyStats"));last_stats=clock_ms();}
 else{
  int berry=0;std::vector<uint64_t> party;
  Action action=phase==7?Battle:Action(phase-1);
  if(action==Feed){
   Root s=stats();int count=0;berry=feeding_berry(p.settings,&count);
   if(s)observe(s); // Recheck excitement on the same stats used for the final heart check.
   const auto reading=s?read_feed(s,map_seconds(s)):FeedReading{};
   const auto feed=check_feed(p.settings,history,reading,clock_ms(CLOCK_REALTIME),count);
   if(!berry||!feed.budget){clear();last_stats=0;return;}
   __android_log_print(ANDROID_LOG_INFO,"PGRazorBuddyEP","Feed eligible excited=%d fillPermille=%d openTreatHearts=%d",int(excited),reading.fill,reading.open);
   reserve_feed(history,reading,feed.budget);
  }
  if(action==Gift){Root s=stats();require(s&&on_map(s)&&gift(s),"buddy gift changed");}
  if(action==Battle){Root s=stats();require(s&&on_map(s),"buddy not on map");party=training_party(history.buddy);require(party.size()==pgr_npc_training::kPartySize,"battle party unavailable");}
  mark_attempt(history,action,clock_ms(CLOCK_REALTIME));publish(std::string("Requesting ")+labels[action],true);
  require(!paused&&action_permission(p),"permission changed before interaction");
  if(action==Snapshot){pending.phase=6;pending.promise=start_photo_session(p);}
  else if(action==Pet)pending.promise=Root(call(rpc.get(),"Pet"));
  else if(action==Gift)pending.promise=Root(call(rpc.get(),"OpenGift"));
  else if(action==Battle)pending.promise=battle_request(p,party);
  else {int one=1;void *args[]={&berry,&one};__android_log_print(ANDROID_LOG_INFO,"PGRazorBuddyEP","Feeding selected berry %d",berry);pending.promise=Root(call(rpc.get(),"Feed",2,args));}
 }
 require(bool(pending.promise),"buddy request outcome unknown");
}
void discard_pending(bool uncertain){
 // An old reply must never modify a newly adopted buddy's history.
 if(pending.account==account&&pending.buddy==history.buddy&&pending.phase==3){
  last_stats=0;
  if(!uncertain)history.feeding={};
 }
 clear();battle_burst=0;
}
void poll(const Permission &p){
 if(!p.allowed||p.config!=pending.config||account!=pending.account||history.buddy!=pending.buddy)pending.canceled=true;
 uint64_t now=clock_ms();if(now-pending.since>15000){bool canceled=pending.canceled;paused=!canceled;if(paused)resume_at=now+kTimeoutResumeMs;discard_pending(true);publish(canceled?"Canceled request expired":"Request timed out. Retrying in 1 min.",true);return;}
 auto api=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));require(api,"promise reader");PgrVgpResultsResult out{};int rc=api->poll(pending.promise.get(),1,owner,&out);if(!rc)return;
 if(rc!=PGR_VR_DONE){bool canceled=pending.canceled;discard_pending(false);paused=!canceled;publish(canceled?"Request canceled":"Request rejected. Toggle off and on.",true);return;}
 Root response;response.h=out.value_handle;if(pending.canceled){discard_pending(true);next_action=now+5000;return;}
 if(pending.phase==6){
  require(response&&klass(response.get())==cls("Holoholo.Rpc","CheckPhotobombOutProto"),"snapshot session response identity");
  if(!photo_success(response.get())){int result=photo_status(response.get());clear();paused=true;publish("Paused: snapshot session declined ("+std::to_string(result)+"); toggle off to resume",true);return;}
  require(action_permission(p),"snapshot permission changed before completion");
  pending.promise.reset();pending.phase=1;pending.since=now;pending.promise=photo_request(p);require(bool(pending.promise),"snapshot completion outcome unknown");
  publish("Finishing snapshot",true);return;
 }
 int phase=pending.phase;const char *name=phase==1?"CompleteSnapshotSessionOutProto":phase==2?"BuddyPettingOutProto":phase==3?"BuddyFeedingOutProto":phase==4?"OpenBuddyGiftOutProto":phase==7?"GetNpcCombatRewardsOutProto":"BuddyStatsOutProto";
 require(response&&klass(response.get())==cls("Holoholo.Rpc",name),"buddy response identity");
 bool ok=false;int result=0;
 if(phase==1){result=photo_status(response.get());ok=photo_success(response.get());}
 else {ok=success(response.get(),phase==4);result=result_value(response.get());}
 clear();next_action=now+2500;
 if(!ok){if(phase==3)history.feeding={};battle_burst=0;paused=phase!=4&&phase!=7;publish(phase==4?"Gift declined ("+std::to_string(result)+"); continuing buddy care":phase==7?"Battle declined ("+std::to_string(result)+"); continuing buddy care":"Paused: buddy action declined ("+std::to_string(result)+"); toggle off to resume",true);return;}
 if(phase!=1&&phase!=7){Root observed(field<void*>(response.get(),"ObservedData","Holoholo.Rpc.BuddyObservedData"));observe(observed);last_stats=now;}
 if(phase==7){
  if(battle_burst>0)--battle_burst;
  const std::string loot=loot_summary(response.get());
  last_stats=0;
  publish(loot.empty()?"Battle request accepted":"Battle request accepted ("+loot+")",true);
 }else if(phase<5){mark_success(history,clock_ms(CLOCK_REALTIME));publish(phase==1?"Snapshot accepted":std::string(labels[phase-1])+" accepted",true);if(phase==1||phase==3)last_stats=0;}
 else publish("Buddy stats refreshed",true);
}
void validate(){
 field_info(cls("Holoholo.Rpc","BuddyObservedData"),"CurrentEmotionPoints","System.Int32");
 for(const char *n:{"Pet","RequestBuddyStats","OpenGift"})method(cls("Niantic.Holoholo.Buddy","BuddyRpcService"),n,0);
 method(cls("Niantic.Holoholo.Buddy","BuddyRpcService"),"Feed",2);
 field_info(cls("Holoholo.Rpc","CompleteSnapshotSessionProto"),"PhotoPokemonId","System.UInt64");field_info(cls("Holoholo.Rpc","CompleteSnapshotSessionProto"),"NumPhotosTaken","System.Int32");field_info(cls("Holoholo.Rpc","CompleteSnapshotSessionProto"),"SnapshotSessionStartTime","System.Int64");
 literal(cls("Holoholo.Rpc","Method"),"CompleteSnapshotSession");
 literal(cls("Holoholo.Rpc","ArContext"),"SingleplayerBuddy");
 method(cls("Niantic.Holoholo","TimeUtil"),"ServerNowMs",0);
 method(cls("Niantic.Holoholo.ARPhoto","ARPhotoRpcService"),"CheckPhotobomb",2);
 publish("Buddy interfaces validated",true);
}
}
void pgr_buddy_emotion_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid())||(owner&&tid!=owner))return;struct Guard{Guard(){busy=true;}~Guard(){busy=false;}} guard;
 ResolutionScope resolution;
 try{
  auto p=permission();
  if(p.valid&&!p.settings.enabled){
   paused=false;resume_at=0;history.feeding={};battle_burst=0;
  }
  if(paused&&resume_at&&clock_ms()>=resume_at){paused=false;resume_at=0;publish("Resuming buddy care",true);}
  // Permission loss must drain/cancel in-flight work immediately, even while
  // idle evaluation is throttled. Do not discover services while not live.
  if(!p.allowed){
   next_poll=0;
   if(pending.phase){poll(p);return;}
   if(paused)return; // Preserve the unresolved-result reason until explicitly reset.
   publish(!p.valid?"Waiting for runtime settings":!p.settings.enabled?"Off":"Waiting for game");return;
  }
  const uint64_t now=clock_ms();
  if(!pending.phase&&now<next_poll)return;
  if(!pending.phase)next_poll=now+1000;
  if(!initialized){if(!p.allowed)return;auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"runtime bootstrap");md=metadata;require(md,"metadata");owner=tid;validate();initialized=true;}
  if(p.valid&&p.settings.enabled){Root player=resolve("Niantic.Holoholo","IPlayerService");if(!player){if(pending.phase){p.allowed=false;poll(p);}else publish("Waiting for buddy services");return;}std::string id=string(call(player.get(),"get_PlayerId"));if(id.empty()){if(pending.phase){p.allowed=false;poll(p);}else publish("Waiting for account identity");return;}bool buddy_available=false;uint64_t buddy=current_buddy(&buddy_available);
   if(!buddy_available){if(pending.phase){p.allowed=false;poll(p);}else publish("Waiting for buddy services");return;}
   adopt_buddy(id,buddy,p.saved);}
  if(pending.phase){poll(p);return;}if(paused)return;
  next_poll=now+1000;
  if(!history.buddy){publish("Choose a buddy first");return;}
  if(now<next_action)return;
  if(!last_stats||now-last_stats>=60000){begin(5,p);return;}
  Root s=stats();if(!s){publish("Waiting for buddy data");return;}observe(s);
  int count=0,selected=feeding_berry(p.settings,&count);
  const uint64_t wall=clock_ms(CLOCK_REALTIME);
  const float remaining=map_seconds(s);
  const bool buddy_on_map=std::isfinite(remaining)&&remaining>0;
  const auto reading=selected||history.feeding.remaining?read_feed(s,remaining):FeedReading{};
  const auto feed=check_feed(p.settings,history,reading,wall,count);
  bool can_battle=false;
  if(p.settings.battle&&buddy_on_map&&(battle_burst>0||detail::due(wall,history.action[Battle],kActionCooldownMs)))
   can_battle=training_party(history.buddy).size()==pgr_npc_training::kPartySize;
  Action action=choose(p.settings,history,wall,feed.budget>0,count,buddy_on_map&&bool(gift(s)),can_battle);
  if(feed.budget>0&&feed.budget<kFeedLimit)action=Feed;
  else if(battle_burst>0){
   const int open=open_hearts(s,Battle);
   if(resume_battle_burst(p.settings,battle_burst,can_battle,open!=0))action=Battle;
  }
  if(action==None){
   std::string message=feed.reason?feed.reason:"Waiting for next interaction";
   if(p.settings.berry&&!selected)message+=" ("+std::to_string(p.settings.reserve)+" each)";
   int game_wait=selected&&reading.state==Appetite::Cooldown?game_feed_wait(s):0;
   publish(message,false,feed.retry_seconds,game_wait);return;
  }
  if(action==Battle&&!battle_burst)battle_burst=battle_burst_count(open_hearts(s,Battle),history.action[Battle]==0);
  begin(action==Battle?7:int(action)+1,p);
 }catch(const Failure &e){paused=true;discard_pending(true);publish(std::string("Paused: ")+e.where,true);}catch(...){paused=true;discard_pending(true);publish("Paused: buddy engine failure",true);}
}
void pgr_buddy_emotion_stop(uint64_t tid){if(initialized&&tid==owner&&tid==uint64_t(gettid())){if(pending.phase)pending.canceled=true;paused=true;}}
