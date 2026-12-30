#include "smart_battle.h"
#include "dailies.h"
#include "scene_cache.h"
#include "dailies_policy.h"
#include "npc_training.h"
#include "game_bindings.h"
#include "shared_metadata.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include <android/log.h>
#include <dlfcn.h>
#include <unistd.h>
#include <time.h>
#include <cstring>
#include <cmath>
#include <atomic>
#include <map>
#include <string>
#include <vector>

// EZ Button Dailies. Java runs the list and sends one step at a time; this controller does that step
// through the game's own services and reports back:
//   BOX    IIapService: buys only an item that is free in every currency, has no store (real money)
//          listing and still has a daily purchase left (dailies_policy.h free_claimable). Coins are
//          compared before and after.
//   BUDDY  IBuddyRpcService Pet / Feed and the snapshot session (CheckPhotobomb, then
//          CompleteSnapshotSession), each only while today's hearts for it are open
//          (BuddyObservedData.TodayStatsShownHearts). A photobomb offered by CheckPhotobomb is
//          confirmed so the Smeargle appears on the map. With CYCLE, the current buddy goes first, then
//          each Pokemon with the command's tag in turn (BuddyPokemonService.SetBuddyPokemon: the swap
//          itself, without the swap screen and its cutscene), and the first buddy comes back at the end.
//   MEGA   Cycle free, rested Megas once each, longest rested first. Each success replaces the previous Mega.
//   RAID   IRaidRpcService.AwardFreeRaidTicket for the nearest gym with a raid, as the raid screen does
//          when opened; skipped while the bag already holds a free Raid Pass.
//   STAMP  IQuestService.CompleteQuest for one completed field research task, only while today's stamp
//          is still open; other completed tasks stay banked.
//   INCENSE IPlayerBuffService.ActivateBuffItem(IncenseDailyAdventure), as using it from the bag does
//          (no prompt), only while IDailyIncenseService.IsUsable. Done once ActiveIncense reads it; the
//          message ends with the incense's minutes for Java's walk ("... · 15 min").
// Everything is resolved by name with reflection; no hooks and no UI presses.
namespace {
using namespace pgr_shared_meta;
using namespace pgr_dailies;

struct Failure {std::string where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(void *p){require(p!=nullptr,"missing runtime export");return reinterpret_cast<F>(p);}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
uint64_t owner=0,finished_token=0;bool busy=false;
uint64_t clock_ms(clockid_t c=CLOCK_BOOTTIME){timespec t{};clock_gettime(c,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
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
std::string class_name(void *o){return fn<const char*(*)(void*)>(exp("class_get_name"))(klass(o));}
void *find_field(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);return f;}
void *field_class(void *f){void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));require(k,"field class");return k;}
template<class T>T field(void *o,const char *name){T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,find_field(klass(o),name),&v);return v;}
template<class T>void put(void *o,const char *name,T value){fn<void(*)(void*,void*,void*)>(boot.runtime.field_set_value)(o,find_field(klass(o),name),&value);}
void putref(void *o,const char *name,void *value){fn<void(*)(void*,void*,void*)>(exp("field_set_value_object"))(o,find_field(klass(o),name),value);}
std::string type_name_of(void *type){char *p=fn<char*(*)(void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
void *method_with_param(void *k,const char *name,uint32_t argc,uint32_t index,const std::string &type){
 auto methods=fn<void*(*)(void*,void**)>(exp("class_get_methods"));auto name_of=fn<const char*(*)(void*)>(exp("method_get_name"));
 auto param=fn<void*(*)(void*,uint32_t)>(exp("method_get_param"));
 void *iter=nullptr;
 for(int i=0;i<4096;++i){
  void *m=methods(k,&iter);if(!m)break;
  if(std::strcmp(name_of(m),name)==0&&fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==argc&&type_name_of(param(m,index))==type)return m;
 }
 require(false,name);return nullptr;
}
void *method(void *k,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);return m;}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(klass(o),name,n),o,args);}
template<class T>T unbox(void *o){require(o,"boxed value");T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");std::memcpy(&v,p,sizeof(v));return v;}
template<class T>T get(void *o,const char *getter){return unbox<T>(call(o,getter));}
// A managed string as UTF-8.
std::string text(void *s){
 if(!s)return {};const int n=fn<int(*)(void*)>(exp("string_length"))(s);if(n<=0||n>256)return {};
 const uint16_t *p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(s);std::string out;
 for(int i=0;i<n;++i){
  uint32_t c=p[i];
  if(c>=0xD800&&c<0xDC00&&i+1<n&&p[i+1]>=0xDC00&&p[i+1]<0xE000){c=0x10000+((c-0xD800)<<10)+(p[i+1]-0xDC00);++i;}
  else if(c>=0xD800&&c<0xE000)c='?';
  if(c<0x80)out+=char(c);
  else if(c<0x800){out+=char(0xC0|(c>>6));out+=char(0x80|(c&0x3F));}
  else if(c<0x10000){out+=char(0xE0|(c>>12));out+=char(0x80|((c>>6)&0x3F));out+=char(0x80|(c&0x3F));}
  else{out+=char(0xF0|(c>>18));out+=char(0x80|((c>>12)&0x3F));out+=char(0x80|((c>>6)&0x3F));out+=char(0x80|(c&0x3F));}
 }
 return out;
}
Root managed_string(const std::string &s){return Root(fn<void*(*)(const char*)>(boot.runtime.string_new)(s.c_str()));}
void *h(unsigned id){return const_cast<void*>(md->opt_handles[id]);}
Root type_object(void *k){return Root(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k)));}
Root resolve(void *contract){
 Root map(pgr_scene_map(h(H_IL_MAP),h(H_IL_FIND_M)));if(!map)return {};
 Root container(invoke(h(H_IL_CONTAINER_M),map.get()));if(!container)return {};
 Root target=type_object(contract);void *resolve_args[]={target.get()};return Root(invoke(h(H_IL_RESOLVE_M),container.get(),resolve_args));
}
Root resolve(const char *ns,const char *name){return resolve(cls(ns,name));}
int literal(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)==0x8050,name);int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);return n;}
// The name of an enum value, for messages ("Success", "ErrorDailyTicketAlreadyAwarded").
std::string literal_name(void *k,int value){
 void *iter=nullptr;
 while(auto f=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(k,&iter)){
  if((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)!=0x8050)continue;
  int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);
  if(n==value)return fn<const char*(*)(void*)>(exp("field_get_name"))(f);
 }
 return "value "+std::to_string(value);
}
// An enum field of a response: its value and literal name.
int enum_field(void *o,const char *name,std::string *label=nullptr){
 void *f=find_field(klass(o),name);int v=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);
 if(label)*label=literal_name(field_class(f),v);return v;
}
size_t array_length(void *a){return a?fn<size_t(*)(void*)>(exp("array_length"))(a):0;}
void *element(void *a,size_t i){return reinterpret_cast<void**>(static_cast<char*>(a)+32)[i];}
int list_count(void *list){return get<int32_t>(list,"get_Count");}
Root list_item(void *list,int i){void *args[]={&i};return Root(call(list,"get_Item",1,args));}
int64_t server_now(){return unbox<int64_t>(invoke(method(cls("Niantic.Holoholo","TimeUtil"),"ServerNowMs",0),nullptr));}
// Promise state read by name: 0 waiting, 1 failed, 2 done. ref: a reference result; number: a
// value-type result (an enum such as PurchaseResult).
int promise_state(void *p,Root *ref,int32_t *number){
 void *k=klass(p);
 void *fc=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,"completeCalled");
 void *fe=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,"errorCalled");
 require(fc&&fe,"promise shape");
 bool done=false,error=false;
 fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(p,fc,&done);fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(p,fe,&error);
 if(error)return 1;if(!done)return 0;
 void *fv=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,"completedValue");
 if(!fv)return 2;
 void *vk=field_class(fv);
 if(fn<bool(*)(void*)>(boot.meta.class_is_valuetype)(vk)){int64_t raw=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(p,fv,&raw);if(number)*number=int32_t(raw);}
 else{void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(p,fv,&v);if(ref)*ref=Root(v);if(!v)return 1;}
 return 2;
}

struct Permission {Command command;bool valid=false,allowed=false;};
Permission permission(){
 Permission p;auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));if(!tr)return p;
 PgrRuntimeTransportSample a{},z{};if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return p;
 char s[256]{};uint32_t n=0;int ready=0;
 if(tr->get_string(12,s,sizeof(s),&n)||n>=sizeof(s)||!parse(s,n,p.command))return p;
 tr->get_bool(12,&ready);
 if(tr->sample(&z)||!z.snapshot_fresh||z.fault||a.snapshot_seq!=z.snapshot_seq)return p;
 p.valid=true;p.allowed=ready==1;return p;
}

// A kept result of a Unity scene search (see found_list).
struct Found {Root list;uint64_t ms=0;};
enum Wait {NONE,BUY,STATS,PET,FEED,CHECK_PHOTO,SNAPSHOT,PHOTOBOMB,BUDDY_BATTLE,SWAP,MEGA_EVOLVE,RAID_PASS,QUEST,LEADER_FAST_WAIT};
struct Session {
 Command command;bool active=false,canceled=false;std::string account;
 Root player,promise,reflection;Wait wait=NONE;uint64_t since=0,started=0,next=0,invalid_ms=0;
 // BOX
 std::vector<std::string> bought;int box_tries=0,coins=-1;std::string box_title;
 // Keep the destination paired with the actual pass request until its reply.
 double raid_lat=0,raid_lon=0;
 // BUDDY
 uint64_t buddy=0;bool stats_fresh=false,final_stats=false,petted=false,snapped=false,feed_noted=false,battle_noted=false;int fed=0,battled=0,feed_hearts_before=-1;
 int64_t snapshot_started=0;uint64_t photobomb=0;std::vector<std::string> notes;
 // BUDDY cycle: the tagged Pokemon still to visit, the swap under way, and what each buddy got.
 bool cycle_listed=false,returning=false;std::vector<uint64_t> cycle_ids;std::vector<std::string> cycle_names;size_t cycle_next=0;
 uint64_t original=0,swap_target=0,swap_since=0;std::string original_name,swap_name,round_name;int swaps=0,swap_failures=0,visited=0;
 std::vector<std::string> open_after,cycle_notes;
 uint64_t tidy_until=0,closed_ms=0;void *closed_gui=nullptr;  // tidy: level-up screens closed after the last swap
 // MEGA
 MegaBatch mega;std::string mega_name,replaced,last_mega,last_refusal;bool mega_scanned=false;
 // STAMP
 std::string quest_template;
 // INCENSE
 bool incense_sent=false;uint64_t incense_ms=0;
 // LEADER
 int lstage=0,hub_tries=0,submits=0,taps=0,charged=0;uint64_t lstage_ms=0,last_tap=0,fast_ms=0,charge_ms=0,status_ms=0,league_ms=0,flow_ms=0,flow_cost=0,flow_polls=0;bool stuck_logged=false,charge_check=false;
 Found found_gui,found_resolve,found_shield,found_displays;bool searched=false;
 Root charge_display;void *shield_modal_seen=nullptr;int shields=0;std::string leader,league,last_league,seen;std::vector<std::string> tried_leagues;
};
Session session;

std::string quote(const std::string &s){std::string out="\"";for(unsigned char c:s){if(c=='"'||c=='\\')out+='\\';if(c>=32)out+=char(c);}return out+'"';}
void emit(const std::string &json){
 __android_log_print(ANDROID_LOG_INFO,"PGRazor","[ez-dailies] %s",json.c_str());
 auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));if(!tr)return;
 PgrRuntimeTransportString strings[]={{"ez-dailies",10},{json.c_str(),uint32_t(json.size())}};
 if(tr->emit(19,nullptr,0,strings,2))session.canceled=true;
}
std::string head(const char *phase){return "{\"token\":"+quote(std::to_string(session.command.token))+",\"step\":"+std::to_string(session.command.step)+",\"phase\":"+quote(phase);}
void status(const char *phase,const std::string &message){emit(head(phase)+",\"message\":"+quote(message)+"}");}
// Diagnostics only go to the log.
void diag(const std::string &detail){emit(head("info")+",\"detail\":"+quote(detail)+"}");}
std::atomic<bool> training_battle{false};  // read from other threads by pgr_dailies_training_battle
void finish(const char *phase,const std::string &message,const std::string &fields={}){
 emit(head(phase)+",\"message\":"+quote(message)+fields+"}");
 finished_token=session.command.token;session=Session{};training_battle.store(false,std::memory_order_release);
}
void check_permission(){
 auto p=permission();if(!p.valid)p=permission();
 require(p.valid&&p.allowed&&p.command.token==session.command.token&&p.command.step==session.command.step&&!session.canceled,"Stopped before the request");
 require(text(call(session.player.get(),"get_PlayerId"))==session.account,"Account changed; stopped");
}
void submit(Wait wait,Root promise){require(bool(promise),"The game did not take the request");session.promise=std::move(promise);session.wait=wait;session.since=clock_ms();}

// ---- BOX -------------------------------------------------------------------------------------------
int iap_coins(void *iap){return get<int32_t>(iap,"get_Coins");}
ShopItem shop_item(void *item){
 ShopItem s;
 Root data(call(item,"get_OriginalData"));require(bool(data),"Shop item data");
 s.vendor=get<bool>(item,"get_IsVendorItem")||call(data.get(),"get_VendorInfo")!=nullptr;
 s.can_buy=get<bool>(item,"get_CanBePurchased");s.expired=get<bool>(item,"get_HasExpired");
 s.web_sku=get<bool>(item,"get_HasWebSku");s.gift=get<bool>(item,"get_IsGift");
 {const std::string category=literal_name(cls("Holoholo.Rpc","HoloIapItemCategory"),get<int32_t>(item,"get_Category"));
  s.box=category=="IapCategoryFree"||category=="IapCategoryBundle"||category=="IapCategoryItems";
  if(get<int32_t>(item,"get_CoinCost")==0)s.category=category;}
 s.coin_cost=get<int32_t>(item,"get_CoinCost");s.limit=get<int32_t>(item,"get_PurchaseLimit");s.purchased=get<int32_t>(item,"get_PurchaseCount");
 // Every listed virtual currency price, unknown currencies included: the dictionary's own Values copied
 // into an int[] (enumerating a struct enumerator through reflection does not advance).
 if(void *prices=call(data.get(),"get_VirtualCurrencyPrice")){
  Root dict(prices);const int count=get<int32_t>(dict.get(),"get_Count");require(count>=0&&count<=16,"price count");
  if(count>0){
   Root values(call(dict.get(),"get_Values"));require(bool(values),"price values");
   Root array(fn<void*(*)(void*,uintptr_t)>(exp("array_new"))(cls("System","Int32"),uintptr_t(count)));require(bool(array),"price copy");
   int zero=0;void *args[]={array.get(),&zero};call(values.get(),"CopyTo",2,args);
   for(int i=0;i<count;++i){int32_t v=0;std::memcpy(&v,static_cast<char*>(array.get())+32+size_t(i)*4,sizeof(v));s.prices.push_back(v);}
  }
 }
 return s;
}
void box_step(){
 Root iap=resolve("Niantic.Holoholo.Storefront","IIapService");require(bool(iap),"Shop service unavailable");
 if(!get<bool>(iap.get(),"get_HasLoadedCatalog")){
  if(clock_ms()-session.started>20000){finish("skipped","The Shop has not loaded; open it once, then try again");return;}
  session.next=clock_ms()+1000;return;
 }
 Root items(call(iap.get(),"get_IapItems"));require(bool(items),"Shop items unavailable");
 const int n=list_count(items.get());require(n>=0&&n<=2000,"Shop item count");
 int claimed=0,unreadable=0;Root pick;std::string title;std::string catalog;
 for(int i=0;i<n;++i){
  Root item=list_item(items.get(),i);if(!item)continue;
  ShopItem s;try{s=shop_item(item.get());}catch(const Failure &e){++unreadable;if(unreadable==1)diag("shop item unreadable: "+e.where);continue;}
  const std::string sku=text(call(item.get(),"get_Sku")),name=text(call(item.get(),"get_Title"));
  if(s.coin_cost==0&&catalog.size()<1500){
   std::string prices;for(int v:s.prices)prices+=(prices.empty()?"":"+")+std::to_string(v);
   catalog+=sku+"="+std::to_string(s.coin_cost)+(s.vendor?"v":"")+(s.can_buy?"":"x")+"["+prices+"]"+std::to_string(s.purchased)+"/"+std::to_string(s.limit)+(s.category.empty()?"":" "+s.category)+(name.empty()?"":"'"+name+"'")+" ";
  }
  bool done_before=false;for(auto &b:session.bought)done_before=done_before||b==sku;
  if(free_claimed(s)||done_before){++claimed;continue;}
  if(!pick&&free_claimable(s)){pick=std::move(item);title=name.empty()?sku:name;}
 }
 if(session.box_tries==0)diag("shop "+std::to_string(n)+" items, "+std::to_string(unreadable)+" unreadable (free ones: sku=coins v:store x:not buyable [prices] bought/limit category): "+catalog);
 if(!pick){
  if(!session.bought.empty())finish("done","Claimed "+session.box_title);
  else if(claimed)finish("done","Already claimed today");
  else finish("skipped","No free box in the Shop: already claimed today, or none offered");
  return;
 }
 require(session.box_tries<3,"Free box not confirmed after 3 tries");
 ++session.box_tries;check_permission();
 session.coins=iap_coins(iap.get());session.box_title=title;
 session.bought.push_back(text(call(pick.get(),"get_Sku")));
 diag("buying free item '"+title+"', coins "+std::to_string(session.coins));
 void *args[]={pick.get()};submit(BUY,Root(call(iap.get(),"Buy",1,args)));
 status("running","Claiming "+title);
}
void box_result(int state,int32_t result){
 Root iap=resolve("Niantic.Holoholo.Storefront","IIapService");require(bool(iap),"Shop service unavailable");
 const int coins=iap_coins(iap.get());
 if(session.coins>=0&&coins<session.coins){finish("error","Coins went down from "+std::to_string(session.coins)+" to "+std::to_string(coins)+"; stopped");return;}
 const std::string name=state==2?literal_name(cls("Niantic.Platform.InAppPurchases","PurchaseResult"),result):"no answer";
 diag("free item result "+name);
 if(state!=2||name!="Success"){finish("error","The Shop refused the free box: "+name);return;}
 session.next=clock_ms()+1500;  // the catalog refreshes its purchase counts
}

// ---- BUDDY -----------------------------------------------------------------------------------------
std::string species_name(int species);  // MEGA, below
Root screen(void *k,bool opening_too);  // LEADER, below
void add_once(std::vector<std::string> &list,const std::string &s){for(auto &x:list)if(x==s)return;list.push_back(s);}
// The game's "now Good Buddies" screen for a buddy that levelled up: closed with its own back button so the
// cycle goes on behind the scenes; what it said goes into the result instead.
void close_level_ups(){
 Root gui=screen(cls("Niantic.Holoholo.Notifications","BuddyLevelUpGuiController"),false);
 if(!gui||(gui.get()==session.closed_gui&&clock_ms()-session.closed_ms<2000))return;
 std::string said;
 try{Root label(field<void*>(gui.get(),"buddyCelebrationText"));if(label)said=text(call(label.get(),"get_text"));}catch(const Failure&){}
 if(get<bool>(gui.get(),"get_IsBackButtonAssigned"))call(gui.get(),"TriggerBackButtonResponse");else call(gui.get(),"Dismiss");
 session.closed_gui=gui.get();session.closed_ms=clock_ms();
 diag("closed a buddy level-up screen"+(said.empty()?std::string():": "+said));
 if(!said.empty())add_once(session.cycle_notes,said);
}
Root buddy_stats(){Root s=resolve("Niantic.Holoholo.Buddy","IBuddyStatsService");return s?Root(call(s.get(),"get_BuddyStats")):Root{};}
uint64_t current_buddy(){
 Root svc=resolve("Niantic.Holoholo.Buddy","IBuddyPokemonService");require(bool(svc),"Buddy service unavailable");
 if(!get<bool>(svc.get(),"get_HasBuddy"))return 0;
 Root b(call(svc.get(),"get_BuddyPokemon"));return b?field<uint64_t>(b.get(),"BuddyPokemonId"):0;
}
// Today's hearts for one category, and how many are earned.
Hearts category_hearts(void *stats,const char *category,int *earned=nullptr){
 if(earned)*earned=0;
 Root today(field<void*>(stats,"TodayStatsShownHearts"));if(!today)return UNKNOWN;
 Root map(field<void*>(today.get(),"BuddyShownHeartsPerCategory"));if(!map)return UNKNOWN;
 int key=literal(cls("Holoholo.Rpc","BuddyActivityCategory"),category);void *args[]={&key};
 if(!unbox<bool>(call(map.get(),"ContainsKey",1,args)))return UNKNOWN;
 Root list(call(map.get(),"get_Item",1,args));if(!list)return UNKNOWN;
 Root types(field<void*>(list.get(),"BuddyShownHeartTypes"));if(!types)return UNKNOWN;
 const int n=list_count(types.get());require(n>=0&&n<=16,"heart count");
 std::vector<int> values;
 for(int i=0;i<n;++i){void *a[]={&i};int v=unbox<int32_t>(call(types.get(),"get_Item",1,a));values.push_back(v);if(earned&&v!=0)++*earned;}
 return hearts(values,0);  // BuddyHeartUnset
}
bool hungry(void *s){void *args[]={s};if(unbox<bool>(invoke(h(H_BD_M_COOLDOWN),nullptr,args)))return false;
 float remain=unbox<float>(invoke(h(H_BD_M_REMAINING),nullptr,args)),full=unbox<float>(invoke(h(H_BD_M_FULLNESS),nullptr,args));
 return std::isfinite(remain)&&std::isfinite(full)&&remain<=0&&full<1;
}
bool on_map(void *s){void *args[]={s};float remain=unbox<float>(invoke(h(H_BD_M_REMAINING),nullptr,args));return std::isfinite(remain)&&remain>0;}
std::vector<uint64_t> training_party(uint64_t buddy_id,bool require_buddy){
 Root bag=resolve("Niantic.Holoholo","IPokemonBag");require(bool(bag),"Pokemon storage unavailable");
 Root all(call(bag.get(),"get_AllPokemon"));require(bool(all),"Pokemon storage unavailable");
 const int n=list_count(all.get());require(n>=0&&n<=30000,"Pokemon storage size");
 void *pokemon_class=cls("Holoholo.Rpc","PokemonProto");
 Root array(fn<void*(*)(void*,uintptr_t)>(exp("array_new"))(pokemon_class,uintptr_t(n)));require(bool(array),"storage copy");
 int zero=0;void *copy[]={array.get(),&zero};call(all.get(),"CopyTo",2,copy);
 std::vector<pgr_npc_training::PokemonSlot> slots;
 slots.reserve(size_t(n));
 for(int i=0;i<n;++i){
  void *p=element(array.get(),size_t(i));if(!p||klass(p)!=pokemon_class)continue;
  pgr_npc_training::PokemonSlot slot;
  slot.id=get<uint64_t>(p,"get_Id");
  slot.species=get<int32_t>(p,"get_PokemonId");
  slot.stamina=get<int32_t>(p,"get_Stamina");
  slot.egg=get<bool>(p,"get_IsEgg");
  slot.bad=get<bool>(p,"get_IsBad");
  slot.deployed=get<bool>(p,"get_IsDeployed");
  if(!slot.deployed){
   try{if(!text(call(p,"get_DeployedStationId")).empty())slot.deployed=true;}catch(const Failure&){}
  }
  slots.push_back(slot);
 }
 return pgr_npc_training::select_party(slots,buddy_id,require_buddy);
}
std::string item_name(int32_t item_id){
 if(md){
  for(uint32_t i=0;i<md->item_name_count&&i<kItemNameMax;++i){
   if(md->item_names[i].value==item_id&&md->item_names[i].name[0]!='\0')
    return pgr_npc_training::friendly_item_name(md->item_names[i].name);
  }
 }
 try{return pgr_npc_training::friendly_item_name(literal_name(cls("Holoholo.Rpc","Item"),item_id));}
 catch(const Failure&){return "Item #"+std::to_string(item_id);}
}
std::string loot_summary(void *response){
 if(!response)return {};
 std::vector<pgr_npc_training::RewardEntry> entries;
 try{
  Root loot(field<void*>(response,"Rewards"));if(!loot)return {};
  Root items(field<void*>(loot.get(),"LootItem"));if(!items)return {};
  const int n=list_count(items.get());if(n<=0)return {};
  for(int i=0;i<n&&i<32;++i){
   Root it=list_item(items.get(),i);if(!it)continue;
   try{
    const int32_t count=field<int32_t>(it.get(),"Count");
    if(count<=0)continue;
    if(get<bool>(it.get(),"get_HasStardust"))entries.push_back({"Stardust",count});
    else if(get<bool>(it.get(),"get_HasItem"))entries.push_back({item_name(get<int32_t>(it.get(),"get_Item")),count});
    else if(get<bool>(it.get(),"get_HasExperience"))entries.push_back({"XP",count});
    else if(get<bool>(it.get(),"get_HasPokecoin"))entries.push_back({"Pokecoins",count});
    else if(get<bool>(it.get(),"get_HasPokemonCandy"))entries.push_back({species_name(get<int32_t>(it.get(),"get_PokemonCandy"))+" Candy",count});
    else if(get<bool>(it.get(),"get_HasXlCandy"))entries.push_back({species_name(get<int32_t>(it.get(),"get_XlCandy"))+" Candy XL",count});
    else if(get<bool>(it.get(),"get_HasMegaEnergyPokemonId"))entries.push_back({species_name(get<int32_t>(it.get(),"get_MegaEnergyPokemonId"))+" Mega Energy",count});
   }catch(const Failure&){}
  }
 }catch(const Failure&){}
 return pgr_npc_training::format_rewards(entries);
}
Root npc_training_request(const std::vector<uint64_t> &party){
 require(party.size()==pgr_npc_training::kPartySize,"training party size");
 Root service=resolve("Niantic.Holoholo.ARPhoto","IARPhotoRpcService");require(bool(service),"Training RPC service unavailable");
 Root rpc(field<void*>(service.get(),PGR_GAME_BUDDY_EMOTION_CPP_EJBD_NAME));require(bool(rpc),"Training RPC handler");
 Root req(fn<void*(*)(void*)>(boot.runtime.object_new)(cls("Holoholo.Rpc","GetNpcCombatRewardsProto")));call(req.get(),".ctor");
 Root trainer=managed_string(pgr_npc_training::kDefaultTrainerTemplate);
 putref(req.get(),"CombatNpcTrainerTemplateId",trainer.get());
 put<int32_t>(req.get(),"FinishState",literal(cls("Holoholo.Rpc","CombatPlayerFinishState"),"Winner"));
 Root ids(field<void*>(req.get(),"AttackingPokemonId"));require(bool(ids),"Training party list");
 void *add=method_with_param(klass(ids.get()),"Add",1,0,"System.UInt64");
 for(uint64_t pid:party){uint64_t id=pid;void *a[]={&id};invoke(add,ids.get(),a);}
 void *open=method(klass(rpc.get()),"SendRpc",5);require(fn<bool(*)(void*)>(boot.meta.method_is_generic)(open),"generic training RPC");
 Root reflected(fn<void*(*)(void*,void*)>(exp("method_get_object"))(open,klass(rpc.get())));Root types(fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(cls("System","Type"),2));
 void *ks[]={klass(req.get()),cls("Holoholo.Rpc","GetNpcCombatRewardsOutProto")};
 for(int i=0;i<2;i++){Root t=type_object(ks[i]);void **slot=reinterpret_cast<void**>(static_cast<char*>(types.get())+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types.get(),slot,t.get());}
 void *args[]={types.get()};session.reflection=Root(call(reflected.get(),"MakeGenericMethod",1,args));void *closed=fn<void*(*)(void*)>(exp("method_get_from_reflection"))(session.reflection.get());
 require(closed&&fn<bool(*)(void*)>(boot.meta.method_is_inflated)(closed),"closed training RPC");
 int id=literal(cls("Holoholo.Rpc","Method"),"GetNpcCombatRewards"),zero=0,timeout=10000;void *send[]={&id,req.get(),&zero,&timeout,&zero};
 return Root(invoke(closed,rpc.get(),send));
}
// The plainest berry the bag holds: Nanab, Razz, Pinap, Wepar, Bluk. Golden and silver berries are kept.
int treat(){
 Root bag=resolve("Niantic.Holoholo","IItemBag");require(bool(bag),"Item bag unavailable");
 for(const char *name:{"NanabBerry","RazzBerry","PinapBerry","WeparBerry","BlukBerry"}){
  int id=literal(cls("Holoholo.Rpc","Item"),name);void *args[]={&id};
  if(unbox<int32_t>(call(bag.get(),"GetItemCount",1,args))>0)return id;
 }
 return 0;
}
Root snapshot_request(){
 Root service=resolve("Niantic.Holoholo.ARPhoto","IARPhotoRpcService");require(bool(service),"Snapshot service unavailable");
 Root rpc(field<void*>(service.get(),PGR_GAME_BUDDY_EMOTION_CPP_EJBD_NAME));require(bool(rpc),"Snapshot RPC");
 Root req(fn<void*(*)(void*)>(boot.runtime.object_new)(cls("Holoholo.Rpc","CompleteSnapshotSessionProto")));call(req.get(),".ctor");
 put<uint64_t>(req.get(),"PhotoPokemonId",session.buddy);put<int32_t>(req.get(),"NumPhotosTaken",1);put<int64_t>(req.get(),"SnapshotSessionStartTime",session.snapshot_started);
 void *open=method(klass(rpc.get()),"SendRpc",5);require(fn<bool(*)(void*)>(boot.meta.method_is_generic)(open),"generic snapshot RPC");
 Root reflected(fn<void*(*)(void*,void*)>(exp("method_get_object"))(open,klass(rpc.get())));Root types(fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(cls("System","Type"),2));
 void *ks[]={klass(req.get()),cls("Holoholo.Rpc","CompleteSnapshotSessionOutProto")};
 for(int i=0;i<2;i++){Root t=type_object(ks[i]);void **slot=reinterpret_cast<void**>(static_cast<char*>(types.get())+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types.get(),slot,t.get());}
 void *args[]={types.get()};session.reflection=Root(call(reflected.get(),"MakeGenericMethod",1,args));void *closed=fn<void*(*)(void*)>(exp("method_get_from_reflection"))(session.reflection.get());
 require(closed&&fn<bool(*)(void*)>(boot.meta.method_is_inflated)(closed),"closed snapshot RPC");
 int id=literal(cls("Holoholo.Rpc","Method"),"CompleteSnapshotSession"),zero=0,timeout=10000;void *send[]={&id,req.get(),&zero,&timeout,&zero};
 return Root(invoke(closed,rpc.get(),send));
}
std::string buddy_summary(void *stats){
 int a=0,b=0,c=0,d=0;
 const Hearts feed=category_hearts(stats,"BuddyCategoryFeed",&a),care=category_hearts(stats,"BuddyCategoryCare",&b),snap=category_hearts(stats,"BuddyCategorySnapshot",&c);
 auto mark=[](Hearts h){return h==FULL?"done":h==OPEN?"open":"?";};
 std::string out=std::string("Treat ")+mark(feed)+", Play "+mark(care)+", Snapshot "+mark(snap);
 if(session.command.options&BATTLE)out+=std::string(", Battle ")+mark(category_hearts(stats,"BuddyCategoryBattle",&d));
 return out;
}
// A Pokemon's name for messages: its nickname, else its species.
std::string pokemon_name(void *p){
 std::string nick;try{nick=text(call(p,"get_Nickname"));}catch(const Failure&){}
 return nick.empty()?species_name(get<int32_t>(p,"get_PokemonId")):nick;
}
std::string buddy_name(){
 Root svc=resolve("Niantic.Holoholo.Buddy","IBuddyPokemonService");if(!svc)return "your buddy";
 try{Root p(call(svc.get(),"get_Pokemon"));if(p)return pokemon_name(p.get());}catch(const Failure&){}
 return "your buddy";
}
// A fresh round of treats, play, snapshot and optional background battles for the buddy now set.
void new_round(uint64_t id){
 session.buddy=id;session.stats_fresh=session.final_stats=session.petted=session.snapped=session.feed_noted=session.battle_noted=false;
 session.fed=0;session.battled=0;session.feed_hearts_before=-1;session.snapshot_started=0;session.photobomb=0;session.notes.clear();
 session.round_name=buddy_name();++session.visited;
}
// The Pokemon with the command's tag, from the game's tag cache, in the order the game lists them.
void cycle_list(){
 Root tags=resolve("Niantic.Holoholo.Tagging","ITaggingRpcService");require(bool(tags),"Tag service unavailable");
 Root ready(call(tags.get(),"WaitForTagCacheInitialized"));require(bool(ready),"Tags unavailable");
 const int st=promise_state(ready.get(),nullptr,nullptr);
 if(st==0){if(clock_ms()-session.started>20000){finish("error","Tags did not load");return;}session.next=clock_ms()+1000;return;}
 require(st==2,"Tags did not load");
 const std::string want=normalized_tag(session.command.tag);
 const int n=get<int32_t>(tags.get(),"get_NumberOfTags");require(n>=0&&n<=1000,"tag count");
 Root rows;
 for(int i=0;i<n;++i){
  void *a[]={&i};Root row(call(tags.get(),"GetCachedTagToPokemonBindingForIndex",1,a));if(!row)continue;
  Root tag(field<void*>(row.get(),"TagProto"));if(!tag||normalized_tag(text(field<void*>(tag.get(),"Name")))!=want)continue;
  require(!rows,"Two tags share this name");rows=Root(field<void*>(row.get(),"PokemonProtos"));
 }
 std::vector<uint64_t> tagged;std::vector<std::string> names;
 if(rows){
  const int count=list_count(rows.get());require(count>=0&&count<=10000,"tagged count");
  for(int i=0;i<count;++i){
   Root p=list_item(rows.get(),i);if(!p||get<bool>(p.get(),"get_IsEgg"))continue;
   if(get<bool>(p.get(),"get_IsDeployed")){session.cycle_notes.push_back(pokemon_name(p.get())+" is in a gym");continue;}
   tagged.push_back(get<uint64_t>(p.get(),"get_Id"));names.push_back(pokemon_name(p.get()));
  }
 }else session.cycle_notes.push_back("no #"+session.command.tag+" tag");
 Root svc=resolve("Niantic.Holoholo.Buddy","IBuddyPokemonService");require(bool(svc),"Buddy service unavailable");
 session.original=current_buddy();if(session.original)session.original_name=buddy_name();
 int left=-1;bool can=true;
 try{left=get<int32_t>(svc.get(),"get_BuddySwapsLeft");can=get<bool>(svc.get(),"get_CanSwapBuddy");}catch(const Failure&){left=-1;}
 // A 0 count while the game still allows a swap reads as "no daily count here"; the server has the last word.
 const int budget=!can?0:left>0?swap_budget(left):kMaxBuddySwaps;
 const std::vector<uint64_t> order=buddy_order(session.original,tagged);
 const size_t visit=buddies_to_visit(session.original!=0,order.size(),budget);
 for(size_t i=0;i<visit;++i){
  session.cycle_ids.push_back(order[i]);
  for(size_t j=0;j<tagged.size();++j)if(tagged[j]==order[i]){session.cycle_names.push_back(names[j]);break;}
 }
 diag("buddy cycle: tag "+std::to_string(tagged.size())+" Pokemon, swaps left "+std::to_string(left)+(can?"":" (game says no swaps)")+", visiting "+std::to_string(visit)+" of "+std::to_string(order.size()));
 if(visit<order.size())session.cycle_notes.push_back(!can||budget==0?"no buddy swaps left today":std::to_string(order.size()-visit)+" left for the swap limit");
 session.cycle_listed=true;
 status("running",std::to_string(visit+(session.original?1:0))+" buddies to visit");
}
// The cycle is over: level-up screens can still arrive for a few seconds, so they are closed first.
void finish_cycle(){session.tidy_until=clock_ms()+5000;session.next=clock_ms()+250;}
void cycle_result(){
 std::string text="Visited "+std::to_string(session.visited)+(session.visited==1?" buddy":" buddies");
 if(session.returning&&session.original&&current_buddy()==session.original)text+=", back to "+session.original_name;
 if(session.open_after.empty()){if(session.visited)text+="; all hearts done";}
 else{for(const auto &entry:session.open_after)text+="; "+entry;}
 for(auto &n:session.cycle_notes)text+="; "+n;
 finish("done",text);
}
// Swaps to the next tagged Pokemon, or back to the first buddy, or ends the step.
void next_buddy(){
 session.buddy=0;
 Root svc=resolve("Niantic.Holoholo.Buddy","IBuddyPokemonService");require(bool(svc),"Buddy service unavailable");
 if(session.swap_failures<2&&session.cycle_next<session.cycle_ids.size()){
  const size_t k=session.cycle_next++;uint64_t id=session.cycle_ids[k];
  session.swap_target=id;session.swap_name=k<session.cycle_names.size()?session.cycle_names[k]:"next buddy";
  check_permission();void *args[]={&id};submit(SWAP,Root(call(svc.get(),"SetBuddyPokemon",1,args)));
  status("running","Buddy "+std::to_string(k+1+(session.original?1:0))+" of "+std::to_string(session.cycle_ids.size()+(session.original?1:0))+": "+session.swap_name);
  return;
 }
 if(session.swap_failures>=2&&session.cycle_next<session.cycle_ids.size())session.cycle_notes.push_back("stopped after 2 refused swaps");
 if(session.original&&!session.returning&&current_buddy()!=session.original){
  session.returning=true;uint64_t id=session.original;session.swap_target=id;session.swap_name=session.original_name;
  check_permission();void *args[]={&id};submit(SWAP,Root(call(svc.get(),"SetBuddyPokemon",1,args)));
  status("running","Back to "+session.original_name);return;
 }
 finish_cycle();
}
void buddy_step(){
 const unsigned o=session.command.options;const bool cycle=o&CYCLE;
 if(cycle)close_level_ups();
 if(session.tidy_until){if(clock_ms()>=session.tidy_until)cycle_result();else session.next=clock_ms()+250;return;}
 if(cycle&&!session.cycle_listed){cycle_list();return;}
 if(session.swap_target){  // a swap the server took: wait for the game to show the new buddy
  if(current_buddy()==session.swap_target){
   const uint64_t id=session.swap_target;session.swap_target=0;
   if(session.returning){finish_cycle();return;}
   new_round(id);session.next=clock_ms()+500;return;
  }
  if(clock_ms()-session.swap_since>10000){
   session.cycle_notes.push_back(session.swap_name+" did not become your buddy");session.swap_target=0;
   if(session.returning)finish_cycle();else next_buddy();
   return;
  }
  session.next=clock_ms()+250;return;
 }
 if(!session.buddy){
  const uint64_t now=current_buddy();
  if(!now){if(cycle){next_buddy();return;}finish("skipped","No buddy");return;}
  if(cycle)new_round(now);else session.buddy=now;
 }else require(current_buddy()==session.buddy,"Buddy changed; stopped");
 Root rpc=resolve("Niantic.Holoholo.Buddy","IBuddyRpcService");require(bool(rpc),"Buddy service unavailable");
 if(!session.stats_fresh){check_permission();submit(STATS,Root(call(rpc.get(),"RequestBuddyStats")));return;}
 Root s=buddy_stats();require(s&&class_name(s.get())=="BuddyObservedData","Buddy data unavailable");
 if(session.final_stats){
  std::string text=buddy_summary(s.get());
  if(session.battled>0&&session.battled<99)session.notes.insert(session.notes.begin(),"battled "+std::to_string(session.battled)+(session.battled==1?" time":" times"));
  if(session.fed>0&&session.fed<99)session.notes.insert(session.notes.begin(),"gave "+std::to_string(session.fed)+(session.fed==1?" treat":" treats"));
  for(auto &n:session.notes)text+="; "+n;
  if(cycle){
   diag("buddy cycle: "+session.round_name+": "+text);
   std::string open;
   for(auto c:{std::make_pair(unsigned(FEED),"BuddyCategoryFeed"),std::make_pair(unsigned(PLAY),"BuddyCategoryCare"),std::make_pair(unsigned(SNAPSHOT),"BuddyCategorySnapshot"),std::make_pair(unsigned(BATTLE),"BuddyCategoryBattle")})
    if(o&c.first)append_cycle_heart_status(open,c.first==FEED?"treat":c.first==PLAY?"play":c.first==SNAPSHOT?"snapshot":"battle",category_hearts(s.get(),c.second));
   if(!open.empty())session.open_after.push_back(session.round_name+" ("+open+")");
   for(auto &n:session.notes){
    if(n=="no plain berries for treats")add_once(session.cycle_notes,"out of plain berries for treats");
    else if(n.rfind("Smeargle photobomb",0)==0||n.rfind("reward: ",0)==0)add_once(session.cycle_notes,n);
   }
   next_buddy();return;
  }
  finish("done",text);return;
 }
 if((o&PLAY)&&!session.petted&&category_hearts(s.get(),"BuddyCategoryCare")!=FULL){
  session.petted=true;check_permission();submit(PET,Root(call(rpc.get(),"Pet")));status("running","Playing with your buddy");return;
 }
 int earned=0;const Hearts feed=category_hearts(s.get(),"BuddyCategoryFeed",&earned);
 if(session.feed_hearts_before<0)session.feed_hearts_before=earned;
 if((o&FEED)&&feed!=FULL&&session.fed<12&&hungry(s.get())){
  const int berry=treat();
  if(berry){
   ++session.fed;check_permission();int one=1;int item=berry;void *args[]={&item,&one};
   submit(FEED,Root(call(rpc.get(),"Feed",2,args)));status("running","Giving your buddy a treat");return;
  }
  session.notes.push_back("no plain berries for treats");
 }else if((o&FEED)&&feed!=FULL&&!session.feed_noted&&session.fed<12){
  session.feed_noted=true;session.notes.push_back(session.fed?"buddy is full now":"treat not given: buddy isn't hungry yet");
 }
 if((o&SNAPSHOT)&&!session.snapped&&category_hearts(s.get(),"BuddyCategorySnapshot")!=FULL){
  session.snapped=true;check_permission();
  session.snapshot_started=server_now();require(session.snapshot_started>0,"Server clock unavailable");
  Root service=resolve("Niantic.Holoholo.ARPhoto","IARPhotoRpcService");require(bool(service),"Snapshot service unavailable");
  int context=literal(cls("Holoholo.Rpc","ArContext"),"SingleplayerBuddy");uint64_t buddy=session.buddy;void *args[]={&buddy,&context};
  submit(CHECK_PHOTO,Root(call(service.get(),"CheckPhotobomb",2,args)));status("running","Taking a buddy snapshot");return;
 }
 if((o&BATTLE)&&session.battled<3&&category_hearts(s.get(),"BuddyCategoryBattle")!=FULL){
  if(!on_map(s.get())){
   if(!session.battle_noted){session.battle_noted=true;session.notes.push_back("battle skipped: buddy not on map");}
  }else{
   const std::vector<uint64_t> party=training_party(session.buddy,true);
   if(party.size()==pgr_npc_training::kPartySize){
    ++session.battled;check_permission();
    submit(BUDDY_BATTLE,npc_training_request(party));
    status("running","Battling with your buddy ("+std::to_string(session.battled)+"/3)");return;
   }
   if(!session.battle_noted){session.battle_noted=true;session.notes.push_back("battle skipped: buddy or 3 healthy Pokemon unavailable");}
  }
 }
 // Everything asked for is done or not possible: read today's hearts once more.
 session.final_stats=true;session.stats_fresh=false;session.next=clock_ms()+1000;
}
void buddy_result(int state,Root &value){
 const Wait wait=session.wait;
 if(wait==SWAP){
  std::string label;if(state==2&&value)enum_field(value.get(),"Result",&label);
  if(label!="Success"){
   session.cycle_notes.push_back((session.returning?"could not return to ":"could not swap to ")+session.swap_name+" ("+(label.empty()?std::string("no answer"):label)+")");
   session.swap_target=0;++session.swap_failures;
   if(session.returning)finish_cycle();else next_buddy();
   return;
  }
  ++session.swaps;session.swap_failures=0;session.swap_since=clock_ms();return;  // buddy_step waits for it to show
 }
 if(wait==STATS){require(state==2,"Buddy stats did not load");session.stats_fresh=true;return;}
 if(wait==PHOTOBOMB){
  std::string label;if(state==2&&value)enum_field(value.get(),"Status",&label);
  session.notes.push_back(label=="Success"?"Smeargle photobomb: look for it on the map":"Smeargle photobomb not confirmed ("+(label.empty()?std::string("no answer"):label)+")");
  session.stats_fresh=false;return;
 }
 require(state==2&&value,"The game did not answer");
 if(wait==CHECK_PHOTO){
  std::string label;enum_field(value.get(),"Status",&label);
  if(label!="Success"){session.notes.push_back("snapshot refused: "+label);return;}
  session.photobomb=field<uint64_t>(value.get(),"EncounterId");
  diag("snapshot session started, photobomb encounter "+std::to_string(session.photobomb));
  check_permission();submit(SNAPSHOT,snapshot_request());return;
 }
 if(wait==SNAPSHOT){
  std::string label;enum_field(value.get(),"Status",&label);
  if(label!="Success")session.notes.push_back("snapshot refused: "+label);
  if(label=="Success"&&session.photobomb&&(session.command.options&PHOTOBOMB)){
   Root service=resolve("Niantic.Holoholo.ARPhoto","IARPhotoRpcService");require(bool(service),"Snapshot service unavailable");
   uint64_t encounter=session.photobomb;void *args[]={&encounter};check_permission();
   submit(PHOTOBOMB,Root(call(service.get(),"ConfirmPhotobomb",1,args)));return;
  }
  if(label=="Success")session.notes.push_back("snapshot taken");
  if(label=="Success"&&!session.photobomb)session.notes.push_back("no photobomb today");
  session.stats_fresh=false;return;
 }
 if(wait==BUDDY_BATTLE){
  std::string label,reward;enum_field(value.get(),"Result",&label);
  try{enum_field(value.get(),"RewardStatus",&reward);}catch(const Failure&){}
  const std::string loot=loot_summary(value.get());
  diag("buddy battle result "+label+(reward.empty()?std::string():" ("+reward+")")+(loot.empty()?std::string():" ["+loot+"]"));
  if(label!="Success"){session.notes.push_back("battle refused: "+label);session.battled=99;}
  else{
   if(!loot.empty())session.notes.push_back("reward: "+loot);
   session.next=clock_ms()+1800;
  }
  session.stats_fresh=false;return;
 }
 std::string label;enum_field(value.get(),"Result",&label);
 if(label!="Success"){session.notes.push_back(std::string(wait==PET?"play":"treat")+" refused: "+label);if(wait==FEED)session.fed=99;}
 else if(wait==PET)session.notes.push_back("played");
 session.stats_fresh=false;
}

// ---- MEGA ------------------------------------------------------------------------------------------
std::string species_name(int species){
 try{Root i18n=resolve("Niantic.Holoholo.Internationalization","II18n");if(i18n){void *args[]={&species};return text(call(i18n.get(),"PokemonName",1,args));}}catch(const Failure&){}
 return "#"+std::to_string(species);
}
void mega_step(){
 auto &batch=session.mega;
 const bool include_max=(session.command.options&MEGA_INCLUDE_MAX)!=0;
 if(session.mega_scanned&&batch.cursor==batch.ids.size()){
  std::string result="Mega Evolved "+std::to_string(batch.done)+" of "+std::to_string(batch.ids.size());
  if(batch.done)result+=" · last: "+session.last_mega;
  if(batch.done&&!session.replaced.empty())result+=" ("+session.replaced+"'s Mega ended)";
  if(batch.skipped)result+=" · no longer eligible: "+std::to_string(batch.skipped);
  if(batch.failed)result+=" · failed: "+std::to_string(batch.failed)+" ("+session.last_refusal+")";
  finish(batch.done?"done":batch.failed?"error":"skipped",result);return;
 }
 Root bag=resolve("Niantic.Holoholo","IPokemonBag");Root gm=resolve("","IGameMasterData");Root costs=resolve("Niantic.Holoholo.Services","IMegaEvoCostService");
 require(bag&&gm&&costs,"Mega services unavailable");
 void *pokemon_class=cls("Holoholo.Rpc","PokemonProto");
 std::vector<Mega> megas;
 void *cost_m=method(klass(costs.get()),"CalculateMegaEnergyCost",2);
 void *cooldown_m=nullptr;{void *iter=nullptr;while(void *m=fn<void*(*)(void*,void**)>(exp("class_get_methods"))(klass(costs.get()),&iter)){
  if(std::strcmp(fn<const char*(*)(void*)>(exp("method_get_name"))(m),"IsTempEvoOnCooldown")==0&&fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==2){cooldown_m=m;break;}}}
 require(cooldown_m,"Mega cooldown check");
 auto read_forms=[&](void *p){
  if(!p||klass(p)!=pokemon_class)return;
  if(get<bool>(p,"get_IsMegaEvolved")){
   if(!session.mega_scanned)session.replaced=species_name(get<int32_t>(p,"get_PokemonId"));
   return;
  }
  if(!get<bool>(p,"get_HasMegaEvolvedBefore"))return;
  void *ga[]={gm.get()};Root branches(call(p,"GetAllMegaEvoBranches",1,ga));if(!branches)return;
  const size_t nb=array_length(branches.get());
  for(size_t b=0;b<nb&&b<8;++b){
   void *branch=element(branches.get(),b);if(!branch)continue;
   int form=field<int32_t>(branch,"TemporaryEvolution");if(!form)continue;
   Mega m;m.id=get<uint64_t>(p,"get_Id");m.species=get<int32_t>(p,"get_PokemonId");m.form=form;m.before=true;
   m.deployed=get<bool>(p,"get_IsDeployed");m.active=false;
   m.rested_ms=get<int64_t>(p,"get_MsSinceLastMegaEvo");
   void *ca[]={p,branch};void *boxed=invoke(cost_m,costs.get(),ca);m.cost=boxed?unbox<int32_t>(boxed):-1;
   void *oa[]={p,&form};m.cooldown=unbox<bool>(invoke(cooldown_m,costs.get(),oa));
   try{void *la[]={&form};m.level=unbox<int32_t>(call(p,"GetMegaLevelForForm",1,la));}catch(const Failure&){m.level=0;}
   megas.push_back(m);
  }
 };
 if(!session.mega_scanned){
  Root all(call(bag.get(),"get_AllPokemon"));require(bool(all),"Pokemon storage unavailable");
  const int n=list_count(all.get());require(n>=0&&n<=30000,"Pokemon storage size");
  Root array(fn<void*(*)(void*,uintptr_t)>(exp("array_new"))(pokemon_class,uintptr_t(n)));require(bool(array),"storage copy");
  int zero=0;void *copy[]={array.get(),&zero};call(all.get(),"CopyTo",2,copy);
  for(int i=0;i<n;++i)read_forms(element(array.get(),size_t(i)));
  batch.prepare(megas,include_max,clock_ms());
  session.mega_scanned=true;
  diag("mega candidates: "+std::to_string(batch.ids.size())+" eligible, include max="+(include_max?"yes":"no"));
  if(batch.ids.empty()){
   if(!include_max&&pick_mega(megas,true)>=0)finish("skipped","Every free rested Mega is already at Max Level");
   else finish("skipped",session.replaced.empty()?"No rested Mega is free yet":session.replaced+" is Mega Evolved and no other rested Mega is free");
   return;
  }
  megas.clear();
 }
 uint64_t id=batch.take();void *lookup[]={&id};Root target(call(bag.get(),"GetPokemon",1,lookup));
 read_forms(target.get());
 const int pick=pick_mega(megas,include_max);
 const std::string progress=std::to_string(batch.cursor)+"/"+std::to_string(batch.ids.size());
 if(pick<0||megas[size_t(pick)].id!=id){
  batch.skip(clock_ms());
  status("running","Skipped "+progress+" · no longer eligible");return;
 }
 const Mega &m=megas[size_t(pick)];
 Root req(fn<void*(*)(void*)>(boot.runtime.object_new)(cls("Holoholo.Rpc","MegaEvolvePokemonProto")));call(req.get(),".ctor");
 put<uint64_t>(req.get(),"PokemonId",m.id);put<int32_t>(req.get(),"TempEvoId",m.form);put<bool>(req.get(),"Preview",false);
 {void *f=find_field(klass(req.get()),"ClientContext");int ctx=literal(field_class(f),"PokemonDetails");fn<void(*)(void*,void*,void*)>(boot.runtime.field_set_value)(req.get(),f,&ctx);}
 session.mega_name=species_name(m.species);
 diag("mega evolving "+session.mega_name+" form "+std::to_string(m.form)+" rested "+std::to_string(m.rested_ms/3600000)+" h");
 check_permission();void *args[]={target.get(),req.get()};
 submit(MEGA_EVOLVE,Root(call(bag.get(),"MegaEvolvePokemon",2,args)));status("running","Mega Evolving "+session.mega_name+" · "+progress);
}
void mega_result(int state,Root &value){
 std::string label="no answer";if(state==2&&value)enum_field(value.get(),"Result",&label);
 session.mega.result(label=="Success",clock_ms());
 if(label=="Success")session.last_mega=session.mega_name;
 else{session.last_refusal=session.mega_name+": "+label;diag("mega failed: "+session.last_refusal);}
 session.next=session.mega.progress_ms+1500;  // let the bag update before the next one
}

// ---- RAID ------------------------------------------------------------------------------------------
void raid_step(){
 Root bag=resolve("Niantic.Holoholo","IItemBag");require(bool(bag),"Item bag unavailable");
 int pass=literal(cls("Holoholo.Rpc","Item"),"FreeRaidTicket");void *pa[]={&pass};
 if(unbox<int32_t>(call(bag.get(),"GetItemCount",1,pa))>0){finish("done","You already have a free Raid Pass");return;}
 void *gym_class=cls("Niantic.Holoholo.Gym","MapGym");
 static void *find=nullptr;if(!find)find=method(cls("UnityEngine","Object"),"FindObjectsOfType",1);
 Root type=type_object(gym_class);void *fa[]={type.get()};Root gyms(invoke(find,nullptr,fa));
 const int64_t now=server_now();std::string best;double best_m=1e18;
 const size_t n=array_length(gyms.get());
 for(size_t i=0;i<n&&i<400;++i){
  void *g=element(gyms.get(),i);if(!g)continue;
  try{
   Root fort(call(g,"get_FortData"));if(!fort)continue;
   Root raid(field<void*>(fort.get(),"RaidInfo"));if(!raid)continue;
   if(field<int64_t>(raid.get(),"RaidEndMs")<=now+60000)continue;
   const double lat=field<double>(fort.get(),"Latitude"),lon=field<double>(fort.get(),"Longitude");
   if(!std::isfinite(lat)||!std::isfinite(lon)||std::abs(lat)>90||std::abs(lon)>180)continue;
   const double m=distance_m(session.command.latitude,session.command.longitude,lat,lon);
   if(m<best_m){
    std::string id=text(field<void*>(fort.get(),"FortId"));if(id.empty())continue;
    best_m=m;best=id;session.raid_lat=lat;session.raid_lon=lon;
   }
  }catch(const Failure&){continue;}
 }
 if(best.empty()){finish("skipped","No raid nearby; try again near a raid");return;}
 Root rpc=resolve("Niantic.Holoholo.Raid","IRaidRpcService");require(bool(rpc),"Raid service unavailable");
 diag("free raid pass from gym "+best+" at "+std::to_string(int(best_m))+" m");
 check_permission();Root id=managed_string(best);void *args[]={id.get()};
 submit(RAID_PASS,Root(call(rpc.get(),"AwardFreeRaidTicket",1,args)));status("running","Collecting the free Raid Pass ("+std::to_string(int(best_m))+" m away)");
 session.notes.push_back(std::to_string(int(best_m)));
}
void raid_result(int state,Root &value){
 require(state==2&&value,"The game did not answer");
 std::string label;enum_field(value.get(),"Result",&label);
 if(label=="Success")finish("done","Collected today's free Raid Pass");
 else if(label=="ErrorDailyTicketAlreadyAwarded")finish("done","Already collected today");
 else if(label=="ErrorPlayerOutOfRange")finish("skipped","The nearest raid is too far ("+(session.notes.empty()?std::string("?"):session.notes.back())+" m); go closer and try again",
     ",\"outOfRange\":true,\"gymLat\":"+std::to_string(session.raid_lat)+",\"gymLon\":"+std::to_string(session.raid_lon));
 else finish("error","Raid Pass refused: "+label);
}

// ---- INCENSE ---------------------------------------------------------------------------------------
// Time left on the running Daily Adventure Incense: its buff's EndTimestamp (ItemBuffBase, Int64 ms) against
// the game's server clock. -1 when it can't be read.
void *method_up(void *k,const char *name,int count){
 for(void *c=k;c;c=fn<void*(*)(void*)>(exp("class_get_parent"))(c)){
  void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(c,name,count);if(m)return m;
 }
 require(false,name);return nullptr;
}
int64_t incense_left_ms(void *buffs,int item){
 Root list(call(buffs,"get_ActiveBuffs"));if(!list)return -1;
 void *incense=cls("Niantic.Holoholo.Items","Incense");
 const int n=get<int32_t>(list.get(),"get_Count");if(n<0||n>256)return -1;
 for(int i=0;i<n;++i){
  void *a[]={&i};Root b(call(list.get(),"get_Item",1,a));if(!b)continue;
  if(!fn<bool(*)(void*,void*,bool)>(exp("class_is_subclass_of"))(klass(b.get()),incense,false)&&klass(b.get())!=incense)continue;
  if(field<int32_t>(b.get(),"itemId")!=item)continue;
  int64_t end=unbox<int64_t>(invoke(method_up(klass(b.get()),"get_EndTimestamp",0),b.get()));
  if(end>0&&end<100000000000LL)end*=1000;  // seconds, not ms
  int64_t now=0;
  try{now=unbox<int64_t>(invoke(method_up(cls("Niantic.Holoholo","TimeUtil"),"ServerNowMs",0),nullptr));}catch(const Failure&){}
  if(now<=0){timespec ts{};clock_gettime(CLOCK_REALTIME,&ts);now=int64_t(ts.tv_sec)*1000+ts.tv_nsec/1000000;}
  const int64_t left=end-now;
  return left>0&&left<=61*60000LL?left:-1;
 }
 return -1;
}
// Finishes with the seconds to walk ("... · 490 s"): what's left on the incense, read from the game, so a
// session that is already running is walked only for its remaining time. Unreadable: the full length.
void incense_done(void *daily,void *buffs,int item,const char *what){
 int64_t left=-1;try{left=incense_left_ms(buffs,item);}catch(const Failure&e){diag(std::string("incense end unreadable: ")+e.where);}
 diag("incense left ms "+std::to_string(left));
 if(left>=0&&left<60000){finish("skipped","The incense has under a minute left");return;}
 // Seconds, not whole minutes: rounding down to minutes ended the walk up to a minute before the incense.
 int secs=0;
 if(left>0)secs=int(left/1000);
 else{int mins=0;try{mins=get<int32_t>(daily,"get_IncenseLifetimeMins");}catch(const Failure&){} if(mins<=0||mins>60)mins=15;secs=mins*60;}
 finish("done",std::string(what)+" · "+std::to_string(secs)+" s");
}
void incense_step(){
 Root daily=resolve("Items.PlayerBuffs.Incense","IDailyIncenseService");require(bool(daily),"Daily incense service unavailable");
 Root buffs=resolve("Niantic.Holoholo.Items","IPlayerBuffService");require(bool(buffs),"Buff service unavailable");
 const int item=literal(cls("Holoholo.Rpc","Item"),"IncenseDailyAdventure");
 const int active=get<int32_t>(buffs.get(),"get_ActiveIncense");
 if(active==item){incense_done(daily.get(),buffs.get(),item,session.incense_sent?"Started":"Already active");return;}
 if(session.incense_sent){
  if(clock_ms()-session.incense_ms>15000){finish("error","The incense did not start");return;}
  session.next=clock_ms()+500;return;
 }
 if(!get<bool>(daily.get(),"get_IsUsable")){finish("skipped","No Daily Adventure Incense left today");return;}
 if(active!=0){finish("skipped","Another incense is active");return;}
 check_permission();int arg=item;void *args[]={&arg};
 call(buffs.get(),"ActivateBuffItem",1,args);
 session.incense_sent=true;session.incense_ms=clock_ms();session.next=clock_ms()+500;
 status("running","Starting the incense");
}

// ---- STAMP -----------------------------------------------------------------------------------------
void stamp_step(){
 Root quests=resolve("Niantic.Holoholo.Quests","IQuestService");require(bool(quests),"Research service unavailable");
 require(class_name(quests.get())=="QuestService","Research service identity");
 Root qp(call(quests.get(),"get_QuestsProto"));require(bool(qp),"Research list unavailable");
 Root card(field<void*>(qp.get(),"StampCard"));
 if(card){
  const int remaining=field<int32_t>(card.get(),"RemainingDailyStamps");
  std::string stamps;
  if(void *list=field<void*>(card.get(),"Stamp")){Root keep(list);const int count=list_count(list);
   for(int i=0;i<count&&i<10;++i){Root st=list_item(list,i);if(st)stamps+=std::to_string(field<uint64_t>(st.get(),"TimestampMs"))+" ";}}
  diag("stamp card remaining today "+std::to_string(remaining)+", target "+std::to_string(field<int32_t>(card.get(),"Target"))+", stamps at "+stamps+"; now "+std::to_string(server_now()));
  if(remaining<=0){finish("done","Today's stamp is already earned");return;}
 }
 try{Root stamps=resolve("Niantic.Holoholo.Quests","IQuestStampCardService");
  if(stamps&&get<bool>(stamps.get(),"get_IsStampCardFull")){finish("skipped","Stamp card is full; claim the Research Breakthrough first");return;}}
 catch(const Failure&){}
 Root list(field<void*>(qp.get(),"Quest"));require(bool(list),"Research list unavailable");
 const int n=list_count(list.get());require(n>=0&&n<=200,"Research count");
 for(int i=0;i<n;++i){
  Root q=list_item(list.get(),i);if(!q)continue;
  void *ck=nullptr;{void *f=find_field(klass(q.get()),"QuestContext");ck=field_class(f);}
  void *sk=nullptr;{void *f=find_field(klass(q.get()),"Status");sk=field_class(f);}
  if(enum_field(q.get(),"QuestContext")!=literal(ck,"ChallengeQuest")||enum_field(q.get(),"Status")!=literal(sk,"Active"))continue;
  int target=0;if(void *goal=field<void*>(q.get(),"Goal")){Root g(goal);target=field<int32_t>(g.get(),"Target");}
  if(target<=0||field<int32_t>(q.get(),"Progress")<target)continue;
  session.quest_template=text(field<void*>(q.get(),"TemplateId"));
  Root id(field<void*>(q.get(),"QuestId"));Root sub=managed_string("");bool exclusive=false,bypass=false;
  struct {uint8_t has;int32_t value;} choice{0,0};uint64_t pokemon=0;void *args[]={id.get(),sub.get(),&exclusive,&choice,&bypass,&pokemon};
  check_permission();submit(QUEST,Root(call(quests.get(),"CompleteQuest",6,args)));status("running","Claiming a completed field research task");return;
 }
 finish("skipped","No completed field research task to claim");
}
void stamp_result(int state,Root &value){
 require(state==2&&value,"The game did not answer");
 std::string label;enum_field(value.get(),"Status",&label);
 if(label=="Success")finish("done","Claimed "+session.quest_template+"; today's stamp earned");
 else finish("error","Claim refused: "+label);
}

// ---- LEADER ----------------------------------------------------------------------------------------
// One Team Leader training battle, through the game's own screens: CombatHubSpawner.SpawnCombatHub
// opens the Battle hub; a leader's NpcTrainerWidget.OnClick starts NpcCombatState; its
// NpcTrainerInterstitialGui.PressChallenge, a league panel's button and
// CombatPokemonPartyWidget.SubmitButtonPressed lead into the vNext battle, fought here with the same
// calls Auto Rocket uses (CombatVNextGestureHandler fast tap, ChargeAttackDisplayVNext
// .ChargeAttackButtonTapped); CombatResolveGuiController.CloseButtonPressed ends it, and the hub's own
// back-button response closes the hub. The daily reward is the game's; any unknown dialog stops here.
bool alive(void *o){
 if(!o)return false;void *args[]={o};
 static void *m=nullptr;if(!m)m=method(cls("UnityEngine","Object"),"op_Implicit",1);
 return unbox<bool>(invoke(m,nullptr,args));
}
bool active_in_hierarchy(void *component){
 if(!alive(component))return false;Root go(call(component,"get_gameObject"));
 return go&&unbox<bool>(call(go.get(),"get_activeInHierarchy"));
}
Root objects_of(void *k){
 static void *find=nullptr;if(!find)find=method(cls("UnityEngine","Object"),"FindObjectsOfType",1);
 Root type=type_object(k);void *args[]={type.get()};return Root(invoke(find,nullptr,args));
}
// The first live, active object of a component class.
Root live(void *k){
 Root arr=objects_of(k);const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<32;++i){void *o=element(arr.get(),i);if(o&&active_in_hierarchy(o))return Root(o);}
 return Root();
}
int32_t gui_state(void *gui){static void *f=nullptr;if(!f)f=find_field(cls("Niantic.Holoholo.NUI","GuiController"),"currentState");int32_t v=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(gui,f,&v);return v;}
// An open GuiController screen of this class (state 2, or 1 while opening).
Root screen(void *k,bool opening_too=false){
 static void *find=nullptr;if(!find)find=method(cls("UnityEngine","Resources"),"FindObjectsOfTypeAll",1);
 Root type=type_object(k);void *args[]={type.get()};Root arr(invoke(find,nullptr,args));
 const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<16;++i){void *o=element(arr.get(),i);if(!o||!alive(o))continue;const int32_t s=gui_state(o);if(s==2||(opening_too&&s==1))return Root(o);}
 return Root();
}
// The battle runs this step every frame and one scene search costs about 10 ms, which held the battle
// near 11 fps when four ran per frame. The found list is kept instead: its objects are re-read every
// frame (cheap), and the scene is searched again only after held_ms, or empty_ms while the list holds
// nothing live, and never more than once per frame.
void *found_list(Found &f,void *k,bool inactive_too,uint64_t now,uint64_t empty_ms,uint64_t held_ms){
 void *list=f.list.get();bool any=false;const size_t n=list?array_length(list):0;
 for(size_t i=0;i<n&&i<16&&!any;++i){void *o=element(list,i);any=o&&alive(o);}
 if(session.searched||(list&&now-f.ms<(any?held_ms:empty_ms)))return list;
 session.searched=true;f.ms=now;
 Root type=type_object(k);
 if(inactive_too){
  static void *find=nullptr;if(!find)find=method(cls("UnityEngine","Resources"),"FindObjectsOfTypeAll",1);
  void *args[]={type.get()};f.list=Root(invoke(find,nullptr,args));
 }else if(void *fast=pgr_scene_find_all_method()){
  int32_t unsorted=0;void *args[]={type.get(),&unsorted};f.list=Root(invoke(fast,nullptr,args));
 }else{
  static void *find=nullptr;if(!find)find=method(cls("UnityEngine","Object"),"FindObjectsOfType",1);
  void *args[]={type.get()};f.list=Root(invoke(find,nullptr,args));
 }
 return f.list.get();
}
// screen(), from a kept list.
Root found_screen(Found &f,void *k,bool opening_too,uint64_t now,uint64_t empty_ms,uint64_t held_ms){
 void *list=found_list(f,k,true,now,empty_ms,held_ms);const size_t n=list?array_length(list):0;
 for(size_t i=0;i<n&&i<16;++i){void *o=element(list,i);if(!o||!alive(o))continue;const int32_t s=gui_state(o);if(s==2||(opening_too&&s==1))return Root(o);}
 return Root();
}
std::string component_text(void *component){
 try{
  Root go(call(component,"get_gameObject"));if(!go)return {};
  bool inactive=false;Root type=type_object(cls("UnityEngine.UI","Text"));void *args[]={type.get(),&inactive};
  Root t(call(go.get(),"GetComponentInChildren",2,args));return t?text(call(t.get(),"get_text")):std::string();
 }catch(const Failure&){return {};}
}
bool press_conversation(){
 const char *names[][2]={{"NpcDialogueGuiController","ClickedToContinue"},{"ConversationLayoutGui","ConvoTap"}};
 for(auto &pair:names){
  try{Root s=screen(cls("Niantic.Holoholo.UI.Conversations",pair[0]));if(s){call(s.get(),pair[1]);return true;}}catch(const Failure&){}
 }
 return false;
}
// Any open game dialog during training is unknown: closed with Cancel, and the step stops with its title.
bool blocking_dialog(std::string &heading){
 static void *modal=nullptr,*clicked=nullptr,*title=nullptr,*pressed=nullptr;static int32_t cancel=0;static bool is_screen=false;
 if(!modal){
  void *k=cls("Niantic.Holoholo.UI","ModalDialog");void *base=cls("Niantic.Holoholo.UI","BaseModalDialog");
  clicked=find_field(base,"buttonClicked");title=find_field(base,"titleText");pressed=method(base,"ButtonPressed",1);
  cancel=literal(cls("Niantic.Holoholo.UI","ModalEvent"),"Cancel");
  is_screen=fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(cls("Niantic.Holoholo.NUI","GuiController"),k);
  modal=k;
 }
 Root s=is_screen?screen(modal):live(modal);
 if(!s)return false;
 bool done=false;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(s.get(),clicked,&done);if(done)return false;
 try{void *t=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(s.get(),title,&t);if(t)heading=text(call(t,"get_text"));}catch(const Failure&){}
 int32_t event=cancel;void *args[]={&event};invoke(pressed,s.get(),args);
 return true;
}
// One fast tap each 0.25 s, and a charged attack whenever one is ready.
void fight(void *gui,uint64_t now){
 void *blocked_m=h(H_RK_VN_BLOCKED_M),*fast_m=h(H_RK_VN_FAST_M),*charge_m=h(H_RK_VN_CHARGE_M),*charged_m=h(H_RK_VN_CHARGED_M),*visible_m=h(H_RK_VN_VISIBLE_M);
 void *gesture_f=h(H_RK_VN_GESTURE),*enabled_f=h(H_RK_VN_ENABLED),*tap_f=h(H_RK_VN_TAP),*button_f=h(H_RK_VN_BUTTON);
 require(blocked_m&&fast_m&&charge_m&&charged_m&&visible_m&&gesture_f&&enabled_f&&tap_f&&button_f,"Battle controls unavailable in this game version");
 const bool blocked=unbox<bool>(invoke(blocked_m,gui));
 // 1.5 s after a press: did it take (the energy is spent, the minigame holds the input)?
 if(session.charge_check&&now-session.charge_ms>=1500){
  session.charge_check=false;
  if(void *c=session.charge_display.get()){
   const bool still=alive(c)&&unbox<bool>(invoke(charged_m,c));
   if(session.charged<=4)diag(std::string("after the press: ")+(still?"still charged":"energy spent")+(blocked?", input held":""));
   // Not taken (often the opponent's own charged attack was playing): back to fast attacks, and the
   // charged attack is tried again as soon as the game takes it.
   if(still)session.charge_ms=now>5000?now-5000:0;
  }
  session.charge_display.reset();
 }
 // The game asks "Use a Protect Shield?" before the opponent's charged attack lands: use one.
 if(void *shield_m=h(H_RK_SHIELD_M)){
  Root modal=found_screen(session.found_shield,cls("Niantic.Holoholo.Combat.InputChallenge","ShieldModalGuiController"),false,now,500,1500);
  if(!modal)session.shield_modal_seen=nullptr;  // the same screen object comes back for the next prompt
  else if(modal.get()!=session.shield_modal_seen){
   session.shield_modal_seen=modal.get();
   int32_t left=1;if(void *f=h(H_RK_SHIELDS))fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(modal.get(),f,&left);
   // With Smart battling on, a hit worth taking keeps the shield (battle_tactics.h).
   int verdict=-1;
   if(left>0){
    void *displays=found_list(session.found_displays,cls("Niantic.Holoholo.VNext","ChargeAttackDisplayVNext"),false,now,500,1000);
    void *objs[8]={};int n=0;const size_t count=displays?array_length(displays):0;
    for(size_t i=0;i<count&&n<8;++i)if(void *c=element(displays,i))if(alive(c))objs[n++]=c;
    if(n)verdict=pgr_smart_battle_shield(objs,n,left,PGR_TACTICS_TRAINING);
   }
   if(left>0&&verdict!=0){invoke(shield_m,modal.get());++session.shields;diag("shield used ("+std::to_string(left)+" left before, smart "+std::to_string(verdict)+")");}
   else if(left>0)diag("shield kept ("+std::to_string(left)+" left)");
  }
 }
 if(blocked)return;
 if(now-session.charge_ms>=1500){
  void *displays=found_list(session.found_displays,cls("Niantic.Holoholo.VNext","ChargeAttackDisplayVNext"),false,now,500,1000);
  const size_t n=displays?array_length(displays):0;
  // Every live button with whether it takes a press now; Smart battling picks (battle_tactics.h),
  // else the first ready one.
  void *objs[8]={};bool ready[8]={};int count=0,first_ready=-1;
  for(size_t i=0;i<n&&count<8;++i){
   void *c=element(displays,i);if(!c||!alive(c)||!active_in_hierarchy(c))continue;
   bool can=unbox<bool>(invoke(charged_m,c))&&unbox<bool>(invoke(visible_m,c));
   // Its button must take taps right now (as Auto Rocket checks), else the press does nothing.
   if(can){void *button=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(c,button_f,&button);
    can=button&&alive(button)&&unbox<bool>(call(button,"IsInteractable"));}
   objs[count]=c;ready[count]=can;if(can&&first_ready<0)first_ready=count;++count;
  }
  if(first_ready>=0){
   const int smart=pgr_smart_battle_pick_charge(objs,ready,count,PGR_TACTICS_TRAINING);
   int pick=smart;
   if(pick==-2||pick>=count||(pick>=0&&!ready[pick]))pick=first_ready;
   if(pick>=0){
    Root keep(objs[pick]);invoke(charge_m,keep.get());session.charge_ms=now;++session.charged;
    session.charge_display=std::move(keep);session.charge_check=true;
    if(session.charged<=3)diag("charged attack pressed ("+std::to_string(pick)+" of "+std::to_string(count)+", smart "+std::to_string(smart)+")");
    return;
   }
  }
 }
 // Leave the charged attack's own minigame alone for a few seconds: fast taps would cut into it.
 if(now-session.fast_ms<250||(session.charge_ms&&now-session.charge_ms<5000))return;
 void *gesture=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(gui,gesture_f,&gesture);if(!gesture||!alive(gesture))return;
 Root g(gesture);bool enabled=false;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(g.get(),enabled_f,&enabled);if(!enabled)return;
 void *tap=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(g.get(),tap_f,&tap);if(!tap)return;
 Root t(tap);void *args[]={t.get()};invoke(fast_m,g.get(),args);session.fast_ms=now;++session.taps;
}
bool is_obj_active(void *o){
 if(!alive(o))return false;
 if(fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(cls("UnityEngine","GameObject"),klass(o)))
  return unbox<bool>(call(o,"get_activeInHierarchy"));
 return active_in_hierarchy(o);
}
// The highest available league panel to battle in: Master -> Ultra -> Great -> any other unlocked
// league. Skips panels whose lock icon is active, whose button is not interactable, or that were
// already pressed without advancing to the party screen.
Root league_button(std::string &name,int &visible_panels){
 visible_panels=0;
 Root panels=objects_of(cls("Niantic.Holoholo.Combat.LeagueState","CombatLeaguePanel"));const size_t n=array_length(panels.get());
 Root pick;int best_rank=-1;std::string all;
 for(size_t i=0;i<n&&i<8;++i){
  void *p=element(panels.get(),i);if(!p||!active_in_hierarchy(p))continue;
  void *b=field<void*>(p,"leagueBackgroundButton");if(!b||!alive(b))continue;
  ++visible_panels;
  const std::string label=component_text(p);
  bool locked=false;
  try{void *lock=field<void*>(p,"leagueLockIcon");if(lock&&is_obj_active(lock))locked=true;}catch(const Failure&){}
  bool interactable=true;
  try{interactable=unbox<bool>(call(b,"IsInteractable"));}catch(const Failure&){}
  bool tried=false;
  for(const auto &t:session.tried_leagues)if(t==label){tried=true;break;}
  all+=label+(locked?"[locked]":"")+(interactable?"":"[disabled]")+(tried?"[tried]":"")+"; ";
  if(locked||!interactable||tried)continue;
  std::string lower=label;for(char &c:lower)c=char(c>='A'&&c<='Z'?c+32:c);
  int rank=0;
  if(lower.find("master")!=std::string::npos)rank=3;
  else if(lower.find("ultra")!=std::string::npos)rank=2;
  else if(lower.find("great")!=std::string::npos)rank=1;
  if(rank>best_rank){best_rank=rank;pick=Root(b);name=label;}
 }
 if(session.tried_leagues.empty()&&session.seen.find("league")==std::string::npos)diag("leagues: "+all);
 return pick;
}
// The open GuiController screens, for a stuck flow's diagnostic.
std::string open_screens(){
 static void *find=nullptr;if(!find)find=method(cls("UnityEngine","Resources"),"FindObjectsOfTypeAll",1);
 Root type=type_object(cls("Niantic.Holoholo.NUI","GuiController"));void *args[]={type.get()};Root arr(invoke(find,nullptr,args));
 std::string out;const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<400&&out.size()<600;++i){void *o=element(arr.get(),i);if(o&&alive(o)&&gui_state(o)==2)out+=class_name(o)+" ";}
 return out;
}
// Information cards the flow shows on the way (Battle League season, league rules): only an OK, so they
// are closed with their own back-button response.
bool close_info_cards(){
 const char *cards[][2]={{"Niantic.Holoholo.Combat.VsSeeker","GoBattleLeagueTutorialGuiController"},{"Niantic.Holoholo.Combat.PokemonPartyState","LeagueRuleTutorialGuiController"}};
 for(auto &c:cards){
  try{Root s=screen(cls(c[0],c[1]));if(s){call(s.get(),"TriggerBackButtonResponse");diag(std::string("closed ")+c[1]);return true;}}catch(const Failure&){}
 }
 return false;
}
enum LeaderStage {L_HUB=0,L_PICK,L_FLOW,L_BATTLE,L_RESOLVE,L_LEAVE};
void leader_stage(int stage,uint64_t now){session.lstage=stage;session.lstage_ms=now;session.last_tap=0;training_battle.store(stage==L_BATTLE,std::memory_order_release);}
void leader_fast_result(int state,Root &value){
 require(state==2&&value,"The game did not answer");
 std::string label,reward;enum_field(value.get(),"Result",&label);
 try{enum_field(value.get(),"RewardStatus",&reward);}catch(const Failure&){}
 const std::string loot=loot_summary(value.get());
 diag("fast leader training result "+label+(reward.empty()?std::string():" ("+reward+")")+(loot.empty()?std::string():" ["+loot+"]"));
 if(label!="Success"){finish("error","Training refused: "+label);return;}
 if(reward=="MaxRewardsReceived")finish("done","Trained with Blanche (daily reward already claimed)");
 else if(reward=="PlayerBagFull")finish("done","Trained with Blanche (bag full; no item reward)");
 else if(reward=="RewardsGranted")finish("done",loot.empty()?"Trained with Blanche (reward granted)":"Trained with Blanche ("+loot+")");
 else if(reward=="NoRewards")finish("skipped","No Team Leader reward");
 else if(reward=="RewardsEligible")finish("skipped","Eligible for a Team Leader reward; grant unconfirmed");
 else finish("error","Team Leader reward status unknown");
}
void leader_step(){
 if(session.command.options&LEADER_FAST){
  const std::vector<uint64_t> party=training_party(current_buddy(),false);
  if(party.size()!=pgr_npc_training::kPartySize){finish("error","Need 3 healthy, non-deployed Pokemon to train");return;}
  check_permission();
  submit(LEADER_FAST_WAIT,npc_training_request(party));
  status("running","Claiming Team Leader training");
  return;
 }
 const uint64_t now=clock_ms();
 if(session.lstage==L_HUB){
  // A battle or its results already up (a run started mid-battle): carry on from there.
  if(screen(cls("Niantic.Holoholo.Combat.UI","CombatVNextGuiController"))){session.leader="the Team Leader";leader_stage(L_BATTLE,now);return;}
  if(screen(cls("Niantic.Holoholo.Combat.Resolution","CombatResolveGuiController"),true)){session.leader="the Team Leader";leader_stage(L_RESOLVE,now);return;}
  if(screen(cls("Niantic.Holoholo.Combat.HubState","CombatHubGuiController"),true)||live(cls("Niantic.Holoholo.Combat.HubState.Training","NpcTrainerWidget"))){leader_stage(L_PICK,now);return;}
  if(session.last_tap&&now-session.last_tap<8000)return;
  if(session.hub_tries>=2){finish("error","The Battle screen did not open");return;}
  Root spawner=resolve("Niantic.Holoholo.Combat.HubState","ICombatHubSpawner");require(bool(spawner),"Battle hub unavailable");
  check_permission();void *args[]={nullptr};const bool opened=unbox<bool>(call(spawner.get(),"SpawnCombatHub",1,args));
  ++session.hub_tries;session.last_tap=now;diag("SpawnCombatHub "+std::to_string(opened));status("running","Opening the Battle screen");
  return;
 }
 // Each poll below runs several whole-scene searches on the game's main thread. On a slow phone they
 // took so long that polling four times a second starved the battle's own loading (28 s to start
 // against 6-7 s by hand). The next poll therefore waits at least four times as long as this one
 // took, which keeps the searches under a fifth of the main thread whatever the phone.
 struct FlowPace{bool on;uint64_t t;~FlowPace(){if(!on)return;const uint64_t end=clock_ms(),cost=end>t?end-t:0;++session.flow_polls;if(cost>session.flow_cost)session.flow_cost=cost;session.flow_ms=end+(cost*4>250?(cost*4<3000?cost*4:3000):250);}};
 if(session.lstage==L_FLOW&&now<session.flow_ms)return;
 FlowPace pace{session.lstage==L_FLOW,now};
 std::string heading;
 if(session.lstage!=L_BATTLE&&blocking_dialog(heading)){diag("dialog closed: "+heading);finish("error","Stopped: "+(heading.empty()?std::string("the game showed a dialog"):heading));return;}
 if(session.lstage==L_PICK){
  if(now-session.lstage_ms>20000){finish("error","No Team Leaders on the Battle screen");return;}
  // Just reopened the Battle screen: wait for it, not the leftover list.
  if(session.last_tap&&now-session.last_tap<8000&&!screen(cls("Niantic.Holoholo.Combat.HubState","CombatHubGuiController"),true))return;
  Root widgets=objects_of(cls("Niantic.Holoholo.Combat.HubState.Training","NpcTrainerWidget"));const size_t n=array_length(widgets.get());
  for(size_t i=0;i<n&&i<8;++i){
   void *w=element(widgets.get(),i);if(!w||!active_in_hierarchy(w))continue;
   Root keep(w);session.leader=component_text(w);if(session.leader.empty())session.leader="a Team Leader";
   check_permission();call(keep.get(),"OnClick");status("running","Challenging "+session.leader);leader_stage(L_FLOW,now);return;
  }
  return;
 }
 if(session.lstage==L_FLOW){
  if(screen(cls("Niantic.Holoholo.Combat.UI","CombatVNextGuiController"))){diag("battle started after "+std::to_string(now-session.lstage_ms)+" ms; "+std::to_string(session.flow_polls)+" polls, slowest "+std::to_string(session.flow_cost)+" ms");status("running","Battling "+session.leader);leader_stage(L_BATTLE,now);return;}
  if(now-session.lstage_ms>90000){diag("stuck; open screens: "+open_screens());finish("error","The training battle did not start ("+session.seen+")");return;}
  if(!session.stuck_logged&&now-session.lstage_ms>20000){session.stuck_logged=true;diag("still starting ("+session.seen+"); open screens: "+open_screens());}
  if(press_conversation()){if(session.seen.size()<200)session.seen+="talk ";return;}
  // A Team Leader list left loaded by an earlier battle (the Battle screen itself closed) takes the
  // tap and does nothing. Nothing came up and no Battle screen is open: open it and pick again.
  if(session.seen.empty()&&now-session.lstage_ms>10000&&session.hub_tries<2&&
     !screen(cls("Niantic.Holoholo.Combat.HubState","CombatHubGuiController"),true)){
   diag("challenge did nothing; opening the Battle screen");session.stuck_logged=false;session.last_tap=0;
   Root spawner=resolve("Niantic.Holoholo.Combat.HubState","ICombatHubSpawner");require(bool(spawner),"Battle hub unavailable");
   check_permission();void *args[]={nullptr};const bool opened=unbox<bool>(call(spawner.get(),"SpawnCombatHub",1,args));
   ++session.hub_tries;diag("SpawnCombatHub "+std::to_string(opened));status("running","Opening the Battle screen");
   leader_stage(L_PICK,now);session.last_tap=now;return;
  }
  if(session.last_tap&&now-session.last_tap<2000)return;
  if(close_info_cards()){session.last_tap=now;if(session.seen.size()<200)session.seen+="info ";return;}
  if(Root s=screen(cls("Niantic.Holoholo.Combat.NpcTrainers","NpcTrainerInterstitialGui"))){
   check_permission();call(s.get(),"PressChallenge");session.last_tap=now;session.seen+="challenge ";return;
  }
  if(Root w=live(cls("Niantic.Holoholo.Combat.PokemonPartyState","CombatPokemonPartyWidget"))){
   // A slow phone keeps the party screen up while the battle loads (24 s seen on a Galaxy A04s), so wait well past that.
   if(session.submits>=3){if(now-session.last_tap>45000)finish("error","The battle party could not start; heal or revive your Pokémon");return;}
   check_permission();call(w.get(),"SubmitButtonPressed");++session.submits;session.last_tap=now;session.seen+="party ";return;
  }
  if((!session.league_ms||now-session.league_ms>3500)&&live(cls("Niantic.Holoholo.Combat.LeagueState","CombatLeagueWidget"))){
   if(session.league_ms&&!session.last_league.empty())session.tried_leagues.push_back(session.last_league);
   std::string name;int visible_panels=0;Root b=league_button(name,visible_panels);
   if(b){
    check_permission();call(b.get(),"Press");
    session.last_tap=session.league_ms=now;session.last_league=name;session.league=name;
    if(session.seen.size()<200)session.seen+="league ";
    diag("trying league: "+name);
    return;
   }
   if(visible_panels>0){finish("error","No eligible training league available");return;}
  }
  return;
 }
 if(session.lstage==L_BATTLE){
  session.searched=false;
  if(found_screen(session.found_resolve,cls("Niantic.Holoholo.Combat.Resolution","CombatResolveGuiController"),true,now,1000,1000)){
   diag("battle over: "+std::to_string(session.taps)+" fast taps, "+std::to_string(session.charged)+" charged attacks, "+std::to_string(session.shields)+" shields");
   status("running","Battle over");leader_stage(L_RESOLVE,now);return;
  }
  if(now-session.lstage_ms>420000){finish("error","The training battle took too long");return;}
  Root gui=found_screen(session.found_gui,cls("Niantic.Holoholo.Combat.UI","CombatVNextGuiController"),false,now,250,3000);
  if(gui)fight(gui.get(),now);
  if(now-session.status_ms>=20000){session.status_ms=now;status("running","Battling "+session.leader);}
  return;
 }
 if(session.lstage==L_RESOLVE){
  Root r=screen(cls("Niantic.Holoholo.Combat.Resolution","CombatResolveGuiController"),true);
  if(!r){leader_stage(L_LEAVE,now);return;}
  if(now-session.lstage_ms<4000||(session.last_tap&&now-session.last_tap<4000))return;
  if(now-session.lstage_ms>60000){finish("error","The battle results did not close");return;}
  call(r.get(),"CloseButtonPressed");session.last_tap=now;return;
 }
 if(session.lstage==L_LEAVE){
  if(press_conversation())return;
  Root hub=screen(cls("Niantic.Holoholo.Combat.HubState","CombatHubGuiController"));
  if(!hub||now-session.lstage_ms>30000){
   finish("done","Trained with "+session.leader+(session.league.empty()?"":" in "+session.league)+(hub?"; close the Battle screen":""));return;
  }
  if(session.last_tap&&now-session.last_tap<3000)return;
  call(hub.get(),"TriggerBackButtonResponse");session.last_tap=now;
 }
}

void poll(){
 Root value;int32_t number=0;const int state=promise_state(session.promise.get(),&value,&number);
 if(state==0){if(clock_ms()-session.since>=20000)finish("error","No answer from the game; not retried");return;}
 session.promise.reset();session.reflection.reset();const Wait wait=session.wait;session.wait=NONE;
 switch(wait){
  case BUY:box_result(state,number);break;
  case STATS:case PET:case FEED:case CHECK_PHOTO:case SNAPSHOT:case PHOTOBOMB:case BUDDY_BATTLE:case SWAP:session.wait=wait;buddy_result(state,value);if(session.active&&!session.promise)session.wait=NONE;break;
  case MEGA_EVOLVE:mega_result(state,value);break;
  case RAID_PASS:raid_result(state,value);break;
  case QUEST:stamp_result(state,value);break;
  case LEADER_FAST_WAIT:leader_fast_result(state,value);break;
  default:break;
 }
}
void advance(){
 switch(session.command.step){
  case BOX:box_step();break;
  case BUDDY:buddy_step();break;
  case MEGA:mega_step();break;
  case RAID:raid_step();break;
  case STAMP:stamp_step();break;
  case LEADER:leader_step();break;
  case INCENSE:incense_step();break;
  default:finish("skipped","Not available yet");break;
 }
}
}  // namespace

void pgr_dailies_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 try{
  auto p=permission();
  if(!session.active){
   if(!p.valid||p.command.token==finished_token)return;
   if(!p.allowed)return;
   owner=tid;md=metadata;require(md,"Shared metadata unavailable");
   auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");
   session.command=p.command;session.active=true;session.started=clock_ms();
   session.player=resolve("Niantic.Holoholo","IPlayerService");require(bool(session.player),"Player service unavailable");
   session.account=text(call(session.player.get(),"get_PlayerId"));require(!session.account.empty(),"Account identity unavailable");
   status("running","Starting");
  }
  // A command that is gone or changed stops the step. An unreadable sample (the transport mid-update)
  // only does after 3 s, so a long battle is not cut off by one torn read.
  if(!p.valid){if(!session.invalid_ms)session.invalid_ms=clock_ms();else if(clock_ms()-session.invalid_ms>3000&&!session.canceled){diag("stopping: command unreadable for 3 s");session.canceled=true;}}
  else{
   session.invalid_ms=0;
   // The ready flag (slot 12) follows the gift services, which a long battle can take away; a
   // training battle already under way only stops when the command itself changes.
   const bool ready_needed=!(session.command.step==LEADER&&!(session.command.options&LEADER_FAST)&&session.lstage>=L_FLOW);
   if((ready_needed&&!p.allowed)||p.command.token!=session.command.token||p.command.step!=session.command.step){
    if(!session.canceled)diag(std::string("stopping: ")+(!p.allowed?"not ready":"command changed"));
    session.canceled=true;
   }
  }
  if(session.promise){poll();return;}
  if(session.canceled){finish("stopped","Stopped");return;}
  const uint64_t limit=session.command.step==LEADER?600000u:session.command.step==BUDDY&&(session.command.options&CYCLE)?1200000u:180000u;
  if(session.command.step==MEGA&&session.mega_scanned){
   if(session.mega.stalled(clock_ms())){finish("error","No Mega Evolution progress for 3 minutes");return;}
  }else if(clock_ms()-session.started>=limit){finish("error","Step took too long; stopped");return;}
  if(clock_ms()<session.next)return;
  advance();
 }catch(const Failure &e){finish("error",e.where);}catch(...){finish("error","Stopped: native failure");}
}
bool pgr_dailies_training_battle(){return training_battle.load(std::memory_order_acquire);}
void pgr_dailies_stop(){
 if(owner&&owner!=uint64_t(gettid()))return;
 session.canceled=true;if(!busy&&session.active)finish("stopped","Stopped");
}
