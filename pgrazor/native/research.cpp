#include "research.h"
#include "hook_engine.h"
#include "scene_cache.h"
#include "game_bindings.h"
#include "research_policy.h"
#include "shared_metadata.h"
#include "runtime_bootstrap.h"
#include "runtime_transport.h"
#include "vgp_results.h"
#include "vgp_aux.h"
#include <algorithm>
#include <atomic>
#include <cctype>
#include <cstdlib>
#include <dlfcn.h>
#include <unistd.h>
#include <time.h>
#include <cstring>
#include <map>
#include <set>
#include <string>
#include <vector>
// Story research (Special and Timed) is claimed part by part and then page by page when ticked, and a
// "take a snapshot" task, in field or story research, can be completed with the buddy or a wild Pokemon on
// the map. Open throw, berry and unrestricted evolution tasks use new catches.
// Field research automation: claims completed field research, removes field research whose template
// the player selected, and optionally catches the waiting research reward encounters without the
// encounter screen. Every request goes through the game's own quest services or RPC handler, one at a
// time. The field research catalog (template, localized task text, reward) is published for the
// settings list. Caught Pokemon go through the VGP transfer handoff, honoring Keep All.
extern "C" int pgr_research_transfer_caught(uint64_t,uint64_t,uint64_t,uint64_t,uint64_t,uint64_t,int);
extern "C" void pgr_catch_record(void*,void*,const char*) __attribute__((weak));  // live map record (auto_raid.cpp)
namespace {
using namespace pgr_shared_meta;
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(void *p){require(p,"missing runtime export");return reinterpret_cast<F>(p);}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
uint64_t owner=0;bool busy=false,ready=false;
constexpr uint64_t kScanMs=5000,kOffScanMs=15000,kRetryMs=10000,kTimeoutMs=20000,kGapMs=1500,kWindowMs=600000;
// Claims, removals and encounter catches all count; an event that hands out a task per stop needs room.
constexpr unsigned kMaxQuests=200,kMaxActionsPerWindow=80;
uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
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
std::string class_name(void *o){return fn<const char*(*)(void*)>(exp("class_get_name"))(klass(o));}
void *cls(const char *ns,const char *name){
 static std::map<std::string,void*> cache;std::string key=std::string(ns)+"."+name;auto it=cache.find(key);if(it!=cache.end())return it->second;
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api,"metadata API");
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space=ns;q.name=name;q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult out{};require(api->resolve_class(&q,&out)==0,name);return cache[key]=const_cast<void*>(out.klass);
}
std::string typename_of(void *type){char *p=fn<char*(*)(void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
void *field_info(void *o,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);return f;}
std::string field_type(void *o,const char *name){return typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(field_info(o,name)));}
template<class T>T field(void *o,const char *name,const char *type){require(field_type(o,name)==type,name);T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,field_info(o,name),&v);return v;}
template<class T>void put(void *o,const char *name,const char *type,T value){require(field_type(o,name)==type,name);fn<void(*)(void*,void*,void*)>(boot.runtime.field_set_value)(o,field_info(o,name),&value);}
void put_object(void *o,const char *name,const char *type,void *value){require(field_type(o,name)==type,name);fn<void(*)(void*,void*,void*)>(exp("field_set_value_object"))(o,field_info(o,name),value);}
void *object_field(void *o,const char *name,const char *type){return field<void*>(o,name,type);}
// The enum value plus its class, so literals are read from the game instead of guessed.
int enum_field(void *o,const char *name,const char *type,void **enum_class){
 void *f=field_info(o,name);void *t=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);require(typename_of(t)==type,name);
 void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(t);require(k&&fn<bool(*)(void*)>(exp("class_is_enum"))(k),name);
 if(enum_class)*enum_class=k;int v=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;
}
int literal(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)==0x8050,name);int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);return n;}
std::string literal_name(void *k,int value){void *iter=nullptr;
 while(auto f=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(k,&iter)){
  if((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)!=0x8050)continue;int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);
  if(n==value)return fn<const char*(*)(void*)>(exp("field_get_name"))(f);}
 return "Unknown "+std::to_string(value);}
void *method(void *o,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(klass(o),name,count);require(m,name);require(fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==unsigned(count),name);return m;}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(o,name,n),o,args);}
template<class T>T unbox(void *o){require(o,"boxed value");T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");std::memcpy(&v,p,sizeof(v));return v;}
// UTF-16 managed string to UTF-8, bounded.
std::string text(void *o){
 if(!o)return {};require(klass(o)==cls("System","String"),"string identity");
 int n=fn<int(*)(void*)>(exp("string_length"))(o);require(n>=0&&n<=512,"string bound");auto p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(o);
 std::string s;for(int i=0;i<n;i++){uint32_t c=p[i];
  if(c>=0xd800&&c<0xdc00&&i+1<n&&p[i+1]>=0xdc00&&p[i+1]<0xe000){c=0x10000+((c-0xd800)<<10)+(p[i+1]-0xdc00);++i;}
  else if(c>=0xd800&&c<0xe000)c=0xfffd;
  if(c<0x80)s+=char(c);else if(c<0x800){s+=char(0xc0|c>>6);s+=char(0x80|(c&63));}
  else if(c<0x10000){s+=char(0xe0|c>>12);s+=char(0x80|(c>>6&63));s+=char(0x80|(c&63));}
  else{s+=char(0xf0|c>>18);s+=char(0x80|(c>>12&63));s+=char(0x80|(c>>6&63));s+=char(0x80|(c&63));}}
 return s;}
Root managed_string(const std::string &s){return Root(fn<void*(*)(const char*)>(boot.runtime.string_new)(s.c_str()));}
void *h(unsigned id){return const_cast<void*>(md->opt_handles[id]);}
Root type_object(void *k){return Root(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k)));}
Root resolve(const char *ns,const char *name){
 Root map(pgr_scene_map(h(H_IL_MAP),h(H_IL_FIND_M)));if(!map)return {};
 Root container(invoke(h(H_IL_CONTAINER_M),map.get()));if(!container)return {};
 Root target=type_object(cls(ns,name));void *resolve_args[]={target.get()};return Root(invoke(h(H_IL_RESOLVE_M),container.get(),resolve_args));
}
int count(void *list,unsigned cap){int n=unbox<int>(call(list,"get_Count"));require(n>=0&&unsigned(n)<=cap,"collection bound");return n;}
Root item(void *list,int index){void *args[]={&index};return Root(call(list,"get_Item",1,args));}
std::string quote(const std::string &s){std::string out="\"";for(unsigned char c:s){if(c=='"'||c=='\\')out+='\\';if(c>=32)out+=char(c);}return out+'"';}
const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}
void event(const std::string &json){auto tr=transport();if(!tr)return;PgrRuntimeTransportString strings[]={{"research",8},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,strings,2);}
void status(const char *phase,const std::string &message,const std::string &templ=""){
 event("{\"kind\":\"research\",\"phase\":"+quote(phase)+",\"template\":"+quote(templ)+",\"message\":"+quote(message)+"}");}
// The snapshot config, read between two equal fresh samples. Invalid or stale means no actions.
pgr_research::Config config(){
 pgr_research::Config c;auto tr=transport();if(!tr)return c;PgrRuntimeTransportSample a{},z{};
 if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return c;
 static char s[pgr_research::kMaxTemplates*(pgr_research::kMaxTemplateBytes+1)+16];uint32_t n=0;
 if(tr->get_string(13,s,sizeof(s),&n)||n>=sizeof(s))return c;
 if(tr->sample(&z)||!z.snapshot_fresh||z.fault||a.snapshot_seq!=z.snapshot_seq)return c;
 pgr_research::Config parsed;if(n&&pgr_research::parse(s,n,parsed))c=parsed;return c;
}
// VGP+ ball, throw rating and curveball (transport slot 7: <version>;enabled;ball;berry;premium;cp;level;grade;curve;...).
// The first nine fields are the same in versions 1 to 6 (see smart_catch.h); later fields such as VGP+
// auto ball are not applied here. An unknown version keeps the defaults.
struct Throw {int ball=1,grade=3;bool curve=true;};
Throw throw_settings(){
 Throw t;auto tr=transport();char s[4097];uint32_t n=0;if(!tr||tr->get_string(7,s,sizeof(s),&n)||n>=sizeof(s))return t;
 std::vector<int> v;std::string part;
 for(uint32_t i=0;i<=n&&v.size()<9;i++){if(i==n||s[i]==';'){v.push_back(part.empty()||part.size()>6?-1:std::atoi(part.c_str()));part.clear();}else part+=s[i];}
 if(v.size()==9&&v[0]>=1&&v[0]<=6){if(v[2]>=1&&v[2]<=3)t.ball=v[2];if(v[7]>=0&&v[7]<=3)t.grade=v[7];if(v[8]==0||v[8]==1)t.curve=v[8]==1;}
 return t;
}
bool keep_all(){auto tr=transport();int v=0;return tr&&tr->get_bool(35,&v)==0&&v==1;}
enum Encounter {E_IDLE,E_BEGIN,E_CATCH,E_TRANSFER};
enum class RewardHandling {Automatic,Manual};
constexpr int kMaxThrows=12;constexpr uint64_t kTransferMs=20000;
struct State {
 Root quests,rpc,i18n,player;std::string account;
 Encounter enc=E_IDLE;Root encounter,catch_response,pokemon_bag,send_reflection;void *send_method=nullptr;
 std::string enc_id;uint64_t enc_pokemon=0;int throws=0;Throw ball;
 std::set<std::string> blocked;bool enc_story=false;  // claims refused until a reward encounter is caught
 std::map<std::string,RewardHandling> reward_handling;
 int challenge=-1,active=-1,completed=-1;
 pgr_research::EvolutionGate evolutions;uint64_t evolution_scan=0;
 std::string story_dump,pending_what;bool snapping=false,story_failed=false,snap_wild=false;
 Root snap_reflection;void *snap_method=nullptr;
 Root promise;pgr_research::Action pending=pgr_research::NONE;std::string pending_templ;uint64_t since=0;
 std::set<std::string> handled;      // quest instances requested (or given up on); not requested again
 std::string pending_id;std::map<std::string,int> failed;std::map<std::string,uint64_t> not_before;  // removal retries
 std::map<std::string,std::string> labels;  // template -> "task text|reward", localized once
 std::string catalog;uint64_t next_scan=0,next_action=0,retry=0,window=0,recheck=0;unsigned actions=0;
 bool claims_waiting=false;  // logged once each time claims start waiting on the game
 bool capped=false;          // the action limit pause was reported for this window
};
State st;
struct NullableEncounterType {bool has_value;int32_t value;};
using LoadReward=bool(*)(void*,void*,int32_t,NullableEncounterType,int32_t,const void*);
LoadReward original_load=nullptr;
int pokemon_reward=0,tutorial_encounter=0;

bool manual_reward(void *quest){
 if(!quest||st.reward_handling.empty())return false;
 try{
  const auto it=st.reward_handling.find(text(quest));
  return it!=st.reward_handling.end()&&it->second==RewardHandling::Manual;
 }catch(const Failure &e){status("error",e.where);return true;}
}

bool load_reward(void *service,void *quest,int32_t reward,NullableEncounterType encounter,int32_t origin,const void *method_info){
 if(owner==uint64_t(gettid())&&reward==pokemon_reward&&(!encounter.has_value||encounter.value!=tutorial_encounter)){
  const auto c=config();
  if(c.valid&&c.catch_encounters&&!manual_reward(quest)){
   st.next_scan=0;
   status("waiting","Catching research reward in the background");
   return false;
  }
 }
 return original_load(service,quest,reward,encounter,origin,method_info);
}

void install_reward_hook(){
 static const uint8_t entry[]=PGR_GAME_RESEARCH_CPP_LOAD_REWARD_FINGERPRINT;
 auto api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));
 PgrMetaMethodQuery q{};q.version=1;q.size=sizeof(q);
 q.owner=cls("Niantic.Holoholo.Quests","QuestRewardInteractionService");q.name="LoadRewardInteraction";
 q.return_type="System.Boolean";q.return_match=PGR_MD_MATCH_EXACT;q.param_count=4;
 q.param_types[0]="System.String";q.param_types[1]="Holoholo.Rpc.QuestRewardProto.Types.Type";
 q.param_types[3]="Niantic.Holoholo.UI.TodayView.EventPass.EventPassEncounterOrigin";
 for(int i:{0,1,3})q.param_match[i]=PGR_MD_MATCH_EXACT;
 q.expected_code=static_cast<const char*>(boot.module_base)+PGR_GAME_RESEARCH_CPP_LOAD_REWARD_RVA;
 q.prologue=entry;q.prologue_len=sizeof(entry);
 PgrMetaMethodResult r{};
 require(api&&api->validate_method(&q,&r)==0&&r.code,"Research reward screen method unavailable");
 auto type=fn<void*(*)(const void*,unsigned)>(boot.meta.method_get_param)(r.method,1);
 pokemon_reward=literal(fn<void*(*)(void*)>(boot.meta.class_from_type)(type),"PokemonEncounter");
 tutorial_encounter=literal(cls("Holoholo.Rpc","EncounterType"),"TutorialEncounter");
 void *original=nullptr;
 require(pgrazor_hook(const_cast<void*>(r.code),reinterpret_cast<void*>(load_reward),&original)==0&&original,"Research reward screen hook failed");
 original_load=reinterpret_cast<LoadReward>(original);
}
constexpr uint64_t kRecheckMs=60000;
bool services(){
 if(st.quests&&st.rpc&&st.player){
  // The game can rebuild its services in a running session; a stale quest service lists stale quests.
  const uint64_t now=clock_ms();if(st.enc!=E_IDLE||st.promise||now<st.recheck)return true;st.recheck=now+kRecheckMs;
  Root current=resolve("Niantic.Holoholo.Quests","IQuestService");
  if(!current||current.get()==st.quests.get())return true;
  // Services are looked up again; the quests already requested stay recorded (ids are per account).
  st.quests.reset();st.rpc.reset();st.player.reset();st.i18n.reset();st.pokemon_bag.reset();st.send_reflection.reset();st.snap_reflection.reset();
  st.send_method=nullptr;st.snap_method=nullptr;st.retry=0;st.next_scan=0;status("ready","Quest service changed; services looked up again");return false;
 }
 const uint64_t now=clock_ms();if(now<st.retry)return false;st.retry=now+kRetryMs;
 st.quests=resolve("Niantic.Holoholo.Quests","IQuestService");st.rpc=resolve("Niantic.Holoholo.Quests","IQuestRpcService");
 st.player=resolve("Niantic.Holoholo","IPlayerService");st.i18n=resolve("Niantic.Holoholo.Internationalization","II18n");
 if(!st.quests||!st.rpc||!st.player)return false;
 require(class_name(st.quests.get())=="QuestService"&&class_name(st.rpc.get())=="QuestRpcService","Quest service identity");
 st.account=text(call(st.player.get(),"get_PlayerId"));require(!st.account.empty(),"Account identity unavailable");
 return true;
}
std::string localized(const std::string &key){
 if(!st.i18n||key.empty())return key;Root k=managed_string(key);void *args[]={k.get()};
 try{return text(call(st.i18n.get(),"Text",1,args));}catch(const Failure&){return key;}
}
// The encounter species is best effort (a random encounter has none); a reward list that cannot be
// read is retried next scan. The species sits in a protobuf oneof, so it is read through its getter.
std::string reward_label(void *quest,bool &encounter){
 Root list(object_field(quest,"QuestRewards","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.QuestRewardProto>"));if(!list)return "";
 int n=count(list.get(),16);std::string out;
 for(int i=0;i<n;i++){
  Root r=item(list.get(),i);if(!r)continue;void *k=nullptr;
  const int type=enum_field(r.get(),"Type","Holoholo.Rpc.QuestRewardProto.Types.Type",&k);std::string name=literal_name(k,type);
  if(name=="PokemonEncounter"){
   std::string pokemon;
   try{Root e(call(r.get(),"get_PokemonEncounter"));int species=unbox<int>(call(e.get(),"get_PokemonId"));
    void *args[]={&species};if(species>0&&st.i18n)pokemon=text(call(st.i18n.get(),"PokemonName",1,args));}
   catch(const Failure&){}
   name=pokemon.empty()?"Pokémon encounter":"Encounter: "+pokemon;encounter=true;
  }else if(name=="MegaResource")name="Mega Energy";
  if(!out.empty())out+=", ";out+=name;
 }
 return out;
}
// "<category>task text|reward · tag", cached per template once fully localized; until then retried
// each scan. The game's tag (e.g. Event) tells apart tasks that share their text. Category: 'v' for a
// task the game tags (any tag but Sponsored), else 'e' for a Pokemon encounter reward, else 'i' item.
std::string label(void *quest,const std::string &id,const std::string &templ,int target){
 auto it=st.labels.find(templ);if(it!=st.labels.end())return it->second;
 std::string task=templ,tags;bool complete=false,tagged=false,encounter=false;
 try{Root qid=managed_string(id);void *args[]={qid.get()};Root display(call(st.quests.get(),"GetQuestDisplayProto",1,args));
  if(display){const std::string key=text(object_field(display.get(),"Description","System.String"));task=localized(key);
   complete=!key.empty()&&task!=key;
   const auto at=task.find("{0}");if(at!=std::string::npos)task.replace(at,3,std::to_string(target));
   try{const std::string key=text(object_field(display.get(),"TagString","System.String"));const std::string tag=localized(key);
    if(!key.empty()&&tag!=key)tags=tag;
    std::string lower=key;for(char &c:lower)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    tagged=!key.empty()&&lower.find("sponsor")==std::string::npos;}catch(const Failure&){}}}
 catch(const Failure&){}
 std::string reward;try{reward=reward_label(quest,encounter);}catch(const Failure&){complete=false;}
 if(!tags.empty())reward+=(reward.empty()?"":" · ")+tags;
 const std::string out=std::string(1,tagged?'v':encounter?'e':'i')+task+"|"+reward;
 if(complete){if(st.labels.size()>=pgr_research::kMaxTemplates)st.labels.clear();st.labels[templ]=out;}
 return out;
}
// One story quest's own numbers, shared by a page and its parts.
void read_goal(void *q,int &status,int &progress,int &target,std::string &id){
 void *status_class=nullptr;status=enum_field(q,"Status","Holoholo.Rpc.QuestProto.Types.Status",&status_class);
 if(st.active<0)st.active=literal(status_class,"Active");if(st.completed<0)st.completed=literal(status_class,"Completed");
 id=text(object_field(q,"QuestId","System.String"));progress=field<int>(q,"Progress","System.Int32");target=0;
 if(void *goal=object_field(q,"Goal","Holoholo.Rpc.QuestGoalProto")){Root g(goal);target=field<int>(g.get(),"Target","System.Int32");}
}
std::string quest_type(void *q){void *k=nullptr;const int v=enum_field(q,"QuestType","Holoholo.Rpc.QuestType",&k);return literal_name(k,v);}
// Both the periodic scan and the check immediately before spending candy read the
// live quest list. A missing goal/condition collection never counts as unrestricted.
int condition_count(void *q){
 Root goal(object_field(q,"Goal","Holoholo.Rpc.QuestGoalProto"));if(!goal)return -1;
 Root list(object_field(goal.get(),"Condition","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.QuestConditionProto>"));
 return list?count(list.get(),256):-1;
}
void evolution_goal(void *q,const std::string &parent,pgr_research::EvolutionGoals &out){
 void *k=nullptr;const int type=enum_field(q,"QuestType","Holoholo.Rpc.QuestType",&k);
 static const int evolve=literal(k,"QuestEvolvePokemon");
 if(type!=evolve)return;
 int state=0,progress=0,target=0;std::string id;read_goal(q,state,progress,target,id);
 if(state!=st.active||id.empty()||field<int64_t>(q,"CompletionTimestampMs","System.Int64")!=0)return;
 if(pgr_research::any_evolution(literal_name(k,type),condition_count(q),progress,target))
  out[parent+"/"+id]=progress;
}
pgr_research::EvolutionGoals evolution_goals(const pgr_research::Config &c){
 pgr_research::EvolutionGoals goals;
 Root qp(call(st.quests.get(),"get_QuestsProto"));require(qp&&class_name(qp.get())=="QuestsProto","Quest list identity");
 Root list(object_field(qp.get(),"Quest","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.QuestProto>"));
 require(bool(list),"Quest list");const int n=count(list.get(),kMaxQuests);
 for(int i=0;i<n;++i){
  Root q=item(list.get(),i);require(q&&class_name(q.get())=="QuestProto","Quest identity");
  void *k=nullptr;
  if(enum_field(q.get(),"Status","Holoholo.Rpc.QuestProto.Types.Status",&k)!=st.active)continue;
  const int context=enum_field(q.get(),"QuestContext","Holoholo.Rpc.QuestProto.Types.Context",&k);
  const std::string id=text(object_field(q.get(),"QuestId","System.String"));if(id.empty())continue;
  if(context==st.challenge&&c.remove&&!field<uint8_t>(q.get(),"IsBonusChallenge","System.Boolean")){
   const auto templ=text(object_field(q.get(),"TemplateId","System.String"));
   if(c.templates.count(templ))continue;
  }
  Root multi(call(q.get(),"get_MultiPart"));
  if(!multi){evolution_goal(q.get(),"",goals);continue;}
  if(field<int64_t>(q.get(),"CompletionTimestampMs","System.Int64")!=0)continue;
  if(object_field(q.get(),"Goal","Holoholo.Rpc.QuestGoalProto")&&condition_count(q.get())!=0)continue;
  Root parts(object_field(multi.get(),"SubQuests","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.QuestProto>"));
  const int size=parts?count(parts.get(),1024):0;
  for(int j=0;j<size&&j<64;++j){
   Root part=item(parts.get(),j);if(part)evolution_goal(part.get(),id,goals);
  }
 }
 return goals;
}
// The names of a task's conditions ("WithBuddy", "WithPokemonType", ...), bounded.
std::vector<std::string> conditions(void *q){
 std::vector<std::string> out;void *goal=object_field(q,"Goal","Holoholo.Rpc.QuestGoalProto");if(!goal)return out;Root g(goal);
 Root list(object_field(g.get(),"Condition","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.QuestConditionProto>"));if(!list)return out;
 const int n=count(list.get(),256);
 for(int i=0;i<n&&i<16;i++){Root c=item(list.get(),i);if(!c)continue;void *k=nullptr;
  const int v=enum_field(c.get(),"Type","Holoholo.Rpc.QuestConditionProto.Types.ConditionType",&k);out.push_back(literal_name(k,v));}
 return out;
}
// What open throw and berry tasks need from Autopilot's catches (see pgr_research_catch_needs), gathered
// during a scan and published at its end.
struct Needs {int grade=0;bool curve=false;int berry=0;} scan_needs;
std::atomic<int> catch_needs{0};std::atomic<uint64_t> catch_needs_at{0};
void note_needs(void *q,int tasks){
 const std::string type=quest_type(q);
 const bool throws=type=="QuestLandThrow"&&(tasks&pgr_research::kTaskThrow),berries=type=="QuestUseBerryInEncounter"&&(tasks&pgr_research::kTaskBerry);
 if(!throws&&!berries)return;
 if(berries&&!scan_needs.berry)scan_needs.berry=1;
 void *goal=object_field(q,"Goal","Holoholo.Rpc.QuestGoalProto");if(!goal)return;Root g(goal);
 Root list(object_field(g.get(),"Condition","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.QuestConditionProto>"));if(!list)return;
 const int n=count(list.get(),256);
 for(int i=0;i<n&&i<16;i++){
  Root c=item(list.get(),i);if(!c)continue;void *k=nullptr;
  const int kind=enum_field(c.get(),"Type","Holoholo.Rpc.QuestConditionProto.Types.ConditionType",&k);const std::string name=literal_name(k,kind);
  if(throws&&name=="WithCurveBall")scan_needs.curve=true;
  else if(throws&&(name=="WithThrowType"||name=="WithThrowTypeInARow")){
   Root w(call(c.get(),"get_WithThrowType"));if(!w)continue;
   const std::string rating=literal_name(cls("Holoholo.Rpc","HoloActivityType"),unbox<int32_t>(call(w.get(),"get_ThrowType")));
   const int grade=rating=="ActivityCatchExcellentThrow"?3:rating=="ActivityCatchGreatThrow"?2:rating=="ActivityCatchNiceThrow"?1:0;
   if(grade>scan_needs.grade)scan_needs.grade=grade;
   if(rating=="ActivityCatchCurveball")scan_needs.curve=true;
  }else if(berries&&name=="WithItem"){
   Root w(call(c.get(),"get_WithItem"));if(!w)continue;
   const int named=field<int>(w.get(),"Item","Holoholo.Rpc.Item");if(named==701||named==703||named==705)scan_needs.berry=named;
  }
 }
}
// A snapshot task that can be completed: of the buddy (no condition, or only "with your buddy"), or of a
// wild Pokemon (no condition, or only a species list and/or a type list, which become the filters).
struct Snap {std::string key,templ;int need=0;bool wild=false;std::vector<int> species,types;};
bool enum_list(void *owner,const char *name,const char *type,std::vector<int> &out){
 Root list(object_field(owner,name,type));if(!list)return false;const int n=count(list.get(),512);
 for(int i=0;i<n;i++){void *args[]={&i};out.push_back(unbox<int32_t>(call(list.get(),"get_Item",1,args)));}
 return !out.empty();
}
bool snapshot_task(void *q,Snap &snap){
 const std::string type=quest_type(q);
 if(type=="QuestTakeSnapshot"){for(const auto &w:conditions(q))if(w!="WithBuddy")return false;return true;}
 if(type!="QuestTakeWildSnapshot")return false;
 snap.wild=true;void *goal=object_field(q,"Goal","Holoholo.Rpc.QuestGoalProto");if(!goal)return true;Root g(goal);
 Root list(object_field(g.get(),"Condition","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.QuestConditionProto>"));if(!list)return true;
 const int n=count(list.get(),256);if(n>16)return false;
 for(int i=0;i<n;i++){
  Root c=item(list.get(),i);if(!c)return false;void *k=nullptr;
  const int kind=enum_field(c.get(),"Type","Holoholo.Rpc.QuestConditionProto.Types.ConditionType",&k);const std::string name=literal_name(k,kind);
  if(name=="WithPokemonType"){
   Root w(call(c.get(),"get_WithPokemonType"));
   if(!w||!enum_list(w.get(),"PokemonType","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.HoloPokemonType>",snap.types))return false;
  }else if(name=="WithPokemonCategory"){
   Root w(call(c.get(),"get_WithPokemonCategory"));
   if(!w||!enum_list(w.get(),"PokemonIds","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.HoloPokemonId>",snap.species))return false;
  }else return false;
 }
 return true;
}
// Active field research, read from the game's own quest cache, with the snapshot tasks among it that the
// buddy can complete.
std::vector<pgr_research::Quest> field_research(std::vector<Snap> &snaps,int tasks){
 Root qp(call(st.quests.get(),"get_QuestsProto"));require(bool(qp)&&class_name(qp.get())=="QuestsProto","Quest list identity");
 Root list(object_field(qp.get(),"Quest","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.QuestProto>"));require(bool(list),"Quest list");
 const int n=count(list.get(),kMaxQuests);std::vector<pgr_research::Quest> out;std::string catalog;
 for(int i=0;i<n;i++){
  Root q=item(list.get(),i);require(q&&class_name(q.get())=="QuestProto","Quest identity");
  void *context_class=nullptr,*status_class=nullptr;pgr_research::Quest f;
  f.context=enum_field(q.get(),"QuestContext","Holoholo.Rpc.QuestProto.Types.Context",&context_class);
  if(st.challenge<0)st.challenge=literal(context_class,"ChallengeQuest");
  if(f.context!=st.challenge)continue;
  f.status=enum_field(q.get(),"Status","Holoholo.Rpc.QuestProto.Types.Status",&status_class);
  if(st.active<0)st.active=literal(status_class,"Active");
  f.id=text(object_field(q.get(),"QuestId","System.String"));f.templ=text(object_field(q.get(),"TemplateId","System.String"));
  f.progress=field<int>(q.get(),"Progress","System.Int32");f.bonus=field<uint8_t>(q.get(),"IsBonusChallenge","System.Boolean")!=0;
  if(void *goal=object_field(q.get(),"Goal","Holoholo.Rpc.QuestGoalProto")){Root g(goal);f.target=field<int>(g.get(),"Target","System.Int32");}
  bool valid=!f.templ.empty()&&f.templ.size()<=pgr_research::kMaxTemplateBytes;for(char c:f.templ)valid=valid&&pgr_research::template_char(c);
  if(!valid)continue;
  try{if(tasks&&f.status==st.active&&f.target>0&&f.progress<f.target)note_needs(q.get(),tasks);}catch(const Failure&){}
  try{Snap snap;if(f.status==st.active&&f.target>0&&f.progress<f.target&&!f.id.empty()&&snapshot_task(q.get(),snap)){
   snap.key=f.id+"/snap//"+std::to_string(f.progress);snap.templ=f.templ;snap.need=f.target-f.progress;snaps.push_back(snap);}}catch(const Failure&){}
  if(!f.bonus){const std::string l=label(q.get(),f.id,f.templ,f.target);const auto bar=l.find('|');
   catalog+=(catalog.empty()?"":",")+std::string("{\"t\":")+quote(f.templ)+",\"d\":"+quote(l.substr(1,bar-1))+",\"r\":"+quote(l.substr(bar+1))+",\"c\":\""+l[0]+"\"}";}
  out.push_back(f);
 }
 if(catalog!=st.catalog){st.catalog=catalog;event("{\"kind\":\"research\",\"phase\":\"catalog\",\"tasks\":["+catalog+"]}");}
 return out;
}
// The kinds of a task's rewards ("Item", "PokemonEncounter", ...), for the log listing.
std::string rewards(void *q){
 std::string out;try{
  Root list(object_field(q,"QuestRewards","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.QuestRewardProto>"));if(!list)return out;
  const int n=count(list.get(),64);
  for(int i=0;i<n&&i<6;i++){Root r=item(list.get(),i);if(!r)continue;void *k=nullptr;const int v=enum_field(r.get(),"Type","Holoholo.Rpc.QuestRewardProto.Types.Type",&k);out+=(out.empty()?"":",")+quote(literal_name(k,v));}
 }catch(const Failure&){}
 return out;
}
// Every quest that is not field research, read from the game's quest cache: what the log lists, and the
// Special and Timed research that can be claimed, and every other kind (weekly, pass, walking) under its
// own switch.
std::vector<pgr_research::Story> story_research(std::vector<Snap> &snaps,std::vector<std::string> &templates,int tasks){
 Root qp(call(st.quests.get(),"get_QuestsProto"));require(bool(qp),"Quest list identity");
 Root list(object_field(qp.get(),"Quest","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.QuestProto>"));require(bool(list),"Quest list");
 const int n=count(list.get(),kMaxQuests);std::vector<pgr_research::Story> out;std::string dump;
 for(int i=0;i<n;i++){
  Root q=item(list.get(),i);require(q&&class_name(q.get())=="QuestProto","Quest identity");
  void *context_class=nullptr;const int context=enum_field(q.get(),"QuestContext","Holoholo.Rpc.QuestProto.Types.Context",&context_class);
  const std::string kind=literal_name(context_class,context);if(kind=="ChallengeQuest")continue;
  pgr_research::Story s;read_goal(q.get(),s.status,s.progress,s.target,s.id);
  s.kind=kind=="StoryQuest"||kind=="NonNarrativeStoryQuest"?pgr_research::kStorySpecial:kind=="TimedStoryQuest"?pgr_research::kStoryTimed:pgr_research::kStoryOther;
  const std::string templ=text(object_field(q.get(),"TemplateId","System.String"));
  if(void *branches=object_field(q.get(),"BranchRewards","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.QuestBranchRewardProto>")){
   Root b(branches);s.branching=count(b.get(),4096)>0;}
  const std::string type=quest_type(q.get());
  const size_t dump_at=dump.size();
  dump+=(dump.empty()?"":",")+std::string("{\"t\":")+quote(templ)+",\"c\":"+quote(kind)+",\"y\":"+quote(type)+",\"s\":"+std::to_string(s.status)+
   ",\"p\":"+std::to_string(s.progress)+",\"g\":"+std::to_string(s.target)+",\"b\":"+(s.branching?"1":"0")+",\"d\":"+(field<int64_t>(q.get(),"CompletionTimestampMs","System.Int64")?"1":"0")+",\"parts\":[";
  Root multi(call(q.get(),"get_MultiPart"));
  if(multi){
   Root subs(object_field(multi.get(),"SubQuests","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.QuestProto>"));
   const int parts=subs?count(subs.get(),1024):0;
   for(int j=0;j<parts&&j<64;j++){
    Root sub=item(subs.get(),j);if(!sub)continue;pgr_research::Part part;read_goal(sub.get(),part.status,part.progress,part.target,part.id);
    const std::string sub_type=quest_type(sub.get());const auto with=conditions(sub.get());
    std::string w;for(const auto &name:with)w+=(w.empty()?"":",")+quote(name);
    dump+=std::string(j?",":"")+"{\"y\":"+quote(sub_type)+",\"s\":"+std::to_string(part.status)+",\"p\":"+std::to_string(part.progress)+
     ",\"g\":"+std::to_string(part.target)+",\"d\":"+(field<int64_t>(sub.get(),"CompletionTimestampMs","System.Int64")?"1":"0")+",\"w\":["+w+"],\"r\":["+rewards(sub.get())+"]}";
    try{if(tasks&&s.status==st.active&&part.status==st.active&&part.progress<part.target)note_needs(sub.get(),tasks);}catch(const Failure&){}
    Snap snap;
    if(s.kind&&s.status==st.active&&part.status==st.active&&part.progress<part.target&&!part.id.empty()&&snapshot_task(sub.get(),snap)){
     snap.key=s.id+"/snap/"+part.id+"/"+std::to_string(part.progress);snap.templ=templ;snap.need=part.target-part.progress;snaps.push_back(snap);}
    else if(s.kind&&part.status==st.active&&part.progress<part.target&&sub_type.find("Snapshot")!=std::string::npos){
     static std::set<std::string> said;if(said.size()<64&&said.insert(s.id+"/"+part.id).second)status("snapshot-wait","Snapshot task not supported: "+sub_type+" "+w,templ);}
    s.parts.push_back(part);
   }
  }else{Snap snap;if(s.kind&&s.status==st.active&&s.progress<s.target&&snapshot_task(q.get(),snap)){
   snap.key=s.id+"/snap//"+std::to_string(s.progress);snap.templ=templ;snap.need=s.target-s.progress;snaps.push_back(snap);}}
  dump+="]}";if(dump.size()>14000)dump.resize(dump_at);  // the log line is bounded; the quest is still handled
  out.push_back(s);templates.push_back(templ);
 }
 if(dump!=st.story_dump){st.story_dump=dump;event("{\"kind\":\"research\",\"phase\":\"story\",\"quests\":["+dump+"]}");}
 return out;
}
// What is remembered as requested for a story claim: one part, or the page as it stands (its first part
// names the page, since a quest keeps its id from page to page).
std::string story_key(const pgr_research::Story &s,int index){
 return index>=0?s.id+"/"+s.parts[size_t(index)].id:s.id+"/page/"+(s.parts.empty()?std::string():s.parts[0].id);
}
void submit_story(const pgr_research::Story &s,int index,const std::string &templ){
 const std::string key=story_key(s,index);st.handled.insert(key);
 st.pending=pgr_research::CLAIM;st.pending_templ=templ;st.pending_id=key;st.since=clock_ms();++st.actions;
 st.pending_what=std::string(s.kind==pgr_research::kStoryTimed?"Timed":s.kind==pgr_research::kStorySpecial?"Special":"Other")+" research "+(index>=0?"task":"page");
 // The game's own claim path, as for field research: no branch choice, a full stamp card is not bypassed.
 Root id=managed_string(s.id),sub=managed_string(index>=0?s.parts[size_t(index)].id:std::string());
 bool exclusive=false,bypass=false;struct {uint8_t has;int32_t value;} choice{0,0};uint64_t pokemon=0;
 void *args[]={id.get(),sub.get(),&exclusive,&choice,&bypass,&pokemon};
 st.promise=Root(call(st.quests.get(),"CompleteQuest",6,args));require(bool(st.promise),"Request outcome unknown; not retried");
}
void *closed_rpc(Root &rpc,const char *request,const char *response,Root &keep,void *&cached);
// Reports one snapshot session of the buddy, as the game does when its camera closes.
bool send_snapshot(const Snap &snap){
 Root buddies=resolve("Niantic.Holoholo.Buddy","IBuddyPokemonService");if(!buddies||!unbox<bool>(call(buddies.get(),"get_HasBuddy")))return false;
 Root buddy(call(buddies.get(),"get_BuddyPokemon"));if(!buddy)return false;
 const uint64_t pokemon=field<uint64_t>(buddy.get(),"BuddyPokemonId","System.UInt64");if(!pokemon)return false;
 Root rpc;void *send=closed_rpc(rpc,"CompleteSnapshotSessionProto","CompleteSnapshotSessionOutProto",st.snap_reflection,st.snap_method);
 Root request(fn<void*(*)(void*)>(boot.runtime.object_new)(cls("Holoholo.Rpc","CompleteSnapshotSessionProto")));require(bool(request),"request allocation");call(request.get(),".ctor");
 const int64_t started=unbox<int64_t>(call(st.quests.get(),"GetCurrentTimeMs"))-20000;
 put<uint64_t>(request.get(),"PhotoPokemonId","System.UInt64",pokemon);
 put<int>(request.get(),"NumPhotosTaken","System.Int32",snap.need<1?1:snap.need>5?5:snap.need);
 put<int64_t>(request.get(),"SnapshotSessionStartTime","System.Int64",started);
 int id=literal(cls("Holoholo.Rpc","Method"),"CompleteSnapshotSession"),zero=0,timeout=10000;void *args[]={&id,request.get(),&zero,&timeout,&zero};
 st.handled.insert(snap.key);st.pending_id=snap.key;st.pending_templ=snap.templ;st.snapping=true;st.since=clock_ms();++st.actions;
 st.promise=Root(invoke(send,rpc.get(),args));require(bool(st.promise),"Snapshot outcome unknown; not retried");
 return true;
}
// ---- Wild snapshots: a wild Pokemon on the map that fits the task, with its encounter open ----
template<class T>T raw(void *o,size_t off){T v{};std::memcpy(&v,static_cast<char*>(o)+off,sizeof(v));return v;}
// The offset of the one instance field of this type on a class (its names change with the game).
size_t offset_by_type(void *k,const char *type){
 void *iter=nullptr;int found=0;size_t offset=0;
 while(auto f=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(k,&iter)){
  if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
  if(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))!=type)continue;
  offset=fn<size_t(*)(void*)>(exp("field_get_offset"))(f);++found;
 }
 require(found==1,type);return offset;
}
std::string enum_text(void *o,const char *name){
 void *f=field_info(o,name);void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 require(k&&fn<bool(*)(void*)>(exp("class_is_enum"))(k),name);int v=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return literal_name(k,v);
}
struct WildMap {void *k=nullptr,*get_id=nullptr,*finder=nullptr;size_t response=0,proto=0;std::set<uint64_t> asked;uint64_t next_ask=0;Root keep;void *send=nullptr;std::set<std::string> notes;} wild;
constexpr uint64_t kWildAskMs=15000;
std::vector<Snap> wild_wanted;  // the open wild snapshot tasks, for Autopilot's encounters (pgr_research_wild_seen)
std::string ids(const std::vector<int> &list){std::string out;for(size_t i=0;i<list.size()&&i<6;i++)out+=(i?",":" #")+std::to_string(list[i]);return out;}
bool among(const std::vector<int> &list,int value){return std::find(list.begin(),list.end(),value)!=list.end();}
// Reports one snapshot session of a wild Pokemon, as the game does when its encounter camera closes. A
// Pokemon whose encounter is already open (the player or Autopilot opened it) is used first; otherwise one
// encounter is opened and the snapshot follows on a later pass.
void wild_init(){
 if(!wild.k){
  void *k=cls("Niantic.Holoholo.Map","WildMapPokemon");
  auto of=[](void *c,const char *name,int n){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(c,name,n);require(m,name);return m;};
  wild.get_id=of(k,"get_EncounterId",0);wild.finder=of(cls("UnityEngine","Object"),"FindObjectsOfType",2);
  wild.response=offset_by_type(k,"Holoholo.Rpc.EncounterOutProto");wild.proto=offset_by_type(k,"Holoholo.Rpc.WildPokemonProto");wild.k=k;
 }
}
// One map Pokemon against one wild snapshot task: 0 it does not fit, 2 it fits but its encounter is not open,
// 1 the snapshot was sent.
int wild_try(const Snap &snap,void *p,void *gm_object,uint64_t &id){
 struct {void *get(){return o;}void *o;} gm{gm_object};
  id=unbox<uint64_t>(invoke(wild.get_id,p));if(!id||unbox<bool>(call(p,"get_Destroyed")))return 0;
  void *proto=raw<void*>(p,wild.proto);if(!proto)return 0;
  void *pokemon=field<void*>(proto,"Pokemon","Holoholo.Rpc.PokemonProto");if(!pokemon)return 0;
  const int species=unbox<int32_t>(call(pokemon,"get_PokemonId"));if(species<=0||(!snap.species.empty()&&!among(snap.species,species)))return 0;
  bool flag=false;void *settings_args[]={gm.get(),&flag};void *settings=call(pokemon,"GetPokemonSettings",2,settings_args);if(!settings)return 0;
  const int t1=enum_field(settings,"type1_","Holoholo.Rpc.HoloPokemonType",nullptr),t2=enum_field(settings,"type2_","Holoholo.Rpc.HoloPokemonType",nullptr);
  if(!snap.types.empty()&&!among(snap.types,t1)&&!among(snap.types,t2))return 0;
  void *response=raw<void*>(p,wild.response);
  if(!response)return 2;
  if(enum_text(response,"Status")!="EncounterSuccess")return 0;
  void *spawn=field<void*>(proto,"SpawnPointId","System.String");if(!spawn)return 0;
  Root rpc;void *send=closed_rpc(rpc,"CompleteWildSnapshotSessionProto","CompleteWildSnapshotSessionOutProto",wild.keep,wild.send);
  Root request(fn<void*(*)(void*)>(boot.runtime.object_new)(cls("Holoholo.Rpc","CompleteWildSnapshotSessionProto")));require(bool(request),"request allocation");call(request.get(),".ctor");
  put<int>(request.get(),"PhotoPokedexId","System.Int32",species);
  put<int>(request.get(),"NumPhotosTaken","System.Int32",snap.need<1?1:snap.need>5?5:snap.need);
  put<int>(request.get(),"Type1","Holoholo.Rpc.HoloPokemonType",t1);put<int>(request.get(),"Type2","Holoholo.Rpc.HoloPokemonType",t2);
  put_object(request.get(),"SpawnPointId","System.String",spawn);put<uint64_t>(request.get(),"EncounterId","System.UInt64",id);
  int method_id=literal(cls("Holoholo.Rpc","Method"),"CompleteWildSnapshotSession"),zero=0,timeout=10000;void *args[]={&method_id,request.get(),&zero,&timeout,&zero};
  st.handled.insert(snap.key);st.pending_id=snap.key;st.pending_templ=snap.templ;st.snapping=true;st.snap_wild=true;st.since=clock_ms();++st.actions;
  st.promise=Root(invoke(send,rpc.get(),args));require(bool(st.promise),"Snapshot outcome unknown; not retried");
  return 1;
}
bool send_wild_snapshot(const Snap &snap){
 wild_init();
 Root type=type_object(wild.k);bool inactive=false;void *find_args[]={type.get(),&inactive};
 Root list(invoke(wild.finder,nullptr,find_args));if(!list)return false;
 const uintptr_t n=raw<uintptr_t>(list.get(),0x18);require(n<=5000,"map Pokemon count");
 Root gm=resolve("","IGameMasterData");require(bool(gm),"game master unavailable");
 void *ask=nullptr;uint64_t ask_id=0;unsigned on_map=0,fitting=0;
 for(uintptr_t i=0;i<n;++i){
  void *p=raw<void*>(list.get(),0x20+i*8);if(!p||klass(p)!=wild.k)continue;++on_map;
  uint64_t id=0;const int fit=wild_try(snap,p,gm.get(),id);if(fit==1)return true;if(!fit)continue;
  ++fitting;if(!ask&&!wild.asked.count(id)){ask=p;ask_id=id;}
 }
 if(ask&&clock_ms()>=wild.next_ask){
  if(wild.asked.size()>=64)wild.asked.clear();
  wild.asked.insert(ask_id);wild.next_ask=clock_ms()+kWildAskMs;++st.actions;
  Root promise(call(ask,"SendEncounterRequest"));require(bool(promise),"encounter not sent");
  status("snapshot","Opened an encounter for a wild snapshot",snap.templ);
 }
 // Said once per task and count, so the log shows why nothing was taken.
 const std::string note=snap.key+"|"+std::to_string(fitting);
 if(!ask&&wild.notes.insert(note).second){if(wild.notes.size()>200)wild.notes.clear();status("snapshot-wait","Wild snapshot waiting: "+std::to_string(fitting)+" fitting of "+std::to_string(on_map)+" on the map ("+
  std::to_string(snap.species.size())+" species"+ids(snap.species)+", "+std::to_string(snap.types.size())+" types"+ids(snap.types)+" wanted)",snap.templ);}
 return false;
}
void submit(const pgr_research::Quest &q,pgr_research::Action action){
 Root id=managed_string(q.id);st.handled.insert(q.id);st.pending_what="field research reward";
 st.pending=action;st.pending_templ=q.templ;st.pending_id=q.id;st.since=clock_ms();++st.actions;
 if(action==pgr_research::CLAIM){
  // The game's own claim path: no sub quest, no branch choice, a full stamp card is not bypassed.
  Root sub=managed_string("");bool exclusive=false,bypass=false;struct {uint8_t has;int32_t value;} choice{0,0};uint64_t pokemon=0;
  void *args[]={id.get(),sub.get(),&exclusive,&choice,&bypass,&pokemon};
  st.promise=Root(call(st.quests.get(),"CompleteQuest",6,args));
 }else{void *args[]={id.get()};st.promise=Root(call(st.rpc.get(),"RemoveQuest",1,args));}
 require(bool(st.promise),"Request outcome unknown; not retried");
}
void finish(bool ok,const std::string &message){
 const bool claim=st.pending==pgr_research::CLAIM;std::string msg=message;
 if(!ok&&st.pending==pgr_research::REMOVE&&!st.pending_id.empty()){
  if(const uint64_t delay=pgr_research::remove_retry_ms(++st.failed[st.pending_id])){
   st.handled.erase(st.pending_id);st.not_before[st.pending_id]=clock_ms()+delay;
   const auto cut=msg.find("; not retried");if(cut!=std::string::npos)msg.erase(cut);
   msg+="; retrying in "+std::to_string(delay/1000)+" s";
  }
 }
 status(ok?(claim?"claimed":"removed"):"error",msg,st.pending_templ);
 st.promise.reset();st.pending=pgr_research::NONE;st.pending_templ.clear();st.pending_id.clear();
 st.next_action=clock_ms()+kGapMs;st.next_scan=0;
}
void finish_snapshot(bool ok,const std::string &message){
 status(ok?"snapshot":"error",message,st.pending_templ);
 st.promise.reset();st.snapping=false;st.snap_wild=false;st.pending_templ.clear();st.pending_id.clear();st.next_action=clock_ms()+kGapMs;st.next_scan=0;
}
void poll(uint64_t tid){
 auto api=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));require(api,"Promise observer unavailable");
 PgrVgpResultsResult out{};const int rc=api->poll(st.promise.get(),1,tid,&out);Root result;result.h=out.value_handle;
 const bool claim=st.pending==pgr_research::CLAIM;
 if(st.snapping){
  if(!rc){if(clock_ms()-st.since>=kTimeoutMs)finish_snapshot(false,"Snapshot outcome unknown; not retried");return;}
  if(rc!=PGR_VR_DONE||!result){finish_snapshot(false,"Snapshot failed; not retried");return;}
  const bool of_wild=st.snap_wild;
  require(class_name(result.get())==(of_wild?"CompleteWildSnapshotSessionOutProto":"CompleteSnapshotSessionOutProto"),"Snapshot response identity");
  const std::string name=enum_text(result.get(),"Status");
  if(name=="Success")finish_snapshot(true,of_wild?"Took a wild snapshot for a research task":"Took a snapshot of your buddy for a research task");
  else finish_snapshot(false,"Snapshot refused: "+name);
  return;
 }
 if(!rc){if(clock_ms()-st.since>=kTimeoutMs)finish(false,"Request outcome unknown; not retried");return;}
 if(rc!=PGR_VR_DONE||!result){finish(false,claim?"Claim failed; not retried":"Removal failed; not retried");return;}
 require(class_name(result.get())==(claim?"CompleteQuestOutProto":"RemoveQuestOutProto"),"Quest response identity");
 void *k=nullptr;const int value=enum_field(result.get(),"Status",claim?"Holoholo.Rpc.CompleteQuestOutProto.Types.Status":"Holoholo.Rpc.RemoveQuestOutProto.Types.Status",&k);
 if(value==literal(k,"Success"))finish(true,claim?"Claimed "+st.pending_what:"Removed unwanted field research");
 else if(claim&&literal_name(k,value)=="ErrorQuestAlreadyCompleted"){st.blocked.insert(st.pending_id);finish(false,"Claim waits: catch this research's reward encounter first");}
 else finish(false,(claim?"Claim refused: ":"Removal refused: ")+literal_name(k,value));
}
// The waiting research reward encounters, as the game's quest cache lists them.
Root waiting_encounters(){
 Root qp(call(st.quests.get(),"get_QuestsProto"));require(bool(qp),"Quest list identity");
 return Root(object_field(qp.get(),"QuestPokemonEncounter","Niantic.Protobuf.Collections.RepeatedField<Holoholo.Rpc.QuestPokemonEncounterProto>"));
}
void enc_done(const std::string &message,bool ok){
 // With the reward caught, the claims the game refused meanwhile are asked again.
 // Its research can hand out another encounter under the same quest id, so the id is free again.
 if(ok&&st.enc_story){for(const auto &key:st.blocked)st.handled.erase(key);st.blocked.clear();st.reward_handling.erase(st.enc_id);}
 if(!ok)st.reward_handling[st.enc_id]=RewardHandling::Manual;
 st.enc_story=false;
 st.promise.reset();st.encounter.reset();st.catch_response.reset();st.enc=E_IDLE;st.throws=0;
 status(ok?"caught":"error",message);st.next_action=clock_ms()+kGapMs;st.next_scan=0;
}
// The VGP+ ball when the bag has one, else the next regular ball; 0 when none are left.
int available_ball(int preferred){
 Root bag=resolve("Niantic.Holoholo","IItemBag");require(bool(bag),"item bag unavailable");
 for(int ball:{preferred,1,2,3}){int item=ball;void *args[]={&item};if(unbox<int>(call(bag.get(),"GetItemCount",1,args))>0)return ball;}
 return 0;
}
// Starts one waiting research encounter through the game's quest RPC service: a field research reward, or
// (story_rewards) a reward of Special, Timed or any other research.
// The game refuses further claims on such research until its reward encounter is caught.
bool begin_encounter(bool field_rewards,bool story_rewards){
 Root list=waiting_encounters();if(!list)return false;const int n=count(list.get(),50);
 for(int i=0;i<n;i++){
  Root e=item(list.get(),i);require(e&&class_name(e.get())=="QuestPokemonEncounterProto","Encounter identity");
  const std::string id=text(object_field(e.get(),"QuestId","System.String"));if(id.empty()||st.reward_handling.count(id))continue;
  void *k=nullptr;const int type=enum_field(e.get(),"EncounterType","Holoholo.Rpc.EncounterType",&k);
  const bool of_story=type!=literal(k,"ChallengeQuest");
  if(of_story){if(!story_rewards||literal_name(k,type)=="TutorialEncounter")continue;}
  else if(!field_rewards)continue;
  Root pokemon(object_field(e.get(),"Pokemon","Holoholo.Rpc.PokemonProto"));require(bool(pokemon),"Encounter Pokemon");
  st.ball=throw_settings();if(!available_ball(st.ball.ball)){status("error","No Poké, Great or Ultra Balls left; encounters wait");st.next_action=clock_ms()+kRetryMs*6;return false;}
  st.reward_handling.emplace(id,RewardHandling::Automatic);st.enc_id=id;st.enc=E_BEGIN;
  st.enc_pokemon=field<uint64_t>(pokemon.get(),PGR_GAME_SHARED_METADATA_CPP_H_DET_ID_NAME,"System.UInt64");require(st.enc_pokemon!=0,"Encounter id");
  st.encounter=std::move(e);st.throws=0;st.enc_story=of_story;
  void *args[]={st.encounter.get()};st.promise=Root(call(st.rpc.get(),"BeginQuestEncounter",1,args));require(bool(st.promise),"Encounter outcome unknown; not retried");
  st.since=clock_ms();++st.actions;return true;
 }
 return false;
}
// The game's typed RPC handler, closed over one request -> response pair once (kept in keep/cached).
void *closed_rpc(Root &rpc,const char *request,const char *response,Root &keep,void *&cached){
 Root bag=resolve("Niantic.Holoholo","IItemBag");require(bool(bag),"item bag unavailable");
 rpc=Root(field<void*>(bag.get(),PGR_GAME_GYM_RUNTIME_CPP_ERHP_NAME,"Niantic.Holoholo.Rpc.IRpcHandler"));require(bool(rpc),"RPC unavailable");
 if(cached)return cached;
 void *open=method(rpc.get(),"SendRpc",5);require(fn<bool(*)(void*)>(boot.meta.method_is_generic)(open),"generic RPC");
 Root reflected(fn<void*(*)(void*,void*)>(exp("method_get_object"))(open,klass(rpc.get())));
 Root types(fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(cls("System","Type"),2));
 void *ks[]={cls("Holoholo.Rpc",request),cls("Holoholo.Rpc",response)};
 for(int i=0;i<2;i++){Root t=type_object(ks[i]);void **slot=reinterpret_cast<void**>(static_cast<char*>(types.get())+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types.get(),slot,t.get());}
 void *args[]={types.get()};keep=Root(call(reflected.get(),"MakeGenericMethod",1,args));
 void *closed=fn<void*(*)(void*)>(exp("method_get_from_reflection"))(keep.get());require(closed&&fn<bool(*)(void*)>(boot.meta.method_is_inflated)(closed),"closed RPC");
 return cached=closed;
}
void *catch_sender(Root &rpc){return closed_rpc(rpc,"CatchPokemonProto","CatchPokemonOutProto",st.send_reflection,st.send_method);}
// One throw with the VGP+ ball and rating. Ratings are requested, not guaranteed outcomes.
void throw_ball(){
 const int ball=available_ball(st.ball.ball);if(!ball){enc_done("Out of balls after "+std::to_string(st.throws)+" throws",false);return;}
 Root rpc;void *send=catch_sender(rpc);
 Root request(fn<void*(*)(void*)>(boot.runtime.object_new)(cls("Holoholo.Rpc","CatchPokemonProto")));require(bool(request),"request allocation");call(request.get(),".ctor");
 const double reticle=st.ball.grade==3?1.95:st.ball.grade==2?1.5:st.ball.grade==1?1.15:1.0;
 put<uint64_t>(request.get(),"EncounterId","System.UInt64",st.enc_pokemon);
 put<int>(request.get(),"Pokeball","System.Int32",ball);  // protocol item ids, as VGP+ stores them: 1 Poke, 2 Great, 3 Ultra
 put<double>(request.get(),"NormalizedReticleSize","System.Double",reticle);
 Root spawn=managed_string(st.enc_id);put_object(request.get(),"SpawnPointGuid","System.String",spawn.get());
 put<bool>(request.get(),"HitPokemon","System.Boolean",true);
 put<double>(request.get(),"SpinModifier","System.Double",st.ball.curve?0.85:0.0);
 put<double>(request.get(),"NormalizedHitPosition","System.Double",1.0);
 int id=literal(cls("Holoholo.Rpc","Method"),"CatchPokemon"),zero=0,timeout=10000;void *args[]={&id,request.get(),&zero,&timeout,&zero};
 ++st.throws;st.promise=Root(invoke(send,rpc.get(),args));require(bool(st.promise),"Catch outcome unknown; not retried");
 st.enc=E_CATCH;st.since=clock_ms();
}
// Hands a caught Pokemon to the VGP transfer path once the bag lists it; Keep All is honored.
void transfer_caught(uint64_t tid){
 if(!st.pokemon_bag)st.pokemon_bag=resolve("Niantic.Holoholo","IPokemonBag");
 auto aux=static_cast<const PgrVgpAuxApi*>(pgrazor_vgp_aux_api(1));
 if(!aux||!st.pokemon_bag){enc_done("Caught; transfer unavailable",true);return;}
 PgrVgpAuxTransfer out{};out.version=1;out.size=sizeof(out);
 const int rc=aux->transfer(st.catch_response.get(),st.pokemon_bag.get(),tid,2500,&out);
 if(rc==PGR_VX_OK){if(clock_ms()-st.since>=kTransferMs)enc_done("Caught; transfer inventory update timed out",true);return;}
 if(rc!=PGR_VX_SUCCESS){enc_done("Caught; transfer skipped",true);return;}
 // A Special, Timed or other research reward is always kept.
 if(st.enc_story){fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(out.pokemon_handle);fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(out.gm_handle);enc_done("Caught research reward; kept",true);return;}
 Root response(st.catch_response.get()),bag(st.pokemon_bag.get());
 if(pgr_research_transfer_caught(out.caught_id,response.h,bag.h,out.pokemon_handle,out.gm_handle,tid,keep_all()?1:0)){
  response.h=0;bag.h=0;enc_done("Caught research encounter; checking transfer rules",true);return;}
 fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(out.pokemon_handle);fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(out.gm_handle);
 if(clock_ms()-st.since>=kTransferMs)enc_done("Caught; transfer busy",true);
}
void poll_encounter(uint64_t tid){
 if(st.enc==E_TRANSFER){transfer_caught(tid);return;}
 auto api=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));require(api,"Promise observer unavailable");
 PgrVgpResultsResult out{};const int rc=api->poll(st.promise.get(),1,tid,&out);Root result;result.h=out.value_handle;
 if(!rc){if(clock_ms()-st.since>=kTimeoutMs)enc_done("Encounter outcome unknown; not retried",false);return;}
 if(rc!=PGR_VR_DONE||!result){enc_done(st.enc==E_BEGIN?"Encounter failed; not retried":"Catch failed; not retried",false);return;}
 st.promise.reset();void *k=nullptr;
 if(st.enc==E_BEGIN){
  require(class_name(result.get())=="QuestEncounterOutProto","Encounter response identity");
  const int value=enum_field(result.get(),"Result","Holoholo.Rpc.QuestEncounterOutProto.Types.Result",&k);
  if(value!=literal(k,"QuestEncounterSuccess")){enc_done("Encounter refused: "+literal_name(k,value),false);return;}
  throw_ball();return;
 }
 require(class_name(result.get())=="CatchPokemonOutProto","Catch response identity");
 const int value=enum_field(result.get(),"Status","Holoholo.Rpc.CatchPokemonOutProto.Types.Status",&k);const std::string name=literal_name(k,value);
 if(name=="CatchSuccess"){if(pgr_catch_record)pgr_catch_record(result.get(),nullptr,"research");if(st.enc_story){enc_done("Caught research reward; kept",true);return;}st.catch_response=std::move(result);st.enc=E_TRANSFER;st.since=clock_ms();transfer_caught(tid);return;}
 if((name=="CatchEscape"||name=="CatchMissed")&&st.throws<kMaxThrows){throw_ball();return;}
 enc_done(name=="CatchEscape"||name=="CatchMissed"?"Stopped after "+std::to_string(st.throws)+" throws":"Catch refused: "+name,false);
}

void step(uint64_t tid){
 if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(md&&api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
 if(!services())return;
 if(st.enc!=E_IDLE){poll_encounter(tid);return;}
 if(st.promise){poll(tid);return;}
 const uint64_t now=clock_ms();if(now<st.next_scan)return;st.next_scan=now+kScanMs;
 // A switched account rebuilds every service and forgets its quests. Checked with each scan (every 5 s),
 // not every frame: a managed call and a string copy per frame for something that rarely changes.
 if(text(call(st.player.get(),"get_PlayerId"))!=st.account){st=State{};return;}
 std::vector<Snap> snaps,story_snaps;const auto c=config();scan_needs=Needs{};const int need_tasks=c.valid?c.tasks&(pgr_research::kTaskThrow|pgr_research::kTaskBerry):0;
 st.evolution_scan=0;
 if(c.valid&&c.catch_encounters&&!original_load){
  try{install_reward_hook();}
  catch(const Failure &e){status("error",e.where);}
 }
 const auto quests=field_research(snaps,need_tasks);
 wild_wanted.clear();
 // Story research is read apart from field research: a layout surprise there must not stop field research.
 std::vector<pgr_research::Story> stories;std::vector<std::string> story_templates;
 try{stories=story_research(story_snaps,story_templates,need_tasks);st.story_failed=false;snaps.insert(snaps.end(),story_snaps.begin(),story_snaps.end());}
 catch(const Failure &e){stories.clear();if(!st.story_failed){st.story_failed=true;status("error",std::string("Story research unreadable: ")+e.where);}}
 if(c.valid&&(c.tasks&pgr_research::kTaskEvolve)){
  try{
   st.evolutions.refresh(evolution_goals(c));st.evolution_scan=now;
  }catch(const Failure &e){status("error",std::string("Evolution tasks unreadable: ")+e.where);}
 }
 if(c.valid&&(c.tasks&pgr_research::kTaskSnapshot))for(const auto &snap:snaps)if(snap.wild)wild_wanted.push_back(snap);
 {const int packed=scan_needs.grade|(scan_needs.curve?4:0)|(scan_needs.berry<<8);
  if(packed!=catch_needs.load()){catch_needs.store(packed);if(packed||need_tasks)status("needs","Autopilot asked for: rating "+std::to_string(scan_needs.grade)+(scan_needs.curve?", curveball":"")+(scan_needs.berry?", berry "+std::to_string(scan_needs.berry):""));}
  catch_needs_at.store(clock_ms());}
 // What was asked for is forgotten only once its quest is no longer listed. A scan that could not read
 // story research proves nothing about what is listed, so it forgets nothing.
 if(!st.story_failed){std::set<std::string> listed;for(const auto &q:quests)listed.insert(q.id);
  for(const auto &s:stories){listed.insert(story_key(s,pgr_research::kStoryPage));for(size_t i=0;i<s.parts.size();++i)listed.insert(story_key(s,int(i)));}
  for(const auto &s:snaps)listed.insert(s.key);
  pgr_research::forget_unlisted(st.handled,listed,st.pending_id);pgr_research::forget_unlisted(st.failed,listed,st.pending_id);
  pgr_research::forget_unlisted(st.not_before,listed,st.pending_id);}
 // With nothing switched on the scan only keeps the task list for Settings current.
 if(!c.valid||(!c.claim&&!c.remove&&!c.catch_encounters&&!c.story&&!c.tasks)){st.next_scan=now+kOffScanMs;return;}
 if(now<st.next_action)return;
 if(now-st.window>=kWindowMs){st.window=now;st.actions=0;st.capped=false;}
 if(st.actions>=kMaxActionsPerWindow){
  if(!st.capped){st.capped=true;const uint64_t left=(st.window+kWindowMs-now+999)/1000;
   status("waiting","Paused: "+std::to_string(kMaxActionsPerWindow)+" research actions in 10 minutes; resumes in "+
    std::to_string(left/60)+":"+(left%60<10?"0":"")+std::to_string(left%60));}
  return;
 }
 // Claims first; one request at a time, each quest instance at most once. While the game is busy
 // completing an exclusive quest, claims wait but removals still go ahead.
 bool claims_wait=false;
 for(auto wanted:{pgr_research::CLAIM,pgr_research::REMOVE})
  for(const auto &q:quests)
   if(!st.handled.count(q.id)&&!(st.not_before.count(q.id)&&now<st.not_before[q.id])&&pgr_research::decide(q,c,st.challenge,st.active)==wanted){
    if(wanted==pgr_research::CLAIM){
     if(claims_wait)continue;
     if(unbox<bool>(call(st.quests.get(),"get_ExclusiveQuestCompletionInProgress"))){
      claims_wait=true;
      if(!st.claims_waiting){st.claims_waiting=true;status("waiting","Claims wait while the game completes a research reward",q.templ);}
      continue;
     }
    }
    st.claims_waiting=claims_wait;submit(q,wanted);return;
   }
 st.claims_waiting=claims_wait;
 // A waiting reward encounter of story research goes first: the game refuses that research's next claim
 // until it is caught.
 if(c.catch_encounters&&original_load&&begin_encounter(false,true))return;
 // Then story research: one met part or finished page at a time, never while the game is completing a reward.
 if(c.story&&!claims_wait&&st.active>=0&&st.completed>=0)
  for(size_t i=0;i<stories.size();++i){
   // A part already asked for is neither claimed again nor counted as done, so the next met part is
   // found and the page waits until the game lists every part as claimed.
   pgr_research::Story open=stories[i];
   for(size_t j=0;j<open.parts.size();++j)if(open.parts[j].status!=st.completed&&st.handled.count(story_key(stories[i],int(j))))open.parts[j].status=-1;
   const int index=pgr_research::decide_story(open,c,st.active,st.completed);if(index==pgr_research::kStoryNone)continue;
   if(st.handled.count(story_key(stories[i],index)))continue;
   if(unbox<bool>(call(st.quests.get(),"get_ExclusiveQuestCompletionInProgress")))break;
   submit_story(stories[i],index,story_templates[i]);return;
  }
 // Then snapshot tasks the buddy can complete, once per task and progress.
 if(c.tasks&pgr_research::kTaskSnapshot)
  for(const auto &snap:snaps){
   if(st.handled.count(snap.key))continue;
   if(!snap.wild){if(send_snapshot(snap))return;continue;}
   // A wild snapshot that cannot be put together is given up for this task, not tried again every pass.
   try{if(send_wild_snapshot(snap))return;}
   catch(const Failure &e){if(st.snapping)throw;st.handled.insert(snap.key);status("error",std::string("Wild snapshot: ")+e.where,snap.templ);}
  }
 // Then the waiting research encounters, one at a time. VGP may run alongside: the caught
 // Pokemon waits for the shared transfer slot to be free.
 if(c.catch_encounters&&original_load)begin_encounter(true,false);
}
}  // namespace
void pgr_research_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 owner=tid;md=metadata;
 try{step(tid);}
 catch(const Failure &e){
  if(st.enc!=E_IDLE)enc_done(e.where,false);else if(st.snapping)finish_snapshot(false,e.where);else if(st.pending!=pgr_research::NONE)finish(false,e.where);else status("error",e.where);
  st.next_scan=clock_ms()+kRetryMs;
 }catch(...){st.promise.reset();st.pending=pgr_research::NONE;st.snapping=false;st.enc=E_IDLE;st.encounter.reset();st.catch_response.reset();status("error","Research stopped: native failure");st.next_scan=clock_ms()+kRetryMs;}
}
bool pgr_research_evolve_pending(){
 return owner==uint64_t(gettid())&&st.quests&&st.evolution_scan&&clock_ms()-st.evolution_scan<2*kScanMs&&st.evolutions.needed();
}
bool pgr_research_evolve_enabled(){
 if(owner!=uint64_t(gettid()))return false;
 const auto c=config();return c.valid&&(c.tasks&pgr_research::kTaskEvolve);
}
bool pgr_research_begin_evolution(const char *account){
 if(busy||!account||!pgr_research_evolve_pending()||st.account!=account)return false;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 try{
  const auto c=config();if(!c.valid||!(c.tasks&pgr_research::kTaskEvolve))return false;
  Root current=resolve("Niantic.Holoholo.Quests","IQuestService");
  if(!current||current.get()!=st.quests.get()||text(call(st.player.get(),"get_PlayerId"))!=st.account)return false;
  return st.evolutions.reserve(evolution_goals(c));
 }catch(...){return false;}
}
// What Autopilot's next catch should do for open research tasks; stale after a minute without a scan.
extern "C" int pgr_research_catch_needs(){const uint64_t at=catch_needs_at.load();return at&&clock_ms()-at<60000?catch_needs.load():0;}
// Autopilot calls this with a wild Pokemon whose encounter it has just opened, before it throws: if an open
// wild snapshot task fits, the snapshot is sent first, so the catch cannot take the Pokemon away from it.
extern "C" void pgr_research_wild_seen(void *map_pokemon){
 if(busy||!ready||!map_pokemon||!owner||owner!=uint64_t(gettid())||wild_wanted.empty())return;
 if(st.promise||st.enc!=E_IDLE||st.pending!=pgr_research::NONE||st.snapping)return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 try{
  wild_init();if(klass(map_pokemon)!=wild.k)return;
  Root keep(map_pokemon),gm=resolve("","IGameMasterData");if(!gm)return;
  for(const auto &snap:wild_wanted){
   if(st.handled.count(snap.key))continue;
   uint64_t id=0;if(wild_try(snap,keep.get(),gm.get(),id)==1)return;
  }
 }catch(const Failure &e){if(st.snapping)finish_snapshot(false,e.where);}
 catch(...){st.promise.reset();st.snapping=false;st.snap_wild=false;}
}
void pgr_research_stop(){if(owner&&owner!=uint64_t(gettid()))return;if(!busy){owner=0;st.evolution_scan=0;st.promise.reset();st.pending=pgr_research::NONE;st.snapping=false;st.enc=E_IDLE;st.encounter.reset();st.catch_response.reset();}}
