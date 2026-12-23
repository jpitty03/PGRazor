#include "smart_battle.h"
#include "scene_cache.h"
#include "battle_counter.h"
#include "battle_tactics.h"
#include "smart_battle_party.h"
#include "combat_host.h"
#include "game_bindings.h"
#include "hook_engine.h"
#include "rocket_combat.h"
#include "rocket_lineup.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "shared_metadata.h"
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dlfcn.h>
#include <string>
#include <time.h>
#include <unistd.h>
#include <unordered_map>
#include <vector>

// Before battle: BattlePartyService.ConstructPartyAgainst (gyms, raids) and FindGruntParty (Rocket) are
// the game's own "which team" answers, so their result is swapped for one built from battle_counter.h.
// A Rocket opponent is known by its InvasionCharacter name, and its possible line-up comes from the published
// list Java sends (rocket_lineup.h). Without one, a typed grunt is countered by its type and anyone else
// meets the saved party, which the status then says.
//
// In battle: every 250 ms the opponent and active Pokemon are read. When either changes, the choice is
// made once after a short settle, and a swap goes through the game's own swap menu (Open, then the
// button's Swap, exactly what tapping does). Gyms use the older BattleFrame path, Rocket the VNext
// BattleState path. Raids are left alone in battle because the boss never changes.
//
// All game data (types, base stats, moves) comes from the game master at runtime.
namespace {
using namespace pgr_counter;
using namespace pgr_shared_meta;
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
bool busy=false,initialized=false,hooks_tried=false;
// fill_only: Smart battling is off but Auto Rocket runs, so only a short Rocket party is filled.
std::atomic<bool> enabled{false},fill_only{false},hooks_ready{false};std::atomic<uint64_t> owner{0};
constexpr uint64_t kStepMs=250,kSettleMs=1200,kOpenMs=350,kPressRetryMs=500,kPressGiveUpMs=4500,kTableRetryMs=5000;
constexpr int kMaxCandidates=60;

uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
template<class F>F fn(const void *p){require(p,"missing runtime export");return reinterpret_cast<F>(const_cast<void*>(p));}
void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
struct Root {
 uintptr_t h=0;
 Root()=default;explicit Root(void *v){if(v){h=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(v,0);require(h,"GC root");}}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;
 Root(Root &&r) noexcept:h(r.h){r.h=0;}
 Root& operator=(Root &&r) noexcept {if(this!=&r){reset();h=r.h;r.h=0;}return *this;}
 ~Root(){reset();}
 void reset(){if(h){fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);h=0;}}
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
// Which managed call threw, and the game's own message for it, so a field failure can be diagnosed from the log.
[[noreturn]] void managed_failure(void *m,void *ex){
 static std::string text;text="managed call failed: ";
 if(auto name=reinterpret_cast<const char*(*)(void*)>(dlsym(boot.handle,"il2cpp_method_get_name")))text+=name(m);
 if(auto format=reinterpret_cast<void(*)(void*,char*,int)>(dlsym(boot.handle,"il2cpp_format_exception"))){
  char detail[160]{};format(ex,detail,sizeof(detail)-1);text+=": ";
  for(const char *c=detail;*c;++c)text+=(*c=='"'||*c=='\\'||static_cast<unsigned char>(*c)<32)?' ':*c;
 }
 throw Failure{text.c_str()};
}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);if(ex)managed_failure(m,ex);return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(klass(o),name,n),o,args);}
template<class T>T unbox(void *o){require(o,"null result");T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");std::memcpy(&v,p,sizeof(v));return v;}
template<class T>T at(void *o,size_t off){T v{};std::memcpy(&v,static_cast<char*>(o)+off,sizeof(v));return v;}
void *h(unsigned id){return const_cast<void*>(md->opt_handles[id]);}
size_t field_offset(void *f){const size_t off=fn<size_t(*)(void*)>(exp("field_get_offset"))(f);require(off>=0x10&&off<0x1000,"field offset");return off;}
size_t off(void *k,const char *name){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);
 require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);return field_offset(f);
}
// The instance field whose type name contains text; obfuscated field names change with each game update.
size_t typed(void *k,const char *text){
 void *iter=nullptr;
 while(void *f=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(k,&iter)){
  if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
  if(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f)).find(text)!=std::string::npos)return field_offset(f);
 }
 throw Failure{text};
}
Root type_object(void *k){return Root(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k)));}
Root resolve(void *contract){
 Root map(pgr_scene_map(h(H_IL_MAP),h(H_IL_FIND_M)));if(!map)return {};
 Root container(invoke(h(H_IL_CONTAINER_M),map.get()));if(!container)return {};
 Root target=type_object(contract);void *resolve_args[]={target.get()};return Root(invoke(h(H_IL_RESOLVE_M),container.get(),resolve_args));
}

const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}
void event(const std::string &json){auto tr=transport();if(!tr)return;PgrRuntimeTransportString s[]={{"smart-battle",12},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,s,2);}
void status(const char *phase,const std::string &message){event(std::string("{\"phase\":\"")+phase+"\",\"message\":\""+message+"\"}");}

// "F2|mode|lineups": 1 = Smart battling, 2 = only fill short Rocket parties (Auto Rocket with Smart battling
// off); anything else (or a stale snapshot) means off. Returns the mode, 0 when off. lineups is empty until
// Java has them.
pgr_rocket_lineup::Lineups lineups;std::string lineups_text;
int configured(){
 static char s[16384];
 auto tr=transport();PgrRuntimeTransportSample a{};uint32_t n=0;
 if(!tr||tr->sample(&a)||!a.snapshot_fresh||a.fault||tr->get_string(21,s,sizeof(s),&n)||n<5||std::memcmp(s,"F2|",3)!=0||s[4]!='|')return 0;
 const int mode=s[3]=='1'?1:s[3]=='2'?2:0;
 if(lineups_text.compare(0,std::string::npos,s+5,n-5)!=0){
  lineups_text.assign(s+5,n-5);
  if(!pgr_rocket_lineup::parse_lineups(lineups_text,lineups))status("error","Rocket line-ups could not be read");
  else event("{\"phase\":\"lineups\",\"count\":"+std::to_string(lineups.size())+"}");
 }
 int active=0,ready=0;tr->get_bool(3,&active);tr->get_bool(16,&ready);return active&&ready?mode:0;
}
pgr_smart_party::HealingPolicy healing_policy(){
 auto tr=transport();PgrRuntimeTransportSample a{};char s[64]{};uint32_t n=0;
 if(!tr||tr->sample(&a)||!a.snapshot_fresh||a.fault||tr->get_string(18,s,sizeof(s)-1,&n)||n>=sizeof(s))return {};
 int active=0,ready=0;
 if(tr->get_bool(3,&active)||tr->get_bool(16,&ready)||!active||!ready)return {};
 s[n]=0;return pgr_smart_party::healing_policy(s);
}
bool gate(){
 const uint64_t tid=owner.load(std::memory_order_acquire);
 return enabled.load(std::memory_order_acquire)&&tid&&tid==uint64_t(gettid());
}

// ---- Game master tables ----------------------------------------------------------------------
struct Species {int type[2];int attack,defense,stamina;int charged[8]={};int charged_count=0;};  // charged: every charged move it can know (elite included)
std::unordered_map<int,Move> moves;
std::unordered_map<uint64_t,Species> species;
uint64_t next_table_try=0;
bool tables_ready(){return moves.size()>100&&species.size()>500;}
uint64_t species_key(int id,int form){return (uint64_t(uint32_t(id))<<32)|uint32_t(form);}

// Dictionary<K,V> with reference V and a key of at most 8 bytes: { int hash; int next; K key; V value }.
// A wrapper type (the game's DefaultDictionary) may hold the real dictionary in a field.
void *field_named(void *k,const char *a,const char *b){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,a);
 return f?f:fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,b);
}
template<class F>void each_entry(void *dict,F &&visit){
 void *k=klass(dict);
 if(!field_named(k,"_entries","entries")){dict=at<void*>(dict,typed(k,"Dictionary"));if(!dict)return;k=klass(dict);}
 void *entries_field=field_named(k,"_entries","entries"),*count_field=field_named(k,"_count","count");
 require(entries_field&&count_field,"dictionary fields");
 void *entries=at<void*>(dict,field_offset(entries_field));if(!entries)return;
 const int count=at<int32_t>(dict,field_offset(count_field));
 require(count>=0&&uint64_t(count)<=at<uint64_t>(entries,0x18),"dictionary size");
 for(int i=0;i<count;++i){
  const size_t e=0x20+size_t(i)*24;
  if(at<int32_t>(entries,e)<0||at<int32_t>(entries,e+4)<-1)continue;
  uint64_t key=at<uint64_t>(entries,e+8);void *value=at<void*>(entries,e+16);
  if(value)visit(key,value);
 }
}

// Move and species settings live either as raw templates (group -> id -> template) or in the typed
// store (message type -> key -> message), depending on the data; both are read.
int table_reports=0;
void load_tables(){
 Root gm=resolve(cls("","IGameMasterData"));require(bool(gm),"game master unavailable");
 void *tk=cls("Holoholo.Rpc","GameMasterClientTemplateProto");void *get_move=method(tk,"get_Move",0),*get_pokemon=method(tk,"get_Pokemon",0);
 void *mk=cls("Holoholo.Rpc","MoveSettingsProto"),*pk=cls("Holoholo.Rpc","PokemonSettingsProto"),*sk=cls("Holoholo.Rpc","PokemonStatsAttributesProto");
 const size_t m_id=off(mk,"UniqueId"),m_type=off(mk,"Type"),m_power=off(mk,"Power"),m_ms=off(mk,"DurationMs"),m_energy=off(mk,"EnergyDelta");
 const size_t p_id=off(pk,"uniqueId_"),p_t1=off(pk,"type1_"),p_t2=off(pk,"type2_"),p_stats=off(pk,"stats_"),p_form=off(pk,"form_");
 const size_t p_charged=off(pk,"cinematicMoves_"),p_elite=off(pk,"eliteCinematicMove_");
 const size_t s_sta=off(sk,"BaseStamina"),s_atk=off(sk,"BaseAttack"),s_def=off(sk,"BaseDefense");
 std::unordered_map<int,Move> new_moves;std::unordered_map<uint64_t,Species> new_species;
 auto add_move=[&](void *ms){
  Move m;m.type=at<int32_t>(ms,m_type);m.power=at<float>(ms,m_power);m.seconds=at<int32_t>(ms,m_ms)/1000.0;m.energy=std::abs(at<int32_t>(ms,m_energy));m.charged=at<int32_t>(ms,m_energy)<0;m.known=m.seconds>0;
  new_moves[at<int32_t>(ms,m_id)]=m;
 };
 auto add_pokemon=[&](void *ps){
  void *stats=at<void*>(ps,p_stats);if(!stats)return;
  Species sp{{at<int32_t>(ps,p_t1),at<int32_t>(ps,p_t2)},at<int32_t>(stats,s_atk),at<int32_t>(stats,s_def),at<int32_t>(stats,s_sta)};
  const int id=at<int32_t>(ps,p_id);if(!id||sp.attack<=0)return;
  for(size_t list_off:{p_charged,p_elite}){
   void *list=at<void*>(ps,list_off);if(!list)continue;
   void *lk=klass(list);void *arr_f=field_named(lk,"array","array"),*count_f=field_named(lk,"count","count");if(!arr_f||!count_f)continue;
   void *arr=at<void*>(list,field_offset(arr_f));const int n=at<int32_t>(list,field_offset(count_f));
   if(!arr||n<=0||n>32||uint64_t(n)>at<uint64_t>(arr,0x18))continue;
   for(int i=0;i<n&&sp.charged_count<8;++i){const int mv=at<int32_t>(arr,0x20+size_t(i)*4);if(mv>0)sp.charged[sp.charged_count++]=mv;}
  }
  new_species[species_key(id,at<int32_t>(ps,p_form))]=sp;
  new_species.emplace(species_key(id,0),sp);  // Forms with no entry of their own fall back to this.
 };
 int templates=0,messages=0,stores=0;void *iter=nullptr;void *gk=klass(gm.get());
 while(void *f=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(gk,&iter)){
  if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
  const std::string name=typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
  if(name.find("Dictionary")==std::string::npos||name.find("Func")!=std::string::npos)continue;
  const bool raw=name.find("GameMasterClientTemplateProto")!=std::string::npos;
  const bool typed_store=name.find("System.Type")!=std::string::npos&&name.find("System.Object")!=std::string::npos&&name.find("IMessage")!=std::string::npos;
  if(!raw&&!typed_store)continue;
  void *store=at<void*>(gm.get(),field_offset(f));if(!store)continue;
  ++stores;
  each_entry(store,[&](uint64_t,void *group){
   each_entry(group,[&](uint64_t,void *item){
    if(raw){
     ++templates;
     if(void *ms=invoke(get_move,item))add_move(ms);else if(void *ps=invoke(get_pokemon,item))add_pokemon(ps);
    }else{
     ++messages;
     void *ik=klass(item);if(ik==mk)add_move(item);else if(ik==pk)add_pokemon(item);
    }
   });
  });
 }
 moves.swap(new_moves);species.swap(new_species);
 if(table_reports<4){++table_reports;event("{\"phase\":\"tables\",\"stores\":"+std::to_string(stores)+",\"templates\":"+std::to_string(templates)+",\"messages\":"+std::to_string(messages)+",\"moves\":"+std::to_string(moves.size())+",\"species\":"+std::to_string(species.size())+"}");}
 if(tables_ready())status("ready","Smart battling ready");
}

const Species *species_of(int id,int form){
 auto it=species.find(species_key(id,form));if(it==species.end())it=species.find(species_key(id,0));
 return it==species.end()?nullptr:&it->second;
}
Move move_of(int id){auto it=moves.find(id);return it==moves.end()?Move{}:it->second;}

struct ProtoFields {void *k=nullptr;size_t id=0,species=0,hp=0,max_hp=0,move1=0,move2=0,move3=0,iva=0,ivd=0,ivs=0,cpm=0,extra=0,egg=0,fort=0,station=0,display=0,fusion=0;};
ProtoFields pf;size_t display_form=0,display_align=0;
void load_proto_fields(){
 if(pf.k)return;
 ProtoFields f;f.k=cls("Holoholo.Rpc","PokemonProto");
 f.id=off(f.k,"id_");f.species=off(f.k,"pokemonId_");f.hp=off(f.k,"stamina_");f.move1=off(f.k,"move1_");f.move2=off(f.k,"move2_");f.move3=off(f.k,"move3_");
 f.max_hp=off(f.k,"maxStamina_");
 f.iva=off(f.k,"individualAttack_");f.ivd=off(f.k,"individualDefense_");f.ivs=off(f.k,"individualStamina_");f.cpm=off(f.k,"cpMultiplier_");f.extra=off(f.k,"additionalCpMultiplier_");
 f.egg=off(f.k,"isEgg_");f.fort=off(f.k,"deployedFortId_");f.station=off(f.k,"deployedStationId_");f.display=off(f.k,"pokemonDisplay_");
 // Optional: a game without it just skips the fused-component check.
 try{f.fusion=off(f.k,"isFusion_");}catch(const Failure&){f.fusion=0;}
 void *d=cls("Holoholo.Rpc","PokemonDisplayProto");display_form=off(d,"Form");display_align=off(d,"Alignment");
 pf=f;
}
// Reshiram, Zekrom, Solgaleo or Lunala held inside a fused Kyurem/Necrozma: still listed, but the game
// refuses it in a party (issue #111).
bool fused_in(void *p){
 if(!pf.fusion||!at<bool>(p,pf.fusion))return false;
 const int32_t s=at<int32_t>(p,pf.species);return s==643||s==644||s==791||s==792;
}
bool has_text(void *o,size_t offset){void *s=at<void*>(o,offset);return s&&at<int32_t>(s,0x10)>0;}

struct Stats {const Species *sp=nullptr;double attack=0,defense=0;};
Stats stats_of(void *p){
 Stats out;void *display=at<void*>(p,pf.display);
 const int form=display?at<int32_t>(display,display_form):0;
 out.sp=species_of(at<int32_t>(p,pf.species),form);if(!out.sp)return out;
 const double cpm=double(at<float>(p,pf.cpm))+double(at<float>(p,pf.extra));
 out.attack=(out.sp->attack+at<int32_t>(p,pf.iva))*cpm;out.defense=(out.sp->defense+at<int32_t>(p,pf.ivd))*cpm;
 if(display&&at<int32_t>(display,display_align)==1){out.attack*=1.2;out.defense/=1.2;}  // Shadow
 return out;
}
// hp<0 means use the HP stored on the Pokemon.
bool fighter_of(void *p,Fighter &f,int hp=-1){
 const Stats s=stats_of(p);if(!s.sp||s.attack<=0)return false;
 f.type[0]=s.sp->type[0];f.type[1]=s.sp->type[1];f.attack=s.attack;f.defense=s.defense;
 f.hp=hp>=0?hp:at<int32_t>(p,pf.hp);
 f.fast=move_of(at<int32_t>(p,pf.move1));f.charged[0]=move_of(at<int32_t>(p,pf.move2));f.charged[1]=move_of(at<int32_t>(p,pf.move3));
 return true;
}
bool foe_of(void *p,Foe &e){
 const Stats s=stats_of(p);if(!s.sp||s.attack<=0)return false;
 e.type[0]=s.sp->type[0];e.type[1]=s.sp->type[1];e.attack=s.attack;e.defense=s.defense;
 e.fast=move_of(at<int32_t>(p,pf.move1));e.charged=move_of(at<int32_t>(p,pf.move2));
 return true;
}

std::vector<void*> storage(Root &hold){
 Root bag=resolve(cls("Niantic.Holoholo","IPokemonBag"));require(bool(bag),"Pokemon storage unavailable");
 Root all(call(bag.get(),"get_AllPokemon"));require(bool(all),"Pokemon storage list unavailable");
 void *k=klass(all.get());
 const int n=unbox<int32_t>(invoke(method(k,"get_Count",0),all.get()));require(n>=0&&n<=30000,"Pokemon storage size");
 hold=Root(fn<void*(*)(void*,uintptr_t)>(exp("array_new"))(pf.k,uintptr_t(n)));require(bool(hold),"storage copy");
 int zero=0;void *args[]={hold.get(),&zero};invoke(method(k,"CopyTo",2),all.get(),args);
 std::vector<void*> out;out.reserve(size_t(n));
 for(int i=0;i<n;++i){void *p=at<void*>(hold.get(),0x20+size_t(i)*8);if(p&&klass(p)==pf.k)out.push_back(p);}
 return out;
}

// ---- Before battle ---------------------------------------------------------------------------
// The party to use instead of original, or null to keep it. filter is the game's own eligibility check.
// slots (Rocket only): which of the opponent's slots each foe may appear in.
// keep_saved keeps the saved party's healthy members and only fills its empty or fainted slots.
void *counter_party(const std::vector<Foe> &foes,void *original,void *filter,const std::vector<int> &slots={},bool keep_saved=false){
 const bool rocket=!slots.empty();
 if(foes.empty()||!original||(rocket&&slots.size()!=foes.size()))return nullptr;
 void *party_class=klass(original);const size_t team_at=off(party_class,"TeamProtos");
 void *old_team=at<void*>(original,team_at);
 const uint64_t old_length=old_team?at<uint64_t>(old_team,0x18):0;if(old_length>6)return nullptr;
 const int old_size=int(old_length),size=pgr_smart_party::team_size(old_size,rocket);if(!size)return nullptr;
 std::vector<void*> kept;
 if(keep_saved){
  for(int i=0;i<old_size&&int(kept.size())<size;++i){void *p=at<void*>(old_team,0x20+size_t(i)*8);if(p&&klass(p)==pf.k&&at<int32_t>(p,pf.hp)>0)kept.push_back(p);}
  if(int(kept.size())>=size)return nullptr;
 }
 auto is_kept=[&](void *p){const uint64_t id=at<uint64_t>(p,pf.id);for(void *k:kept)if(at<uint64_t>(k,pf.id)==id)return true;return false;};
 Root hold;std::vector<void*> all=storage(hold);
 const auto healing=healing_policy();
 struct Rated {void *p;std::vector<double> scores;double best;};
 std::vector<Rated> rated;rated.reserve(all.size());
 for(void *p:all){
  if(at<bool>(p,pf.egg)||has_text(p,pf.fort)||has_text(p,pf.station)||at<int32_t>(p,pf.hp)<=0||is_kept(p)||fused_in(p))continue;
  Fighter f;if(!fighter_of(p,f))continue;
  f.hp=pgr_smart_party::selection_hp(at<int32_t>(p,pf.hp),at<int32_t>(p,pf.max_hp),healing);
  Rated r{p,{},0};for(const Foe &e:foes){const double s=rocket?duel(f,e):matchup(f,e);r.scores.push_back(s);r.best=std::max(r.best,s);}
  if(r.best>0)rated.push_back(std::move(r));
 }
 if(rocket){
  std::vector<std::vector<double>> all_scores;for(const Rated &r:rated)all_scores.push_back(r.scores);
  std::vector<Rated> ordered;for(int i:pgr_rocket_lineup::candidate_order(all_scores))ordered.push_back(std::move(rated[size_t(i)]));
  rated.swap(ordered);
 }else std::sort(rated.begin(),rated.end(),[](const Rated &a,const Rated &b){return a.best>b.best;});
 // The game's filter is a managed call, so only ask it about the strongest candidates.
 std::vector<Rated> eligible;void *invoke_method=filter?method(klass(filter),"Invoke",1):nullptr;
 for(Rated &r:rated){
  if(int(eligible.size())>=kMaxCandidates)break;
  if(filter){void *args[]={r.p};if(!unbox<bool>(invoke(invoke_method,filter,args)))continue;}
  eligible.push_back(std::move(r));
 }
 std::vector<std::vector<double>> scores;
 for(void *p:kept){  // The new ones have to cover what these cannot.
  std::vector<double> row(foes.size(),0);Fighter f;if(fighter_of(p,f))for(size_t i=0;i<foes.size();++i)row[i]=duel(f,foes[i]);
  scores.push_back(std::move(row));
 }
 for(const Rated &r:eligible)scores.push_back(r.scores);
 std::vector<int> picks=rocket?pgr_rocket_lineup::pick_team(scores,slots,size,int(kept.size())):pick_team(scores,int(foes.size()),size);
 for(int &i:picks)i-=int(kept.size());
 if(picks.empty())return nullptr;
 Root array(fn<void*(*)(void*,uintptr_t)>(exp("array_new"))(pf.k,uintptr_t(size)));require(bool(array),"team array");
 std::vector<void*> team=kept;for(int i:picks)team.push_back(eligible[size_t(i)].p);
 // Slots we could not fill keep the game's own choices.
 for(int i=0;!keep_saved&&i<old_size&&int(team.size())<size;++i){
  void *p=at<void*>(old_team,0x20+size_t(i)*8);if(!p)continue;
  const uint64_t id=at<uint64_t>(p,pf.id);bool dup=false;for(void *t:team)dup=dup||at<uint64_t>(t,pf.id)==id;
  if(!dup)team.push_back(p);
 }
 auto *members=reinterpret_cast<void**>(static_cast<char*>(array.get())+0x20);
 for(size_t i=0;i<team.size();++i)members[i]=team[i];
 Root out(fn<void*(*)(void*)>(exp("object_new"))(party_class));require(bool(out),"new party");
 int number=at<int32_t>(original,off(party_class,"<TeamNumber>k__BackingField"));
 void *args[]={&number,at<void*>(original,off(party_class,"<TeamName>k__BackingField")),array.get(),at<void*>(original,off(party_class,"LeagueId"))};
 invoke(method(party_class,".ctor",4),out.get(),args);
 if(keep_saved)event("{\"phase\":\"filled\",\"kept\":"+std::to_string(kept.size())+",\"added\":"+std::to_string(picks.size())+",\"candidates\":"+std::to_string(rated.size())+"}");
 else event(std::string("{\"phase\":\"team\",\"rocket\":")+(rocket?"true":"false")+",\"lineup\":"+(foes.size()>1?"true":"false")+",\"foes\":"+std::to_string(foes.size())+",\"size\":"+std::to_string(picks.size())+",\"candidates\":"+std::to_string(rated.size())+"}");
 return out.get();
}

using Construct=void*(*)(void*,void*,int,void*,float,void*,const void*);
std::atomic<Construct> construct_original{nullptr};
void *hook_construct(void *self,void *enemies,int number,void *conditions,float multiplier,void *filter,const void *m){
 void *result=construct_original.load(std::memory_order_acquire)(self,enemies,number,conditions,multiplier,filter,m);
 if(!result||!enemies||!gate()||fill_only.load(std::memory_order_acquire)||!tables_ready())return result;
 try{
  void *enumerable=cls("System.Collections","IEnumerable"),*enumerator=cls("System.Collections","IEnumerator");
  void *virtual_of=exp("object_get_virtual_method");
  auto dispatch=[&](void *o,void *iface_method){void *v=fn<void*(*)(void*,void*)>(virtual_of)(o,iface_method);require(v,"interface dispatch");return v;};
  Root it(invoke(dispatch(enemies,method(enumerable,"GetEnumerator",0)),enemies));require(bool(it),"enemy list");
  void *move_next=dispatch(it.get(),method(enumerator,"MoveNext",0)),*current=dispatch(it.get(),method(enumerator,"get_Current",0));
  std::vector<Foe> foes;
  // A struct enumerator (List<T>'s) comes back boxed, but its methods take a pointer to the struct itself.
  void *receiver=it.get();
  if(fn<bool(*)(void*)>(exp("class_is_valuetype"))(klass(receiver)))receiver=fn<void*(*)(void*)>(boot.runtime.object_unbox)(receiver);
  while(foes.size()<12&&unbox<bool>(invoke(move_next,receiver))){void *p=invoke(current,receiver);Foe e;if(p&&klass(p)==pf.k&&foe_of(p,e))foes.push_back(e);}
  if(void *party=counter_party(foes,result,filter))return party;
 }catch(const Failure &f){status("error",std::string("Team pick skipped: ")+f.where);}
 catch(...){status("error","Team pick skipped: native failure");}
 return result;
}

// InvasionCharacter value -> what its managed name (CharacterFireGruntMale) says about it.
struct Opponent {int type=0;std::string key;};  // type 0: not announced; key: rocket_lineup.h's
std::unordered_map<int,Opponent> opponents;
void load_opponents(void *hook_method){
 void *type=const_cast<void*>(fn<const void*(*)(void*,uint32_t)>(exp("method_get_param"))(hook_method,0));require(type,"grunt parameter");
 void *k=fn<void*(*)(void*)>(exp("class_from_type"))(type);require(k,"grunt enum");
 void *iter=nullptr;
 while(void *f=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(k,&iter)){
  if((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)!=0x8050)continue;
  const char *name=fn<const char*(*)(void*)>(exp("field_get_name"))(f);if(!name)continue;
  int value=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&value);
  Opponent o{pgr_smart_party::grunt_type(name),pgr_rocket_lineup::character_key(name)};if(!o.key.empty())opponents[value]=o;
 }
 require(!opponents.empty(),"No Rocket opponents recognized");
 event("{\"phase\":\"rocket-opponents\",\"count\":"+std::to_string(opponents.size())+"}");
}
// Every Pokemon a line-up may bring, as shadows at typical stats. The published types are used because
// the list names forms (Alolan, Galarian) that the Dex number alone does not.
void lineup_foes(const pgr_rocket_lineup::Lineup &lineup,std::vector<Foe> &foes,std::vector<int> &slots){
 for(int s=0;s<pgr_rocket_lineup::kSlots;++s)for(const auto &o:lineup.slot[s]){
  Foe e;e.type[0]=o.type[0];e.type[1]=o.type[1];
  if(const Species *sp=species_of(o.dex,0)){e.attack=(sp->attack+15)*0.7*1.2;e.defense=(sp->defense+15)*0.7/1.2;}
  foes.push_back(e);slots.push_back(s);
 }
}
using FindGrunt=void*(*)(void*,int,const void*);
std::atomic<FindGrunt> grunt_original{nullptr};
void *hook_grunt(void *self,int character,const void *m){
 void *result=grunt_original.load(std::memory_order_acquire)(self,character,m);
 if(!gate()||!tables_ready())return result;
 try{
  auto it=opponents.find(character);const Opponent who=it==opponents.end()?Opponent{}:it->second;
  const auto *lineup=pgr_rocket_lineup::find_lineup(lineups,who.key);
  event("{\"phase\":\"grunt-party\",\"character\":"+std::to_string(character)+",\"key\":\""+who.key+"\",\"type\":"+std::to_string(who.type)+",\"lineup\":"+(lineup?"true":"false")+",\"saved\":"+(result?"true":"false")+"}");
  if(!result)return result;
  std::vector<Foe> foes;std::vector<int> slots;
  if(lineup)lineup_foes(*lineup,foes,slots);
  else{Foe e;e.type[0]=who.type;foes.push_back(e);slots.push_back(0);}  // type 0 is a neutral foe
  const bool fill=fill_only.load(std::memory_order_acquire),known=lineup||who.type;
  if(!fill&&known)if(void *party=counter_party(foes,result,nullptr,slots))return party;
  // Smart battling is off, or nothing is known about this opponent. The game won't start a Rocket battle
  // with fewer than three, so keep the saved party and fill its empty or fainted slots.
  void *party=counter_party(foes,result,nullptr,slots,true);
  if(!fill&&!known)status("no-lineup","No current line-up for this Rocket opponent; using your saved team");
  if(party)return party;
 }catch(const Failure &f){status("error",std::string("Rocket team pick skipped: ")+f.where);}
 catch(...){status("error","Rocket team pick skipped: native failure");}
 return result;
}

// ---- In battle -------------------------------------------------------------------------------
using Start=void(*)(void*,const void*);
std::atomic<Start> gym_start_original{nullptr},vnext_start_original{nullptr};
Root gym_ui,vnext_ui;
void hook_gym_start(void *self,const void *m){
 gym_start_original.load(std::memory_order_acquire)(self,m);
 if(self&&owner.load(std::memory_order_acquire)==uint64_t(gettid())){try{gym_ui=Root(self);}catch(...){}}
}
void hook_vnext_start(void *self,const void *m){
 vnext_start_original.load(std::memory_order_acquire)(self,m);
 if(self&&owner.load(std::memory_order_acquire)==uint64_t(gettid())){try{vnext_ui=Root(self);}catch(...){}}
}

struct Watch {uint64_t foe=0,active=0,due=0;bool seen=false;};
Watch gym_watch,rocket_watch;
// A press in progress: the menu has been opened and the target's button comes next.
struct Press {bool on=false,vnext=false;int presses=0;uint64_t target=0,since=0,next=0;}press;
uint64_t next_step=0;

void note(Watch &w,uint64_t foe,uint64_t active,uint64_t now){
 if(w.seen&&w.foe==foe&&w.active==active)return;
 w.seen=true;w.foe=foe;w.active=active;w.due=now+kSettleMs;
}
void begin_press(void *ui,bool vnext,uint64_t target,uint64_t now){
 if(unbox<bool>(call(ui,"get_IsOpen")))return;  // The player is using the menu: leave it alone.
 call(ui,"Open");press=Press{};press.on=true;press.vnext=vnext;press.target=target;press.since=now;press.next=now+kOpenMs;
}
void end_press(void *ui){if(ui&&unbox<bool>(call(ui,"get_IsOpen")))call(ui,"Dismiss");press=Press{};}

// The Pokemon currently out, read fresh from the battle; 0 if it cannot be read right now.
uint64_t gym_active_id(void *ui){
 void *service=at<void*>(ui,typed(klass(ui),"IBattleFrameObservableService"));if(!service)return 0;
 void *frame=at<void*>(service,typed(klass(service),"Niantic.Holoholo.Battle.BattleFrame"));if(!frame)return 0;
 void *player=at<void*>(frame,off(klass(frame),"LocalPlayer"));if(!player)return 0;
 void *active=call(player,"get_ActivePokemon");if(!active)return 0;
 void *p=call(active,"get_Pokemon");return p?at<uint64_t>(p,pf.id):0;
}
uint64_t vnext_active_id(void *ui);

// The game's Swap quietly does nothing while the active Pokemon is busy (an attack or dodge still
// playing), and leaves the menu open. Attacks are paused while the menu is open, so keep pressing
// until the Pokemon actually changes or the time runs out.
void continue_press(uint64_t now){
 if(now<press.next)return;
 void *ui=(press.vnext?vnext_ui:gym_ui).get();
 if(!ui){press=Press{};return;}
 const char *mode=press.vnext?"rocket":"gym";
 if((press.vnext?vnext_active_id(ui):gym_active_id(ui))==press.target){
  event(std::string("{\"phase\":\"swapped\",\"mode\":\"")+mode+"\",\"presses\":"+std::to_string(press.presses)+"}");
  // The game may bring the target in by itself (after a faint) with the menu still open; attacks stay
  // paused while it is, so close it.
  end_press(ui);return;
 }
 const bool timed_out=now-press.since>kPressGiveUpMs;
 if(!unbox<bool>(call(ui,"get_IsOpen"))){
  if(timed_out){if(press.presses)event(std::string("{\"phase\":\"swap-refused\",\"mode\":\"")+mode+"\",\"presses\":"+std::to_string(press.presses)+"}");press=Press{};}
  else press.next=now+kOpenMs;
  return;
 }
 if(timed_out){
  event(std::string("{\"phase\":\"swap-refused\",\"mode\":\"")+mode+"\",\"presses\":"+std::to_string(press.presses)+"}");
  end_press(ui);return;
 }
 press.next=now+kPressRetryMs;
 void *list=at<void*>(ui,typed(klass(ui),press.vnext?"SwapButtonVNext>":".SwapButton>"));
 if(!list)return;
 const int count=unbox<int>(call(list,"get_Count"));
 void *get_item=method(klass(list),"get_Item",1);
 void *selectable=cls("UnityEngine.UI","Selectable");
 for(int i=0;i<count&&i<16;++i){
  void *args[]={&i};void *button=invoke(get_item,list,args);if(!button)continue;
  void *bk=klass(button);uint64_t id=0;
  if(press.vnext)id=at<uint64_t>(button,typed(bk,"System.UInt64"));
  else{void *p=at<void*>(button,typed(bk,"Holoholo.Rpc.PokemonProto"));id=p?at<uint64_t>(p,pf.id):0;}
  if(id!=press.target)continue;
  void *ui_button=at<void*>(button,typed(bk,"UnityEngine.UI.Button"));
  if(ui_button&&unbox<bool>(invoke(method(selectable,"IsInteractable",0),ui_button))){call(button,"Swap");++press.presses;}
  return;
 }
}

void step_gym(uint64_t now){
 void *ui=gym_ui.get();if(!ui)return;
 void *service=at<void*>(ui,typed(klass(ui),"IBattleFrameObservableService"));if(!service)return;
 void *frame=at<void*>(service,typed(klass(service),"Niantic.Holoholo.Battle.BattleFrame"));if(!frame)return;
 void *fk=klass(frame);
 void *player=at<void*>(frame,off(fk,"LocalPlayer")),*enemy_frame=at<void*>(frame,off(fk,"EnemyPokemon"));
 if(!player||!enemy_frame)return;
 void *pk=klass(player);void *team=at<void*>(player,off(pk,"Pokemon"));if(!team)return;
 const int active=at<int32_t>(player,off(pk,"ActivePokemonIndex"));
 void *enemy=call(enemy_frame,"get_Pokemon");if(!enemy)return;
 Foe foe;if(!foe_of(enemy,foe))return;
 const int count=unbox<int>(call(team,"get_Count"));if(count<=0||count>6)return;
 void *get_item=method(klass(team),"get_Item",1);
 std::vector<double> scores;std::vector<uint64_t> ids;uint64_t active_id=0;bool active_down=false;
 for(int i=0;i<count;++i){
  void *args[]={&i};void *pokemon_frame=invoke(get_item,team,args);double s=0;uint64_t id=0;
  if(pokemon_frame){
   void *p=call(pokemon_frame,"get_Pokemon");
   if(p){
    id=at<uint64_t>(p,pf.id);
    const int health=unbox<int32_t>(call(pokemon_frame,"get_Health"));
    Fighter f;if(health>0&&!unbox<bool>(call(pokemon_frame,"get_IsFainted"))&&fighter_of(p,f,health))s=matchup(f,foe);
   }
  }
  scores.push_back(s);ids.push_back(id);
  if(i==active){active_id=id;active_down=!pokemon_frame||unbox<bool>(call(pokemon_frame,"get_IsFainted"))||unbox<int32_t>(call(pokemon_frame,"get_Health"))<=0;}
 }
 note(gym_watch,at<uint64_t>(enemy,pf.id),active_id,now);
 if(!gym_watch.due||now<gym_watch.due)return;
 if(unbox<bool>(call(player,"get_IsSwapping")))return;
 // The active Pokemon fainted: the game sends the next one in by itself; decide once it is out.
 if(active_down){gym_watch.due=now+kSettleMs;return;}
 gym_watch.due=0;
 const int target=choose_swap(scores,active);
 if(target>=0&&ids[size_t(target)])begin_press(ui,false,ids[size_t(target)],now);
}

// The BattleState reachable from a VNext swap control, through its battle director.
void *battle_state_of(void *control){
 void *director=at<void*>(control,typed(klass(control),"IBattleDirector"));if(!director)return nullptr;
 return call(director,"get_CurrentState");
}
void *dict_first(void *dict){void *found=nullptr;each_entry(dict,[&](uint64_t,void *v){if(!found)found=v;});return found;}
void *state_for(void *dict,uint64_t id){void *found=nullptr;each_entry(dict,[&](uint64_t key,void *v){if(key==id)found=v;});return found;}
uint64_t active_pokemon_of(void *actor){
 void *proto=at<void*>(actor,off(klass(actor),"<ActorProto>k__BackingField"));if(!proto)return 0;
 return at<uint64_t>(proto,off(klass(proto),"ActivePokemonId"));
}
uint64_t vnext_active_id(void *ui){
 void *state=battle_state_of(ui);if(!state)return 0;
 void *actor=call(state,"get_LocalActor");return actor?active_pokemon_of(actor):0;
}
// The opponent's types, from its battle record. Line-up moves are not exposed, so moves stay unknown.
bool vnext_foe(void *state,Foe &e,uint64_t &foe_id){
 void *sk=klass(state);
 void *opponents=at<void*>(state,off(sk,"ActiveOpponents"));if(!opponents)return false;
 void *actor=dict_first(opponents);if(!actor)return false;
 foe_id=active_pokemon_of(actor);if(!foe_id)return false;
 void *list=at<void*>(state,off(sk,"PokemonList"));if(!list)return false;
 void *foe_state=state_for(list,foe_id);if(!foe_state)return false;
 void *proto=at<void*>(foe_state,off(klass(foe_state),"<Pokemon>k__BackingField"));if(!proto)return false;
 void *pk=klass(proto);void *display=at<void*>(proto,off(pk,"Display"));
 const Species *sp=species_of(at<int32_t>(proto,off(pk,"PokedexId")),display?at<int32_t>(display,display_form):0);if(!sp)return false;
 e.type[0]=sp->type[0];e.type[1]=sp->type[1];e.attack=(sp->attack+15)*0.7;e.defense=(sp->defense+15)*0.7;
 return true;
}
std::unordered_map<uint64_t,void*> storage_index(Root &hold){
 std::unordered_map<uint64_t,void*> out;for(void *p:storage(hold))out[at<uint64_t>(p,pf.id)]=p;return out;
}
double vnext_score(const std::unordered_map<uint64_t,void*> &bag,void *pokemon_state,uint64_t id,const Foe &foe){
 auto it=bag.find(id);if(it==bag.end()||!pokemon_state)return 0;
 const int health=at<int32_t>(pokemon_state,off(klass(pokemon_state),"CurrentHealth"));
 Fighter f;return health>0&&fighter_of(it->second,f,health)?duel(f,foe):0;
}

void step_rocket(uint64_t now){
 void *ui=vnext_ui.get();if(!ui)return;
 void *state=battle_state_of(ui);if(!state)return;
 void *sk=klass(state);if(!at<bool>(state,off(sk,"HasReceivedStateForBattle")))return;
 Foe foe;uint64_t foe_id=0;if(!vnext_foe(state,foe,foe_id))return;
 void *actor=call(state,"get_LocalActor");if(!actor)return;
 const uint64_t active_id=active_pokemon_of(actor);if(!active_id)return;
 note(rocket_watch,foe_id,active_id,now);
 if(!rocket_watch.due||now<rocket_watch.due)return;
 rocket_watch.due=0;
 void *roster=at<void*>(actor,off(klass(actor),"Roster"));if(!roster)return;
 Root hold;const auto bag=storage_index(hold);
 std::vector<double> scores;std::vector<uint64_t> ids;int active=-1;
 each_entry(roster,[&](uint64_t id,void *pokemon_state){if(id==active_id)active=int(ids.size());scores.push_back(vnext_score(bag,pokemon_state,id,foe));ids.push_back(id);});
 const int target=choose_swap(scores,active);
 if(target>=0)begin_press(ui,true,ids[size_t(target)],now);
}

bool gym_battle(){
 auto api=static_cast<const PgrCombatHostApi*>(pgrazor_combat_host_api(1));if(!api||!api->sample)return false;
 PgrCombatHostSample s{};s.version=1;s.size=sizeof(s);
 return api->sample(&s)==0&&s.battle_scope_active==1&&s.battle_mode==1;
}
bool rocket_battle(){
 auto api=static_cast<const pgr_rocket_combat_api_v1*>(pgrazor_rocket_combat_api(1));if(!api||!api->sample)return false;
 pgr_rocket_combat_sample_v1 s{};s.version=PGR_RC_API_VERSION;s.size=sizeof(s);
 return api->sample(&s)==0&&s.scope_active==1;
}

void battle_step(){
 const uint64_t now=clock_ms();if(now<next_step)return;next_step=now+kStepMs;
 if(press.on){continue_press(now);return;}
 if(gym_battle())step_gym(now);else gym_watch=Watch{};
 if(rocket_battle())step_rocket(now);else rocket_watch=Watch{};
}

// ---- Install ---------------------------------------------------------------------------------
template<class F>void install_hook(void *k,const char *name,int params,const char *ret,uint64_t rva,const uint8_t *prologue,F hook,std::atomic<F> &slot,void **method_out=nullptr){
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api&&api->validate_method,"metadata API");
 PgrMetaMethodQuery q{};q.version=1;q.size=sizeof(q);q.owner=k;q.name=name;q.return_type=ret;q.return_match=PGR_MD_MATCH_EXACT;q.param_count=params;
 q.expected_code=static_cast<const char*>(boot.module_base)+rva;q.prologue=prologue;q.prologue_len=24;
 PgrMetaMethodResult r{};require(api->validate_method(&q,&r)==0&&r.code,name);
 if(method_out)*method_out=method(k,name,params);
 void *o=nullptr;require(pgrazor_hook(const_cast<void*>(r.code),reinterpret_cast<void*>(hook),&o)==0&&o,name);
 slot.store(reinterpret_cast<F>(o),std::memory_order_release);
}
void install(){
 static const uint8_t construct[]=PGR_GAME_SMART_BATTLE_CPP_CONSTRUCT_PARTY_FINGERPRINT,grunt[]=PGR_GAME_SMART_BATTLE_CPP_FIND_GRUNT_PARTY_FINGERPRINT;
 static const uint8_t gym[]=PGR_GAME_SMART_BATTLE_CPP_SWAP_UI_START_FINGERPRINT,vnext[]=PGR_GAME_SMART_BATTLE_CPP_SWAP_UI_VNEXT_START_FINGERPRINT;
 static_assert(sizeof(construct)==24&&sizeof(grunt)==24&&sizeof(gym)==24&&sizeof(vnext)==24,"24-byte prologues");
 require(boot.module_base,"il2cpp module");
 load_proto_fields();
 void *service=cls("Niantic.Holoholo.Battle","BattlePartyService");
 void *find_grunt=nullptr;
 install_hook<Construct>(service,"ConstructPartyAgainst",5,"Niantic.Holoholo.Battle.BattleParty",PGR_GAME_SMART_BATTLE_CPP_CONSTRUCT_PARTY_RVA,construct,hook_construct,construct_original);
 install_hook<FindGrunt>(service,"FindGruntParty",1,"Niantic.Holoholo.Battle.BattleParty",PGR_GAME_SMART_BATTLE_CPP_FIND_GRUNT_PARTY_RVA,grunt,hook_grunt,grunt_original,&find_grunt);
 load_opponents(find_grunt);
 install_hook<Start>(cls("Niantic.Holoholo.Battle","SwapUI"),"Start",0,"System.Void",PGR_GAME_SMART_BATTLE_CPP_SWAP_UI_START_RVA,gym,hook_gym_start,gym_start_original);
 install_hook<Start>(cls("Niantic.Holoholo.VNext","SwapUIVNext"),"Start",0,"System.Void",PGR_GAME_SMART_BATTLE_CPP_SWAP_UI_VNEXT_START_RVA,vnext,hook_vnext_start,vnext_start_original);
 hooks_ready.store(true,std::memory_order_release);
}
// ---- In battle: charged attack, shield and dodge (battle_tactics.h) ---------------------------
// Everything is read from the VNext charged-attack buttons (ChargeAttackDisplayVNext): each holds its
// move's settings and the player's BattlePokemonVNext, whose Opponent is the Pokemon being fought.
struct VnextFields {
 void *display=nullptr;size_t own=0,move=0;
 void *pokemon=nullptr;size_t state=0,opponent=0,proto=0,current_attack=0;
 void *pstate=nullptr;size_t hp=0,max_hp=0,energy=0,shields=0,battle_proto=0,queued=0;
 void *mk=nullptr;size_t m_id=0,m_type=0,m_power=0,m_ms=0,m_energy=0;
 void *bp=nullptr;size_t bp_dex=0,bp_display=0,bp_moves=0;
 void *turn=nullptr;size_t t_move=0;
 void *actor_k=nullptr,*shields_left=nullptr,*int32_k=nullptr;size_t actor=0;
};
VnextFields vf;
void load_vnext_fields(void *display_class){
 if(vf.display==display_class)return;
 VnextFields f;f.display=display_class;
 f.own=typed(display_class,"BattlePokemonVNext");f.move=typed(display_class,"MoveSettingsProto");
 f.pokemon=cls("Niantic.Holoholo.VNext","BattlePokemonVNext");
 f.state=off(f.pokemon,"<BattlePokemonState>k__BackingField");f.opponent=off(f.pokemon,"<Opponent>k__BackingField");
 f.proto=off(f.pokemon,"_currentPokemonProto");f.current_attack=off(f.pokemon,"currentAttack");
 f.pstate=cls("Niantic.Holoholo.VNext","BattlePokemonState");
 f.hp=off(f.pstate,"CurrentHealth");f.max_hp=off(f.pstate,"MaxHealth");f.energy=off(f.pstate,"CurrentEnergy");
 f.shields=off(f.pstate,"CurrentShields");f.battle_proto=off(f.pstate,"<Pokemon>k__BackingField");f.queued=off(f.pstate,"QueuedActions");
 f.mk=cls("Holoholo.Rpc","MoveSettingsProto");
 f.m_id=off(f.mk,"UniqueId");f.m_type=off(f.mk,"Type");f.m_power=off(f.mk,"Power");f.m_ms=off(f.mk,"DurationMs");f.m_energy=off(f.mk,"EnergyDelta");
 f.bp=cls("Holoholo.Rpc","BattlePokemonProto");f.bp_dex=off(f.bp,"PokedexId");f.bp_display=off(f.bp,"Display");
 f.bp_moves=off(f.bp,"Moves");
 f.turn=cls("Niantic.Holoholo.VNext","BattleTurnAction");f.t_move=off(f.turn,"AttackMove");
 // Protect Shields belong to the trainer (BattleActorState), not to each Pokemon.
 f.actor=off(f.pstate,"Actor");f.actor_k=cls("Niantic.Holoholo.VNext","BattleActorState");
 f.shields_left=method(f.actor_k,"get_RemainingCombatShields",0);f.int32_k=cls("System","Int32");
 vf=f;
}
Move move_of_settings(void *ms,int *id=nullptr){
 Move m;if(!ms||klass(ms)!=vf.mk)return m;
 const int32_t delta=at<int32_t>(ms,vf.m_energy);
 m.type=at<int32_t>(ms,vf.m_type);m.power=at<float>(ms,vf.m_power);m.seconds=at<int32_t>(ms,vf.m_ms)/1000.0;
 m.energy=std::abs(delta);m.charged=delta<0;m.known=m.seconds>0;if(id)*id=at<int32_t>(ms,vf.m_id);
 return m;
}
// The player's and the opponent's Pokemon are subclasses (PlayerBattlePokemonVNext,
// EnemyBattlePokemonVNext) that keep BattlePokemonVNext's fields where they are.
bool is_battle_pokemon(void *obj){
 if(!obj||!vf.pokemon)return false;
 auto parent=fn<void*(*)(void*)>(exp("class_get_parent"));
 void *k=klass(obj);
 for(int depth=0;k&&depth<8;++depth,k=parent(k))if(k==vf.pokemon)return true;
 return false;
}
// A BattlePokemonProto's moves (MapField<int, MoveData>: a LinkedList of KeyValuePair<int, MoveData>),
// as ids: the fast one, and up to two charged ones.
std::string moves_note;  // how far the last battle_moves got, for the log
void battle_moves(void *bp,int &fast,int charged[2]){
 moves_note="no map";
 void *map=at<void*>(bp,vf.bp_moves);if(!map)return;
 moves_note="no list";
 void *list_f=field_named(klass(map),"list","list");if(!list_f)return;
 void *list=at<void*>(map,field_offset(list_f));if(!list)return;
 void *head_f=field_named(klass(list),"head","_head"),*count_f=field_named(klass(list),"count","_count");if(!head_f||!count_f)return;
 void *node=at<void*>(list,field_offset(head_f));const int count=at<int32_t>(list,field_offset(count_f));
 moves_note="count "+std::to_string(count);
 if(!node||count<=0||count>8)return;
 void *next_f=field_named(klass(node),"next","next"),*item_f=field_named(klass(node),"item","item");if(!next_f||!item_f)return;
 const size_t next_o=field_offset(next_f),item_o=field_offset(item_f);
 int n=0;
 for(int i=0;i<count&&node;++i,node=at<void*>(node,next_o)){
  void *data=at<void*>(node,item_o+8);  // KeyValuePair<int, MoveData>: key at +0, value at +8
  if(!data)continue;
  void *dk=klass(data);void *move_f=field_named(dk,"Move","Move");if(!move_f)continue;
  const int id=at<int32_t>(data,field_offset(move_f));const Move m=move_of(id);if(!m.known)continue;
  moves_note+=" "+std::to_string(id);
  if(m.charged){if(n<2)charged[n++]=id;}else if(!fast)fast=id;
 }
}
// The older battle screen's fields (gyms); filled by load_legacy_fields below.
struct LegacyFields {
 void *display=nullptr;size_t a=0,b=0;
 void *pokemon=nullptr,*player=nullptr;size_t health=0,energy=0,opponent=0,proto=0,current_attack=0;
};
LegacyFields lf;
struct SideInfo {pgr_tactics::Side side;int dex=0;void *pokemon=nullptr;void *state=nullptr;int charged[2]={};const Species *species=nullptr;bool legacy=false;};
// A BattlePokemonVNext as a Side: its live HP, energy and shields, and its stats and fast attack from
// its Pokemon record (or, without one, its species' typical stats).
bool side_of(void *pokemon,SideInfo &out){
 out.pokemon=pokemon;if(!pokemon)return false;
 pgr_tactics::Side &s=out.side;
 void *state=at<void*>(pokemon,vf.state);out.state=state;
 if(state&&klass(state)==vf.pstate){
  s.hp=at<int32_t>(state,vf.hp);s.max_hp=at<int32_t>(state,vf.max_hp);s.energy=at<int32_t>(state,vf.energy);s.shields=-1;
  void *actor=at<void*>(state,vf.actor);
  if(actor&&klass(actor)==vf.actor_k){void *n=invoke(vf.shields_left,actor);if(n&&klass(n)==vf.int32_k)s.shields=unbox<int32_t>(n);}
 }else state=nullptr;
 void *proto=at<void*>(pokemon,vf.proto);
 Fighter f;
 if(proto&&klass(proto)==pf.k&&fighter_of(proto,f)){
  s.type[0]=f.type[0];s.type[1]=f.type[1];s.attack=f.attack;s.defense=f.defense;s.fast=f.fast;s.known=true;
  out.dex=at<int32_t>(proto,pf.species);out.charged[0]=at<int32_t>(proto,pf.move2);out.charged[1]=at<int32_t>(proto,pf.move3);
  if(!state){s.hp=int(f.hp);s.max_hp=at<int32_t>(proto,pf.max_hp);}
  return true;
 }
 void *bp=state?at<void*>(state,vf.battle_proto):nullptr;
 if(!bp||klass(bp)!=vf.bp)return false;
 void *display=at<void*>(bp,vf.bp_display);
 out.dex=at<int32_t>(bp,vf.bp_dex);
 const Species *sp=species_of(out.dex,display?at<int32_t>(display,display_form):0);if(!sp)return false;
 out.species=sp;
 s.type[0]=sp->type[0];s.type[1]=sp->type[1];s.attack=(sp->attack+15)*0.7;s.defense=(sp->defense+15)*0.7;s.known=true;
 if(display&&at<int32_t>(display,display_align)==1){s.attack*=1.2;s.defense/=1.2;}  // Shadow (Rocket)
 int fast=0;battle_moves(bp,fast,out.charged);if(fast)s.fast=move_of(fast);
 return true;
}
// The charged attack the Pokemon is about to use or is using: the newest charged move in its queued
// actions, else its current attack if that is charged. 0 when none is found (fast attacks queue up
// around a charged one, so the newest action alone is not it).
int incoming_charged_id(const SideInfo &foe){
 if(foe.legacy){
  const int current=foe.pokemon?at<int32_t>(foe.pokemon,lf.current_attack):0;
  return current>0&&move_of(current).charged?current:0;
 }
 if(foe.state){
  void *list=at<void*>(foe.state,vf.queued);
  if(list){
   void *lk=klass(list);void *items_f=field_named(lk,"_items","items"),*size_f=field_named(lk,"_size","size");
   if(items_f&&size_f){
    void *items=at<void*>(list,field_offset(items_f));const int size=at<int32_t>(list,field_offset(size_f));
    if(items&&size>0&&size<=64&&uint64_t(size)<=at<uint64_t>(items,0x18)){
     for(int i=size-1;i>=0;--i){
      void *action=at<void*>(items,0x20+size_t(i)*8);
      if(action&&klass(action)==vf.turn){const int id=at<int32_t>(action,vf.t_move);if(id>0&&move_of(id).charged)return id;}
     }
    }
   }
  }
 }
 const int current=foe.pokemon?at<int32_t>(foe.pokemon,vf.current_attack):0;
 return current>0&&move_of(current).charged?current:0;
}
// Without a known incoming attack: the foe's charged move that would hurt this Pokemon most.
int strongest_charged_id(const SideInfo &foe,const SideInfo &me){
 int best=0;double most=-1;
 auto consider=[&](int id){
  if(id<=0)return;const Move m=move_of(id);if(!m.known||!m.charged)return;
  const double d=pgr_tactics::damage(m,foe.side,me.side);if(d>most){most=d;best=id;}
 };
 for(int id:foe.charged)consider(id);
 // Its own moves unknown (the server does not send an opponent's): every charged move its species can know.
 if(!best&&foe.species)for(int i=0;i<foe.species->charged_count;++i)consider(foe.species->charged[i]);
 return best;
}
// The older battle screen (gyms): Battle.ChargeAttackDisplay keeps the two BattlePokemon it was set up
// with (Init(attacker, defender, position)). A BattlePokemon holds its live health and energy, its
// Opponent and its full PokemonProto, so both sides' real moves are known there.
void *legacy_display_class(){
 static void *k=nullptr;static bool tried=false;
 if(!tried){tried=true;try{k=cls("Niantic.Holoholo.Battle","ChargeAttackDisplay");}catch(const Failure&){k=nullptr;}}
 return k;
}
void load_legacy_fields(void *display_class){
 if(lf.display==display_class)return;
 LegacyFields f;f.display=display_class;
 // Its two BattlePokemon fields have obfuscated names: found by their exact type.
 int n=0;void *iter=nullptr;
 while(void *fld=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(display_class,&iter)){
  if(fn<int(*)(void*)>(boot.meta.field_get_flags)(fld)&0x10)continue;
  const std::string type=typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(fld));
  if(type!="Niantic.Holoholo.Battle.BattlePokemon"&&type!="BattlePokemon")continue;
  if(n==0)f.a=field_offset(fld);else if(n==1)f.b=field_offset(fld);
  ++n;
 }
 require(n==2,"legacy battle pokemon fields");
 f.pokemon=cls("Niantic.Holoholo.Battle","BattlePokemon");f.player=cls("Niantic.Holoholo.Battle","PlayerBattlePokemon");
 f.health=off(f.pokemon,"health");f.energy=off(f.pokemon,"energy");f.opponent=off(f.pokemon,"<Opponent>k__BackingField");
 f.proto=off(f.pokemon,"<PokemonProto>k__BackingField");f.current_attack=off(f.pokemon,"currentAttack");
 lf=f;
}
bool derives(void *obj,void *base){
 if(!obj||!base)return false;
 auto parent=fn<void*(*)(void*)>(exp("class_get_parent"));
 void *k=klass(obj);
 for(int depth=0;k&&depth<8;++depth,k=parent(k))if(k==base)return true;
 return false;
}
// An older-screen BattlePokemon as a Side, from its live health and energy and its Pokemon record.
bool legacy_side_of(void *pokemon,SideInfo &out){
 out.pokemon=pokemon;out.state=nullptr;out.legacy=true;if(!pokemon)return false;
 void *proto=at<void*>(pokemon,lf.proto);Fighter f;
 if(!proto||klass(proto)!=pf.k||!fighter_of(proto,f))return false;
 pgr_tactics::Side &s=out.side;
 s.type[0]=f.type[0];s.type[1]=f.type[1];s.attack=f.attack;s.defense=f.defense;s.fast=f.fast;s.known=true;
 s.hp=at<int32_t>(pokemon,lf.health);s.max_hp=at<int32_t>(proto,pf.max_hp);s.energy=at<int32_t>(pokemon,lf.energy);s.shields=-1;
 out.dex=at<int32_t>(proto,pf.species);out.charged[0]=at<int32_t>(proto,pf.move2);out.charged[1]=at<int32_t>(proto,pf.move3);
 return true;
}
bool legacy_sides(void *display,SideInfo &me,SideInfo &foe,const char *&why){
 load_legacy_fields(klass(display));
 void *a=at<void*>(display,lf.a),*b=at<void*>(display,lf.b);
 void *own=derives(a,lf.player)?a:derives(b,lf.player)?b:nullptr;
 if(!own){why="no own pokemon";return false;}
 void *them=at<void*>(own,lf.opponent);if(!them)them=own==a?b:a;
 if(!derives(them,lf.pokemon)||derives(them,lf.player)){why="opponent class";return false;}
 if(!legacy_side_of(own,me)){why="own stats";return false;}
 if(!legacy_side_of(them,foe)){why="opponent stats";return false;}
 return true;
}
// The player's and the opponent's sides from any of these buttons. why: what was missing, if not.
bool battle_sides(void *const *displays,int count,SideInfo &me,SideInfo &foe,const char *&why){
 void *own=nullptr;why="no button";
 for(int i=0;i<count;++i){
  if(!displays[i])continue;
  if(void *legacy=legacy_display_class();legacy&&klass(displays[i])==legacy)return legacy_sides(displays[i],me,foe,why);
  break;
 }
 for(int i=0;i<count&&!own;++i){
  if(!displays[i])continue;
  load_vnext_fields(klass(displays[i]));
  if(klass(displays[i])!=vf.display){why="button class";return false;}
  own=at<void*>(displays[i],vf.own);why="no own pokemon";
 }
 if(!own)return false;
 if(!is_battle_pokemon(own)){why="own pokemon class";return false;}
 void *them=at<void*>(own,vf.opponent);
 if(!them){why="no opponent";return false;}
 if(!is_battle_pokemon(them)){why="opponent class";return false;}
 if(!side_of(own,me)){why="own stats";return false;}
 if(!side_of(them,foe)){why="opponent stats";return false;}
 return true;
}
// One log line per distinct decision, so a report shows what was chosen and why.
std::string last_tactic;int tactic_lines=0;
void log_tactic(const std::string &key,const std::string &json){
 if(key==last_tactic||tactic_lines>=400)return;
 last_tactic=key;++tactic_lines;event(json);
}
void log_unknown(const char *phase,const char *why){
 log_tactic(std::string("u|")+phase+"|"+why,std::string("{\"phase\":\"")+phase+"-unknown\",\"message\":\""+why+"\"}");
}
std::string side_json(const SideInfo &s){
 char b[224];std::snprintf(b,sizeof(b),"{\"dex\":%d,\"hp\":%d,\"maxHp\":%d,\"energy\":%d,\"shields\":%d,\"atk\":%.0f,\"def\":%.0f,\"fastType\":%d,\"fastPower\":%.0f,\"charged\":[%d,%d]}",
                           s.dex,s.side.hp,s.side.max_hp,s.side.energy,s.side.shields,s.side.attack,s.side.defense,s.side.fast.type,s.side.fast.power,s.charged[0],s.charged[1]);
 return b;
}
}  // namespace

bool pgr_smart_battle_enabled(){return enabled.load(std::memory_order_acquire)&&!fill_only.load(std::memory_order_acquire);}

int pgr_smart_battle_pick_prompt(void *const *buttons,int count){
 if(!gate()||fill_only.load(std::memory_order_acquire)||!tables_ready()||!pf.k||count<=0||!buttons[0])return -1;
 try{
  void *state=battle_state_of(buttons[0]);if(!state)return -1;
  Foe foe;uint64_t foe_id=0;if(!vnext_foe(state,foe,foe_id))return -1;
  void *list=at<void*>(state,off(klass(state),"PokemonList"));if(!list)return -1;
  Root hold;const auto bag=storage_index(hold);
  std::vector<double> scores;
  for(int i=0;i<count;++i){
   const uint64_t id=at<uint64_t>(buttons[i],typed(klass(buttons[i]),"System.UInt64"));
   scores.push_back(vnext_score(bag,state_for(list,id),id,foe));
  }
  return choose_swap(scores,-1);
 }catch(const Failure &f){status("error",std::string("Counter pick skipped: ")+f.where);}
 catch(...){status("error","Counter pick skipped: native failure");}
 return -1;
}

static const char *battle_name(int b){static const char *n[]={"training","rocket","gym","raid","max"};return pgr_tactics::valid_battle(b)?n[b]:"?";}
int pgr_smart_battle_pick_charge(void *const *displays,const bool *ready,int count,int battle){
 if(!gate()||fill_only.load(std::memory_order_acquire)||!pgr_tactics::valid_battle(battle))return -2;
 if(!tables_ready()||!pf.k||!displays||!ready||count<=0||count>8){log_unknown("charge",!tables_ready()?"tables":!pf.k?"pokemon fields":"buttons");return -2;}
 try{
  SideInfo me,foe;const char *why=nullptr;if(!battle_sides(displays,count,me,foe,why)){log_unknown("charge",why);return -2;}
  // A raid or Max Battle boss's HP is a percentage (out of 100), not comparable to damage: no knock-out maths.
  if((battle==PGR_TACTICS_RAID||battle==PGR_TACTICS_MAX)&&foe.side.max_hp==100){foe.side.hp=0;foe.side.max_hp=0;}
  pgr_tactics::Option options[8];int ids[8]={};
  for(int i=0;i<count;++i){
   if(!displays[i])return -2;
   if(me.legacy){
    // The older screen's buttons are the Pokemon's charged moves in order (move2, then move3).
    if(klass(displays[i])!=lf.display||i>1)return -2;
    ids[i]=me.charged[i];options[i].move=move_of(ids[i]);
   }else{
    if(klass(displays[i])!=vf.display)return -2;
    options[i].move=move_of_settings(at<void*>(displays[i],vf.move),&ids[i]);
   }
   options[i].ready=ready[i];
  }
  const pgr_tactics::Choice c=pgr_tactics::choose_charge(pgr_tactics::Battle(battle),options,count,me.side,foe.side);
  std::string moves;
  for(int i=0;i<count;++i){
   char b[96];std::snprintf(b,sizeof(b),"%s{\"move\":%d,\"ready\":%s,\"damage\":%.0f,\"energy\":%.0f}",i?",":"",ids[i],options[i].ready?"true":"false",
                            pgr_tactics::damage(options[i].move,me.side,foe.side),options[i].move.energy);
   moves+=b;
  }
  const int chosen=c.index>=0?ids[c.index]:c.index;
  // Every distinct press situation (foe HP included), so each charged attack shows in a report.
  char fastd[48];std::snprintf(fastd,sizeof(fastd),",\"fastDamage\":%.0f",pgr_tactics::damage(me.side.fast,me.side,foe.side));
  log_tactic("c|"+std::to_string(chosen)+"|"+c.why+"|"+std::to_string(foe.dex)+"|"+std::to_string(me.dex)+"|"+std::to_string(foe.side.hp)+"|"+std::to_string(me.side.energy),
             std::string("{\"phase\":\"charge\",\"battle\":\"")+battle_name(battle)+"\",\"use\":"+std::to_string(chosen)+",\"why\":\""+c.why+
             "\",\"me\":"+side_json(me)+",\"foe\":"+side_json(foe)+",\"moves\":["+moves+"]"+fastd+"}");
  return c.index;
 }catch(const Failure &f){log_tactic(std::string("e|")+f.where,std::string("{\"phase\":\"charge-error\",\"message\":\"")+f.where+"\"}");}
 catch(...){log_tactic("e|native","{\"phase\":\"charge-error\",\"message\":\"native failure\"}");}
 return -2;
}

int pgr_smart_battle_shield(void *const *displays,int count,int shields_left,int battle){
 if(!gate()||fill_only.load(std::memory_order_acquire)||!pgr_tactics::valid_battle(battle)||!pgr_tactics::tactics_for(pgr_tactics::Battle(battle)).shields||!tables_ready()||!pf.k||!displays||count<=0||count>8)return -1;
 try{
  SideInfo me,foe;const char *why=nullptr;if(!battle_sides(displays,count,me,foe,why)){log_unknown("shield",why);return -1;}
  int id=incoming_charged_id(foe);  // CombatMinigameManager.OpponentPendingAttack is still empty at the prompt
  const bool guessed=!id;if(guessed)id=strongest_charged_id(foe,me);
  if(!id){log_unknown("shield",("incoming move; foe moves: "+moves_note).c_str());return -1;}
  const Move incoming=move_of(id);
  const pgr_tactics::ShieldChoice c=pgr_tactics::choose_shield(pgr_tactics::Battle(battle),me.side,foe.side,incoming,shields_left);
  char b[128];std::snprintf(b,sizeof(b),",\"incoming\":%d,\"guessed\":%s,\"damage\":%.0f,\"shieldsLeft\":%d",id,guessed?"true":"false",pgr_tactics::damage(incoming,foe.side,me.side),shields_left);
  log_tactic("s|"+std::to_string(c.use)+"|"+c.why+"|"+std::to_string(id)+"|"+std::to_string(me.side.hp),
             std::string("{\"phase\":\"shield\",\"battle\":\"")+battle_name(battle)+"\",\"use\":"+std::to_string(c.use)+",\"why\":\""+c.why+"\""+b+",\"me\":"+side_json(me)+",\"foe\":"+side_json(foe)+"}");
  return c.use;
 }catch(const Failure &f){log_tactic(std::string("e|")+f.where,std::string("{\"phase\":\"shield-error\",\"message\":\"")+f.where+"\"}");}
 catch(...){log_tactic("e|native","{\"phase\":\"shield-error\",\"message\":\"native failure\"}");}
 return -1;
}

int pgr_smart_battle_dodge(void *const *displays,int count,int battle){
 if(!gate()||fill_only.load(std::memory_order_acquire)||!pgr_tactics::valid_battle(battle)||!pgr_tactics::tactics_for(pgr_tactics::Battle(battle)).dodges||!tables_ready()||!pf.k||!displays||count<=0||count>8)return -1;
 try{
  SideInfo me,foe;const char *why=nullptr;if(!battle_sides(displays,count,me,foe,why)){log_unknown("dodge",why);return -1;}
  if(me.side.hp<=0)return -1;  // already fainted: nothing to dodge
  int id=incoming_charged_id(foe);const bool guessed=!id;if(guessed)id=strongest_charged_id(foe,me);
  if(!id){log_unknown("dodge",("incoming move; foe moves: "+moves_note).c_str());return -1;}
  const Move incoming=move_of(id);
  const pgr_tactics::DodgeChoice c=pgr_tactics::choose_dodge(pgr_tactics::Battle(battle),me.side,foe.side,incoming,incoming.charged);
  char b[128];std::snprintf(b,sizeof(b),",\"incoming\":%d,\"guessed\":%s,\"damage\":%.0f",id,guessed?"true":"false",pgr_tactics::damage(incoming,foe.side,me.side));
  log_tactic("d|"+std::to_string(c.dodge)+"|"+c.why+"|"+std::to_string(id),
             std::string("{\"phase\":\"dodge\",\"battle\":\"")+battle_name(battle)+"\",\"dodge\":"+std::to_string(c.dodge)+",\"why\":\""+c.why+"\""+b+",\"me\":"+side_json(me)+",\"foe\":"+side_json(foe)+"}");
  return c.dodge;
 }catch(const Failure &f){log_tactic(std::string("e|")+f.where,std::string("{\"phase\":\"dodge-error\",\"message\":\"")+f.where+"\"}");}
 catch(...){log_tactic("e|native","{\"phase\":\"dodge-error\",\"message\":\"native failure\"}");}
 return -1;
}

void pgr_smart_battle_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid()))return;
 const uint64_t prior=owner.load(std::memory_order_acquire);if(prior&&prior!=tid)return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 owner.store(tid,std::memory_order_release);md=metadata;
 const int mode=configured();const bool on=mode>0;
 fill_only.store(mode==2,std::memory_order_release);enabled.store(on,std::memory_order_release);
 if(!on){press=Press{};gym_watch=Watch{};rocket_watch=Watch{};return;}
 try{
  if(!initialized){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");initialized=true;}
  if(!hooks_tried){hooks_tried=true;install();}
  if(!hooks_ready.load(std::memory_order_acquire))return;
  if(!tables_ready()){const uint64_t now=clock_ms();if(now>=next_table_try){next_table_try=now+kTableRetryMs;load_tables();}return;}
  if(mode==1)battle_step();else{press=Press{};gym_watch=Watch{};rocket_watch=Watch{};}
 }catch(const Failure &f){press=Press{};status("error",std::string("Smart battling paused: ")+f.where);}
 catch(...){press=Press{};status("error","Smart battling paused: native failure");}
}
void pgr_smart_battle_stop(uint64_t){enabled.store(false,std::memory_order_release);press=Press{};}
