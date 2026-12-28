#include <cassert>
#include <cstdio>
#include "menu_visibility.cpp"
#include "automation_map.h"
bool pgr_battery_world_hidden(){return true;}
extern "C" const void *pgrazor_runtime_bootstrap_api(uint32_t){return nullptr;}
extern "C" const void *pgrazor_runtime_metadata_api(uint32_t){return nullptr;}
extern "C" const void *pgrazor_runtime_transport_api(uint32_t){return nullptr;}
int pgrazor_hook(void*,void*,void**){return -1;}
namespace {
bool state=false,fail=false,reject=false;
bool top=true,visible=true,opened_state=true,fail_root=false;
int opens=0,closes=0,roots=0,dismisses=0;
// Fake GUI stack: a layer service whose top GUI is a toast or another screen, above the map controls.
int service_object=0,toast_object=0,screen_object=0,toast_class=0,screen_class=0,service_class=0;
int top_marker=0,any_marker=0,layer_marker=0,field_marker=0;
void *top_object=&toast_object;
int32_t menu_layer=2,toast_layer=8;
bool layer_guis[16]={},no_service=false;
void *call(const void *method,void *self,void **args,void **ex){
 if(fail){*ex=&state;return nullptr;}
 if(method==&top_marker){assert(self==&service_object);return top_object;}
 if(method==&any_marker){assert(self==&service_object);return &layer_guis[*static_cast<int32_t*>(args[0])];}
 if(method==&layer_marker)return self==&state?&menu_layer:&toast_layer;
 if(method==&opened_state&&self==&screen_object)return &opened_state;
 assert(self==&state);return method?const_cast<void*>(method):&state;
}
void read_field(void *self,const void *field,void *out){assert(self==&state&&field==&field_marker);*static_cast<void**>(out)=no_service?nullptr:&service_object;}
void *class_of_object(void *object){return object==&toast_object?static_cast<void*>(&toast_class):object==&screen_object?static_cast<void*>(&screen_class):static_cast<void*>(&service_class);}
bool is_assignable(const void *klass,const void *other){return klass==other;}
void *unbox_value(void *p){return p;}
void *create_root(void *p,int pinned){assert(!pinned);if(fail_root)return nullptr;++roots;return p;}
void *target_root(void *p){return p;}
void free_root(void *p){assert(p);--roots;}
void dismissed(void *self,const void*){assert(self==&state);assert(!controller_handle);++dismisses;}
void opened(void *self,const void *method){assert(self==&state&&method==&opens);assert(menu_open.load());++opens;if(!reject)state=true;}
void closed(void *self,const void *method){assert(self==&state&&method==&closes);++closes;if(!reject)state=false;}
}
int main(){
 original_open=opened;original_close=closed;invoke=call;unbox=unbox_value;
 gc_new=create_root;gc_target=target_root;gc_free=free_root;original_dismiss=dismissed;
 top_getter=&top;visible_getter=&visible;open_getter=&opened_state;
 assert(!map_controls_on_top()); // No map controller observed yet.
 open_menu(&state,&opens);assert(menu_open&&opens==1);
 reject=true;close_menu(&state,&closes);assert(menu_open&&closes==1);
 reject=false;close_menu(&state,&closes);assert(!menu_open&&closes==2);
 reject=true;open_menu(&state,&opens);assert(!menu_open&&opens==2);
 fail=true;close_menu(&state,&closes);assert(menu_open);
 fail=false;reject=false;original_initialize=closed;
 initialize_menu(&state,&closes);assert(!menu_open); // New map controller clears previous scene state.
 assert(map_controls_on_top()&&roots==1);
 // With rendering suppressed, wait for a sequence of clear samples. A single
 // cached sample cannot become usable just because the thread stopped ticking.
 uint64_t t=boot_ms();
 record_map_controls(map_controls_on_top(),t-600);
 assert(!pgr_automation_map_ready(true,false));
 record_map_controls(map_controls_on_top(),t);
 assert(pgr_automation_map_ready(true,false));
 assert(!pgr_automation_map_ready(false,false));
 menu_open=true;assert(!pgr_automation_map_ready(true,true));menu_open=false;
 visible=false;record_map_controls(map_controls_on_top(),t);
 assert(!pgr_automation_map_ready(true,true)); // battle or encounter hides map controls
 visible=true;
 record_map_controls(true,t-2500);record_map_controls(true,t-2000);
 assert(!pgr_automation_map_ready(true,false));
 record_map_controls(true,t);
 assert(!pgr_automation_map_ready(true,false));
 retain_controller(&state);assert(roots==1); // Repeated observations do not accumulate roots.
 top=false;assert(!map_controls_on_top()); // Safety/news popup over a still-rendered map.
 record_map_controls(map_controls_on_top(),boot_ms());
 assert(!pgr_automation_map_ready(true,true));
 top=true;assert(map_controls_on_top());
 visible=false;assert(!map_controls_on_top());visible=true;
 opened_state=false;assert(!map_controls_on_top());opened_state=true;
 fail=true;assert(!map_controls_on_top());fail=false;
 dismiss_menu(&state,nullptr);assert(dismisses==1&&roots==0&&!map_controls_on_top());
 fail_root=true;initialize_menu(&state,&closes);assert(!map_controls_on_top()&&roots==0);
 fail_root=false;initialize_menu(&state,&closes);assert(map_controls_on_top()&&roots==1);
 // Toasts: without the optional lookup a toast on top still hides, as before.
 top=false;assert(!map_controls_on_top());
 field_get=read_field;object_class=class_of_object;assignable=is_assignable;
 layer_service_field=&field_marker;layer_service_class=&service_class;
 top_gui_method=&top_marker;any_guis_method=&any_marker;layer_getter=&layer_marker;
 assert(!pgr_menu_research_toast_on_top(&state)); // No validated metadata yet.
 toast_classes[0]={&toast_class,true};toast_count=1;toast_ready=true;
 assert(pgr_menu_research_toast_on_top(&state));
 toast_classes[0].research=false;
 assert(!pgr_menu_research_toast_on_top(&state)); // Non-research toast.
 toast_classes[0].research=true;
 top_object=&screen_object;assert(!pgr_menu_research_toast_on_top(&state));
 assert(pgr_menu_open_top_gui()==&screen_object);
 opened_state=false;assert(!pgr_menu_open_top_gui());opened_state=true;
 fail=true;assert(!pgr_menu_open_top_gui());fail=false;
 top_object=nullptr;assert(!pgr_menu_research_toast_on_top(&state));
 top_object=&toast_object;fail=true;assert(!pgr_menu_research_toast_on_top(&state));fail=false;
 no_service=true;assert(!pgr_menu_research_toast_on_top(&state));no_service=false;
 assert(pgr_menu_research_toast_on_top(&state)&&!top_confirmed); // Independent of map state.
 assert(map_controls_state()==R_TOAST_UNCONFIRMED); // The map controls were not seen on top first.
 top=true;assert(map_controls_on_top());
 top=false;assert(map_controls_on_top()); // A quest toast over the map keeps the joystick.
 layer_guis[4]=true;assert(map_controls_state()==R_SCREEN_UNDER_TOAST&&blocking_layer==4);
 layer_guis[4]=false;assert(map_controls_on_top()); // The screen closed while the toast stayed.
 layer_guis[8]=true;assert(map_controls_on_top());layer_guis[8]=false; // The toast's own layer is not a screen.
 visible=false;assert(map_controls_state()==R_HIDDEN);visible=true;assert(map_controls_on_top());
 top_object=&screen_object;assert(map_controls_state()==R_OTHER_GUI&&blocking_class==&screen_class);
 top_object=&toast_object;assert(map_controls_state()==R_TOAST_UNCONFIRMED); // A popup was seen: wait for the map again.
 top=true;assert(map_controls_on_top());top=false;
 no_service=true;assert(map_controls_state()==R_OTHER_GUI);no_service=false;
 assert(map_controls_state()==R_TOAST_UNCONFIRMED);
 top=true;assert(map_controls_on_top());top=false;
 fail=true;assert(map_controls_state()==R_READ_FAILED);fail=false;
 assert(map_controls_state()==R_TOAST_UNCONFIRMED); // A failed read drops the confirmation.
 top=true;assert(map_controls_on_top());top=false;assert(map_controls_on_top());
 dismiss_menu(&state,nullptr);assert(roots==0);
 fail_root=false;initialize_menu(&state,&closes);
 assert(map_controls_state()==R_TOAST_UNCONFIRMED); // A new map controller starts unconfirmed.
 dismiss_menu(&state,nullptr);assert(roots==0);top=true;
 pgr_menu_visibility_tick(1000);assert(!attempted&&!ready);
 puts("menu_visibility_test: PASS (forwarding, rejected transitions, popups, toasts over the map, hidden/dismissed map, failed reads/roots, root lifetime, bootstrap retry)");
}
