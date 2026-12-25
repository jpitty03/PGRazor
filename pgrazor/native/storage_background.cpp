#include "storage_background.h"
#include "storage_background_model.h"
#include "scene_cache.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "shared_metadata.h"
#include <cstring>
#include <deque>
#include <dlfcn.h>
#include <initializer_list>
#include <string>
#include <time.h>
#include <unistd.h>
#include <vector>
// Storage list location backgrounds. A Pokemon's location card (PokemonDisplayProto.ActiveLocationCard,
// non-zero) names a game master LocationCardSettingsProto; the game's ILocationCardTextureService
// turns that into the picture (an IAssetRequest<Texture>, the same request the detail screen makes).
// Each storage cell showing such a Pokemon gets PGRazorLocationBg as its first child, so it is drawn
// under everything else in the cell: a RawImage with the picture cropped to fill the cell down to the
// bottom of the Pokemon image, and over it a generated fade in the page's color that melts the edges.
// Cells are reused while scrolling: each Initialize hides the backdrop unless the picture is already
// loaded, and a picture that finishes loading later is put only on cells that still want that card.
// Pictures are held while cells show them and let go 90 s after the last one stops (the request is
// released and cells still holding the picture are cleared first).
namespace {
using namespace pgr_storage_background;
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(void *p){require(p,"missing runtime export");return reinterpret_cast<F>(p);}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
uint64_t owner=0;bool ready=false,busy=false,given_up=false;

void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
void *klass(void *o){require(o,"null object");return fn<void*(*)(void*)>(boot.runtime.object_get_class)(o);}
std::string typename_of(const void *type){char *p=fn<char*(*)(const void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
void *field_info(void *o,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);return f;}
template<class T>T field(void *o,const char *name,const char *type){
 void *f=field_info(o,name);require(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))==type,name);
 T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
// An object reference field: a class (0x12) or a reference-type generic instance (0x15).
void *reference_field(void *o,const char *name){
 void *f=field_info(o,name);const void *type=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);
 const int kind=fn<int(*)(const void*)>(exp("type_get_type"))(type);
 require(kind==0x12||(kind==0x15&&!fn<bool(*)(void*)>(exp("class_is_valuetype"))(fn<void*(*)(const void*)>(boot.meta.class_from_type)(type))),name);
 void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
void *method(void *o,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(klass(o),name,count);require(m,name);return m;}
void *optional_method(void *o,const char *name,int count){return fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(klass(o),name,count);}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(o,name,n),o,args);}
template<class T>T unbox(void *o){require(o,"boxed value");T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");std::memcpy(&v,p,sizeof(v));return v;}
void *managed_string(const std::string &s){void *v=fn<void*(*)(const char*)>(boot.runtime.string_new)(s.c_str());require(v,"string");return v;}
std::string class_name(void *o){return fn<const char*(*)(void*)>(exp("class_get_name"))(klass(o));}
void *class_of(const char *ns,const char *name){
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api,"metadata API");
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space=ns;q.name=name;q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult r{};require(api->resolve_class(&q,&r)==0,name);return const_cast<void*>(r.klass);
}
void *class_type_object(void *k){return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k));}
void *class_type(const char *ns,const char *name){return class_type_object(class_of(ns,name));}
// The non-generic overload of ns.owner.name whose parameters are exactly params.
void *overload(const char *ns,const char *owner_name,const char *name,std::initializer_list<const char*> params){
 void *k=class_of(ns,owner_name);void *iter=nullptr;
 while(void *m=fn<void*(*)(const void*,void**)>(exp("class_get_methods"))(k,&iter)){
  if(std::strcmp(fn<const char*(*)(void*)>(exp("method_get_name"))(m),name)!=0)continue;
  if(fn<bool(*)(void*)>(boot.meta.method_is_generic)(m)||fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=params.size())continue;
  unsigned i=0;bool same=true;
  for(const char *want:params)if(typename_of(fn<const void*(*)(void*,unsigned)>(exp("method_get_param"))(m,i++))!=want){same=false;break;}
  if(same)return m;
 }
 require(false,name);return nullptr;
}
uintptr_t weak(void *o){return o?fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new_weakref)(o,0):0;}
uintptr_t strong(void *o){return o?fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(o,0):0;}
void *target(uintptr_t h){return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
void free_handle(uintptr_t &h){if(h)fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);h=0;}
struct Root {
 uintptr_t h=0;
 Root()=default;explicit Root(void *v):h(strong(v)){}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;
 ~Root(){free_handle(h);}
 void *get()const{return target(h);}
};
uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}
void event(const std::string &json){auto tr=transport();if(!tr)return;PgrRuntimeTransportString strings[]={{"storage-bg",10},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,strings,2);}
std::string quoted(const std::string &s){std::string o="\"";for(char c:s){if(c=='"'||c=='\\')o+='\\';if(uint8_t(c)>=0x20)o+=c;}return o+"\"";}
void status(const char *phase,const std::string &message){event(std::string("{\"phase\":\"")+phase+"\",\"message\":"+quoted(message)+"}");}

// ---- Game services ---------------------------------------------------------------------------------
void *handle(unsigned id){require(md,"metadata");void *p=const_cast<void*>(md->opt_handles[id]);require(p,"game services");return p;}
// A game service from its service container, as egg_preview.cpp resolves them.
void *service(const char *ns,const char *name){
 using namespace pgr_shared_meta;
 Root map(pgr_scene_map(handle(H_IL_MAP),handle(H_IL_FIND_M)));if(!map.get())return nullptr;
 Root container(invoke(handle(H_IL_CONTAINER_M),map.get()));if(!container.get())return nullptr;
 Root t(class_type(ns,name));void *resolve_args[]={t.get()};
 return invoke(handle(H_IL_RESOLVE_M),container.get(),resolve_args);
}
// IGameMasterData.MaybeGetByKey<LocationCardSettingsProto>(System.Enum key) (else GetByKey), closed once
// through reflection, as LocationCardBackgroundService looks a card up (the key is the boxed enum).
void *closed_lookup=nullptr,*card_class=nullptr;uintptr_t closed_reflection=0;
void *lookup_method(void *gm){
 if(closed_lookup)return closed_lookup;
 void *open=nullptr;std::string seen;
 for(const char *want:{"MaybeGetByKey","GetByKey"}){
  for(void *k=klass(gm);k&&!open;k=fn<void*(*)(void*)>(exp("class_get_parent"))(k)){
   void *iter=nullptr;
   while(void *m=fn<void*(*)(const void*,void**)>(exp("class_get_methods"))(k,&iter)){
    if(std::strcmp(fn<const char*(*)(void*)>(exp("method_get_name"))(m),want)!=0)continue;
    if(!fn<bool(*)(void*)>(boot.meta.method_is_generic)(m)||fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=1)continue;
    const std::string p=typename_of(fn<const void*(*)(void*,unsigned)>(exp("method_get_param"))(m,0));
    if(seen.size()<300)seen+=std::string(seen.empty()?"":", ")+want+"("+p+")";
    if(p=="System.Enum"||p=="System.Object"){open=m;break;}
   }
  }
  if(open)break;
 }
 if(!open){static std::string why;why="game master lookup ("+(seen.empty()?std::string("none"):seen)+")";require(false,why.c_str());}
 Root reflected(fn<void*(*)(void*,void*)>(exp("method_get_object"))(open,klass(gm)));require(reflected.get(),"lookup reflection");
 Root types(fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("System","Type"),1));require(types.get(),"lookup types");
 Root t(class_type("Holoholo.Rpc","LocationCardSettingsProto"));
 void **slot=reinterpret_cast<void**>(static_cast<char*>(types.get())+32);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types.get(),slot,t.get());
 void *args[]={types.get()};void *closed=call(reflected.get(),"MakeGenericMethod",1,args);require(closed,"closed lookup");
 void *m=fn<void*(*)(void*)>(exp("method_get_from_reflection"))(closed);
 require(m&&fn<bool(*)(void*)>(boot.meta.method_is_inflated)(m),"closed lookup method");
 closed_reflection=strong(closed);closed_lookup=m;return m;
}
// The card's settings, nullptr while the game master is not ready; throws when there are none.
void *card_settings(int card){
 Root gm(service("","IGameMasterData"));require(gm.get(),"game master");
 if(!unbox<bool>(call(gm.get(),"get_IsReady")))return nullptr;
 void *m=lookup_method(gm.get());
 void *key=fn<void*(*)(void*,void*)>(boot.runtime.value_box)(card_class,&card);require(key,"card key");
 void *args[]={key};void *settings=invoke(m,gm.get(),args);
 require(settings,"no settings for card");require(class_name(settings)=="LocationCardSettingsProto","settings type");
 int32_t got=0;{void *f=field_info(settings,"LocationCard");fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(settings,f,&got);}
 require(got==card,"settings card");
 return settings;
}
uintptr_t texture_service=0;void *request_method=nullptr;
void *request_texture(void *settings){
 void *svc=target(texture_service);
 if(!svc){free_handle(texture_service);svc=service("Niantic.Holoholo.UI","ILocationCardTextureService");require(svc,"texture service");texture_service=weak(svc);request_method=nullptr;}
 if(!request_method){
  void *m=method(svc,"RequestLocationCardTexture",1);
  require(typename_of(fn<const void*(*)(void*,unsigned)>(exp("method_get_param"))(m,0))=="Holoholo.Rpc.LocationCardSettingsProto","texture request parameter");
  request_method=m;
 }
 void *args[]={settings};void *r=invoke(request_method,svc,args);require(r,"texture request");return r;
}
// The loaded picture (AssetRequest<T>._assetPromise, as egg_preview.cpp reads its icon requests),
// nullptr while loading; throws when the request failed.
void *loaded_texture(void *request){
 void *promise=reference_field(request,"_assetPromise");require(promise,"texture promise");
 require(!field<bool>(promise,"errorCalled","System.Boolean"),"texture load failed");
 if(!field<bool>(promise,"completeCalled","System.Boolean"))return nullptr;
 void *t=reference_field(promise,"completedValue");require(t,"empty texture");return t;
}
void release_request(uintptr_t &h){
 if(void *r=target(h))if(void *m=optional_method(r,"Release",0)){void *ex=nullptr;fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,r,nullptr,&ex);}
 free_handle(h);
}
// A Unity object that has been destroyed fails its next native call.
bool alive(void *unity_object,const char *probe){if(!unity_object)return false;try{call(unity_object,probe);return true;}catch(const Failure&){return false;}}
// The game's own "location card backgrounds" preference (on when it cannot be read).
bool player_enabled=true;uint64_t next_preference=0;
// PGRazor's own switch: off while the Storage IV overlay is off or overlays are hidden.
bool overlay_allowed=true;
// What the cells show now: both of the above. Changed only in pass(), which redraws the cells.
bool enabled=true;
bool read_preference(){
 try{void *svc=service("Niantic.Holoholo.Buddy","ILocationCardBackgroundService");if(!svc)return true;
  void *m=optional_method(svc,"get_PlayerEnabledLocationCardBackground",0);if(!m)return true;return unbox<bool>(invoke(m,svc));}
 catch(...){return true;}
}

// ---- The fade -------------------------------------------------------------------------------------
// Generated once, flagged DontUnloadUnusedAsset (32) so the game's asset cleanup keeps it.
uintptr_t fade_sprite=0;bool fade_failed=false;
void *fade(){
 if(fade_failed)return nullptr;
 if(void *s=target(fade_sprite)){if(alive(s,"get_texture"))return s;free_handle(fade_sprite);}
 try{
  constexpr int N=64;
  void *texture=fn<void*(*)(void*)>(boot.runtime.object_new)(class_of("UnityEngine","Texture2D"));require(texture,"fade texture");
  int w=N,h=N,format=4;bool mips=false;void *ctor_args[]={&w,&h,&format,&mips};
  invoke(overload("UnityEngine","Texture2D",".ctor",{"System.Int32","System.Int32","UnityEngine.TextureFormat","System.Boolean"}),texture,ctor_args);
  void *pixels=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("UnityEngine","Color32"),N*N);require(pixels,"fade pixels");
  uint8_t *px=static_cast<uint8_t*>(pixels)+32;
  for(int y=0;y<N;y++)for(int x=0;x<N;x++){uint8_t *c=px+(y*N+x)*4;c[0]=247;c[1]=254;c[2]=244;c[3]=fade_alpha((x+0.5f)/N,(y+0.5f)/N);}
  void *set_args[]={pixels};invoke(overload("UnityEngine","Texture2D","SetPixels32",{"UnityEngine.Color32[]"}),texture,set_args);
  if(void *wrap=optional_method(texture,"set_wrapMode",1)){int clamp=1;void *a[]={&clamp};invoke(wrap,texture,a);}
  if(void *apply=optional_method(texture,"Apply",0))invoke(apply,texture);
  else{bool mip=false,no_read=false;void *a[]={&mip,&no_read};call(texture,"Apply",2,a);}
  int keep=32;void *keep_args[]={&keep};call(texture,"set_hideFlags",1,keep_args);
  float rect[4]={0,0,float(N),float(N)},pivot[2]={0.5f,0.5f};void *create_args[]={texture,rect,pivot};
  void *sprite=invoke(overload("UnityEngine","Sprite","Create",{"UnityEngine.Texture2D","UnityEngine.Rect","UnityEngine.Vector2"}),nullptr,create_args);
  require(sprite,"fade sprite");call(sprite,"set_hideFlags",1,keep_args);
  fade_sprite=strong(sprite);return sprite;
 }catch(const Failure &f){fade_failed=true;status("warning",std::string("Background fade unavailable: ")+f.where);return nullptr;}
}

// ---- Cell backdrop --------------------------------------------------------------------------------
const char kName[]="PGRazorLocationBg";
void *get_component=nullptr,*new_game_object=nullptr,*set_parent=nullptr,*find_child=nullptr;
void set_vector(void *o,const char *setter,float x,float y){float v[2]={x,y};void *a[]={v};call(o,setter,1,a);}
void *find_in(void *transform,const char *name){void *args[]={managed_string(name)};return invoke(find_child,transform,args);}
void *component(void *transform,const char *ns,const char *name){void *args[]={class_type(ns,name)};void *c=invoke(get_component,transform,args);require(c,name);return c;}
void no_taps(void *graphic){bool no=false;void *a[]={&no};call(graphic,"set_raycastTarget",1,a);}
void stretch(void *t,float bottom){
 set_vector(t,"set_anchorMin",0,bottom);set_vector(t,"set_anchorMax",1,1);set_vector(t,"set_pivot",0.5f,0.5f);
 set_vector(t,"set_sizeDelta",0,0);set_vector(t,"set_anchoredPosition",0,0);
 float one[3]={1,1,1};void *a[]={one};call(t,"set_localScale",1,a);
}
void *new_object(const char *name,void *parent,std::initializer_list<const char*> components){
 void *types=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("System","Type"),components.size());require(types,"backdrop types");
 int i=0;
 for(const char *c:components){
  const char *dot=std::strrchr(c,'.');std::string ns(c,size_t(dot-c));
  void **slot=reinterpret_cast<void**>(static_cast<char*>(types)+32+i++*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types,slot,class_type(ns.c_str(),dot+1));
 }
 void *go=fn<void*(*)(void*)>(boot.runtime.object_new)(class_of("UnityEngine","GameObject"));require(go,"backdrop object");
 void *ctor_args[]={managed_string(name),types};invoke(new_game_object,go,ctor_args);
 bool keep_world=false;void *parent_args[]={parent,&keep_world};invoke(set_parent,call(go,"get_transform"),parent_args);
 return call(go,"get_transform");
}
void set_active(void *transform,bool on){void *a[]={&on};call(call(transform,"get_gameObject"),"SetActive",1,a);}
// The game's small background badges, which the picture replaces. A badge this module turned off is
// marked by an active child of the backdrop, so it can be turned on again when the picture goes.
const char *const kBadges[]={"ModifiersAbove/LocationBackground","ModifiersAbove/SpecialBackground"};
const char *const kMarks[]={"HidLocation","HidSpecial"};
// restore: put back the badges the picture replaced (the overlay was turned off). Not when the game has
// just set the cell up for a Pokemon, which sets the badges itself; the marks are only cleared then.
void hide(void *cell,bool restore=false){
 void *root=call(cell,"get_transform");
 void *bg=find_in(root,kName);if(!bg)return;
 for(int i=0;i<2;i++)if(void *mark=find_in(bg,kMarks[i])){
  if(!unbox<bool>(call(call(mark,"get_gameObject"),"get_activeSelf")))continue;
  set_active(mark,false);
  if(restore)if(void *stock=find_in(root,kBadges[i]))set_active(stock,true);
 }
 set_active(bg,false);
 void *none[]={nullptr};call(component(bg,"UnityEngine.UI","RawImage"),"set_texture",1,none);
}
struct Rect {float x,y,w,h;};
struct V3 {float x,y,z;};
// The bottom of the Pokemon image in the cell's own coordinates, as a fraction of the cell's height.
float picture_bottom(void *root,const Rect &cell){
 try{
  void *icon=find_in(root,"PokemonIcon");if(!icon||!(cell.h>1))return kBottomDefault;
  void *corners=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("UnityEngine","Vector3"),4);require(corners,"corners");
  void *args[]={corners};call(icon,"GetWorldCorners",1,args);
  V3 bottom_left{};std::memcpy(&bottom_left,static_cast<char*>(corners)+32,sizeof(bottom_left));
  void *point[]={&bottom_left};const V3 local=unbox<V3>(call(root,"InverseTransformPoint",1,point));
  return bottom_fraction(local.y,cell.y,cell.h);
 }catch(const Failure&){return kBottomDefault;}
}
// Builds or refreshes the cell's backdrop with the picture (aspect = width / height).
void show(void *cell,void *texture,float aspect){
 void *root=call(cell,"get_transform");
 void *bg=find_in(root,kName);
 if(!bg){
  bg=new_object(kName,root,{"UnityEngine.RectTransform","UnityEngine.UI.RawImage"});
  no_taps(component(bg,"UnityEngine.UI","RawImage"));
  void *f=new_object("Fade",bg,{"UnityEngine.RectTransform","UnityEngine.UI.Image"});stretch(f,0);
  no_taps(component(f,"UnityEngine.UI","Image"));
 }
 const Rect r=unbox<Rect>(call(root,"get_rect"));
 const float bottom=picture_bottom(root,r);
 stretch(bg,bottom);
 const float box=r.w>1&&r.h>1?r.w/(r.h*(1-bottom)):1.f;
 const UvRect uv=cover_uv(aspect,box,0.45f);
 void *raw=component(bg,"UnityEngine.UI","RawImage");
 if(call(raw,"get_texture")!=texture){void *a[]={texture};call(raw,"set_texture",1,a);}
 float rect[4]={uv.x,uv.y,uv.w,uv.h};void *uv_args[]={rect};call(raw,"set_uvRect",1,uv_args);
 // Without the fade the picture alone is kept light.
 void *sprite=fade();
 float color[4]={1,1,1,sprite?1.f:0.35f};void *color_args[]={color};call(raw,"set_color",1,color_args);
 if(void *f=find_in(bg,"Fade")){
  void *image=component(f,"UnityEngine.UI","Image");
  if(sprite&&call(image,"get_sprite")!=sprite){void *a[]={sprite};call(image,"set_sprite",1,a);}
  set_active(f,sprite!=nullptr);
 }
 set_active(bg,true);
 call(bg,"SetAsFirstSibling");
 // The picture says it already, so the game's small background badge goes; the game sets it again for the
 // cell's next Pokemon.
 for(int i=0;i<2;i++)if(void *stock=find_in(root,kBadges[i])){
  if(!unbox<bool>(call(call(stock,"get_gameObject"),"get_activeSelf")))continue;
  set_active(stock,false);
  void *mark=find_in(bg,kMarks[i]);
  if(!mark)mark=new_object(kMarks[i],bg,{"UnityEngine.RectTransform"});
  set_active(mark,true);
 }
}

// ---- Cards and cells ------------------------------------------------------------------------------
struct Card {int card=0;uintptr_t request=0,texture=0;int state=0;uint64_t used=0,retry=0,since=0;float aspect=1;bool logged=false;};
enum {WANTED=0,LOADING=1,LOADED=2,FAILED=-1};
std::vector<Card> cards;
struct Cell {uintptr_t view=0;int wanted=0;bool shown=false;};
std::deque<Cell> cells;
constexpr size_t kCells=160,kCards=40;
Card *find_card(int card){for(Card &c:cards)if(c.card==card)return &c;return nullptr;}
Cell *find_cell(void *view){for(Cell &c:cells)if(target(c.view)==view)return &c;return nullptr;}
void drop_card(Card &c){release_request(c.request);free_handle(c.texture);}
void log_card(Card &c,const char *state,const std::string &detail){
 if(c.logged&&std::strcmp(state,"loaded")!=0)return;c.logged=true;
 event(std::string("{\"phase\":\"card\",\"card\":")+std::to_string(c.card)+",\"state\":\""+state+"\",\"detail\":"+quoted(detail)+"}");
}
// Hides the backdrop on cells showing card (0: every card) before its picture is let go.
void unshow(int card){
 for(Cell &c:cells)if(c.shown&&(card==0||c.wanted==card)){c.shown=false;if(void *v=target(c.view))try{hide(v,true);}catch(...){}}
}
int card_of(void *pokemon){
 void *display=field<void*>(pokemon,"pokemonDisplay_","Holoholo.Rpc.PokemonDisplayProto");if(!display)return 0;
 // The card in force (a temporary evolution can carry its own), checked once per display class.
 static void *display_class=nullptr,*active=nullptr;
 if(klass(display)!=display_class){
  void *m=method(display,"get_ActiveLocationCard",0);
  require(typename_of(fn<const void*(*)(void*)>(exp("method_get_return_type"))(m))=="Holoholo.Rpc.LocationCard","ActiveLocationCard type");
  active=m;display_class=klass(display);
 }
 return unbox<int32_t>(invoke(active,display));
}
int cell_failures=0;bool thread_noted=false;
void cell(void *view,void *pokemon){
 // The wanted card is kept while backgrounds are off, so turning them on fills cells already on screen.
 const int card=pokemon?card_of(pokemon):0;
 Cell *c=find_cell(view);
 if(!card){if(c){c->wanted=0;c->shown=false;}hide(view);return;}
 if(!c){
  if(cells.size()>=kCells){free_handle(cells.front().view);cells.pop_front();}
  cells.push_back(Cell{});c=&cells.back();c->view=weak(view);
 }
 c->wanted=card;c->shown=false;
 const uint64_t now=clock_ms();
 Card *k=find_card(card);
 if(!k){cards.push_back(Card{});k=&cards.back();k->card=card;}
 k->used=now;
 if(!enabled){hide(view);return;}
 if(k->state==LOADED){
  void *t=target(k->texture);
  if(alive(t,"get_width")){hide(view);show(view,t,k->aspect);c->shown=true;return;}
  unshow(card);drop_card(*k);k->state=WANTED;  // unloaded meanwhile: asked for again
 }
 hide(view);
}
// Starts, polls and lets go of picture requests; puts finished pictures on the cells waiting for them.
uint64_t next_pass=0,next_sweep=0;
// After backgrounds are turned on: cells whose picture is already loaded get it now; the rest load.
void show_waiting(){
 for(auto it=cells.begin();it!=cells.end();){
  void *v=target(it->view);
  if(!v){free_handle(it->view);it=cells.erase(it);continue;}
  if(it->wanted&&!it->shown)if(Card *k=find_card(it->wanted)){
   k->used=clock_ms();
   if(k->state==LOADED){
    void *t=target(k->texture);
    try{if(alive(t,"get_width")){show(v,t,k->aspect);it->shown=true;}}
    catch(const Failure&){free_handle(it->view);it=cells.erase(it);continue;}
   }
  }
  ++it;
 }
}
void pass(){
 const uint64_t now=clock_ms();if(now<next_pass)return;next_pass=now+100;
 if(now>=next_preference){
  next_preference=now+5000;const bool on=read_preference();
  if(on!=player_enabled){player_enabled=on;status("preference",on?"Location backgrounds on":"Location backgrounds off in game settings");}
 }
 if(const bool on=player_enabled&&overlay_allowed;on!=enabled){
  enabled=on;
  if(!on){unshow(0);for(Cell &c:cells)c.shown=false;}else show_waiting();
 }
 int loading=0;for(const Card &k:cards)if(k.state==LOADING)loading++;
 for(Card &k:cards){
  if(k.state==FAILED&&now>=k.retry&&now-k.used<10000)k.state=WANTED;
  if(enabled&&k.state==WANTED&&loading<kMaxRequests&&now-k.used<10000&&now>=k.retry){
   try{
    void *settings=card_settings(k.card);
    if(!settings){k.retry=now+2000;continue;}  // game master not ready yet
    k.request=strong(request_texture(settings));require(k.request,"texture request");
    k.state=LOADING;k.since=now;loading++;
   }catch(const Failure &f){drop_card(k);k.state=FAILED;k.retry=now+kRetryMs;log_card(k,"failed",f.where);}
  }
  if(k.state==LOADING){
   void *t=nullptr;int w=0,h=0;
   try{
    t=loaded_texture(target(k.request));
    if(!t){require(now-k.since<kRequestTimeoutMs,"texture timeout");continue;}
    w=unbox<int32_t>(call(t,"get_width"));h=unbox<int32_t>(call(t,"get_height"));require(w>0&&h>0,"texture size");
   }catch(const Failure &f){drop_card(k);k.state=FAILED;k.retry=now+kRetryMs;loading--;log_card(k,"failed",f.where);continue;}
   k.texture=strong(t);k.aspect=float(w)/float(h);k.state=LOADED;loading--;
   log_card(k,"loaded",std::to_string(w)+"x"+std::to_string(h));
   // Only cells that still want this card: a cell reused for another Pokemon meanwhile has moved on.
   for(auto it=cells.begin();it!=cells.end();){
    void *v=target(it->view);
    if(!v){free_handle(it->view);it=cells.erase(it);continue;}
    if(enabled&&it->wanted==k.card&&!it->shown){try{show(v,t,k.aspect);it->shown=true;}catch(const Failure&){free_handle(it->view);it=cells.erase(it);continue;}}
    ++it;
   }
  }
 }
 if(now<next_sweep)return;next_sweep=now+2000;
 // Cards on cells still shown count as used; destroyed cells are dropped.
 for(auto it=cells.begin();it!=cells.end();){
  void *v=target(it->view);bool keep=v!=nullptr;
  if(keep&&it->wanted){  // shown, or still waiting (a failed card retries while a cell wants it)
   try{if(unbox<bool>(call(call(v,"get_gameObject"),"get_activeInHierarchy")))if(Card *k=find_card(it->wanted))k->used=now;}
   catch(const Failure&){keep=false;}
  }
  if(keep)++it;else{free_handle(it->view);it=cells.erase(it);}
 }
 for(size_t i=0;i<cards.size();){
  Card &k=cards[i];
  bool drop=false;
  if(k.state==LOADED&&(idle(now,k.used)||!alive(target(k.texture),"get_width")))drop=true;
  else if((k.state==FAILED||k.state==WANTED)&&now-k.used>600000)drop=true;
  else if(cards.size()>kCards&&k.state!=LOADING&&now-k.used>15000)drop=true;
  if(drop){unshow(k.card);drop_card(k);cards.erase(cards.begin()+long(i));}else i++;
 }
}
// After a failure: no backdrop anywhere and every picture let go.
void shutdown(){
 try{unshow(0);}catch(...){}
 for(Card &k:cards)try{drop_card(k);}catch(...){}
 cards.clear();
 for(Cell &c:cells)free_handle(c.view);
 cells.clear();
 free_handle(texture_service);request_method=nullptr;
 free_handle(closed_reflection);closed_lookup=nullptr;
 if(void *sprite=target(fade_sprite)){
  try{int none=0;void *a[]={&none};if(void *t=call(sprite,"get_texture"))call(t,"set_hideFlags",1,a);call(sprite,"set_hideFlags",1,a);}catch(...){}
 }
 free_handle(fade_sprite);
}
bool setup(){
 auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);
 require(api&&api->snapshot(&boot)==0,"Runtime unavailable");
 require(boot.runtime.gchandle_new_weakref&&boot.runtime.gchandle_get_target&&boot.runtime.gchandle_free&&boot.runtime.value_box,"runtime exports");
 get_component=overload("UnityEngine","Component","GetComponent",{"System.Type"});
 new_game_object=overload("UnityEngine","GameObject",".ctor",{"System.String","System.Type[]"});
 set_parent=overload("UnityEngine","Transform","SetParent",{"UnityEngine.Transform","System.Boolean"});
 find_child=overload("UnityEngine","Transform","Find",{"System.String"});
 class_of("UnityEngine.UI","RawImage");class_of("Holoholo.Rpc","LocationCardSettingsProto");
 card_class=class_of("Holoholo.Rpc","LocationCard");require(fn<bool(*)(void*)>(exp("class_is_enum"))(card_class),"LocationCard enum");
 return true;
}
}  // namespace

void pgr_storage_background_cell(void *view,void *pokemon){
 if(!ready||given_up||!view)return;
 if(busy){try{hide(view);}catch(...){}return;}
 if(uint64_t(gettid())!=owner){if(!thread_noted){thread_noted=true;status("warning","Location backgrounds skipped: hook off the owner thread");}return;}
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 try{cell(view,pokemon);cell_failures=0;}
 catch(const Failure &f){
  try{hide(view);}catch(...){}
  if(++cell_failures>=5){given_up=true;shutdown();status("error",std::string("Location backgrounds stopped: ")+f.where);}
 }
 catch(...){try{hide(view);}catch(...){}given_up=true;shutdown();status("error","Location backgrounds stopped: native failure");}
}
void pgr_storage_background_allow(bool on){overlay_allowed=on;}
void pgr_storage_background_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||given_up||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;owner=tid;md=metadata;
 try{
  if(!ready){setup();ready=true;status("ready","Location backgrounds ready");}
  pass();
 }catch(const Failure &f){given_up=true;if(ready)shutdown();status("error",std::string("Location backgrounds unavailable: ")+f.where);}
 catch(...){given_up=true;if(ready)shutdown();status("error","Location backgrounds unavailable: native failure");}
}
