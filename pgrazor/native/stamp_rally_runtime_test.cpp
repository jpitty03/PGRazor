// Exercise the real Tour controller with synthetic frames, screens and fort IDs.
#include <cassert>
#include "stamp_rally.cpp"

namespace {
struct Object {
 const char *name;
 int state=0;
 bool alive=true;
 const char16_t *id=u"A";
 double lat=0;
};
Object stop{"MapPokestop"},spinner{"PokestopSpinnerInteractionGuiController"},
       game{"StampMiniGameGuiController"},disc{"PoiItemSpinner"},map_object{"Map"};
Object gym{"MapGym",0,true,u"G"},approach{"GymApproachGuiController"},
       gym_disc{"GymSpinnerInteractionGuiController"},button{"SpinnerInteractionStampButton"},
       icon{"CanvasGroup"},extra{"MapPokestop",0,true,u"B"},third{"MapPokestop",0,true,u"C"};
struct Array { uintptr_t header[4]{}; Object *items[6]{}; } objects;
bool has_gym,has_stamp,auto_open,complete,crowded,wrong_gym;
int gym_taps,gym_exits,button_clicks,gym_searches;
int approach_delay;
int roots,searches,map_searches,taps,spins,exits,stamp_exits,items;
uint32_t replies;
bool cooling,in_range,disc_ready;
unsigned long long generation;
PgrMetaApi metadata{};
PgrRuntimeTransportApi bus{};
PgrQuickSpinApi quick{};
PgrSharedMetadataOutput shared{};
void *identity(void *p){return p;}
uintptr_t pin(void *p,int){++roots;return reinterpret_cast<uintptr_t>(p);}
void *get(uintptr_t h){return reinterpret_cast<void*>(h);}
void release(uintptr_t){assert(roots>0);--roots;}
bool is(void *p,const char *s){return !std::strcmp(static_cast<const char*>(p),s);}
void *name_of(void *p){return const_cast<char*>(static_cast<Object*>(p)->name);}
void *named(void*,const char *s){return const_cast<char*>(s);}
void *named_method(void*,const char *s,int){return const_cast<char*>(s);}
bool matches(void *a,void *b){return is(a,"GuiController")||is(a,static_cast<const char*>(b));}
void read_field(void *p,void *field,void *out){
 auto *o=static_cast<Object*>(p);
 if(is(field,"currentState"))*static_cast<int*>(out)=o->state;
 else if(is(field,"FortId"))*static_cast<const char16_t**>(out)=o->id;
 else if(is(field,"Latitude"))*static_cast<double*>(out)=o->lat;
 else if(is(field,"Longitude"))*static_cast<double*>(out)=0;
 else if(is(field,"stampButton"))*static_cast<void**>(out)=has_stamp?&button:nullptr;
 else if(is(field,"completeIcon"))*static_cast<void**>(out)=complete?&icon:nullptr;
 else if(is(field,"secsToFullPressure"))*static_cast<float*>(out)=0.5f;
 else if(is(field,"rewardButton"))*static_cast<void**>(out)=nullptr;
 else if(is(field,"outOfRangeBox"))*static_cast<void**>(out)=in_range?nullptr:&map_object;
 else assert(false);
}
void *boxed(bool b){static bool values[]={false,true};return &values[b];}
void *dispatch(void *m,void *self,void **args,void**){
 if(is(m,"FindObjectsOfTypeAll")||is(m,"FindObjectsOfType")){
  assert(++searches==1); // two Unity walks on one frame cause visible stalls
  objects={};
  if(is(args[0],"GuiController")){objects.items[0]=&spinner;objects.items[1]=&game;objects.items[2]=&approach;objects.items[3]=&gym_disc;}
  else if(is(args[0],"MapPokestop")){
   objects.items[0]=&stop;++map_searches;
   if(crowded){objects.items[1]=&extra;objects.items[2]=&third;}
  }
  else if(is(args[0],"MapGym")){++gym_searches;if(has_gym)objects.items[0]=&gym;}
  else if(is(args[0],"SpinnerInteractionStampButton")){} // ordinary stops in this fixture
  else if(is(args[0],"PoiItemSpinner"))objects.items[0]=&disc;
  else assert(is(args[0],"EncounterGuiController"));
  return &objects;
 }
 if(is(m,"op_Implicit"))return boxed(static_cast<Object*>(args[0])->alive);
 if(is(m,"get_FortData")||is(m,"get_gameObject")||is(m,"container")||is(m,"resolve"))return self;
 if(is(m,"get_activeInHierarchy"))return boxed(true);
 if(is(m,"get_IsActive")||is(m,"get_InGymState"))return boxed(approach.state||gym_disc.state);
 if(is(m,"get_FortId"))return const_cast<char16_t*>(wrong_gym?u"X":gym.id);
 if(is(m,"get_IsTopGui"))return boxed(!game.state&&(self==&gym_disc||!gym_disc.state));
 if(is(m,"get_alpha")){static float shown=1;return &shown;}
 if(is(m,"get_CanSpin"))return boxed(disc_ready);
 if(is(m,"get_IsCoolingDown"))return boxed(cooling);
 if(is(m,"total"))return &items;
 if(is(m,"max")){static int limit=100;return &limit;}
 if(is(m,"OnTap")){assert(self!=&gym);++taps;spinner.state=2;}
 else if(is(m,"OnTapped")){assert(self==&gym);++gym_taps;approach.state=2;if(auto_open)game.state=2;}
 else if(is(m,"ClickPokestopButton")){assert(self==&approach&&!wrong_gym);gym_disc.state=2;approach.state=0;}
 else if(is(m,"OnButtonClicked")){assert(self==&button);++button_clicks;game.state=2;}
 else if(is(m,"OnButtonDown"))assert(self==&game);
 else if(is(m,"OnButtonUp")){assert(self==&game);complete=true;}
 else if(is(m,"OnBackButtonPressed")){assert(self==&approach&&!gym_disc.state&&!wrong_gym);++gym_exits;approach.state=0;}
 else if(is(m,"OnExit")){++stamp_exits;game.state=0;}
 else if(is(m,"ClickExit")){if(self==&gym_disc){gym_disc.state=0;approach_delay=30;}else{++exits;spinner.state=0;}}
 else if(is(m,"Spin"))assert(disc_ready&&in_range&&!game.state);
 else if(is(m,PGR_GAME_SHARED_METADATA_CPP_H_SPIN_REQUEST_CODE_NAME))++spins;
 else assert(false);
 return nullptr;
}
void setup(){
 using namespace pgr_shared_meta;
 boot.handle=RTLD_DEFAULT;
 boot.runtime.gchandle_new=(void*)pin;
 boot.runtime.gchandle_get_target=(void*)get;
 boot.runtime.gchandle_free=(void*)release;
 boot.runtime.object_unbox=boot.runtime.string_chars=(void*)identity;
 boot.runtime.object_get_class=(void*)name_of;
 boot.runtime.runtime_invoke=(void*)dispatch;
 boot.runtime.field_get_value=(void*)read_field;
 boot.meta.class_is_assignable_from=(void*)matches;
 boot.meta.class_get_field_from_name=(void*)named;
 boot.meta.class_get_method_from_name=(void*)named_method;
 boot.meta.field_get_flags=(void*)+[](void*){return 0;};
 boot.meta.class_get_type=(void*)identity;
 metadata.resolve_class=[](const PgrMetaClassQuery *q,PgrMetaClassResult *r){r->klass=q->name;return 0;};
 quick.sample=[](PgrQuickSpinSample *s){s->cooldown_serial=replies;return 0;};
 shared.opt_handles[H_IL_MAP]="Map";
 shared.opt_handles[H_IL_FIND_M]="find";
 shared.opt_handles[H_IL_CONTAINER_M]="container";
 shared.opt_handles[H_IL_RESOLVE_M]="resolve";
 shared.opt_handles[H_VGP_M_TOTAL_ITEMS]="total";
 shared.opt_handles[H_VGP_M_MAX_ITEMS]="max";
 md=&shared;
}
int64_t now;
void start(bool stamp=false){
 reset_scene();assert(roots==0);
 session=Session{};
 session.active=true;session.command.spin=true;session.command.stamp=stamp;
 session.job=1;now=100000;
 enter(Stage::Arrive,now);
 map_searches=taps=spins=exits=stamp_exits=items=0;
 replies=0;cooling=false;in_range=disc_ready=true;
 spinner.state=game.state=0;stop.id=u"A";stop.alive=true;
 gym_taps=gym_exits=button_clicks=gym_searches=0;approach.state=gym_disc.state=0;
 approach_delay=0;
 has_gym=has_stamp=auto_open=complete=crowded=wrong_gym=false;
 gym.lat=stop.lat=0;
}
void frames(int count){
 Permission p;p.coords=true;
 for(int i=0;i<count;++i){
  if(approach_delay&&!--approach_delay)approach.state=2;
  p.map_ready=!spinner.state&&!game.state&&!approach.state&&!gym_disc.state;
  searches=0;step(p,now);now+=34;
 }
}
}

extern "C" void *il2cpp_type_get_object(void *k){return k;}
extern "C" size_t il2cpp_array_length(void*){size_t n=0;while(objects.items[n])++n;return n;}
extern "C" int il2cpp_string_length(void*){return 1;}
extern "C" const void *pgrazor_runtime_metadata_api(uint32_t){return &metadata;}
extern "C" const void *pgrazor_runtime_bootstrap_api(uint32_t){return nullptr;}
extern "C" const void *pgrazor_runtime_transport_api(uint32_t){return &bus;}
extern "C" const void *pgrazor_quick_spin_api(uint32_t){return &quick;}
int pgr_scene_cache_map(void*,void*,void **out){*out=&map_object;return 1;}
unsigned long long pgr_scene_cache_generation(){return generation;}
// Real disc close leaves a gap in which no approach GUI is visible yet.
int64_t pgr_menu_map_clear_ms(){return approach_delay||approach.state||gym_disc.state?0:500;}

int main(){
 setup();
 start();frames(30);
 assert(taps==1&&spins==1&&exits==0);
 ++replies;frames(8);assert(exits==0); // a different stop's result is insufficient
 cooling=true;frames(30);
 assert(exits==1&&session.spin_result=="spun"&&session.last_done==1&&map_searches==1&&roots==0);
 start();items=100;frames(40);
 assert(!session.active&&exits==1&&!spins&&roots==0);
 start();in_range=false;frames(50);assert(!spins);
 in_range=true;disc_ready=false;frames(30);assert(!spins);
 disc_ready=true;frames(20);assert(spins==1);
 frames(320);assert(spins==2);frames(350);
 assert(spins==2&&session.spin_result=="failed"&&roots==0);
 start();disc_ready=false;frames(30);game.state=2;frames(10);
 assert(stamp_exits==1&&!spins);
 ++generation;disc_ready=true;frames(20);assert(spins==1&&map_searches==2);
 stop.id=u"B";cooling=true;++replies;frames(80);
 assert(session.spin_result=="failed"&&roots==0);
 start();disc_ready=false;frames(30);stop.alive=false;disc_ready=true;frames(180);
 assert(!spins&&session.spin_result=="failed"&&roots==0);
 start(true);frames(90);assert(taps==1&&!spins&&session.stage==Stage::Screen);
 game.state=2;frames(10);assert(session.stage==Stage::Game&&!stamp_exits);
 finish("stopped","Stopped");assert(roots==0);
 // Minato: two nearly equidistant targets. Ordinary stops must not use up the Gym budget.
 start(true);session.command.spin=false;has_gym=has_stamp=auto_open=crowded=true;
 stop.lat=.000046;gym.lat=.000047;extra.lat=.000073;third.lat=.000236;
 frames(850);
 assert(taps==1&&gym_taps==1&&gym_exits==1&&complete&&!spins&&!button_clicks);
 assert(session.last_done==1&&session.result=="stamped"&&roots==0);
 start(true);session.command.spin=false;has_gym=has_stamp=true;stop.alive=false;
 frames(850);
 assert(!taps&&button_clicks==1&&gym_exits==1&&session.result=="stamped"&&!spins&&roots==0);
 start(true);session.command.spin=false;has_gym=has_stamp=complete=true;stop.lat=.0002;
 frames(460);assert(gym_exits==1&&!button_clicks&&session.result=="already"&&!taps&&!spins&&roots==0);
 start(true);session.command.spin=false;has_gym=crowded=true;
 stop.lat=.00003;extra.lat=.00006;third.lat=.00009;gym.lat=.00014;
 frames(980);assert(taps==3&&gym_taps==1&&gym_exits==1&&!spins&&session.last_done==1&&roots==0);
 start(true);session.command.spin=false;has_gym=wrong_gym=true;stop.alive=false;
 frames(600);assert(!session.active&&!gym_exits&&!button_clicks&&!spins&&roots==0);
 // A Gym stamp and a requested PokéStop spin use two different screens.
 start(true);has_gym=has_stamp=complete=true;stop.lat=.0002;
 for(int i=0;i<650&&!spins;++i)frames(1);
 assert(gym_exits==1&&spins==1&&taps==1&&session.saved_stamp=="already");
 ++replies;cooling=true;frames(60);assert(session.last_done==1&&session.spin_result=="spun"&&roots==0);
 start();has_gym=true;stop.lat=.00005;frames(30);
 assert(!gym_searches&&!gym_taps&&spins==1);
 finish("stopped","Stopped");assert(roots==0);
 std::puts("stamp_rally_runtime_test: ok");
}
