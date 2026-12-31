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
bool layer_guis[601]={},no_service=false;
int layer_calls=0,unreadable_layer=-1;
// Intentionally unordered, with an intervening screen outside a 100-step grid.
int layer_class=0;
int32_t layer_fields[]={-1,600,200,300,425,500,350,700};
const void *next_field(const void *klass,void **iter){
 assert(klass==&layer_class);
 auto *f=*iter?static_cast<int32_t*>(*iter)+1:layer_fields;
 if(f==layer_fields+sizeof(layer_fields)/sizeof(*f))return nullptr;
 return *iter=f;
}
const void *repeated_field(const void*,void**){return &layer_fields[1];}
bool enum_type(const void *k){return k==&layer_class;}
int enum_size(const void*,int*){return sizeof(int32_t);}
int enum_flags(const void *f){return f==layer_fields?0x606:0x8056;}
const void *enum_owner(const void*){return &layer_class;}
void enum_value(const void *f,void *out){*static_cast<int32_t*>(out)=*static_cast<const int32_t*>(f);}
GuiLayers test_layers(){
 PgrBootBinding b{};
 b.meta.class_is_enum=reinterpret_cast<void*>(enum_type);
 b.meta.class_value_size=reinterpret_cast<void*>(enum_size);
 b.meta.field_get_flags=reinterpret_cast<void*>(enum_flags);
 b.meta.field_get_parent=b.meta.field_get_type=b.meta.class_from_type=reinterpret_cast<void*>(enum_owner);
 b.runtime.field_static_get_value=reinterpret_cast<void*>(enum_value);
 assert(!read_gui_layers(b,&layer_class,nullptr).count);
 assert(!read_gui_layers(b,&layer_class,repeated_field).count);
 assert(!read_gui_layers(b,&service_class,next_field).count);
 auto layers=read_gui_layers(b,&layer_class,next_field);
 assert(layers.count==7&&layers.contains(300)&&layers.contains(600)&&!layers.contains(301));
 return layers;
}
struct LayerItems{void *objects[20]{};int size=0,at=-1;} level_items,research_items;
int registry_marker,enumerate_marker,move_marker,current_marker;
int registry_calls=0,registry_error=0;
const char *registry_type=nullptr;
int validate_registry(const PgrMetaMethodQuery *q,PgrMetaMethodResult *r){
 ++registry_calls;
 assert(q->owner==&service_class&&q->param_count==1&&!q->is_static);
 assert(!strcmp(q->name,"GetRegisteredGuisForLayer")&&q->return_match==PGR_MD_MATCH_EXACT);
 assert(q->param_match[0]==PGR_MD_MATCH_EXACT&&!strcmp(q->param_types[0],"Niantic.Zeppelin.UI.GuiLayer"));
 if(registry_error)return registry_error;
 if(strcmp(q->return_type,registry_type))return PGR_MD_ERR_TYPE;
 r->method=&registry_marker;return 0;
}
bool missing_impl=false,throw_on_move=false;
const void *dispatch(void*,const void *method){return missing_impl?nullptr:method;}
void *call(const void *method,void *self,void **args,void **ex){
 if(fail){*ex=&state;return nullptr;}
 if(method==&top_marker){assert(self==&service_object);return top_object;}
 if(method==&any_marker){
  int32_t id=*static_cast<int32_t*>(args[0]);
  assert(self==&service_object&&id>menu_layer&&id<toast_layer&&gui_layers.contains(id));
  ++layer_calls;
  if(id==unreadable_layer){*ex=&state;return nullptr;}
  return &layer_guis[id];
 }
 if(method==&registry_marker){
  assert(self==&service_object);
  int32_t layer=*static_cast<int32_t*>(args[0]);
  assert(layer==menu_layer||layer==toast_layer);
  return layer==menu_layer?&level_items:&research_items;
 }
 if(method==&enumerate_marker){static_cast<LayerItems*>(self)->at=-1;return self;}
 if(method==&move_marker){
  if(throw_on_move){*ex=&state;return nullptr;}
  auto *s=static_cast<LayerItems*>(self);static bool more;
  more=++s->at<s->size;return &more;
 }
 if(method==&current_marker){
  auto *s=static_cast<LayerItems*>(self);assert(s->at>=0&&s->at<s->size);return s->objects[s->at];
 }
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
 {
  PgrMetaApi api{};api.validate_method=validate_registry;
  PgrMetaMethodQuery q{};q.owner=&service_class;q.param_count=1;q.param_types[0]="Niantic.Zeppelin.UI.GuiLayer";
  q.param_match[0]=q.return_match=PGR_MD_MATCH_EXACT;
  PgrMetaMethodResult result{};
  registry_type="System.Collections.Generic.IEnumerable`1<Niantic.Zeppelin.UI.IGuiLayerable>";
  assert(!resolve_registry(&api,q,result)&&result.method==&registry_marker&&registry_calls==1);
  registry_calls=0;result={};registry_type="System.Collections.Generic.IEnumerable<Niantic.Zeppelin.UI.IGuiLayerable>";
  assert(!resolve_registry(&api,q,result)&&result.method==&registry_marker&&registry_calls==2);
  registry_calls=0;result={};registry_type="System.Collections.Generic.IEnumerable<System.Object>";
  assert(resolve_registry(&api,q,result)==PGR_MD_ERR_TYPE&&!result.method&&registry_calls==2);
  registry_calls=0;registry_error=PGR_MD_ERR_OWNER_MISMATCH;
  assert(resolve_registry(&api,q,result)==registry_error&&!result.method&&registry_calls==1);
  puts("PASS registry validation accepts both exact collection names and rejects a different element or owner");
 }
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
 // A notification alone is insufficient. Confirm the identity of the level-up
 // and reject competing dialogs on its layer, the notification layer or between.
 const int retained=roots;
 PgrResearchCheck check;
 assert(!pgr_menu_only_research_above(&state,&check)&&!strcmp(check.reason,"registry-unavailable"));
 registered_method=&registry_marker;enumerator_method=&enumerate_marker;
 next_method=&move_marker;current_method=&current_marker;virtual_method=dispatch;
 level_items={{&state},1};research_items={{&toast_object},1};
 // Reproduce the recorded level 20 stack, including a screen hidden under
 // the banner that the previous map check incorrectly reported as clear.
 menu_layer=300;toast_layer=600;gui_layers=test_layers();
 assert(pgr_menu_only_research_above(&state,&check)&&layer_calls==3&&roots==retained);
 assert(check.screen==300&&check.notification==600&&check.blocker==-1);
 layer_guis[425]=true;
 assert(!pgr_menu_only_research_above(&state,&check)&&check.blocker==425&&!strcmp(check.reason,"another-layer"));
 layer_guis[425]=false;unreadable_layer=500;
 assert(!pgr_menu_only_research_above(&state,&check)&&!strcmp(check.reason,"layer-unreadable"));
 unreadable_layer=-1;toast_layer=599;
 assert(!pgr_menu_only_research_above(&state,&check)&&!strcmp(check.reason,"unknown-layer"));
 toast_layer=600;menu_layer=200;top_confirmed=true;
 assert(map_controls_state()==R_CLEAR);
 layer_guis[300]=true;assert(map_controls_state()==R_SCREEN_UNDER_TOAST&&blocking_layer==300);
 layer_guis[300]=false;assert(map_controls_state()==R_CLEAR);
 gui_layers={};assert(map_controls_state()==R_READ_FAILED);
 assert(!pgr_menu_only_research_above(&state,&check)&&!strcmp(check.reason,"unknown-layer"));
 top_confirmed=false;menu_layer=2;toast_layer=8;gui_layers={{2,3,4,5,6,7,8},7};
 puts("PASS sparse GUI layers: 300 to 600, nonuniform blockers, bounded lookup, unreadable and unknown layers, map recovery");
 assert(pgr_menu_only_research_above(&state,&check)&&roots==retained);
 assert(!strcmp(check.reason,"verified")&&check.screen==menu_layer&&check.notification==toast_layer);
 layer_guis[6]=true;assert(!pgr_menu_only_research_above(&state,&check)&&!strcmp(check.reason,"another-layer"));layer_guis[6]=false;
 level_items.size=0;assert(!pgr_menu_only_research_above(&state));
 level_items={{&screen_object},1};assert(!pgr_menu_only_research_above(&state));
 level_items={{&state,&screen_object},2};assert(!pgr_menu_only_research_above(&state,&check)&&!strcmp(check.reason,"mixed-screens"));
 level_items={{&state},1};research_items={{&toast_object,&screen_object},2};
 assert(!pgr_menu_only_research_above(&state,&check)&&!strcmp(check.reason,"mixed-notifications"));
 research_items={{&toast_object,&toast_object},2};assert(pgr_menu_only_research_above(&state));
 for(auto &item:research_items.objects)item=&toast_object;
 research_items.size=17;assert(!pgr_menu_only_research_above(&state));research_items.size=1;
 fail_root=true;assert(!pgr_menu_only_research_above(&state));fail_root=false;
 throw_on_move=true;assert(!pgr_menu_only_research_above(&state,&check)&&!strcmp(check.reason,"screen-list-unavailable"));throw_on_move=false;
 missing_impl=true;assert(!pgr_menu_only_research_above(&state));missing_impl=false;
 toast_layer=menu_layer;assert(!pgr_menu_only_research_above(&state));toast_layer=8;
 toast_classes[0].research=false;assert(!pgr_menu_only_research_above(&state));toast_classes[0].research=true;
 assert(roots==retained&&!top_confirmed&&pgr_menu_only_research_above(&state));
 puts("PASS research overlays: sole level-up, consecutive notifications, competing screens, missing metadata, stack bounds and root cleanup");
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
