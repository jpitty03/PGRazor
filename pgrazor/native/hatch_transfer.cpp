#include "hatch_transfer.h"
#include "automation_map.h"
#include "evolve_transfer.h"
#include "evolve_transfer_policy.h"
#include "game_bindings.h"
#include "menu_visibility.h"
#include "pvp_keep.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "scene_cache.h"
#include "shared_host.h"
#include "shared_metadata.h"
#include "transfer_execution.h"
#include "transfer_facts.h"
#include "transfer_policy.h"
#include <android/log.h>
#include <cstdio>
#include <cstring>
#include <deque>
#include <dlfcn.h>
#include <set>
#include <string>
#include <time.h>
#include <unistd.h>
#include <vector>

// See hatch_transfer.h. Reads only: the storage scan copies get_AllPokemon once (as Smart healing does)
// and reads three fields of each entry. The only action is the shared broker's release, re-decided there.
namespace {
using namespace pgr_shared_meta;
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
bool initialized=false,busy=false,faulted=false;uint64_t owner=0;
uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
template<class F>F fn(const void *p){require(p,"missing runtime export");return reinterpret_cast<F>(const_cast<void*>(p));}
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
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api,"metadata API");
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space=ns;q.name=name;q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult out{};require(api->resolve_class(&q,&out)==0,name);return const_cast<void*>(out.klass);
}
std::string typename_of(void *type){char *p=fn<char*(*)(void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
void *method(void *k,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);return m;}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(klass(o),name,n),o,args);}
template<class T>T unbox(void *o){require(o,"null result");T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");memcpy(&v,p,sizeof(v));return v;}
void *h(unsigned id){return const_cast<void*>(md->opt_handles[id]);}
Root type_object(void *k){return Root(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k)));}
Root resolve(void *contract){
 Root map(pgr_scene_map(h(H_IL_MAP),h(H_IL_FIND_M)));if(!map)return {};
 Root container(invoke(h(H_IL_CONTAINER_M),map.get()));if(!container)return {};
 Root target=type_object(contract);void *resolve_args[]={target.get()};return Root(invoke(h(H_IL_RESOLVE_M),container.get(),resolve_args));
}
void *field_info(void *k,const char *name,const char *type){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);
 require(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))==type,name);
 require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);return f;
}
size_t offset_of(void *k,const char *name,const char *type){
 const size_t at=fn<size_t(*)(void*)>(exp("field_get_offset"))(field_info(k,name,type));require(at>=0x10&&at<0x1000,name);return at;
}
// A field the game may drop in a later version: 0 (not checked) when missing or of another type.
size_t optional_offset(void *k,const char *name,const char *type){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);if(!f)return 0;
 if(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))!=type||(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10))return 0;
 const size_t at=fn<size_t(*)(void*)>(exp("field_get_offset"))(f);return at>=0x10&&at<0x1000?at:0;
}
template<class T>T at(void *o,size_t off){T v{};memcpy(&v,static_cast<char*>(o)+off,sizeof(v));return v;}
bool has_text(void *o,size_t off){void *s=at<void*>(o,off);return s&&at<int32_t>(s,0x10)>0;}  // System.String length
std::string string(void *o){
 if(!o)return {};const int n=at<int32_t>(o,0x10);require(n>=0&&n<=256,"string bound");
 std::string s;for(int i=0;i<n;++i){const uint16_t c=at<uint16_t>(o,0x14+size_t(i)*2);s+=c<128?char(c):'?';}return s;
}
Root reference(void *o,const char *name,const char *prefix){
 auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);
 void *ft=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);require(typename_of(ft).find(prefix)==0,name);
 void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return Root(v);
}

const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}
void event(const std::string &json){auto tr=transport();if(!tr)return;PgrRuntimeTransportString s[]={{"hatch-transfer",14},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,s,2);}
void note(const char *phase,const std::string &message,int species=0){
 std::string json=std::string("{\"phase\":\"")+phase+"\",\"message\":\""+message+"\"";if(species)json+=",\"species\":"+std::to_string(species);event(json+"}");
}
void toast(const std::string &message){auto tr=transport();if(!tr)return;PgrRuntimeTransportString s{message.c_str(),uint32_t(message.size())};tr->emit(56,nullptr,0,&s,1);}

// The auto-transfer settings a catch uses (same slots as evolve-before-transfer), read from one snapshot.
struct Settings {bool valid=false,on=false,keep_all=false,map=false;int32_t protect=2047;uint32_t keep_iv=0;std::vector<int32_t> keep;};
Settings settings(bool lists){
 Settings s;auto tr=transport();if(!tr)return s;
 PgrRuntimeTransportSample a{},z{};static char text[10001];uint32_t n=0;int allowed=0,keep_all=0,active=0,ready=0,map=0;
 if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return s;
 if(tr->get_bool(5,&allowed)||tr->get_bool(35,&keep_all)||tr->get_int(8,&s.protect)||s.protect<0||s.protect>PGR_TRANSFER_PROTECT_MASK)return s;
 tr->get_bool(3,&active);tr->get_bool(16,&ready);tr->get_bool(38,&map);
 if(lists){
 std::set<int> keep;if(tr->get_string(4,text,sizeof(text)-1,&n)||n>=sizeof(text)||!pgr_evolve_transfer::species_list(text,n,keep))return s;
 s.keep.assign(keep.begin(),keep.end());
 // Keep-IV cutoff, string slot 25; missing or malformed keeps the original 90%.
 if(tr->get_string(25,text,sizeof(text)-1,&n)==0&&n<sizeof(text))s.keep_iv=pgr_transfer_keep_iv_parse(text,n);
 }
 if(tr->sample(&z)||!z.snapshot_fresh||z.fault||a.snapshot_seq!=z.snapshot_seq)return s;
 s.valid=true;s.on=allowed&&active&&ready;s.keep_all=keep_all;s.map=pgr_automation_map_ready(s.on,map!=0);return s;
}

// The catch path's kept labels (encounter_host.cpp kept_label), for the policy's reason codes.
std::string kept_label(int code,uint32_t keep_iv){
 switch(code){
  case 1:return "Keep All is on";case 4:return "on your keep list";case 8:return "favorite";
  case 9:return "IV "+std::to_string(pgr_transfer_keep_iv_percent(keep_iv))+"%+";case 10:return "legendary / mythical";case 11:return "shiny";
  case 12:return "event";case 13:return "background";case 14:return "XXS";case 15:return "XXL";
  case 19:return "0% IV";case 20:return "costume";case 21:return "shadow";case 22:return "Dynamax";case 23:return "Gigantamax";
  case 24:return "raid";case 25:return "research";case 26:return "unverified form";case 27:return "Max Battle";case 28:return "hatched";case 29:return "GBL reward";case 30:return "Meltan";
  default:return "could not be checked ("+std::to_string(code)+")";
 }
}
constexpr uint64_t kScanMs=5000,kGapMs=1500,kBusyRetryMs=1000,kReleaseMs=15000,kSettleMs=3000,kFallbackSettleMs=8000;
struct Fields {size_t id=0,egg=0,hatched=0,species=0,favorite=0,bad=0,fort=0,station=0,component=0,fusion=0,training=0,escrow=0;};
struct State {
 Root bag,gm,player,buddy;std::string account;void *pokemon_class=nullptr;Fields f;
 pgr_hatch_transfer::Tracker tracker;std::deque<std::pair<uint64_t,uint64_t>> queue;  // id, when found
 uint64_t next_scan=0,next_action=0,token=0,token_id=0,since=0;int token_species=0;bool done=false,ok=false;
} st;

void forget(){st.tracker.reset();st.queue.clear();}
// A hatch waits until the hatch screens and the hatched Pokemon's page are gone: the map controls on top
// with nothing over them for 3 s, so a page never shows a Pokemon that was already released. Without
// that observer it waits 8 s after it was found and relies on the map check alone.
bool settled(uint64_t now,uint64_t found){
 const int64_t clear=pgr_menu_map_clear_ms();
 if(clear<0)return now-found>=kFallbackSettleMs;
 return clear>=int64_t(kSettleMs)&&now-found>=kSettleMs;
}
void prepare(){
 if(!st.pokemon_class){
  void *k=cls("Holoholo.Rpc","PokemonProto");Fields f;
  f.id=offset_of(k,"id_","System.UInt64");f.egg=offset_of(k,"isEgg_","System.Boolean");f.hatched=offset_of(k,"hatchedFromEgg_","System.Boolean");
  f.species=offset_of(k,"pokemonId_","System.Int32");f.favorite=offset_of(k,"favorite_","System.Boolean");
  f.fort=offset_of(k,"deployedFortId_","System.String");f.station=offset_of(k,"deployedStationId_","System.String");
  f.bad=optional_offset(k,"isBad_","System.Boolean");f.component=optional_offset(k,"isComponent_","System.Boolean");
  f.fusion=optional_offset(k,"isFusion_","System.Boolean");f.training=optional_offset(k,"isActivelyTraining_","System.Boolean");
  f.escrow=optional_offset(k,"inEscrow_","System.Boolean");
  st.f=f;st.pokemon_class=k;
 }
 if(!st.bag||!st.player||!st.buddy||!st.gm){
  st.bag=resolve(cls("Niantic.Holoholo","IPokemonBag"));st.player=resolve(cls("Niantic.Holoholo","IPlayerService"));
  st.buddy=resolve(cls("Niantic.Holoholo.Buddy","IBuddyPokemonService"));
  require(st.bag&&st.player&&st.buddy,"Pokemon storage unavailable");
  st.gm=reference(st.bag.get(),PGR_GAME_BATCH_EVOLUTION_CPP_ERIK_NAME,"IGameMasterData");require(bool(st.gm),"Game data unavailable");
 }
 // A different account starts a new record: its storage was never seen.
 const std::string account=string(call(st.player.get(),"get_PlayerId"));require(!account.empty(),"Account unavailable");
 if(account!=st.account){forget();st.account=account;}
}
bool flag(void *p,size_t off){return off&&at<bool>(p,off);}
// The game's own holds, checked again on the live entry: eggs, favorites, fusion parts, trade escrow,
// training, defenders and the buddy are never released.
const char *held(void *p,uint64_t id){
 if(flag(p,st.f.egg))return "Egg";
 if(flag(p,st.f.favorite))return "Favorite";
 if(flag(p,st.f.bad)||flag(p,st.f.component)||flag(p,st.f.fusion)||flag(p,st.f.training)||flag(p,st.f.escrow))return "Held by the game";
 if(has_text(p,st.f.fort)||has_text(p,st.f.station))return "Defender";
 void *args[]={&id};if(unbox<bool>(call(st.buddy.get(),"GetIsBuddy",1,args)))return "Buddy";
 if(unbox<bool>(call(p,"get_HasBeenTraded")))return "Traded";
 return nullptr;
}
void scan(){
 Root all(call(st.bag.get(),"get_AllPokemon"));require(bool(all),"Pokemon storage list unavailable");
 void *k=klass(all.get());
 const int n=unbox<int32_t>(invoke(method(k,"get_Count",0),all.get()));require(n>=0&&n<=30000,"Pokemon storage size");
 Root array(fn<void*(*)(void*,uintptr_t)>(exp("array_new"))(st.pokemon_class,uintptr_t(n)));require(bool(array),"storage copy");
 int zero=0;void *args[]={array.get(),&zero};invoke(method(k,"CopyTo",2),all.get(),args);
 const bool first=!st.tracker.has_baseline();
 auto fresh=st.tracker.observe([&](auto visit){
  for(int i=0;i<n;++i){
   void *p=at<void*>(array.get(),0x20+size_t(i)*8);if(!p||klass(p)!=st.pokemon_class)continue;
   if(at<bool>(p,st.f.hatched)&&!at<bool>(p,st.f.egg))visit(at<uint64_t>(p,st.f.id));
  }
 });
 if(first)note("ready","Watching hatches");
 const uint64_t found=clock_ms();for(uint64_t id:fresh)if(st.queue.size()<64)st.queue.push_back({id,found});
}
// One hatched Pokemon: the catch rules, then evolve-before-transfer or the broker release.
void process(uint64_t id){
 const Settings s=settings(true);if(!s.valid||!s.on){st.queue.push_front({id,0});return;}
 void *lookup[]={&id};Root p(call(st.bag.get(),"GetPokemon",1,lookup));
 if(!p||klass(p.get())!=st.pokemon_class||at<uint64_t>(p.get(),st.f.id)!=id)return;  // already gone
 const int species=at<int32_t>(p.get(),st.f.species);
 if(const char *why=held(p.get(),id)){note("kept",std::string("Kept hatch: ")+why,species);return;}
 if(s.keep_all){note("kept","Kept hatch: Keep all",species);return;}
 if(s.protect&PGR_TRANSFER_KEEP_HATCHED){note("kept","Kept hatch: Keep hatched Pokémon",species);return;}
 auto facts=static_cast<const PgrTransferFactsApi*>(pgrazor_transfer_facts_api(1));
 auto policy=static_cast<const PgrTransferApi*>(pgrazor_transfer_policy_api(1));
 auto broker=static_cast<const PgrSharedHostTransferApi*>(pgrazor_shared_host_api(2));
 require(facts&&policy&&broker&&broker->ready,"Transfer service unavailable");
 PgrTransferFactsRequest req{1,sizeof(req),owner,2500,id,p.get(),st.gm.get(),uint32_t(s.protect),0};PgrTransferFactsOut out{};
 if(facts->inspect(&req,&out)!=1||out.species!=species){note("kept","Kept hatch: facts unavailable",species);return;}
 // Keep the origin on the request so a settings change during this check is
 // honored by the final transfer gate and any queued evolution.
 PgrTransferInput input{1,sizeof(input),out.attack,out.defense,out.stamina,out.species,uint32_t(s.protect),out.known,out.flags|PGR_TF_FLAG_HATCHED,0,uint32_t(s.keep.size()),s.keep_iv,s.keep.data()};
 if(const int reason=policy->decide(&input)){note("kept","Kept hatch: "+kept_label(reason,s.keep_iv),species);return;}
 char why[128]{};
 if(pgr_level_keep&&pgr_level_keep(p.get(),s.keep_iv,out.species,owner,why,sizeof(why))>0){note("kept",std::string("Kept hatch: ")+why,species);return;}
 if(!pgr_pvp_keep){note("kept","Kept hatch: PvP keep unavailable",species);return;}
 if(pgr_pvp_keep(p.get(),out.attack,out.defense,out.stamina,out.species,owner,why,sizeof(why))>0){note("kept",std::string("Kept hatch: ")+why,species);return;}
 if(!broker->ready()){st.queue.push_front({id,0});st.next_action=clock_ms()+kBusyRetryMs;return;}
 PgrTransferExecRequest request{1,sizeof(request),id,0,owner,st.bag.get(),p.get(),input};
 const int evolve=pgr_evolve_transfer_offer(&request,true);
 if(evolve==1){note("queued","Hatch queued to evolve before transfer",species);return;}
 if(evolve==2){note("kept","Kept hatch: evolve/transfer",species);return;}
 // The token slot is passed directly: a synchronous release observer may complete inside submit().
 st.token_id=id;st.token_species=species;st.done=false;st.ok=false;st.since=clock_ms();
 const int rc=broker->submit(&request,&st.token);
 if(!st.token){
  st.token_id=0;
  if(rc==-2){st.queue.push_front({id,0});st.next_action=clock_ms()+kBusyRetryMs;return;}  // a catch transfer is running
  note("kept",rc==0?"Kept hatch: transfer rules changed":"Kept hatch: transfer refused",species);return;
 }
 note("requested","Hatch transfer requested",species);
}
void follow(){
 if(st.done){
  if(st.ok){note("transferred","Transferred hatched Pokemon",st.token_species);toast("Transferred hatched Pokémon");}
  else note("error","Hatch transfer failed; not retried",st.token_species);
  st.token=0;st.token_id=0;return;
 }
 if(clock_ms()-st.since>=kReleaseMs){note("error","Hatch transfer unconfirmed; not retried",st.token_species);st.token=0;st.token_id=0;}
}
}  // namespace

void pgr_hatch_transfer_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||faulted||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 const Settings s=settings(false);const uint64_t now=clock_ms();
 try{
  // When protection ends, record all existing hatches as the new baseline.
  // Clear waiting hatches even if a previous transfer is still in flight.
  const bool watch=s.on&&!(s.protect&PGR_TRANSFER_KEEP_HATCHED);
  if(s.valid&&!watch&&(st.tracker.has_baseline()||!st.queue.empty()))forget();
  if(st.token){if(initialized)follow();return;}
  if(!s.valid||!watch)return;
  if(!initialized){
   auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);
   require(api&&api->snapshot(&boot)==0,"runtime unavailable");md=metadata;require(md,"shared metadata");owner=tid;initialized=true;
  }
  require(fn<void*(*)()>(boot.runtime.thread_current)()!=nullptr,"owner thread not attached");
  if(!s.map)return;
  const bool scan_due=now>=st.next_scan,act_due=!st.queue.empty()&&now>=st.next_action&&settled(now,st.queue.front().second)&&!pgr_evolve_transfer_busy();
  if(!scan_due&&!act_due)return;  // managed calls only when a read or a release is due
  prepare();
  if(scan_due){st.next_scan=now+kScanMs;scan();}
  if(act_due&&!st.queue.empty()){
   const uint64_t id=st.queue.front().first;st.queue.pop_front();st.next_action=now+kGapMs;process(id);
  }
 }catch(const Failure &f){
  st.bag.reset();st.player.reset();st.buddy.reset();st.gm.reset();st.next_scan=now+kScanMs*4;
  note("error",std::string("Hatch transfer paused: ")+f.where);
 }catch(...){faulted=true;note("error","Hatch transfer stopped after an unexpected error");}
}
void pgr_hatch_transfer_stop(uint64_t tid){
 if(!initialized||tid!=owner||tid!=uint64_t(gettid()))return;
 forget();st.token=0;st.token_id=0;st.bag.reset();st.player.reset();st.buddy.reset();st.gm.reset();st.account.clear();
}
bool pgr_hatch_transfer_event(const PgrTransferExecEvent *e){
 if(!e||!initialized||uint64_t(gettid())!=owner||!st.token||e->token!=st.token)return false;
 if(e->kind!=PGR_TX_EVENT_REQUEST){st.done=true;st.ok=e->kind==PGR_TX_EVENT_COMPLETE&&(e->aux&1);}
 return true;
}
