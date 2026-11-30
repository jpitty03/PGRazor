#include "egg_preview.h"
#include "egg_preview_model.h"
#include "game_bindings.h"
#include "hook_engine.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "shared_metadata.h"
#include <atomic>
#include <cmath>
#include <initializer_list>
#include <cstdio>
#include <cstring>
#include <deque>
#include <dlfcn.h>
#include <string>
#include <time.h>
#include <unistd.h>
#include <unordered_set>
#include <vector>
// The species table lives in pvp_rank.cpp; weak so fixtures that do not link it still build (names
// then fall back to the Pokedex number).
namespace pgr_pvp {
int species_count() __attribute__((weak));
int species_dex(int index) __attribute__((weak));
const char *species_name(int index) __attribute__((weak));
bool species_base(int index) __attribute__((weak));
}
// Egg Preview. EggListAdapter.CreateView(index, egg) builds one cell of the egg list (both the normal and
// the bonus list) each time the list is filled. After the game's own CreateView, a small panel named
// PGRazorEggPreview is added at the top of the cell: the species the egg will hatch into and, from trainer
// level 30, its IVs. Nothing is shown when the egg's data does not match the expected pattern exactly
// (egg_preview_model.h), so a cell either has a correct-looking label or its stock appearance. The panel
// copies the cell's own distance text, ignores the cell's layout and never takes taps. Turning the setting
// off hides the panels on cells still open; turning it on labels cells that were built while it was off.
// The hook is installed once the runtime is ready (also while off, so earlier cells are tracked) and
// stays for the process, like the others; while off it only tracks cells.
namespace {
using namespace pgr_egg_preview;
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(void *p){require(p,"missing runtime export");return reinterpret_cast<F>(p);}
PgrBootBinding boot{};uint64_t owner=0;bool ready=false,busy=false;
std::atomic<bool> enabled{false},installed{false},faulted{false};
bool shown_enabled=false;  // what the open cells currently show (owner thread)
int render_failures=0;
using Create=void*(*)(void*,int32_t,void*,const void*);
std::atomic<Create> original{nullptr};
void *instantiate=nullptr,*get_component=nullptr,*new_game_object=nullptr,*set_parent=nullptr,*find_child=nullptr;

void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
void *klass(void *o){require(o,"null object");return fn<void*(*)(void*)>(boot.runtime.object_get_class)(o);}
std::string typename_of(const void *type){char *p=fn<char*(*)(const void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
void *field_info(void *o,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);return f;}
template<class T>T field(void *o,const char *name,const char *type){
 void *f=field_info(o,name);require(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))==type,name);
 T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
// A 4-byte enum field (species, gender): checked to be an enum, read as its underlying int.
int enum_field(void *o,const char *name){
 void *f=field_info(o,name);const void *type=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);
 void *k=fn<void*(*)(const void*)>(boot.meta.class_from_type)(type);
 require(k&&fn<bool(*)(void*)>(exp("class_is_enum"))(k),name);
 int32_t v=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
// An object reference field by name: a class (0x12) or a generic class instance such as
// RepeatedField<T> (0x15, not a value type).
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
const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}
void event(const std::string &json){auto tr=transport();if(!tr)return;PgrRuntimeTransportString strings[]={{"egg-preview",11},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,strings,2);}
std::string quoted(const std::string &s){std::string o="\"";for(char c:s){if(c=='"'||c=='\\')o+='\\';if(uint8_t(c)>=0x20)o+=c;}return o+"\"";}
void status(const char *phase,const std::string &message){event(std::string("{\"phase\":\"")+phase+"\",\"message\":"+quoted(message)+"}");}

bool configured(){
 auto tr=transport();char s[16];uint32_t n=0;PgrRuntimeTransportSample a{};
 if(!tr||tr->sample(&a)||!a.snapshot_fresh||a.fault)return false;
 if(tr->get_string(27,s,sizeof(s),&n))return false;
 const Config c=parse(s,n);return c.valid&&c.enabled;
}
// CreateView's arguments must arrive in general registers as the replacement expects: a by-value
// Int32 (kind 0x08) and a class reference (kind 0x12).
bool register_kind(const void *type,int expected){
 return !fn<bool(*)(const void*)>(exp("type_is_byref"))(type)&&fn<int(*)(const void*)>(exp("type_get_type"))(type)==expected;
}
void *class_of(const char *ns,const char *name){
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api,"metadata API");
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space=ns;q.name=name;q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult r{};require(api->resolve_class(&q,&r)==0,name);return const_cast<void*>(r.klass);
}
void *overload(const char *ns,const char *owner_name,const char *name,const char *p0,const char *p1=nullptr){
 void *k=class_of(ns,owner_name);const unsigned count=p1?2:1;void *iter=nullptr;
 while(void *m=fn<void*(*)(const void*,void**)>(exp("class_get_methods"))(k,&iter)){
  if(std::strcmp(fn<const char*(*)(void*)>(exp("method_get_name"))(m),name)!=0)continue;
  if(fn<bool(*)(void*)>(boot.meta.method_is_generic)(m)||fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=count)continue;
  auto param=[&](unsigned i){return typename_of(fn<const void*(*)(void*,unsigned)>(exp("method_get_param"))(m,i));};
  if(param(0)==p0&&(!p1||param(1)==p1))return m;
 }
 require(false,name);return nullptr;
}
void *class_type(const char *ns,const char *name){
 return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(class_of(ns,name)));
}
void *type_object(void *o){return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(klass(o)));}
void set_vector(void *o,const char *setter,float x,float y){float v[2]={x,y};void *a[]={v};call(o,setter,1,a);}

// ---- Trainer level -----------------------------------------------------------------------------
// Read on the owner thread every 10 s from IPlayerService (resolved from the game's service container,
// as heal.cpp does): PlayerLevelProgress.CurrLevel, else PlayerStatsProto.Level. -1 until known; IVs
// stay hidden until then. A change re-labels the open cells.
const PgrSharedMetadataOutput *md=nullptr;
int cached_level=-1;uint64_t next_level_read=0;std::string level_note;
uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
struct Root {
 uintptr_t h=0;
 Root()=default;explicit Root(void *v){if(v)h=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(v,0);}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;
 ~Root(){if(h)fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);}
 void *get()const{return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
};
void *handle(unsigned id){require(md,"metadata");void *p=const_cast<void*>(md->opt_handles[id]);require(p,"game services");return p;}
void *class_type_object(void *k){return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k));}
// A game service from its service container, as heal.cpp resolves them.
void *service(const char *ns,const char *name){
 using namespace pgr_shared_meta;
 Root type(class_type_object(handle(H_IL_MAP)));void *args[]={type.get()};
 Root map(invoke(handle(H_IL_FIND_M),nullptr,args));if(!map.get())return nullptr;
 Root container(invoke(handle(H_IL_CONTAINER_M),map.get()));if(!container.get())return nullptr;
 Root target(class_type_object(class_of(ns,name)));void *resolve_args[]={target.get()};
 return invoke(handle(H_IL_RESOLVE_M),container.get(),resolve_args);
}
void *player_service(){return service("Niantic.Holoholo","IPlayerService");}
int read_level(std::string &note){
 Root player(player_service());if(!player.get()){note="player service unavailable";return -1;}
 try{
  if(void *progress=call(player.get(),"get_LevelProgress")){const int level=unbox<int>(call(progress,"get_CurrLevel"));if(level>=1&&level<=100){note="level progress";return level;}}
 }catch(const Failure &f){note=f.where;}
 try{
  if(void *stats=call(player.get(),"get_PlayerStats")){const int level=field<int>(stats,"Level","System.Int32");if(level>=1&&level<=100){note="player stats";return level;}}
 }catch(const Failure &f){note+=std::string(note.empty()?"":", ")+f.where;}
 if(note.empty())note="no level";
 return -1;
}

// ---- Egg data ----------------------------------------------------------------------------------
int trainer_level(void *){return cached_level;}
struct Prediction {Result result;uint64_t egg_id=0;int level=-1;void *display=nullptr;bool incubated=false;};
Prediction predict_egg(void *egg,void *adapter){
 Prediction p;
 require(class_name(egg)=="PokemonProto","egg type");
 Input in;
 in.is_egg=field<bool>(egg,"isEgg_","System.Boolean");
 in.egg_id=field<uint64_t>(egg,"id_","System.UInt64");p.egg_id=in.egg_id;
 in.creation_ms=uint64_t(field<int64_t>(egg,"creationTimeMs_","System.Int64"));
 std::vector<Entry> entries;std::vector<void*> displays;
 if(in.is_egg){
  void *distribution=reference_field(egg,"eggDistribution_");
  void *list=distribution?reference_field(distribution,"EggDistribution"):nullptr;
  if(list){
   const int count=unbox<int>(call(list,"get_Count"));
   if(count>=0&&size_t(count)<=kMaxEntries){
    void *item=method(list,"get_Item",1);
    for(int i=0;i<count;i++){
     void *args[]={&i};void *e=invoke(item,list,args);require(e,"distribution entry");
     Entry x;x.species=enum_field(e,"PokemonId");
     void *display=reference_field(e,"PokemonDisplay");
     if(display){x.display_id=uint64_t(field<int64_t>(display,"DisplayId","System.Int64"));x.gender=enum_field(display,"Gender");}
     entries.push_back(x);displays.push_back(display);
    }
   }else in.count=size_t(count<0?0:kMaxEntries+1);
  }
 }
 if(!entries.empty()){in.entries=entries.data();in.count=entries.size();}
 p.level=in.trainer_level=trainer_level(adapter);
 p.result=predict(in);
 if(p.result.index>=0&&size_t(p.result.index)<displays.size())p.display=displays[size_t(p.result.index)];
 // An egg in an incubator is drawn by incubatorEggImage, an unincubated one by iconImage.
 try{void *incubator=field<void*>(egg,"eggIncubatorId_","System.String");p.incubated=incubator&&fn<int32_t(*)(void*)>(exp("string_length"))(incubator)>0;}catch(const Failure&){}
 return p;
}
std::string species_label(int dex){
 if(pgr_pvp::species_count&&pgr_pvp::species_dex&&pgr_pvp::species_name&&pgr_pvp::species_base){
  const int n=pgr_pvp::species_count();const char *any=nullptr;
  for(int i=0;i<n;i++){if(pgr_pvp::species_dex(i)!=dex)continue;const char *name=pgr_pvp::species_name(i);if(!name||!*name)continue;if(pgr_pvp::species_base(i))return name;if(!any)any=name;}
  if(any)return any;
 }
 return "#"+std::to_string(dex);
}
// Tier colors as on the storage list (dark shades for a light panel).
std::string tier_color(int percent){
 if(percent>=100)return "#e53935";
 if(percent>=90)return "#7d46d7";
 if(percent>=80)return "#238c4b";
 return "";
}
std::string label_text(const Prediction &p){
 const Result &r=p.result;
 std::string s=species_label(r.species);
 if(r.gender==1)s+=" ♂";else if(r.gender==2)s+=" ♀";
 if(r.status==SPECIES_AND_IVS){
  std::string pct=std::to_string(r.ivs.percent)+"%";const std::string color=tier_color(r.ivs.percent);
  if(!color.empty())pct="<color="+color+">"+pct+"</color>";
  s+="\n"+pct+" "+std::to_string(r.ivs.attack)+"/"+std::to_string(r.ivs.defense)+"/"+std::to_string(r.ivs.stamina);
 }
 return s;
}
// One log line per egg and setting change (the prediction is what a later hatch is compared with).
std::unordered_set<uint64_t> logged;
void log_prediction(const Prediction &p){
 if(!p.egg_id||logged.count(p.egg_id))return;
 if(logged.size()>=512)logged.clear();
 logged.insert(p.egg_id);
 const Result &r=p.result;
 std::string j="{\"phase\":\"egg\",\"egg\":\""+std::to_string(p.egg_id)+"\",\"status\":\""+(r.status==SPECIES_AND_IVS?"species_and_ivs":r.status==SPECIES_ONLY?"species_only":"unavailable")+
  "\",\"reason\":"+quoted(reason_name(r.reason))+",\"algorithm\":"+std::to_string(kAlgorithmVersion)+",\"level\":"+std::to_string(p.level);
 if(r.status!=UNAVAILABLE)j+=",\"species\":"+std::to_string(r.species)+",\"name\":"+quoted(species_label(r.species))+",\"gender\":"+std::to_string(r.gender);
 if(r.status==SPECIES_AND_IVS)j+=",\"ivs\":["+std::to_string(r.ivs.attack)+","+std::to_string(r.ivs.defense)+","+std::to_string(r.ivs.stamina)+"],\"percent\":"+std::to_string(r.ivs.percent);
 event(j+"}");
}

// ---- Cell label --------------------------------------------------------------------------------
const char kPanelName[]="PGRazorEggPreview";
struct Label {void *panel=nullptr,*text=nullptr;};
void *new_panel(void *parent){
 void *types=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("System","Type"),3);require(types,"panel types");
 void *components[]={class_type("UnityEngine","RectTransform"),class_type("UnityEngine.UI","Image"),class_type("UnityEngine.UI","LayoutElement")};
 for(int i=0;i<3;i++){void **slot=reinterpret_cast<void**>(static_cast<char*>(types)+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types,slot,components[i]);}
 void *panel=fn<void*(*)(void*)>(boot.runtime.object_new)(class_of("UnityEngine","GameObject"));require(panel,"panel");
 void *ctor_args[]={managed_string(kPanelName),types};invoke(new_game_object,panel,ctor_args);
 bool keep_world=false;void *parent_args[]={parent,&keep_world};invoke(set_parent,call(panel,"get_transform"),parent_args);
 return panel;
}
Label find_label(void *view,bool create){
 void *root=call(view,"get_transform");Label out;
 void *km=reference_field(view,"kmTotalText");require(km,"egg distance label");
 void *find_args[]={managed_string(kPanelName)};
 if(void *found=invoke(find_child,root,find_args)){
  require(unbox<int>(call(found,"get_childCount"))>=1,"egg label text");int first=0;void *index[]={&first};
  void *component_args[]={type_object(km)};out.text=invoke(get_component,call(found,"GetChild",1,index),component_args);require(out.text,"egg label component");
  out.panel=call(found,"get_gameObject");return out;
 }
 if(!create)return out;
 out.panel=new_panel(root);void *panel_transform=call(out.panel,"get_transform");
 void *image_type[]={class_type("UnityEngine.UI","Image")};void *image=invoke(get_component,panel_transform,image_type);require(image,"egg panel image");
 float color[4]={247/255.f,254/255.f,244/255.f,0.9f};void *color_args[]={color};call(image,"set_color",1,color_args);
 bool no=false;void *no_args[]={&no};call(image,"set_raycastTarget",1,no_args);
 void *layout_type[]={class_type("UnityEngine.UI","LayoutElement")};void *layout=invoke(get_component,panel_transform,layout_type);
 if(layout){bool yes=true;void *a[]={&yes};call(layout,"set_ignoreLayout",1,a);}
 void *copy_args[]={km,panel_transform};void *text=invoke(instantiate,nullptr,copy_args);require(text&&klass(text)==klass(km),"egg label copy");
 out.text=text;call(text,"set_raycastTarget",1,no_args);
 void *copy_transform=call(text,"get_transform");
 set_vector(copy_transform,"set_anchorMin",0,0);set_vector(copy_transform,"set_anchorMax",1,1);
 set_vector(copy_transform,"set_pivot",0.5f,0.5f);set_vector(copy_transform,"set_sizeDelta",0,0);set_vector(copy_transform,"set_anchoredPosition",0,0);
 float one[3]={1,1,1};void *scale_args[]={one};call(copy_transform,"set_localScale",1,scale_args);
 const int children=unbox<int>(call(copy_transform,"get_childCount"));require(children>=0&&children<=16,"egg label children");
 for(int i=0;i<children;i++){void *index[]={&i};void *child=call(copy_transform,"GetChild",1,index);call(call(child,"get_gameObject"),"SetActive",1,no_args);}
 if(void *m=optional_method(text,"set_supportRichText",1)){bool rich=true;void *a[]={&rich};invoke(m,text,a);}
 if(void *m=optional_method(text,"set_horizontalOverflow",1)){int overflow=1;void *a[]={&overflow};invoke(m,text,a);}
 if(void *m=optional_method(text,"set_verticalOverflow",1)){int overflow=1;void *a[]={&overflow};invoke(m,text,a);}
 if(class_name(text)=="Text"){int middle_center=4;void *a[]={&middle_center};call(text,"set_alignment",1,a);
  float spacing=1.0f;void *s[]={&spacing};if(void *m=optional_method(text,"set_lineSpacing",1))invoke(m,text,s);}
 // Dark text on the light panel, whatever color the distance label uses.
 float dark[4]={0.20f,0.24f,0.26f,1};void *dark_args[]={dark};call(text,"set_color",1,dark_args);
 return out;
}
// Sized to the text, shrunk to the cell's width, at the top center of the cell, drawn over the egg.
void place(void *view,const Label &l,int lines){
 void *km=reference_field(view,"kmTotalText");
 int base=unbox<int>(call(km,"get_fontSize"));if(base<12)base=12;
 int font=int(base*0.85f);if(font<10)font=10;
 auto set_font=[&](int f){font=f<10?10:f;void *a[]={&font};call(l.text,"set_fontSize",1,a);};
 set_font(font);
 struct Rect{float x,y,w,h;};
 const float cell_width=unbox<Rect>(call(call(view,"get_transform"),"get_rect")).w;
 float text_width=unbox<float>(call(l.text,"get_preferredWidth"));
 if(cell_width>0&&text_width+font*0.8f>cell_width*0.98f&&font>10){set_font(int(font*(cell_width*0.98f)/(text_width+font*0.8f)));text_width=unbox<float>(call(l.text,"get_preferredWidth"));}
 const float width=text_width+font*0.8f,height=font*1.2f*float(lines)+font*0.2f;
 void *t=call(l.panel,"get_transform");
 set_vector(t,"set_anchorMin",0.5f,1);set_vector(t,"set_anchorMax",0.5f,1);set_vector(t,"set_pivot",0.5f,1);
 set_vector(t,"set_sizeDelta",width,height);set_vector(t,"set_anchoredPosition",0,0);
 float one[3]={1,1,1};void *scale_args[]={one};call(t,"set_localScale",1,scale_args);
 call(t,"SetAsLastSibling");
}
void hide(void *view){Label l=find_label(view,false);if(l.panel){bool off=false;void *a[]={&off};call(l.panel,"SetActive",1,a);}}

// ---- Cracked egg art ---------------------------------------------------------------------------
// The hatch's own Pokemon icon (the game's PokemonAssetManager.RequestSprite with the hatch entry's
// display, so form and gender match) sitting in the bottom half of the cell's own egg sprite, the top
// half lifted off and tilted. The halves are the egg sprite under two Masks whose mask sprites are a
// generated zigzag split. Built under the egg image (iconImage, or incubatorEggImage in an incubator)
// as PGRazorEggArt; the egg image itself is disabled meanwhile and re-enabled when the art is hidden.
const char kArtName[]="PGRazorEggArt";
// Where the egg is drawn inside its square sprite (0.439.0 egg icons, measured on MuMu: about 52% of
// the width and the bottom 60% of the height, the same for 5 and 10 km eggs), as a fraction of the egg
// image: the crack runs about a quarter of the way up the egg.
constexpr float kCut=0.17f;  // egg spans about 0.02-0.62 of the sprite height
struct Tracked {
 uintptr_t view=0,egg=0,adapter=0,display=0,request=0;  // weak, request strong
 int species=0,state=0;  // state: 0 idle, 1 wanted, -1 failed (stock egg kept)
 bool incubated=false;
};
uintptr_t weak(void *o){return o?fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new_weakref)(o,0):0;}
uintptr_t strong(void *o){return o?fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(o,0):0;}
void *target(uintptr_t h){return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
void free_handle(uintptr_t &h){if(h)fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);h=0;}
// Gives the Pokemon icon request back to the game's asset system (only once the cell is gone or the
// hatch changed).
void drop_request(Tracked &t){
 if(void *r=target(t.request)){
  for(const char *name:{"Dispose","Release"})if(void *m=optional_method(r,name,0)){void *ex=nullptr;fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,r,nullptr,&ex);break;}
 }
 free_handle(t.request);
}
void release(Tracked &t){drop_request(t);free_handle(t.view);free_handle(t.egg);free_handle(t.adapter);free_handle(t.display);t=Tracked{};}

// Generated once: two 128x160 alpha masks split by a zigzag a little above the middle. Flagged
// DontUnloadUnusedAsset (32) so the game's asset cleanup keeps them; held by GC handles.
uintptr_t mask_top=0,mask_bottom=0;bool masks_failed=false;
void *overload_n(const char *ns,const char *owner_name,const char *name,std::initializer_list<const char*> params){
 void *k=class_of(ns,owner_name);void *iter=nullptr;
 while(void *m=fn<void*(*)(const void*,void**)>(exp("class_get_methods"))(k,&iter)){
  if(std::strcmp(fn<const char*(*)(void*)>(exp("method_get_name"))(m),name)!=0)continue;
  if(fn<bool(*)(void*)>(boot.meta.method_is_generic)(m)||fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=params.size())continue;
  unsigned i=0;bool same=true;
  for(const char *want:params){if(typename_of(fn<const void*(*)(void*,unsigned)>(exp("method_get_param"))(m,i++))!=want){same=false;break;}}
  if(same)return m;
 }
 require(false,name);return nullptr;
}
void *make_mask(bool top){
 constexpr int W=128,H=160;
 void *texture=fn<void*(*)(void*)>(boot.runtime.object_new)(class_of("UnityEngine","Texture2D"));require(texture,"mask texture");
 int w=W,h=H,format=4;bool mips=false;void *ctor_args[]={&w,&h,&format,&mips};
 invoke(overload_n("UnityEngine","Texture2D",".ctor",{"System.Int32","System.Int32","UnityEngine.TextureFormat","System.Boolean"}),texture,ctor_args);
 void *pixels=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("UnityEngine","Color32"),W*H);require(pixels,"mask pixels");
 uint8_t *px=static_cast<uint8_t*>(pixels)+32;
 for(int y=0;y<H;y++)for(int x=0;x<W;x++){
  // About five teeth across the egg (ten across the sprite); texture row 0 is the bottom.
  const float phase=float(x)/W*10.f,tri=2.f*std::fabs(2.f*(phase-std::floor(phase+0.5f)))-1.f;
  const float edge=H*kCut+tri*H*0.022f;
  const bool in=top?float(y)>=edge:float(y)<edge;
  uint8_t *c=px+(y*W+x)*4;c[0]=c[1]=c[2]=255;c[3]=in?255:0;
 }
 void *set_args[]={pixels};invoke(overload_n("UnityEngine","Texture2D","SetPixels32",{"UnityEngine.Color32[]"}),texture,set_args);
 if(void *wrap=optional_method(texture,"set_wrapMode",1)){int clamp=1;void *a[]={&clamp};invoke(wrap,texture,a);}
 if(void *apply=optional_method(texture,"Apply",0))invoke(apply,texture);
 else{bool mip=false,no_read=false;void *a[]={&mip,&no_read};call(texture,"Apply",2,a);}
 int keep=32;void *keep_args[]={&keep};call(texture,"set_hideFlags",1,keep_args);
 float rect[4]={0,0,float(W),float(H)},pivot[2]={0.5f,0.5f};void *create_args[]={texture,rect,pivot};
 void *sprite=invoke(overload_n("UnityEngine","Sprite","Create",{"UnityEngine.Texture2D","UnityEngine.Rect","UnityEngine.Vector2"}),nullptr,create_args);
 require(sprite,"mask sprite");call(sprite,"set_hideFlags",1,keep_args);
 return sprite;
}
bool masks_ready(){
 if(masks_failed)return false;
 if(target(mask_top)&&target(mask_bottom))return true;
 try{free_handle(mask_top);free_handle(mask_bottom);mask_top=strong(make_mask(true));mask_bottom=strong(make_mask(false));return true;}
 catch(const Failure &f){masks_failed=true;status("warning",std::string("Cracked egg masks unavailable: ")+f.where);return false;}
}

// A new UI object under parent with the given component types (RectTransform first).
void *new_object(const char *name,void *parent,std::initializer_list<const char*> components){
 void *types=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("System","Type"),components.size());require(types,"art types");
 int i=0;
 for(const char *c:components){
  const char *dot=std::strrchr(c,'.');std::string ns(c,size_t(dot-c));
  void **slot=reinterpret_cast<void**>(static_cast<char*>(types)+32+i++*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types,slot,class_type(ns.c_str(),dot+1));
 }
 void *go=fn<void*(*)(void*)>(boot.runtime.object_new)(class_of("UnityEngine","GameObject"));require(go,"art object");
 void *ctor_args[]={managed_string(name),types};invoke(new_game_object,go,ctor_args);
 bool keep_world=false;void *parent_args[]={parent,&keep_world};invoke(set_parent,call(go,"get_transform"),parent_args);
 return go;
}
void *component(void *go,const char *ns,const char *name){void *args[]={class_type(ns,name)};void *c=invoke(get_component,call(go,"get_transform"),args);require(c,name);return c;}
void stretch(void *t){
 set_vector(t,"set_anchorMin",0,0);set_vector(t,"set_anchorMax",1,1);set_vector(t,"set_pivot",0.5f,0.5f);
 set_vector(t,"set_sizeDelta",0,0);set_vector(t,"set_anchoredPosition",0,0);
 float one[3]={1,1,1};void *a[]={one};call(t,"set_localScale",1,a);
}
void no_taps(void *graphic){bool no=false;void *a[]={&no};call(graphic,"set_raycastTarget",1,a);}
void set_sprite(void *image,void *sprite){void *a[]={sprite};call(image,"set_sprite",1,a);}
// One shell half: a Mask (zigzag sprite) holding a copy of the egg sprite.
void new_half(void *root,const char *name,void *mask_sprite,void *egg_image,void *egg_sprite){
 void *half=new_object(name,root,{"UnityEngine.RectTransform","UnityEngine.UI.Image","UnityEngine.UI.Mask"});
 void *mask_image=component(half,"UnityEngine.UI","Image");set_sprite(mask_image,mask_sprite);no_taps(mask_image);
 void *mask=component(half,"UnityEngine.UI","Mask");bool no=false;void *a[]={&no};call(mask,"set_showMaskGraphic",1,a);
 void *shell=new_object("Shell",call(half,"get_transform"),{"UnityEngine.RectTransform","UnityEngine.UI.Image"});
 stretch(call(shell,"get_transform"));
 void *shell_image=component(shell,"UnityEngine.UI","Image");set_sprite(shell_image,egg_sprite);no_taps(shell_image);
 (void)egg_image;
}
// Places a piece by its center (relative to the egg image's center), size, tilt and scale.
void put_piece(void *t,float x,float y,float w,float h,float tilt,float scale){
 set_vector(t,"set_anchorMin",0.5f,0.5f);set_vector(t,"set_anchorMax",0.5f,0.5f);set_vector(t,"set_pivot",0.5f,0.5f);
 set_vector(t,"set_sizeDelta",w,h);set_vector(t,"set_anchoredPosition",x,y);
 float angles[3]={0,0,tilt};void *a[]={angles};call(t,"set_localEulerAngles",1,a);
 float s3[3]={scale,scale,1};void *b[]={s3};call(t,"set_localScale",1,b);
}
void *find_in(void *transform,const char *name){void *args[]={managed_string(name)};return invoke(find_child,transform,args);}
void *child_image(void *transform,const char *path){void *t=find_in(transform,path);require(t,path);return component(call(t,"get_gameObject"),"UnityEngine.UI","Image");}
struct Rect2 {float x,y,w,h;};
// Builds or refreshes the art; places the pieces from the egg image's current size.
void show_art(void *egg_image,void *egg_sprite,void *pokemon_sprite){
 void *parent=call(egg_image,"get_transform");
 void *art=find_in(parent,kArtName);
 if(!art){
  void *root=new_object(kArtName,parent,{"UnityEngine.RectTransform"});art=call(root,"get_transform");stretch(art);
  new_half(art,"Top",target(mask_top),egg_image,egg_sprite);
  void *pokemon=new_object("Pokemon",art,{"UnityEngine.RectTransform","UnityEngine.UI.Image"});
  void *image=component(pokemon,"UnityEngine.UI","Image");no_taps(image);bool yes=true;void *a[]={&yes};call(image,"set_preserveAspect",1,a);
  new_half(art,"Bottom",target(mask_bottom),egg_image,egg_sprite);
 }
 // The egg as drawn: the sprite fitted into the image (preserveAspect) or stretched over it.
 const Rect2 r=unbox<Rect2>(call(parent,"get_rect"));
 float ew=r.w>1?r.w:100,eh=r.h>1?r.h:120;
 if(unbox<bool>(call(egg_image,"get_preserveAspect"))){
  const Rect2 sr=unbox<Rect2>(call(egg_sprite,"get_rect"));
  if(sr.w>0&&sr.h>0){const float aspect=sr.w/sr.h;if(ew/eh>aspect)ew=eh*aspect;else eh=ew/aspect;}
 }
 // Bottom shell where the egg was; the lid resting tilted against its right side; the Pokemon, about
 // as wide as the egg, standing in the bottom shell and kept below the label at the top of the cell.
 // Everything sits a little lower than the egg did (into the gap above the progress bar) to leave the
 // Pokemon room under the label.
 const float drop=eh*0.09f,cut=(kCut-0.5f)*eh-drop;
 void *bottom=find_in(art,"Bottom");require(bottom,"bottom half");put_piece(bottom,0,-drop,ew,eh,0,1);
 void *top=find_in(art,"Top");require(top,"top half");put_piece(top,ew*0.46f,-eh*0.18f,ew,eh,-40,0.55f);
 void *pokemon=find_in(art,"Pokemon");require(pokemon,"pokemon");
 // The game's Pokemon icons are bottom-aligned in a square sprite (the Pokemon stands about 5% above
 // its bottom and fills roughly 55-65% of it; measured on MuMu). The sprite is placed so the
 // Pokemon's feet are just inside the bottom shell and its head stays below the label.
 const float size=ew*0.92f,feet=cut-ew*0.06f;
 put_piece(pokemon,-ew*0.05f,feet-size*0.05f+size*0.5f,size,size,0,1);
 void *pokemon_image=component(call(pokemon,"get_gameObject"),"UnityEngine.UI","Image");
 if(call(pokemon_image,"get_sprite")!=pokemon_sprite)set_sprite(pokemon_image,pokemon_sprite);
 for(const char *path:{"Top/Shell","Bottom/Shell"}){void *shell=child_image(art,path);if(call(shell,"get_sprite")!=egg_sprite)set_sprite(shell,egg_sprite);}
 bool on=true;void *oa[]={&on};call(call(art,"get_gameObject"),"SetActive",1,oa);
 bool off=false;void *fa[]={&off};call(egg_image,"set_enabled",1,fa);
}
void hide_art(void *view){
 for(const char *name:{"iconImage","incubatorEggImage"}){
  void *image=reference_field(view,name);if(!image)continue;
  if(void *art=find_in(call(image,"get_transform"),kArtName)){
   bool off=false;void *a[]={&off};call(call(art,"get_gameObject"),"SetActive",1,a);
   bool on=true;void *b[]={&on};call(image,"set_enabled",1,b);
  }
 }
}
// The game's Pokemon icon request; checked by name and parameter types (species, display, bool, fallback).
void *request_method=nullptr;uintptr_t asset_manager=0;
void *request_icon(int species,void *display){
 void *manager=target(asset_manager);
 if(!manager){free_handle(asset_manager);manager=service("Niantic.Holoholo.AssetBundles","IPokemonAssetManager");require(manager,"Pokemon asset manager");asset_manager=weak(manager);request_method=nullptr;}
 if(!request_method){
  void *m=method(manager,"RequestSprite",4);
  auto param=[&](unsigned i){return typename_of(fn<const void*(*)(void*,unsigned)>(exp("method_get_param"))(m,i));};
  require(param(0)=="System.Int32"&&param(1)=="Holoholo.Rpc.PokemonDisplayProto"&&param(2)=="System.Boolean","RequestSprite parameters");
  request_method=m;
 }
 bool flag=false;void *args[]={&species,display,&flag,nullptr};
 return invoke(request_method,manager,args);
}
// The loaded icon, nullptr while loading; throws when the request failed.
void *loaded_icon(void *request){
 void *promise=reference_field(request,"_assetPromise");require(promise,"icon promise");
 require(!field<bool>(promise,"errorCalled","System.Boolean"),"icon load failed");
 if(!field<bool>(promise,"completeCalled","System.Boolean"))return nullptr;
 return reference_field(promise,"completedValue");
}

void render(void *view,void *egg,void *adapter,Tracked *t){
 if(!enabled.load(std::memory_order_acquire)||!egg){hide(view);hide_art(view);if(t&&t->state>0)t->state=0;return;}
 const Prediction p=predict_egg(egg,adapter);
 log_prediction(p);
 if(p.result.status==UNAVAILABLE){hide(view);hide_art(view);if(t)t->state=0;return;}
 Label l=find_label(view,true);
 bool on=true;void *active[]={&on};call(l.panel,"SetActive",1,active);
 void *args[]={managed_string(label_text(p))};call(l.text,"set_text",1,args);
 place(view,l,p.result.status==SPECIES_AND_IVS?2:1);
 if(t){
  if(t->species!=p.result.species||!target(t->display)){drop_request(*t);free_handle(t->display);t->display=weak(p.display);t->species=p.result.species;if(t->state<0)t->state=0;}
  if(t->incubated!=p.incubated){t->incubated=p.incubated;hide_art(view);}
  if(t->state>=0)t->state=1;
 }
}

// Cells built while the hook was installed, so a setting change reaches cells that are still open.
// Weak handles: a closed list is collected normally; a destroyed cell fails its next call and is dropped.
std::deque<Tracked> tracked;
constexpr size_t kTracked=96;
Tracked *track(void *view,void *egg,void *adapter){
 for(Tracked &t:tracked)if(target(t.view)==view){void *e=target(t.egg);if(e!=egg){free_handle(t.egg);t.egg=weak(egg);}return &t;}
 if(tracked.size()>=kTracked){release(tracked.front());tracked.pop_front();}
 tracked.push_back(Tracked{});Tracked &t=tracked.back();t.view=weak(view);t.egg=weak(egg);t.adapter=weak(adapter);
 return &t;
}
void refresh_tracked(){
 for(auto it=tracked.begin();it!=tracked.end();){
  void *view=target(it->view);bool keep=view!=nullptr;
  if(keep){try{render(view,target(it->egg),target(it->adapter),&*it);}catch(...){keep=false;}}
  if(keep)++it;else{release(*it);it=tracked.erase(it);}
 }
}
// Every 150 ms while on: request icons, wait for them and the egg sprite, then show or refresh the art
// (the game can re-enable its egg image or swap its sprite). A cell whose art cannot be made keeps the
// stock egg and its label; a destroyed cell is dropped.
uint64_t next_art=0;std::string art_note;
void art_pass(){
 const uint64_t now=clock_ms();if(now<next_art)return;next_art=now+150;
 bool any=false;for(const Tracked &t:tracked)if(t.state==1){any=true;break;}
 if(!any||!masks_ready())return;
 for(auto it=tracked.begin();it!=tracked.end();){
  Tracked &t=*it;void *view=target(t.view);
  if(!view){release(t);it=tracked.erase(it);continue;}
  if(t.state!=1){++it;continue;}
  bool gone=false;
  try{call(view,"get_gameObject");}catch(const Failure&){gone=true;}  // throws once the cell is destroyed
  if(gone){release(t);it=tracked.erase(it);continue;}
  try{
   if(!t.request){void *display=target(t.display);require(display,"hatch display");t.request=strong(request_icon(t.species,display));require(t.request,"icon request");}
   if(void *icon=loaded_icon(target(t.request))){
    void *egg_image=reference_field(view,t.incubated?"incubatorEggImage":"iconImage");require(egg_image,"egg image");
    if(void *egg_sprite=call(egg_image,"get_sprite"))show_art(egg_image,egg_sprite,icon);
   }
  }catch(const Failure &f){
   t.state=-1;try{hide_art(view);}catch(...){}
   if(art_note!=f.where){art_note=f.where;status("warning",std::string("Cracked egg not shown: ")+f.where);}
  }
  ++it;
 }
}

void *hook_create_view(void *self,int32_t index,void *egg,const void *info){
 void *view=original.load(std::memory_order_acquire)(self,index,egg,info);
 if(!view||faulted.load(std::memory_order_acquire))return view;
 // A new cell has no label yet, so while off it is only tracked.
 try{Tracked *t=track(view,egg,self);if(enabled.load(std::memory_order_acquire))render(view,egg,self,t);render_failures=0;}
 catch(const Failure &f){if(++render_failures>=3){faulted.store(true,std::memory_order_release);status("error",std::string("Egg Preview stopped: ")+f.where);}}
 catch(...){if(++render_failures>=3){faulted.store(true,std::memory_order_release);status("error","Egg Preview stopped: native failure");}}
 return view;
}

void install(){
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api&&api->resolve_class&&api->validate_method,"metadata API");
 require(boot.module_base,"il2cpp module");
 void *adapter=class_of("Niantic.Holoholo.Inventory","EggListAdapter");
 static const uint8_t prologue[]=PGR_GAME_EGG_PREVIEW_CPP_CREATE_VIEW_FINGERPRINT;
 static_assert(sizeof(prologue)==24,"24-byte prologue");
 PgrMetaMethodQuery q{};q.version=1;q.size=sizeof(q);q.owner=adapter;q.name="CreateView";
 q.return_type="Niantic.Holoholo.Inventory.EggListItemView";q.return_match=PGR_MD_MATCH_EXACT;q.param_count=2;
 q.expected_code=static_cast<const char*>(boot.module_base)+PGR_GAME_EGG_PREVIEW_CPP_CREATE_VIEW_RVA;q.prologue=prologue;q.prologue_len=sizeof(prologue);
 PgrMetaMethodResult r{};const int rc=api->validate_method(&q,&r);
 static std::string why;why="CreateView signature (code "+std::to_string(rc)+")";
 require(rc==0&&r.code,why.c_str());
 const void *p0=fn<const void*(*)(const void*,unsigned)>(exp("method_get_param"))(r.method,0);
 const void *p1=fn<const void*(*)(const void*,unsigned)>(exp("method_get_param"))(r.method,1);
 require(p0&&p1&&typename_of(p0)=="System.Int32"&&typename_of(p1)=="Holoholo.Rpc.PokemonProto"&&register_kind(p0,0x08)&&register_kind(p1,0x12),"CreateView parameters");
 instantiate=overload("UnityEngine","Object","Instantiate","UnityEngine.Object","UnityEngine.Transform");
 get_component=overload("UnityEngine","Component","GetComponent","System.Type");
 new_game_object=overload("UnityEngine","GameObject",".ctor","System.String","System.Type[]");
 set_parent=overload("UnityEngine","Transform","SetParent","UnityEngine.Transform","System.Boolean");
 find_child=overload("UnityEngine","Transform","Find","System.String");
 require(boot.runtime.gchandle_new_weakref&&boot.runtime.gchandle_get_target&&boot.runtime.gchandle_free,"weak handles");
 void *orig=nullptr;const int hr=pgrazor_hook(const_cast<void*>(r.code),reinterpret_cast<void*>(hook_create_view),&orig);
 if(orig)original.store(reinterpret_cast<Create>(orig),std::memory_order_release);
 require(hr==0&&orig,"CreateView hook");
 installed.store(true,std::memory_order_release);status("ready","Egg Preview ready");
}
}  // namespace

void pgr_egg_preview_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;owner=tid;md=metadata;
 const bool on=configured();enabled.store(on,std::memory_order_release);
 if(faulted.load(std::memory_order_acquire))return;
 // Installed as soon as the runtime is ready, even while off, so cells the game builds before the
 // setting is turned on (the egg page can be built early) are tracked and can be labelled later.
 if(!installed.load(std::memory_order_acquire)){
  try{
   if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
   install();
  }catch(const Failure &f){faulted.store(true,std::memory_order_release);status("error",std::string("Egg Preview unavailable: ")+f.where);return;}
  catch(...){faulted.store(true,std::memory_order_release);status("error","Egg Preview unavailable: native failure");return;}
 }
 if(!installed.load(std::memory_order_acquire))return;
 bool refresh=on!=shown_enabled;
 if(on&&clock_ms()>=next_level_read){
  next_level_read=clock_ms()+10000;std::string note;int level=-1;
  try{level=read_level(note);}catch(const Failure &f){note=f.where;}catch(...){note="native failure";}
  if(level!=cached_level){
   cached_level=level;refresh=true;logged.clear();
   status("level",level>0?"Trainer level "+std::to_string(level)+" ("+note+")":"Trainer level unknown: "+note);
  }
 }
 if(refresh){
  shown_enabled=on;logged.clear();
  try{refresh_tracked();}catch(...){}
 }
 if(on)try{art_pass();}catch(...){}
}
void pgr_egg_preview_stop(uint64_t tid){
 if(owner&&tid!=owner)return;
 enabled.store(false,std::memory_order_release);
 if(ready)for(Tracked &t:tracked)release(t);
 tracked.clear();
}
