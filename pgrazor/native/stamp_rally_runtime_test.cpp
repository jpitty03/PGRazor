// Exercise the real Tour controller with synthetic frames, screens and fort IDs.
#include <cassert>
#include "stamp_rally.cpp"

namespace {
struct Object {
 const char *name;
 int state=0;
 bool alive=true;
 const char16_t *id=u"A";
};
Object stop{"MapPokestop"},spinner{"PokestopSpinnerInteractionGuiController"},
       game{"StampMiniGameGuiController"},disc{"PoiItemSpinner"},map_object{"Map"};
struct Array { uintptr_t header[4]{}; Object *items[3]{}; } objects;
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
 else if(is(field,"Latitude")||is(field,"Longitude"))*static_cast<double*>(out)=0;
 else if(is(field,"outOfRangeBox"))*static_cast<void**>(out)=in_range?nullptr:&map_object;
 else assert(false);
}
void *boxed(bool b){static bool values[]={false,true};return &values[b];}
void *dispatch(void *m,void *self,void **args,void**){
 if(is(m,"FindObjectsOfTypeAll")||is(m,"FindObjectsOfType")){
  assert(++searches==1); // two Unity walks on one frame cause visible stalls
  objects={};
  if(is(args[0],"GuiController")){objects.items[0]=&spinner;objects.items[1]=&game;}
  else if(is(args[0],"MapPokestop")){objects.items[0]=&stop;++map_searches;}
  else if(is(args[0],"PoiItemSpinner"))objects.items[0]=&disc;
  else assert(is(args[0],"EncounterGuiController"));
  return &objects;
 }
 if(is(m,"op_Implicit"))return boxed(static_cast<Object*>(args[0])->alive);
 if(is(m,"get_FortData")||is(m,"get_gameObject")||is(m,"container")||is(m,"resolve"))return self;
 if(is(m,"get_activeInHierarchy"))return boxed(true);
 if(is(m,"get_CanSpin"))return boxed(disc_ready);
 if(is(m,"get_IsCoolingDown"))return boxed(cooling);
 if(is(m,"total"))return &items;
 if(is(m,"max")){static int limit=100;return &limit;}
 if(is(m,"OnTap")){++taps;spinner.state=2;}
 else if(is(m,"OnExit")){++stamp_exits;game.state=0;}
 else if(is(m,"ClickExit")){++exits;spinner.state=0;}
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
}
void frames(int count){
 Permission p;p.coords=true;
 for(int i=0;i<count;++i){
  p.map_ready=!spinner.state&&!game.state;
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
 std::puts("stamp_rally_runtime_test: ok");
}
