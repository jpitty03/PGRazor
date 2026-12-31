#include "menu_visibility.h"
#include "runtime_bootstrap.h"
#include "runtime_transport.h"
#include "hook_engine.h"
#include <atomic>
#include <time.h>
#include <cstdio>
#include <cstring>
#include <android/log.h>
#include <dlfcn.h>

namespace {
using Action=void(*)(void*,const void*);
Action original_open=nullptr,original_close=nullptr,original_initialize=nullptr;
Action original_dismiss=nullptr;
std::atomic<bool> menu_open{false};
bool attempted=false,ready=false;
uint64_t last_emit=0;
// CLOCK_BOOTTIME of the first sample in the current run of clear samples (0: not clear), and of the last sample.
uint64_t clear_since=0,last_sample=0;
constexpr uint64_t kMenuFreshMs=1000;
void record_map_controls(bool clear,uint64_t t){
 // Never join clear samples across a suspension or a stalled Unity thread.
 if(!clear)clear_since=0;
 else if(!clear_since||t<last_sample||t-last_sample>kMenuFreshMs)clear_since=t;
 last_sample=t;
}
uint64_t boot_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
const void *getter=nullptr;
const void *top_getter=nullptr,*visible_getter=nullptr,*open_getter=nullptr;
// One bounded managed root; replaced on a new map and released on map dismissal.
// The encounter host has already validated the pointer-sized GC handle ABI.
void *controller_handle=nullptr;
void *(*gc_new)(void*,int)=nullptr;
void *(*gc_target)(void*)=nullptr;
void (*gc_free)(void*)=nullptr;
void *(*invoke)(const void*,void*,void**,void**)=nullptr;
void *(*unbox)(void*)=nullptr;
// Game toasts (quest progress, item rewards, gym badges) sit above the map controls without
// covering them. Background catches and spins raise one every few seconds, so a toast on top
// must not count as a menu. Everything here is optional: when any part is missing a toast hides
// the joystick as before.
enum Reason{R_CLEAR=0,R_UNSUPPORTED,R_MENU_OPEN,R_NO_MAP_CONTROLS,R_READ_FAILED,R_HIDDEN,R_CLOSED,
 R_OTHER_GUI,R_SCREEN_UNDER_TOAST,R_TOAST_UNCONFIRMED};
const char *const kReasons[]={"clear","unsupported","menu-open","no-map-controls","read-failed",
 "map-controls-hidden","map-controls-closed","other-gui-on-top","screen-under-toast","toast-before-map-seen"};
const int kToastMax=16;
struct ToastClass{const void *klass;bool research;};
ToastClass toast_classes[kToastMax]={};
int toast_count=0;
const void *layer_service_field=nullptr,*layer_service_class=nullptr;
const void *top_gui_method=nullptr,*any_guis_method=nullptr,*layer_getter=nullptr;
const void *registered_method=nullptr,*enumerator_method=nullptr,*next_method=nullptr,*current_method=nullptr;
const void *(*virtual_method)(void*,const void*)=nullptr;
void (*field_get)(void*,const void*,void*)=nullptr;
void *(*object_class)(void*)=nullptr;
bool (*assignable)(const void*,const void*)=nullptr;
const char *(*class_name)(const void*)=nullptr;
bool toast_ready=false;
// True once the map controls were seen on top with no toast in the way; a toast keeps it.
bool top_confirmed=false;
int last_reason=-1,blocking_layer=-1;
const void *blocking_class=nullptr;
bool read_bool(const void *method,void *self,bool &out){
 void *exception=nullptr;
 void *boxed=invoke(method,self,nullptr,&exception);
 void *value=(!exception&&boxed)?unbox(boxed):nullptr;
 if(!value)return false;
 out=*static_cast<bool*>(value);return true;
}
bool read_layer(void *gui,int32_t &out){
 void *exception=nullptr;
 void *boxed=invoke(layer_getter,gui,nullptr,&exception);
 void *value=(!exception&&boxed)?unbox(boxed):nullptr;
 if(!value)return false;
 out=*static_cast<int32_t*>(value);return true;
}
bool is_toast(const void *klass,bool research_only=false){
 for(int i=0;i<toast_count;++i){
  const auto &toast=toast_classes[i];
  if((!research_only||toast.research)&&assignable(toast.klass,klass))return true;
 }
 return false;
}
// GuiLayer values are sorting orders, not consecutive indices. MuMu reported
// Screens=300 and Toast=600. Bound the number of declared layers, not the gap.
struct GuiLayers{
 static constexpr int capacity=32;
 int32_t ids[capacity]{};
 int count=0;
 bool contains(int32_t value)const{
  for(int i=0;i<count;++i)if(ids[i]==value)return true;
  return false;
 }
};
GuiLayers gui_layers;
using NextField=const void*(*)(const void*,void**);
GuiLayers read_gui_layers(const PgrBootBinding &b,const void *klass,NextField next){
 const auto is_enum=reinterpret_cast<bool(*)(const void*)>(b.meta.class_is_enum);
 const auto size=reinterpret_cast<int(*)(const void*,int*)>(b.meta.class_value_size);
 const auto flags=reinterpret_cast<int(*)(const void*)>(b.meta.field_get_flags);
 const auto parent=reinterpret_cast<const void*(*)(const void*)>(b.meta.field_get_parent);
 const auto field_type=reinterpret_cast<const void*(*)(const void*)>(b.meta.field_get_type);
 const auto type_class=reinterpret_cast<const void*(*)(const void*)>(b.meta.class_from_type);
 const auto get=reinterpret_cast<void(*)(const void*,void*)>(b.runtime.field_static_get_value);
 int align=0;
 if(!klass||!next||!is_enum||!size||!flags||!parent||!field_type||!type_class||!get||
    !is_enum(klass)||size(klass,&align)!=sizeof(int32_t))return {};
 GuiLayers layers;
 void *iter=nullptr;
 // Allow the enum's instance storage field as well as its static literals.
 for(int i=0;i<=GuiLayers::capacity+1;++i){
  const void *field=next(klass,&iter);
  if(!field)return layers;
  const int bits=flags(field);
  if(!(bits&0x10))continue;
  const void *type=field_type(field);
  if((bits&0x8050)!=0x8050||parent(field)!=klass||!type||type_class(type)!=klass)return {};
  int32_t id=INT32_MIN;
  get(field,&id);
  if(id==INT32_MIN||layers.count==GuiLayers::capacity)return {};
  if(!layers.contains(id))layers.ids[layers.count++]=id;
 }
 return {}; // Never use an incomplete list.
}
enum class LayerGap{Clear,Occupied,Unknown,ReadFailed};
LayerGap check_layers_between(void *service,int32_t lower,int32_t upper,int32_t &blocker){
 blocker=-1;
 if(lower>=upper||!gui_layers.contains(lower)||!gui_layers.contains(upper))return LayerGap::Unknown;
 for(int i=0;i<gui_layers.count;++i){
  int32_t layer=gui_layers.ids[i];
  if(layer<=lower||layer>=upper)continue;
  void *ex=nullptr,*args[]={&layer};
  void *boxed=invoke(any_guis_method,service,args,&ex);
  void *any=(!ex&&boxed)?unbox(boxed):nullptr;
  if(!any)return LayerGap::ReadFailed;
  if(*static_cast<bool*>(any)){blocker=layer;return LayerGap::Occupied;}
 }
 return LayerGap::Clear;
}
// The top notification alone cannot tell us what is behind it. Check the actual
// registrations on both layers. Unknown, changing or crowded stacks must wait.
struct LayerRoot{
 void *handle;
 explicit LayerRoot(void *o):handle(o?gc_new(o,0):nullptr){}
 LayerRoot(const LayerRoot&)=delete;
 ~LayerRoot(){if(handle)gc_free(handle);}
 void *get()const{return handle?gc_target(handle):nullptr;}
};
bool layer_contains_only(void *service,int32_t layer,void *expected,bool research,PgrResearchCheck &check){
 check.reason=research?"notification-list-unavailable":"screen-list-unavailable";
 void *ex=nullptr,*args[]={&layer};
 void *items=invoke(registered_method,service,args,&ex);
 if(ex||!items)return false;
 LayerRoot collection(items);
 auto call=[&](const LayerRoot &root,const void *method)->void*{
  void *self=root.get();
  const void *impl=self?virtual_method(self,method):nullptr;
  if(!impl)return nullptr;
  void *answer=invoke(impl,self,nullptr,&ex);
  return ex?nullptr:answer;
 };
 LayerRoot iter(call(collection,enumerator_method));
 bool found=false;
 for(int i=0;i<=16;++i){
  void *boxed=call(iter,next_method);
  void *more=boxed?unbox(boxed):nullptr;
  if(!more)return false;
  if(!*static_cast<bool*>(more)){
   check.reason=found?"verified":research?"notification-missing":"screen-missing";
   return found;
  }
  void *item=call(iter,current_method);
  if(!item)return false;
  if(research){
   const void *klass=object_class(item);
   if(!klass||!is_toast(klass,true)){check.reason="mixed-notifications";return false;}
  }else if(found||item!=expected){check.reason="mixed-screens";return false;}
  if(item==expected)found=true;
 }
 check.reason="too-many-entries";return false;
}
void *top_gui(void *self,void *&service){
 if(!toast_ready||!self)return nullptr;
 field_get(self,layer_service_field,&service);
 if(!service||object_class(service)!=layer_service_class)return nullptr;
 void *exception=nullptr;
 void *top=invoke(top_gui_method,service,nullptr,&exception);
 return exception?nullptr:top;
}
// The GUI on top is not the map controls: decide whether it is only a toast over them.
Reason toast_over_map_controls(void *self){
 blocking_class=nullptr;blocking_layer=-1;
 void *service=nullptr;
 void *top=top_gui(self,service);
 if(!top){top_confirmed=false;return R_OTHER_GUI;}
 const void *klass=object_class(top);
 if(!klass||!is_toast(klass)){blocking_class=klass;top_confirmed=false;return R_OTHER_GUI;}
 // A screen opened beneath the toast sits in a layer between the map controls and the toast.
 int32_t own=0,toast=0;
 if(!read_layer(self,own)||!read_layer(top,toast))return R_READ_FAILED;
 const auto gap=check_layers_between(service,own,toast,blocking_layer);
 if(gap==LayerGap::Occupied)return R_SCREEN_UNDER_TOAST;
 if(gap!=LayerGap::Clear)return R_READ_FAILED;
 return top_confirmed?R_CLEAR:R_TOAST_UNCONFIRMED;
}
void retain_controller(void *self){
 if(controller_handle&&gc_target(controller_handle)==self)return;
 clear_since=0;
 if(controller_handle)gc_free(controller_handle);
 controller_handle=self?gc_new(self,0):nullptr;
}
Reason map_controls_state(){
 void *self=controller_handle?gc_target(controller_handle):nullptr;
 if(!self){top_confirmed=false;return R_NO_MAP_CONTROLS;}
 bool top=false,visible=false,opened=false;
 if(!read_bool(visible_getter,self,visible)||!read_bool(open_getter,self,opened)||!read_bool(top_getter,self,top)){
  top_confirmed=false;return R_READ_FAILED;
 }
 if(!visible)return R_HIDDEN;
 if(!opened)return R_CLOSED;
 if(top){top_confirmed=true;return R_CLEAR;}
 return toast_over_map_controls(self);
}
bool map_controls_on_top(){return map_controls_state()==R_CLEAR;}
void observe(void *self){
 void *exception=nullptr;
 void *boxed=invoke(getter,self,nullptr,&exception);
 // A failed observation hides the joystick until a later confirmed transition.
 void *value=(!exception&&boxed)?unbox(boxed):nullptr;
 menu_open.store(!value||*static_cast<bool*>(value),std::memory_order_release);
}
void open_menu(void *self,const void *method){
 menu_open.store(true,std::memory_order_release);
 original_open(self,method);
 if(self)observe(self);
}
void close_menu(void *self,const void *method){
 original_close(self,method);
 if(self)observe(self);
}
void initialize_menu(void *self,const void *method){
 original_initialize(self,method);
 if(self){retain_controller(self);observe(self);}
}
void dismiss_menu(void *self,const void *method){
 if(controller_handle&&gc_target(controller_handle)==self){retain_controller(nullptr);top_confirmed=false;}
 original_dismiss(self,method);
}
bool resolve_method(const PgrMetaApi *api,const void *owner,const char *name,const char *ret,PgrMetaMethodResult &out){
 PgrMetaMethodQuery q{};q.version=1;q.size=sizeof(q);q.owner=owner;q.name=name;
 q.return_type=ret;q.return_match=PGR_MD_MATCH_EXACT;q.param_count=0;
 q.is_static=0;
 return api->validate_method(&q,&out)==0;
}
// Accept only these two exact renderings of IEnumerable<IGuiLayerable>.
// A lookup or validation failure other than a type mismatch is final.
int resolve_registry(const PgrMetaApi *api,PgrMetaMethodQuery q,PgrMetaMethodResult &result){
 q.name="GetRegisteredGuisForLayer";
 q.return_type="System.Collections.Generic.IEnumerable`1<Niantic.Zeppelin.UI.IGuiLayerable>";
 int rc=api->validate_method(&q,&result);
 if(rc!=PGR_MD_ERR_TYPE)return rc;
 q.return_type="System.Collections.Generic.IEnumerable<Niantic.Zeppelin.UI.IGuiLayerable>";
 return api->validate_method(&q,&result);
}
// Optional: resolved by name only, no hook. A miss keeps the earlier behaviour (a toast hides).
void install_toasts(const PgrMetaApi *api,const PgrBootBinding &b,const void *base){
 struct ToastType{const char *ns,*name;bool research=false;};
 static const ToastType kToasts[]={
  {"Niantic.Holoholo.UI","QuestUpdateToastGuiController",true},{"Niantic.Holoholo.UI","QuestToastGuiController",true},
  {"Niantic.Holoholo.UI","RewardItemToastListGuiController"},{"Niantic.Holoholo.UI","PgoToastGuiControllerBase"},
  {"Niantic.Holoholo.UI","ToastGuiController"},{"Niantic.Holoholo.UI","ImageToastGuiController"},
  {"Niantic.Holoholo.UI","BagFullToastGuiController"},{"Niantic.Holoholo.UI","StyleUnlockedToastGuiController"},
  {"Niantic.Holoholo.GymBadges","GymBadgeToastGuiController"}};
 field_get=reinterpret_cast<decltype(field_get)>(b.runtime.field_get_value);
 object_class=reinterpret_cast<decltype(object_class)>(b.runtime.object_get_class);
 assignable=reinterpret_cast<decltype(assignable)>(b.meta.class_is_assignable_from);
 const auto field_from_name=reinterpret_cast<const void*(*)(const void*,const char*)>(b.meta.class_get_field_from_name);
 const auto field_parent=reinterpret_cast<const void*(*)(const void*)>(b.meta.field_get_parent);
 const auto field_flags=reinterpret_cast<int(*)(const void*)>(b.meta.field_get_flags);
 if(!field_get||!object_class||!assignable||!field_from_name||!field_parent||!field_flags)return;
 PgrMetaClassQuery sq{1,sizeof(sq),"Niantic.Holoholo.NUI","GuiLayerService",nullptr,PGR_MD_MATCH_EXACT,0};
 PgrMetaClassResult service{};PgrMetaMethodResult top{},layer{},any{};
 if(api->resolve_class(&sq,&service)!=0)return;
 PgrMetaMethodQuery aq{};aq.version=1;aq.size=sizeof(aq);aq.owner=service.klass;aq.name="AnyGuis";
 aq.return_type="System.Boolean";aq.return_match=PGR_MD_MATCH_EXACT;aq.param_count=1;
 aq.param_types[0]="Niantic.Zeppelin.UI.GuiLayer";aq.param_match[0]=PGR_MD_MATCH_EXACT;
 if(!resolve_method(api,service.klass,"TopGui","Niantic.Holoholo.NUI.IGuiController",top)||
  !resolve_method(api,base,"get_Layer","Niantic.Zeppelin.UI.GuiLayer",layer)||
  api->validate_method(&aq,&any)!=0)return;
 const void *field=field_from_name(base,"guiLayerService");
 if(!field||field_parent(field)!=base||(field_flags(field)&0x10))return;
 toast_count=0;
 for(const auto &toast:kToasts){
  PgrMetaClassQuery q{1,sizeof(q),toast.ns,toast.name,nullptr,PGR_MD_MATCH_EXACT,0};PgrMetaClassResult r{};
  // Only a GuiController has the layer read below.
  if(api->resolve_class(&q,&r)==0&&r.klass&&assignable(base,r.klass)&&toast_count<kToastMax)toast_classes[toast_count++]={r.klass,toast.research};
 }
 if(!toast_count)return;
 if(b.handle)class_name=reinterpret_cast<decltype(class_name)>(dlsym(b.handle,"il2cpp_class_get_name"));
 layer_service_field=field;layer_service_class=service.klass;
 top_gui_method=top.method;any_guis_method=any.method;layer_getter=layer.method;
 toast_ready=true;
 PgrMetaClassQuery lq{1,sizeof(lq),"Niantic.Zeppelin.UI","GuiLayer",nullptr,PGR_MD_MATCH_EXACT,0};
 PgrMetaClassResult layers{};
 if(b.handle&&api->resolve_class(&lq,&layers)==0)
  gui_layers=read_gui_layers(b,layers.klass,reinterpret_cast<NextField>(dlsym(b.handle,"il2cpp_class_get_fields")));
 __android_log_print(ANDROID_LOG_INFO,"PGRazor","menu-visibility: %d toast kinds, %d GUI layers",toast_count,gui_layers.count);
 // Optional. If unavailable we keep waiting for the level-up to be on top.
 PgrMetaClassQuery eq{1,sizeof(eq),"System.Collections","IEnumerable",nullptr,PGR_MD_MATCH_EXACT,0};
 PgrMetaClassResult enumerable{},iterator{};
 PgrMetaMethodResult registered{},enumerate{},move{},current{};
 if(!b.handle||resolve_registry(api,aq,registered)!=0||api->resolve_class(&eq,&enumerable)!=0)return;
 eq.name="IEnumerator";
 if(api->resolve_class(&eq,&iterator)!=0||
    !resolve_method(api,enumerable.klass,"GetEnumerator","System.Collections.IEnumerator",enumerate)||
    !resolve_method(api,iterator.klass,"MoveNext","System.Boolean",move)||
    !resolve_method(api,iterator.klass,"get_Current","System.Object",current))return;
 registered_method=registered.method;enumerator_method=enumerate.method;
 next_method=move.method;current_method=current.method;
 virtual_method=reinterpret_cast<decltype(virtual_method)>(dlsym(b.handle,"il2cpp_object_get_virtual_method"));
}
void install(){
 const auto *boot=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));
 PgrBootBinding b{};b.version=1;b.size=sizeof(b);
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));
 if(!boot||!api||boot->snapshot(&b)!=0)return;
 attempted=true;
 PgrMetaClassQuery cq{1,sizeof(cq),"Niantic.Holoholo.Map.UI","MainMenuGuiController",nullptr,PGR_MD_MATCH_EXACT,0};
 PgrMetaClassResult cls{},base{};PgrMetaMethodResult op{},cl{},init{},get{},dismiss{},top{},vis{},opened{};
 PgrMetaClassQuery bq{1,sizeof(bq),"Niantic.Holoholo.NUI","GuiController",nullptr,PGR_MD_MATCH_EXACT,0};
 bool ok=api->resolve_class(&cq,&cls)==0&&
  api->resolve_class(&bq,&base)==0&&
  resolve_method(api,base.klass,"get_IsTopGui","System.Boolean",top)&&
  resolve_method(api,base.klass,"get_IsVisible","System.Boolean",vis)&&
  resolve_method(api,base.klass,"get_IsOpen","System.Boolean",opened)&&
  resolve_method(api,cls.klass,"OpenMenu","System.Void",op)&&
  resolve_method(api,cls.klass,"CloseMenu","System.Void",cl)&&
  resolve_method(api,cls.klass,"HandleOpen","System.Void",init)&&
  resolve_method(api,cls.klass,"HandleDismiss","System.Void",dismiss)&&
  resolve_method(api,cls.klass,"get_MenuOpen","System.Boolean",get);
 void *op_code=nullptr,*cl_code=nullptr,*init_code=nullptr,*dismiss_code=nullptr;
 if(ok){
  memcpy(&op_code,op.method,sizeof(void*));memcpy(&cl_code,cl.method,sizeof(void*));
  memcpy(&init_code,init.method,sizeof(void*));
  memcpy(&dismiss_code,dismiss.method,sizeof(void*));
  PgrMetaCodeQuery a{1,sizeof(a),op_code,16,nullptr,0,0},c{1,sizeof(c),cl_code,16,nullptr,0,0},i{1,sizeof(i),init_code,16,nullptr,0,0};
  PgrMetaCodeQuery d{1,sizeof(d),dismiss_code,16,nullptr,0,0};
  ok=api->validate_code(&a)==0&&api->validate_code(&c)==0&&api->validate_code(&i)==0&&api->validate_code(&d)==0;
 }
 if(ok){
  getter=get.method;invoke=reinterpret_cast<decltype(invoke)>(b.runtime.runtime_invoke);
  unbox=reinterpret_cast<decltype(unbox)>(b.runtime.object_unbox);
  top_getter=top.method;visible_getter=vis.method;open_getter=opened.method;
  gc_new=reinterpret_cast<decltype(gc_new)>(b.runtime.gchandle_new);
  gc_target=reinterpret_cast<decltype(gc_target)>(b.runtime.gchandle_get_target);
  gc_free=reinterpret_cast<decltype(gc_free)>(b.runtime.gchandle_free);
  ok=invoke&&unbox&&gc_new&&gc_target&&gc_free;
  if(ok)ok=pgrazor_hook(dismiss_code,reinterpret_cast<void*>(dismiss_menu),reinterpret_cast<void**>(&original_dismiss))==0&&original_dismiss;
  if(ok)ok=pgrazor_hook(cl_code,reinterpret_cast<void*>(close_menu),reinterpret_cast<void**>(&original_close))==0&&original_close;
  if(ok)ok=pgrazor_hook(init_code,reinterpret_cast<void*>(initialize_menu),reinterpret_cast<void**>(&original_initialize))==0&&original_initialize;
  if(ok)ok=pgrazor_hook(op_code,reinterpret_cast<void*>(open_menu),reinterpret_cast<void**>(&original_open))==0&&original_open;
 }
 ready=ok;
 __android_log_print(ok?ANDROID_LOG_INFO:ANDROID_LOG_WARN,"PGRazor","menu-visibility: %s",ok?"installed":"unsupported; joystick hidden");
 if(ok)install_toasts(api,b,base.klass);
}
}
void *pgr_menu_open_top_gui(){
 void *service=nullptr;
 void *top=controller_handle?top_gui(gc_target(controller_handle),service):nullptr;
 bool open=false;
 return top&&read_bool(open_getter,top,open)&&open?top:nullptr;
}
bool pgr_menu_research_toast_on_top(void *gui){
 void *service=nullptr;
 void *top=top_gui(gui,service);
 const void *klass=top?object_class(top):nullptr;
 return klass&&is_toast(klass,true);
}
bool pgr_menu_only_research_above(void *gui,PgrResearchCheck *detail){
 PgrResearchCheck local;
 auto &check=detail?*detail:local;
 check={};
 if(!virtual_method||!registered_method||!toast_ready||!gui){check.reason="registry-unavailable";return false;}
 void *service=nullptr;
 void *toast=top_gui(gui,service);
 const void *klass=toast?object_class(toast):nullptr;
 int32_t &own=check.screen,&above=check.notification;
 if(!klass||!is_toast(klass,true)){check.reason="top-changed";return false;}
 if(!read_layer(gui,own)||!read_layer(toast,above)){check.reason="layer-unavailable";return false;}
 switch(check_layers_between(service,own,above,check.blocker)){
  case LayerGap::Occupied:check.reason="another-layer";return false;
  case LayerGap::Unknown:check.reason=above<=own?"layer-order":"unknown-layer";return false;
  case LayerGap::ReadFailed:check.reason="layer-unreadable";return false;
  case LayerGap::Clear:break;
 }
 return layer_contains_only(service,own,gui,false,check)&&layer_contains_only(service,above,toast,true,check);
}
int64_t pgr_menu_map_clear_ms(){
 if(attempted&&!ready)return -1;
 if(menu_open.load(std::memory_order_acquire))return 0;
 const uint64_t t=boot_ms();
 if(!clear_since||!last_sample||t-last_sample>kMenuFreshMs)return 0;
 return int64_t(last_sample-clear_since);
}
void pgr_menu_visibility_tick(uint64_t now_ms){
 if(!attempted)install();
 if(now_ms-last_emit<200)return;
 const auto *tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
 if(!tr)return;
 // The map controls are sampled even while the menu is open, so a toast cannot hide a change.
 Reason reason=ready?map_controls_state():R_UNSUPPORTED;
 if(ready&&menu_open.load(std::memory_order_acquire))reason=R_MENU_OPEN;
 record_map_controls(reason==R_CLEAR,boot_ms());
 char detail[64];snprintf(detail,sizeof(detail),"%llu|%d",static_cast<unsigned long long>(now_ms),reason==R_CLEAR?1:0);
 PgrRuntimeTransportString strings[]={{"joystick-menu",13},{detail,uint32_t(strlen(detail))}};
 if(tr->emit(19,nullptr,0,strings,2)==0)last_emit=now_ms;
 if(reason==last_reason)return;
 // One line per change, so a log shows why the joystick left the map.
 char why[160];const char *name=reason==R_OTHER_GUI&&blocking_class&&class_name?class_name(blocking_class):nullptr;
 if(name)snprintf(why,sizeof(why),"%s top=%.96s",kReasons[reason],name);
 else if(reason==R_SCREEN_UNDER_TOAST)snprintf(why,sizeof(why),"%s layer=%d",kReasons[reason],blocking_layer);
 else snprintf(why,sizeof(why),"%s",kReasons[reason]);
 PgrRuntimeTransportString log[]={{"joystick-visibility",19},{why,uint32_t(strlen(why))}};
 if(tr->emit(19,nullptr,0,log,2)==0)last_reason=reason;
}
