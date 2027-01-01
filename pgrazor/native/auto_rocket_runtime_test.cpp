// Run the real Rocket controller against simulated Unity frames and screens.
#include <cassert>
#include "auto_rocket.cpp"

namespace {
struct Object {
 const char *name;
 int state=0;
 bool alive=true,enabled=true;
};
Object unrelated{"OtherGui",2},grunt{"DerivedGrunt"},combat{"CombatVNextGuiController"},
       reward{"EncounterGuiController"},result{"IncidentCombatResolveGuiController"};
struct Array {uintptr_t header[4]{};Object *items[20]{};} screens,objects;
PgrMetaApi metadata{};
unsigned long long generation;
int roots,searches,screen_walks,combat_walks,challenges,results,lead_reads;
bool claimed;
int64_t now=100000;
Permission permission;
bool is(void *p,const char *s){return !std::strcmp(static_cast<const char*>(p),s);}
void *identity(void *p){return p;}
uintptr_t pin(void *p,int){++roots;return reinterpret_cast<uintptr_t>(p);}
void *get(uintptr_t h){return reinterpret_cast<void*>(h);}
void release(uintptr_t){assert(roots>0);--roots;}
void *name_of(void *p){return const_cast<char*>(static_cast<Object*>(p)->name);}
void *named(void*,const char *s){return const_cast<char*>(s);}
void *named_method(void*,const char *s,int){return const_cast<char*>(s);}
bool matches(void *a,void *b){
 return is(a,"GuiController")||is(a,static_cast<const char*>(b))||
        (is(a,"NpcTrainerInterstitialGui")&&is(b,"DerivedGrunt"));
}
void *boxed(bool b){static bool values[]={false,true};return &values[b];}
void *dispatch(void *m,void *self,void **args,void**){
 if(is(m,"FindObjectsOfTypeAll")||is(m,"FindObjectsOfType")){
  assert(claimed&&++searches==1);
  if(is(args[0],"GuiController")){++screen_walks;return &screens;}
  objects={};
  if(is(args[0],combat.name)){++combat_walks;if(combat.state)objects.items[0]=&combat;}
  else if(is(args[0],reward.name)){if(reward.state)objects.items[0]=&reward;}
  else assert(is(args[0],"CombatPokemonPartyWidget")||is(args[0],"EncounterSummaryGuiController"));
  return &objects;
 }
 if(is(m,"op_Implicit"))return boxed(static_cast<Object*>(args[0])->alive);
 if(is(m,"get_gameObject"))return self;
 if(is(m,"get_activeInHierarchy"))return boxed(static_cast<Object*>(self)->enabled);
 if(is(m,"get_IsOpen"))return boxed(static_cast<Object*>(self)->state==2);
 if(is(m,"PressChallenge")){assert(self==&grunt);++challenges;grunt.state=0;}
 else if(is(m,"DoneButtonClicked")){assert(self==&result);++results;}
 else assert(false);
 return nullptr;
}
void setup(){
 boot.handle=RTLD_DEFAULT;
 boot.runtime.gchandle_new=(void*)pin;
 boot.runtime.gchandle_get_target=(void*)get;
 boot.runtime.gchandle_free=(void*)release;
 boot.runtime.object_unbox=(void*)identity;
 boot.runtime.object_get_class=(void*)name_of;
 boot.runtime.runtime_invoke=(void*)dispatch;
 boot.runtime.field_get_value=(void*)+[](void *p,void *f,void *out){
  if(is(f,"battleDirector")){assert(p==&combat);++lead_reads;*static_cast<void**>(out)=nullptr;return;}
  assert(is(f,"currentState"));*static_cast<int*>(out)=static_cast<Object*>(p)->state;
 };
 boot.runtime.field_static_get_value=(void*)+[](void*,void *out){*static_cast<int*>(out)=1;};
 boot.meta.class_is_assignable_from=(void*)matches;
 boot.meta.class_get_field_from_name=(void*)named;
 boot.meta.class_get_method_from_name=(void*)named_method;
 boot.meta.field_get_flags=(void*)+[](void *f){return is(f,"OK")||is(f,"Cancel")?0x8050:0;};
 boot.meta.class_get_type=(void*)identity;
 metadata.resolve_class=[](const PgrMetaClassQuery *q,PgrMetaClassResult *r){r->klass=q->name;return 0;};
 for(int i=0;i<17;++i)screens.items[i]=&unrelated;
 screens.items[17]=&grunt;screens.items[18]=&result;
}
void frame(bool busy=false){
 searches=0;claimed=busy;now+=33;
 step(permission,now);
 if(busy)assert(searches==0);
}
void poll(){
 const auto last=session.last_step;
 for(int i=0;i<15&&last==session.last_step;++i)frame();
 assert(last!=session.last_step&&roots==0);
}
}

extern "C" void *il2cpp_type_get_object(void *k){return k;}
extern "C" size_t il2cpp_array_length(void *p){size_t n=0;while(static_cast<Array*>(p)->items[n])++n;return n;}
extern "C" const void *pgrazor_runtime_metadata_api(uint32_t){return &metadata;}
extern "C" const void *pgrazor_runtime_bootstrap_api(uint32_t){return nullptr;}
extern "C" const void *pgrazor_runtime_transport_api(uint32_t){return nullptr;}
extern "C" const void *pgrazor_vgp_controller_api(uint32_t){return nullptr;}
int pgr_heal_busy(){return 0;}
unsigned long long pgr_scene_cache_generation(){return generation;}
bool pgr_scene_cache_claim(){if(claimed)return false;claimed=true;return true;}

int main(){
 setup();
 session.active=true;session.command.skip_target_spins=true;session.target.fort_id="rocket-stop";
 enter(Stage::Open,now);
 assert(pgr_rocket_spin::reserved("rocket-stop")&&!pgr_rocket_spin::reserved("ordinary-stop"));
 pgr_rocket_spin::opened_forts.insert("previous-target");
 assert(pgr_rocket_spin::reserved("previous-target"));
 frame(true);assert(!screen_walks);
 grunt.state=2;frame();assert(screen_walks==1&&roots==1);
 grunt.state=1;frame();assert(!challenges&&!roots); // closed or opening at use time
 grunt.state=2;grunt.alive=false;poll();assert(!challenges);
 grunt.alive=true;poll();assert(challenges==1&&session.stage==Stage::Party&&screen_walks==3);
 combat.state=2;now+=300;frame();assert(combat_walks==1);
 combat.enabled=false;poll();assert(session.stage==Stage::Party);
 combat.enabled=true;poll();assert(session.stage==Stage::Battle);
 int before=combat_walks;
 poll();assert(combat_walks==before); // no lead lookup without a filter
 session.command.species={1};
 combat.state=0;poll();assert(combat_walks==before+1&&!session.lead_checked);
 combat.state=2;poll();assert(combat_walks==before+2&&lead_reads==1);
 poll();assert(combat_walks==before+2&&lead_reads==1); // wait before retrying the lead
 enter(Stage::Leave,now);session.surrendered=true;
 int previous=screen_walks;
 for(int i=0;i<4;++i){now+=400;frame();} // a slow poll must still finish
 assert(!roots&&screen_walks==previous+1&&session.stage==Stage::Leave);
 result.state=1;poll();assert(!results);
 result.state=2;poll();assert(results==1);
 result.state=0;reward.state=2;poll();assert(session.stage==Stage::Encounter);
 previous=screen_walks;poll();assert(screen_walks==previous);
 reward.state=0;now+=300;frame();frame();assert(roots);
 ++generation;frame();assert(!roots); // restart the poll after scene reload
 frame();assert(roots);pgr_auto_rocket_stop(0);assert(!roots);
 assert(!pgr_rocket_spin::reserved("rocket-stop")&&!pgr_rocket_spin::reserved("previous-target"));
 assert(!pgr_rocket_spin::opening_target);
 std::puts("auto_rocket_runtime_test: ok");
}
