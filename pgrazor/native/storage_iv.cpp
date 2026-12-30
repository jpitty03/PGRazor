#include "storage_iv.h"
#include "scene_cache.h"
#include "game_bindings.h"
#include "hook_engine.h"
#include "iv_percent.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "shared_metadata.h"
#include "pvp_keep.h"
#include "storage_background.h"
#include <algorithm>
#include <atomic>
#include <initializer_list>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <dlfcn.h>
#include <string>
#include <time.h>
#include <unistd.h>
#include <vector>
// Pokemon storage list IVs. PokemonInventoryCellView.Initialize fills one storage cell each time it
// shows a Pokemon (cells are reused while scrolling). After the game's own Initialize, a copy of the
// cell's CP label, on a soft off-white panel named PGRazorIv, is placed just under it and shows the
// Pokemon's level and IVs, and the CP header is drawn in front of the Pokemon image. Turning the setting off
// hides the panel; the game's own label text is never changed. Cells already on screen are drawn again when
// the mode changes (the setting, or "Hide overlay"), because the game does not initialize them again. The hook is installed once the runtime
// is ready, whether or not the setting is on, and stays for the process, like every other code hook:
// it also drives storage_background.cpp (location backgrounds behind the Pokemon), which is shown only
// while this overlay is on. Its entry points are weak so fixtures that do not link it still build.
void pgr_storage_background_cell(void *cell,void *pokemon) __attribute__((weak));
void pgr_storage_background_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata) __attribute__((weak));
void pgr_storage_background_allow(bool on) __attribute__((weak));
namespace {
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(void *p){require(p,"missing runtime export");return reinterpret_cast<F>(p);}
PgrBootBinding boot{};uint64_t owner=0;bool ready=false,busy=false;
std::atomic<int> mode{0};
std::atomic<bool> installed{false},faulted{false};  // faulted: the IV label stopped
bool install_failed=false;
bool pokemon_arg=false;  // Initialize(Initializer) confirmed; the Pokemon is Initializer.PokemonProto
using Init=void(*)(void*,void*,const void*);
std::atomic<Init> original{nullptr};
void *instantiate=nullptr,*get_component=nullptr,*find_child=nullptr,*new_game_object=nullptr,*set_parent=nullptr;  // exact non-generic overloads
void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
void *klass(void *o){require(o,"null object");return fn<void*(*)(void*)>(boot.runtime.object_get_class)(o);}
std::string typename_of(const void *type){char *p=fn<char*(*)(const void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
void *field_info(void *o,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);return f;}
template<class T>T field(void *o,const char *name,const char *type){
 void *f=field_info(o,name);require(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))==type,name);
 T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
// An object reference field of any class type (the CP label is a UI text component).
void *reference_field(void *o,const char *name){
 void *f=field_info(o,name);require(fn<int(*)(const void*)>(exp("type_get_type"))(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))==0x12,name);
 void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
void *method(void *o,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(klass(o),name,count);require(m,name);return m;}
void *optional_method(void *o,const char *name,int count){return fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(klass(o),name,count);}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(o,name,n),o,args);}
template<class T>T unbox(void *o){require(o,"boxed value");T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");std::memcpy(&v,p,sizeof(v));return v;}
void *managed_string(const std::string &s){void *v=fn<void*(*)(const char*)>(boot.runtime.string_new)(s.c_str());require(v,"string");return v;}
std::string class_name(void *o){return fn<const char*(*)(void*)>(exp("class_get_name"))(klass(o));}
const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}
void event(const std::string &json){auto tr=transport();if(!tr)return;PgrRuntimeTransportString strings[]={{"storage-iv",10},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,strings,2);}
void status(const char *phase,const std::string &message){event(std::string("{\"phase\":\"")+phase+"\",\"message\":\""+message+"\"}");}

// The storage mode of "S2|<storage>|<encounter>|<details>" from the current snapshot (0 off,
// 1 level and attack/defense/stamina, 2 level and percent, 3 all three, 4 all three and a second row
// with the PvP crest and rank); kModeUnknown without a fresh, valid snapshot.
constexpr int kModeUnknown=-1;
int configured_mode(){
 auto tr=transport();char s[16];uint32_t n=0;PgrRuntimeTransportSample a{};
 if(!tr||tr->sample(&a)||!a.snapshot_fresh||a.fault)return kModeUnknown;
 if(tr->get_string(14,s,sizeof(s),&n)||n!=8||std::memcmp(s,"S2|",3)!=0||s[3]<'0'||s[3]>'4')return kModeUnknown;
 return s[3]-'0';
}

// Arguments that travel in general registers: references, enums and integers up to 8 bytes. The
// replacement forwards x1..x4 unchanged, so floating point or struct arguments are refused.
bool register_sized(const void *type){
 const int kind=fn<int(*)(const void*)>(exp("type_get_type"))(type);
 if(fn<bool(*)(const void*)>(exp("type_is_byref"))(type))return true;
 if((kind>=0x02&&kind<=0x0b)||kind==0x0e||kind==0x12||kind==0x14||kind==0x18||kind==0x19||kind==0x1c||kind==0x1d)return true;
 void *k=fn<void*(*)(const void*)>(boot.meta.class_from_type)(type);if(!k)return false;
 if(kind==0x11)return fn<bool(*)(void*)>(exp("class_is_enum"))(k);
 if(kind==0x15)return !fn<bool(*)(void*)>(exp("class_is_valuetype"))(k);
 return false;
}
void *class_of(const char *ns,const char *name){
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api,"metadata API");
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space=ns;q.name=name;q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult r{};require(api->resolve_class(&q,&r)==0,name);return const_cast<void*>(r.klass);
}
// The non-generic overload of ns.owner.name whose parameters are exactly p0[, p1].
void *overload(const char *ns,const char *owner,const char *name,const char *p0,const char *p1=nullptr){
 void *k=class_of(ns,owner);const unsigned count=p1?2:1;void *iter=nullptr;
 while(void *m=fn<void*(*)(const void*,void**)>(exp("class_get_methods"))(k,&iter)){
  if(std::strcmp(fn<const char*(*)(void*)>(exp("method_get_name"))(m),name)!=0)continue;
  if(fn<bool(*)(void*)>(boot.meta.method_is_generic)(m)||fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=count)continue;
  auto param=[&](unsigned i){return typename_of(fn<const void*(*)(void*,unsigned)>(exp("method_get_param"))(m,i));};
  if(param(0)==p0&&(!p1||param(1)==p1))return m;
 }
 require(false,name);return nullptr;
}
void *type_object(void *o){return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(klass(o)));}

// Levels. The cells show no level, so it comes from the Pokemon's CP multiplier and the game
// master's multiplier per whole level (GameMasterDataExt_PlayerLevelSettings.CpMultiplierAtLevel),
// read once on the owner thread when the game master is ready. A half level's multiplier is the
// quadratic mean of its neighbors, with the same tolerance as the encounter overlay. Without the
// table the line simply has no level; a failure here never stops the IVs.
std::vector<float> cpm;  // cpm[i] = multiplier at level i+1, strictly increasing
const PgrSharedMetadataOutput *md=nullptr;
uint64_t next_table_try=0;int table_tries=0;
constexpr int kLevelUnknown=-1,kTableTries=60;
uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
struct Root {
 uintptr_t h=0;
 Root()=default;explicit Root(void *v){if(v){h=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(v,0);require(h,"GC root");}}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;
 ~Root(){if(h)fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);}
 void *get()const{return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
};
void *handle(unsigned id){require(md,"metadata");void *p=const_cast<void*>(md->opt_handles[id]);require(p,"game services");return p;}
void *class_type_object(void *k){return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k));}
// IGameMasterData from the game's service container, as ar_values.cpp resolves it.
void *game_master(){
 using namespace pgr_shared_meta;
 Root map(pgr_scene_map(handle(H_IL_MAP),handle(H_IL_FIND_M)));if(!map.get())return nullptr;
 Root container(invoke(handle(H_IL_CONTAINER_M),map.get()));if(!container.get())return nullptr;
 Root target(class_type_object(class_of("","IGameMasterData")));void *resolve_args[]={target.get()};
 return invoke(handle(H_IL_RESOLVE_M),container.get(),resolve_args);
}
// True once the table is read; false to try again later.
bool load_levels(){
 Root gm(game_master());if(!gm.get())return false;
 if(!unbox<bool>(call(gm.get(),"get_IsReady")))return false;
 void *levels=class_of("Niantic.Holoholo","GameMasterDataExt_PlayerLevelSettings");
 void *at=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(levels,"CpMultiplierAtLevel",2);require(at,"CpMultiplierAtLevel");
 std::vector<float> table;
 for(int level=1;level<=100;level++){
  void *args[]={gm.get(),&level};void *ex=nullptr;
  void *boxed=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(at,nullptr,args,&ex);
  if(ex||!boxed)break;  // past the last level
  const float v=unbox<float>(boxed);
  if(!std::isfinite(v)||v<=0||(!table.empty()&&v<=table.back()))break;
  table.push_back(v);
 }
 require(table.size()>=40,"level table");
 cpm.swap(table);return true;
}
int level_half(float multiplier){
 if(cpm.empty()||!std::isfinite(multiplier)||multiplier<=0)return kLevelUnknown;
 const double m=multiplier;
 for(size_t i=0;i<cpm.size();i++){
  if(std::fabs(cpm[i]-m)<0.00002)return int(i+1)*2;
  if(i+1<cpm.size()&&std::fabs(std::sqrt((double(cpm[i])*cpm[i]+double(cpm[i+1])*cpm[i+1])/2.0)-m)<0.00002)return int(i+1)*2+1;
 }
 return kLevelUnknown;
}
void tick_levels(){
 if(!cpm.empty()||table_tries>=kTableTries)return;
 const uint64_t now=clock_ms();if(now<next_table_try)return;next_table_try=now+5000;
 std::string why="game master not ready";
 try{if(load_levels()){status("levels",std::to_string(cpm.size())+" levels");return;}}
 catch(const Failure &f){why=f.where;}
 catch(...){why="native failure";}
 if(++table_tries>=kTableTries)status("levels","No storage list levels: "+why);
}

// The encounter overlay's IV tiers (iv_display.cpp iv_color): 100% red, 90%+ a purple and 80%+ a
// green that brighten toward the next tier, below that the label's own color. The shades here are
// darker than the overlay's, which is drawn on a dark plate; storage cells are white.
std::string tier_color(int sum){
 const double percent=sum/45.0*100.0;
 auto shade=[](const int a[3],const int b[3],double t){
  char out[8];int c[3];for(int i=0;i<3;i++)c[i]=int(a[i]+(b[i]-a[i])*t+0.5);
  std::snprintf(out,sizeof(out),"#%02x%02x%02x",c[0]&0xff,c[1]&0xff,c[2]&0xff);return std::string(out);};
 static const int g90a[3]={125,70,215},g90b[3]={160,95,245},g80a[3]={35,140,75},g80b[3]={55,175,95};
 if(sum==45)return "#e53935";
 if(percent>=90.0)return shade(g90a,g90b,(percent-90.0)/10.0);
 if(percent>=80.0)return shade(g80a,g80b,(percent-80.0)/10.0);
 return "";
}
// "Lv 25 · 91% · 15/14/12" for mode 3, without the percent for 1 and without the stats for 2. The
// percent (or the stats, when they stand alone) takes the tier color. No level when it is unknown.
std::string label(int atk,int def,int sta,int m,int half){
 const std::string stats=std::to_string(atk)+"/"+std::to_string(def)+"/"+std::to_string(sta);
 const std::string pct=std::to_string(pgr_iv_percent_shown(atk+def+sta))+"%";
 const std::string color=tier_color(atk+def+sta);
 auto paint=[&](const std::string &s){return color.empty()?s:"<color="+color+">"+s+"</color>";};
 const std::string lv=half>0?"Lv "+std::to_string(half/2)+(half%2?".5":"")+" · ":"";
 return lv+(m==1?paint(stats):m==2?paint(pct):paint(pct)+" · "+stats);
}
void *layout_element_type(){
 return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(class_of("UnityEngine.UI","LayoutElement")));
}
void *class_type(const char *ns,const char *name){
 return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(class_of(ns,name)));
}
void set_vector(void *o,const char *setter,float x,float y){float v[2]={x,y};void *a[]={v};call(o,setter,1,a);}
// A cell's IV label: the PGRazorIv panel (a soft off-white backing, in the CP header's layout) and
// the copy of the CP label inside it that shows the text. In mode 4 the panel also holds a second
// row: the league crest (an Image) and the rank (another text copy).
struct Label {void *panel=nullptr,*text=nullptr,*rank[3]={},*icon[3]={};};
const char *const kRankNames[]={"PGRazorPvpRank0","PGRazorPvpRank1","PGRazorPvpRank2"};
const char *const kIconNames[]={"PGRazorPvpIcon0","PGRazorPvpIcon1","PGRazorPvpIcon2"};
const char *const kLeagueColor[]={"#2a63c4","#a87405","#6a3fb5"};
// A new UI GameObject with a RectTransform, an Image and a LayoutElement, under parent.
void *new_panel(void *parent){
 void *types=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("System","Type"),3);require(types,"IV panel types");
 void *components[]={class_type("UnityEngine","RectTransform"),class_type("UnityEngine.UI","Image"),layout_element_type()};
 for(int i=0;i<3;i++){void **slot=reinterpret_cast<void**>(static_cast<char*>(types)+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types,slot,components[i]);}
 void *panel=fn<void*(*)(void*)>(boot.runtime.object_new)(class_of("UnityEngine","GameObject"));require(panel,"IV panel");
 void *ctor_args[]={managed_string("PGRazorIv"),types};invoke(new_game_object,panel,ctor_args);
 bool keep_world=false;void *parent_args[]={parent,&keep_world};invoke(set_parent,call(panel,"get_transform"),parent_args);
 return panel;
}
// The PGRazorIv label of a cell: found under the CP label's parent, or built from the CP label.
Label iv_label(void *cp_text,bool create){
 void *cp_transform=call(cp_text,"get_transform");void *parent=call(cp_transform,"get_parent");require(parent,"CP label parent");
 Label out;
 void *find_args[]={managed_string("PGRazorIv")};
 if(void *found=invoke(find_child,parent,find_args)){
  require(unbox<int>(call(found,"get_childCount"))>=1,"IV label text");int first=0;void *index[]={&first};
  void *component_args[]={type_object(cp_text)};out.text=invoke(get_component,call(found,"GetChild",1,index),component_args);require(out.text,"IV label component");
  for(int i=0;i<3;i++){
   void *rank_args[]={managed_string(kRankNames[i])},*icon_args[]={managed_string(kIconNames[i])};
   if(void *rank=invoke(find_child,found,rank_args))out.rank[i]=invoke(get_component,rank,component_args);
   if(void *icon=invoke(find_child,found,icon_args)){void *image_type[]={class_type("UnityEngine.UI","Image")};out.icon[i]=invoke(get_component,icon,image_type);}
  }
  out.panel=call(found,"get_gameObject");return out;}
 if(!create)return out;
 out.panel=new_panel(parent);void *panel_transform=call(out.panel,"get_transform");
 void *image_type[]={class_type("UnityEngine.UI","Image")};void *image=invoke(get_component,panel_transform,image_type);require(image,"IV panel image");
 // Soft: the cells' own off-white, a little see-through so the Pokemon still shows behind it.
 float color[4]={247/255.f,254/255.f,244/255.f,0.85f};void *color_args[]={color};call(image,"set_color",1,color_args);
 bool hit=false;void *hit_args[]={&hit};call(image,"set_raycastTarget",1,hit_args);
 // Copying the text component copies its GameObject and returns the new component.
 void *copy_args[]={cp_text,panel_transform};void *text=invoke(instantiate,nullptr,copy_args);require(text&&klass(text)==klass(cp_text),"IV label copy");
 out.text=text;call(text,"set_raycastTarget",1,hit_args);
 void *copy_transform=call(text,"get_transform");
 set_vector(copy_transform,"set_anchorMin",0,0);set_vector(copy_transform,"set_anchorMax",1,1);
 set_vector(copy_transform,"set_pivot",0.5f,0.5f);set_vector(copy_transform,"set_sizeDelta",0,0);set_vector(copy_transform,"set_anchoredPosition",0,0);
 // The CP label's own children (its small "CP" prefix) are localized labels of their own: hide them.
 const int children=unbox<int>(call(copy_transform,"get_childCount"));require(children>=0&&children<=16,"IV label children");
 for(int i=0;i<children;i++){void *index[]={&i};void *child=call(copy_transform,"GetChild",1,index);
  bool off=false;void *active[]={&off};call(call(child,"get_gameObject"),"SetActive",1,active);}
 // One centered line, however long the text, with the percent colored by tier.
 if(void *m=optional_method(text,"set_supportRichText",1)){bool rich=true;void *a[]={&rich};invoke(m,text,a);}
 else if(void *m=optional_method(text,"set_richText",1)){bool rich=true;void *a[]={&rich};invoke(m,text,a);}
 if(void *m=optional_method(text,"set_horizontalOverflow",1)){int overflow=1;void *a[]={&overflow};invoke(m,text,a);}
 if(void *m=optional_method(text,"set_verticalOverflow",1)){int overflow=1;void *a[]={&overflow};invoke(m,text,a);}
 if(void *m=optional_method(text,"set_enableWordWrapping",1)){bool wrap=false;void *a[]={&wrap};invoke(m,text,a);}
 if(class_name(text)=="Text"){int middle_center=4;void *a[]={&middle_center};call(text,"set_alignment",1,a);}
 else if(void *m=optional_method(text,"set_alignment",1)){int center=0x202;void *a[]={&center};invoke(m,text,a);}
 return out;
}
// A smaller font than the CP label (smallest for the longest format), shrunk further when the line
// would be wider than the cell. The panel hugs the text: one line tall, so the Pokemon image stays
// close below, and a little wider.
void put(void *component,float x,float y,float w,float h){
 void *t=call(component,"get_transform");
 set_vector(t,"set_anchorMin",0.5f,0.5f);set_vector(t,"set_anchorMax",0.5f,0.5f);set_vector(t,"set_pivot",0.5f,0.5f);
 set_vector(t,"set_sizeDelta",w,h);set_vector(t,"set_anchoredPosition",x,y);
 float one[3]={1,1,1};void *scale_args[]={one};call(t,"set_localScale",1,scale_args);
}
void set_active(void *component,bool on){if(component){void *a[]={&on};call(call(component,"get_gameObject"),"SetActive",1,a);}}
// Adds one league's second-row pieces to a panel that lacks them; false without a crest sprite.
bool add_pvp_pieces(Label &l,int league){
 void *panel_transform=call(l.panel,"get_transform");bool hit=false;void *hit_args[]={&hit};
 if(!l.rank[league]){
  void *copy_args[]={l.text,panel_transform};void *rank=invoke(instantiate,nullptr,copy_args);require(rank&&klass(rank)==klass(l.text),"PvP rank copy");
  void *name[]={managed_string(kRankNames[league])};call(call(rank,"get_gameObject"),"set_name",1,name);call(rank,"set_raycastTarget",1,hit_args);l.rank[league]=rank;
 }
 // Asked on every show: the crest is made again if Unity unloaded it, and a cell's Image holding the
 // destroyed one (a plain white box, invisible on the panel) gets the new one.
 void *crest=pgr_pvp_crest?pgr_pvp_crest(league):nullptr;if(!crest)return false;
 if(!l.icon[league]){
  void *types=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("System","Type"),2);require(types,"PvP icon types");
  void *components[]={class_type("UnityEngine","RectTransform"),class_type("UnityEngine.UI","Image")};
  for(int i=0;i<2;i++){void **slot=reinterpret_cast<void**>(static_cast<char*>(types)+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types,slot,components[i]);}
  void *icon=fn<void*(*)(void*)>(boot.runtime.object_new)(class_of("UnityEngine","GameObject"));require(icon,"PvP icon");
  void *ctor_args[]={managed_string(kIconNames[league]),types};invoke(new_game_object,icon,ctor_args);
  bool keep_world=false;void *parent_args[]={panel_transform,&keep_world};invoke(set_parent,call(icon,"get_transform"),parent_args);
  void *image_type[]={class_type("UnityEngine.UI","Image")};l.icon[league]=invoke(get_component,call(icon,"get_transform"),image_type);require(l.icon[league],"PvP icon image");
  call(l.icon[league],"set_raycastTarget",1,hit_args);bool keep=true;void *aspect[]={&keep};call(l.icon[league],"set_preserveAspect",1,aspect);
 }
 if(call(l.icon[league],"get_sprite")!=crest){void *sprite_args[]={crest};call(l.icon[league],"set_sprite",1,sprite_args);}
 return true;
}
void size_label(void *cell,void *cp_text,const Label &l,int m,const bool shown[3]){
 const bool pvp=shown[0]||shown[1]||shown[2];
 const float scale=m>=3?0.42f:0.55f;void *size=call(cp_text,"get_fontSize");const std::string size_type=class_name(size);
 float font=0;
 auto set_font=[&](float f){
  if(size_type=="Int32"){int v=int(f);if(v<8)v=8;font=float(v);void *a[]={&v};call(l.text,"set_fontSize",1,a);for(int i=0;i<3;i++)if(shown[i])call(l.rank[i],"set_fontSize",1,a);}
  else if(size_type=="Single"){float v=f<8?8:f;font=v;void *a[]={&v};call(l.text,"set_fontSize",1,a);for(int i=0;i<3;i++)if(shown[i])call(l.rank[i],"set_fontSize",1,a);}};
 if(size_type=="Int32")set_font(unbox<int>(size)*scale);else if(size_type=="Single")set_font(unbox<float>(size)*scale);
 if(font<=0)return;
 struct Rect{float x,y,w,h;};
 const float cell_width=unbox<Rect>(call(call(cell,"get_transform"),"get_rect")).w;
 float text_width=unbox<float>(call(l.text,"get_preferredWidth"));
 if(cell_width>0&&text_width+font*0.8f>cell_width*0.96f&&font>8){
  set_font(font*(cell_width*0.96f)/(text_width+font*0.8f));text_width=unbox<float>(call(l.text,"get_preferredWidth"));}
 float line=font*1.25f,width=text_width+font*0.8f,height=line;
 void *text_transform=call(l.text,"get_transform");
 if(pvp){
  // Second row: [crest] [rank] per league, centered under the IVs.
  const float icon=font*1.2f,gap=font*0.2f,spacing=font*0.5f;
  float rank_w[3]={0,0,0},row_w=0;int count=0;
  for(int i=0;i<3;i++)if(shown[i]){rank_w[i]=unbox<float>(call(l.rank[i],"get_preferredWidth"));row_w+=(count?spacing:0.f)+icon+gap+rank_w[i];++count;}
  if(row_w+font*0.8f>width)width=row_w+font*0.8f;
  height=line*2;
  put(l.text,0,line*0.5f,text_width+2,line);
  float at=-row_w*0.5f;count=0;
  for(int i=0;i<3;i++)if(shown[i]){
   if(count++)at+=spacing;
   put(l.icon[i],at+icon*0.5f,-line*0.5f,icon,icon);at+=icon+gap;
   put(l.rank[i],at+rank_w[i]*0.5f,-line*0.5f,rank_w[i]+2,line);at+=rank_w[i];
  }
 }else{
  set_vector(text_transform,"set_anchorMin",0,0);set_vector(text_transform,"set_anchorMax",1,1);
  set_vector(text_transform,"set_pivot",0.5f,0.5f);set_vector(text_transform,"set_sizeDelta",0,0);set_vector(text_transform,"set_anchoredPosition",0,0);
 }
 line=height;
 set_vector(call(l.panel,"get_transform"),"set_sizeDelta",width,line);
 void *layout_type[]={layout_element_type()};void *layout=invoke(get_component,call(l.panel,"get_transform"),layout_type);require(layout,"IV label layout");
 void *line_args[]={&line},*width_args[]={&width};
 call(layout,"set_preferredHeight",1,line_args);call(layout,"set_minHeight",1,line_args);
 call(layout,"set_preferredWidth",1,width_args);call(layout,"set_minWidth",1,width_args);
}
// The cell draws its children in order, and its CP header (WidgetHeader) comes before the Pokemon
// image and the badges drawn over it (ModifiersAbove), so they cover the IV line. (The shiny
// sparkles are in ModifiersBelow, already under the header.) The cell root has no layout group, so moving the header after them changes only what is
// drawn on top. The header stays before the cell's tap target, which is drawn last.
void draw_over_icon(void *cell,void *cp_text){
 void *root=call(cell,"get_transform");void *header=call(call(cp_text,"get_transform"),"get_parent");
 if(!header||call(header,"get_parent")!=root)return;
 int to=-1;
 for(const char *name:{"PokemonIcon","ModifiersAbove"}){
  void *find_args[]={managed_string(name)};
  if(void *child=invoke(find_child,root,find_args)){const int i=unbox<int>(call(child,"GetSiblingIndex"));if(i>to)to=i;}
 }
 if(to>=0&&unbox<int>(call(header,"GetSiblingIndex"))<to){void *a[]={&to};call(header,"SetSiblingIndex",1,a);}
}
// The favourite star sits at the top of the Pokemon picture, where the IV line now is, so the line's
// backing covered it. While the line shows, a visible star's badge group is moved down to just under the line; it goes
// back when the line is off. The star's place is the same in every cell (one prefab), so the first one
// seen gives the place to go back to. The cell's field is found by name, since its name is not known
// from the game's metadata here. A failure leaves the star where the game put it and never stops the IVs.
struct V3f {float x,y,z;};
bool favorite_failed=false,favorite_origin_known=false;V3f favorite_origin{};
void *favorite_class=nullptr,*favorite_field=nullptr;
void *favorite_transform(void *cell){
 void *k=klass(cell);
 if(k!=favorite_class){
  favorite_class=k;favorite_field=nullptr;std::string seen;
  for(void *c=k;c&&!favorite_field;c=fn<void*(*)(void*)>(exp("class_get_parent"))(c)){
   void *iter=nullptr;
   while(void *f=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(c,&iter)){
    const char *name=fn<const char*(*)(void*)>(exp("field_get_name"))(f);
    if(!name||!std::strstr(name,"avorite"))continue;
    if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
    void *type=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);
    seen+=std::string(seen.empty()?"":", ")+name+":"+typename_of(type);
    if(!favorite_field&&fn<int(*)(const void*)>(exp("type_get_type"))(type)==0x12)favorite_field=f;
   }
  }
  status("favorite",seen.empty()?"no favorite field on the cell":seen);
 }
 if(!favorite_field)return nullptr;
 void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(cell,favorite_field,&v);
 if(!v)return nullptr;
 void *m=optional_method(v,"get_transform",0);return m?invoke(m,v):nullptr;
}
// A thin dark rim so the star stands out on a location background; off with the IV line, like the move.
// Its own failure (the game may not ship the Outline effect) only leaves the star without a rim.
bool favorite_rim_failed=false;
void favorite_rim(void *star,bool on){
 if(favorite_rim_failed)return;
 try{
  void *type[]={class_type("UnityEngine.UI","Outline")};
  void *rim=invoke(get_component,star,type);
  if(!rim){
   if(!on)return;
   rim=call(call(star,"get_gameObject"),"AddComponent",1,type);require(rim,"star rim");
   float color[4]={0,0,0,0.85f};void *color_args[]={color};call(rim,"set_effectColor",1,color_args);
   set_vector(rim,"set_effectDistance",1.2f,-1.2f);
  }
  void *enabled[]={&on};call(rim,"set_enabled",1,enabled);
 }catch(const Failure &f){favorite_rim_failed=true;status("warning",std::string("Favorite star rim skipped: ")+f.where);}
}
void place_favorite(void *cell,void *panel,bool below){
 if(favorite_failed)return;
 try{
  void *star=favorite_transform(cell);if(!star)return;
  favorite_rim(star,below&&panel);
  // The star is laid out by its group (ModifiersAbove/RightSide), which puts it back wherever it is
  // moved to, so the group is what moves; the cell places the group itself.
  void *moved=call(star,"get_parent");if(!moved)return;
  if(!favorite_origin_known){favorite_origin=unbox<V3f>(call(moved,"get_localPosition"));favorite_origin_known=true;}
  {V3f at=favorite_origin;void *a[]={&at};call(moved,"set_localPosition",1,a);}
  if(!below||!panel)return;
  if(!unbox<bool>(call(call(star,"get_gameObject"),"get_activeInHierarchy")))return;  // not a favourite
  void *strip=call(panel,"get_transform");
  if(!optional_method(star,"get_rect",0)||!optional_method(strip,"get_rect",0))return;
  // The strip was sized just now; its place in the header is final only after the header lays out.
  static void *rebuild=nullptr;
  if(!rebuild)rebuild=overload("UnityEngine.UI","LayoutRebuilder","ForceRebuildLayoutImmediate","UnityEngine.RectTransform");
  if(void *header=call(strip,"get_parent")){void *a[]={header};invoke(rebuild,nullptr,a);}
  struct R{float x,y,w,h;};
  const R pr=unbox<R>(call(strip,"get_rect")),sr=unbox<R>(call(star,"get_rect"));
  V3f strip_bottom{0,pr.y,0},star_top{0,sr.y+sr.h,0};void *pa[]={&strip_bottom},*sa[]={&star_top};
  const float bottom=unbox<V3f>(call(strip,"TransformPoint",1,pa)).y,top=unbox<V3f>(call(star,"TransformPoint",1,sa)).y;
  if(top>bottom){V3f at=unbox<V3f>(call(moved,"get_position"));at.y-=top-bottom;void *a[]={&at};call(moved,"set_position",1,a);}
  static int noted=0;
  if(noted<1){
   noted++;
   std::string path;int depth=0;
   for(void *t=star;t&&depth<6;t=call(t,"get_parent"),depth++){
    void *n=call(t,"get_name");std::string name;
    if(n){const int len=*reinterpret_cast<int32_t*>(static_cast<char*>(n)+16);const char16_t *c=reinterpret_cast<const char16_t*>(static_cast<char*>(n)+20);for(int i=0;i<len&&i<40;i++)name+=char(c[i]<128?c[i]:'?');}
    path=name+(path.empty()?"":"/")+path;
   }
   void *sa2[]={&star_top};const float after=unbox<V3f>(call(star,"TransformPoint",1,sa2)).y;
   const V3f scale=unbox<V3f>(call(star,"get_lossyScale"));
   status("favorite","path "+path+" star top "+std::to_string(top)+" -> "+std::to_string(after)+" strip bottom "+std::to_string(bottom)+
          " star h "+std::to_string(sr.h)+" strip h "+std::to_string(pr.h)+" scale "+std::to_string(scale.y)+" origin y "+std::to_string(favorite_origin.y));
  }
 }catch(const Failure &f){favorite_failed=true;status("warning",std::string("Favorite star left in place: ")+f.where);}
}
void render(void *cell,void *pokemon){
 const int m=mode.load(std::memory_order_acquire);
 void *cp_text=reference_field(cell,"cpText");require(cp_text,"CP label");
 Label l=iv_label(cp_text,m!=0&&pokemon);
 if(!l.panel)return;
 bool show=m!=0&&pokemon;void *active[]={&show};call(l.panel,"SetActive",1,active);
 if(!show){place_favorite(cell,nullptr,false);return;}
 // The game tints some cells' CP text red, and a label copied from one then stayed red for every Pokemon the
 // reused cell showed later: always the cells' ordinary ink.
 float ink[4]={68/255.f,105/255.f,108/255.f,1.f};void *ink_args[]={ink};call(l.text,"set_color",1,ink_args);
 const int atk=field<int>(pokemon,PGR_GAME_QUICKBALL_METADATA_H_INDIVIDUALATTACK__NAME,"System.Int32");
 const int def=field<int>(pokemon,PGR_GAME_QUICKBALL_METADATA_H_INDIVIDUALDEFENSE__NAME,"System.Int32");
 const int sta=field<int>(pokemon,PGR_GAME_QUICKBALL_METADATA_H_INDIVIDUALSTAMINA__NAME,"System.Int32");
 require(atk>=0&&atk<=15&&def>=0&&def<=15&&sta>=0&&sta<=15,"IV range");
 const float multiplier=field<float>(pokemon,PGR_GAME_QUICKBALL_METADATA_H_CPMULTIPLIER__NAME,"System.Single")+
                        field<float>(pokemon,PGR_GAME_QUICKBALL_METADATA_H_ADDITIONALCPMULTIPLIER__NAME,"System.Single");
 void *args[]={managed_string(label(atk,def,sta,m,level_half(multiplier)))};call(l.text,"set_text",1,args);
 PgrPvpBest best{};
 const bool pvp=m==4&&pgr_pvp_best&&pgr_pvp_best(pokemon,PGR_PVP_STORAGE,atk,def,sta,owner,&best);
 // Second row: each league's crest and rank (no species names; the cells are narrow).
 bool shown[3]={false,false,false};
 for(int i=0;i<3;i++){
  shown[i]=pvp&&best.rank[i]>0&&add_pvp_pieces(l,i);
  if(shown[i]){void *rank_args[]={managed_string("<color="+std::string(kLeagueColor[i])+">#"+std::to_string(best.rank[i])+"</color>")};call(l.rank[i],"set_text",1,rank_args);}
  set_active(l.rank[i],shown[i]);set_active(l.icon[i],shown[i]);
 }
 size_label(cell,cp_text,l,m,shown);
 draw_over_icon(cell,cp_text);
 place_favorite(cell,l.panel,true);
}
// Shiny sparkles behind the Pokemon: a generated sparkle sprite drawn over the Pokemon image's rect and just
// before it, so the cell draws background -> sparkles -> Pokemon. Only while the IV label is on. A failure
// here turns the sparkles off for the process and never stops the IVs.
const char kSparkle[]="PGRazorShiny";
bool sparkle_failed=false;
struct V2 {float x,y;};
// The non-generic overload of ns.owner.name whose parameter types are exactly params.
void *overload_n(const char *ns,const char *owner,const char *name,std::initializer_list<const char*> params){
 void *k=class_of(ns,owner);void *iter=nullptr;
 while(void *m=fn<void*(*)(const void*,void**)>(exp("class_get_methods"))(k,&iter)){
  if(std::strcmp(fn<const char*(*)(void*)>(exp("method_get_name"))(m),name)!=0)continue;
  if(fn<bool(*)(void*)>(boot.meta.method_is_generic)(m)||fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=params.size())continue;
  unsigned i=0;bool same=true;
  for(const char *want:params){if(typename_of(fn<const void*(*)(void*,unsigned)>(exp("method_get_param"))(m,i++))!=want){same=false;break;}}
  if(same)return m;
 }
 require(false,name);return nullptr;
}
// Four-point star: |x|^p+|y|^p <= 1 in units of its radius (p .5: concave sides, sharp points). The rim
// is a larger, fuller star (p .6) behind it, which keeps an even, smooth outline.
float star_inside(float x,float y,float cx,float cy,float r,float p){
 const float u=std::fabs(x-cx)/r,v=std::fabs(y-cy)/r;
 return u>1||v>1?2.f:std::pow(u,p)+std::pow(v,p);
}
// The sparkle sprite, drawn once at a size that stays sharp in a cell: seven small gold stars, white at the
// heart, with a thin rim so they read on light, dark and location backgrounds alike. Flagged
// DontUnloadUnusedAsset (32) so the game's asset cleanup keeps it.
uintptr_t sparkle_sprite=0;
void *sparkle_art(){
 if(sparkle_sprite){
  void *s=fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(sparkle_sprite);
  try{if(s&&call(s,"get_texture"))return s;}catch(const Failure&){}
  fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(sparkle_sprite);sparkle_sprite=0;
 }
 constexpr int N=320,SS=3;
 struct Star{float x,y,r;};
 // Low and to the sides: the IV panel covers the top of the Pokemon image and the Pokemon its middle.
 static const Star stars[]={{0.20f,0.47f,0.115f},{0.82f,0.30f,0.095f},{0.79f,0.60f,0.055f},{0.13f,0.24f,0.05f},{0.33f,0.20f,0.04f},{0.92f,0.46f,0.038f},{0.10f,0.66f,0.035f}};
 constexpr float rim=0.012f;  // outline width, in texture units
 void *texture=fn<void*(*)(void*)>(boot.runtime.object_new)(class_of("UnityEngine","Texture2D"));require(texture,"sparkle texture");
 int w=N,h=N,format=4;bool mips=false;void *ctor_args[]={&w,&h,&format,&mips};  // RGBA32, no mipmaps
 invoke(overload_n("UnityEngine","Texture2D",".ctor",{"System.Int32","System.Int32","UnityEngine.TextureFormat","System.Boolean"}),texture,ctor_args);
 void *pixels=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("UnityEngine","Color32"),N*N);require(pixels,"sparkle pixels");
 uint8_t *px=static_cast<uint8_t*>(pixels)+32;
 for(int y=0;y<N;y++)for(int x=0;x<N;x++){
  float fill=0,edge=0,heart=0;
  for(int sy=0;sy<SS;sy++)for(int sx=0;sx<SS;sx++){
   const float fx=(x+(sx+0.5f)/SS)/N,fy=(y+(sy+0.5f)/SS)/N;
   bool in=false,near=false;float glow=0;
   for(const Star &st:stars){
    if(std::fabs(fx-st.x)>st.r+rim||std::fabs(fy-st.y)>st.r+rim)continue;
    const float f=star_inside(fx,fy,st.x,st.y,st.r,0.5f);
    if(f<=1){in=true;glow=std::max(glow,1-f);continue;}
    if(star_inside(fx,fy,st.x,st.y,st.r+rim,0.6f)<=1)near=true;
   }
   if(in){fill+=1;heart+=glow;}
   else if(near)edge+=1;
  }
  const float n=SS*SS,a_fill=fill/n,a_edge=edge/n,t=fill>0?std::min(1.f,heart/fill*1.8f):0;
  // Soft gold (255,214,96) toward white at the heart, over a thin, half-clear amber rim.
  const float fr=255,fg=214+41*t,fb=96+159*t,er=150,eg=96,eb=20,ea=0.5f;
  const float a=a_fill+a_edge*ea;
  uint8_t *c=px+(y*N+x)*4;
  if(a<=0){c[0]=c[1]=c[2]=c[3]=0;continue;}
  c[0]=uint8_t((fr*a_fill+er*a_edge*ea)/a);c[1]=uint8_t((fg*a_fill+eg*a_edge*ea)/a);c[2]=uint8_t((fb*a_fill+eb*a_edge*ea)/a);
  c[3]=uint8_t(std::min(1.f,a)*255+0.5f);
 }
 void *set_args[]={pixels};invoke(overload_n("UnityEngine","Texture2D","SetPixels32",{"UnityEngine.Color32[]"}),texture,set_args);
 if(void *wrap=optional_method(texture,"set_wrapMode",1)){int clamp=1;void *a[]={&clamp};invoke(wrap,texture,a);}
 if(void *apply=optional_method(texture,"Apply",0))invoke(apply,texture);
 else{bool mip=false,no_read=false;void *a[]={&mip,&no_read};call(texture,"Apply",2,a);}
 int keep=32;void *keep_args[]={&keep};call(texture,"set_hideFlags",1,keep_args);
 float rect[4]={0,0,float(N),float(N)},pivot[2]={0.5f,0.5f};void *create_args[]={texture,rect,pivot};
 void *sprite=invoke(overload_n("UnityEngine","Sprite","Create",{"UnityEngine.Texture2D","UnityEngine.Rect","UnityEngine.Vector2"}),nullptr,create_args);
 require(sprite,"sparkle sprite");call(sprite,"set_hideFlags",1,keep_args);
 sparkle_sprite=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(sprite,0);require(sparkle_sprite,"sparkle handle");
 return sprite;
}
// stock_hidden: whether PGRazor turned off the game's own small shiny icon on this cell. It is turned on again
// from that alone, because the Pokemon may be gone by then.
void sparkles(void *cell,void *pokemon,bool on,bool &stock_hidden){
 void *root=call(cell,"get_transform");
 void *find_mine[]={managed_string(kSparkle)};void *mine=invoke(find_child,root,find_mine);
 bool shiny=false;
 if(on&&pokemon){
  void *display=field<void*>(pokemon,"pokemonDisplay_","Holoholo.Rpc.PokemonDisplayProto");
  shiny=display&&field<uint8_t>(display,"Shiny","System.Boolean")!=0;
 }
 auto stock_icon=[&]()->void*{
  void *find_stock[]={managed_string("ModifiersBelow/SpecialIcons/ShinyIcon")};
  void *stock=invoke(find_child,root,find_stock);return stock?call(stock,"get_gameObject"):nullptr;
 };
 if(!shiny){
  if(mine){bool off=false;void *a[]={&off};call(call(mine,"get_gameObject"),"SetActive",1,a);}
  if(stock_hidden){if(void *stock=stock_icon()){bool show=true;void *a[]={&show};call(stock,"SetActive",1,a);}stock_hidden=false;}
  return;
 }
 void *find_icon[]={managed_string("PokemonIcon")};void *icon=invoke(find_child,root,find_icon);
 if(!icon)return;
 void *image_type[]={class_type("UnityEngine.UI","Image")};
 void *sprite=sparkle_art();
 void *image=nullptr;
 if(!mine){
  void *types=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("System","Type"),2);require(types,"sparkle types");
  void *components[]={class_type("UnityEngine","RectTransform"),class_type("UnityEngine.UI","Image")};
  for(int i=0;i<2;i++){void **slot=reinterpret_cast<void**>(static_cast<char*>(types)+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types,slot,components[i]);}
  void *go=fn<void*(*)(void*)>(boot.runtime.object_new)(class_of("UnityEngine","GameObject"));require(go,"sparkle object");
  void *ctor_args[]={managed_string(kSparkle),types};invoke(new_game_object,go,ctor_args);
  bool keep_world=false;void *parent_args[]={root,&keep_world};invoke(set_parent,call(go,"get_transform"),parent_args);
  mine=call(go,"get_transform");
  image=invoke(get_component,mine,image_type);require(image,"sparkle image");
  bool no=false;void *hit[]={&no};call(image,"set_raycastTarget",1,hit);
  bool keep=true;void *aspect[]={&keep};call(image,"set_preserveAspect",1,aspect);
  float color[4]={1,1,1,0.88f};void *color_args[]={color};call(image,"set_color",1,color_args);
 }else image=invoke(get_component,mine,image_type);
 require(image,"sparkle image");
 if(call(image,"get_sprite")!=sprite){void *a[]={sprite};call(image,"set_sprite",1,a);}
 // Over the Pokemon image (same parent), a little larger than it.
 const V2 amin=unbox<V2>(call(icon,"get_anchorMin")),amax=unbox<V2>(call(icon,"get_anchorMax")),pivot=unbox<V2>(call(icon,"get_pivot"));
 const V2 pos=unbox<V2>(call(icon,"get_anchoredPosition")),size=unbox<V2>(call(icon,"get_sizeDelta"));
 set_vector(mine,"set_anchorMin",amin.x,amin.y);set_vector(mine,"set_anchorMax",amax.x,amax.y);set_vector(mine,"set_pivot",pivot.x,pivot.y);
 set_vector(mine,"set_sizeDelta",size.x,size.y);set_vector(mine,"set_anchoredPosition",pos.x,pos.y);
 float scale[3]={1.05f,1.05f,1};void *scale_args[]={scale};call(mine,"set_localScale",1,scale_args);
 bool show=true;void *active[]={&show};call(call(mine,"get_gameObject"),"SetActive",1,active);
 // The game's own icon is not needed next to these; the game sets it again for the cell's next Pokemon.
 if(void *stock=stock_icon())if(unbox<bool>(call(stock,"get_activeSelf"))){bool off=false;void *a[]={&off};call(stock,"SetActive",1,a);stock_hidden=true;}
 // Just before the Pokemon image (after the location background, which is first).
 const int at=unbox<int>(call(icon,"GetSiblingIndex")),now=unbox<int>(call(mine,"GetSiblingIndex"));
 int to=now<at?at-1:at;
 if(now!=to){void *a[]={&to};call(mine,"SetSiblingIndex",1,a);}
}
// Once they stopped, cells that still have them are only cleaned up.
void draw_sparkles(void *cell,void *pokemon,int m,bool &stock_hidden){
 std::string why;
 try{sparkles(cell,pokemon,m!=0&&!sparkle_failed,stock_hidden);return;}
 catch(const Failure &f){why=f.where;}
 catch(...){why="native failure";}
 if(!sparkle_failed){sparkle_failed=true;status("warning","Shiny sparkles stopped: "+why);}
}
// The cells the game has filled, with the Pokemon each one shows and the mode it was drawn for. Weak
// handles: a closed list's cells are dropped, never kept alive.
struct Cell {uintptr_t view=0,pokemon=0;int drawn=0;bool stock_hidden=false;};
std::deque<Cell> cells;
constexpr size_t kCells=160;
uintptr_t weak(void *o){return o?fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new_weakref)(o,0):0;}
void *target(uintptr_t h){return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
void free_handle(uintptr_t &h){if(h)fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);h=0;}
void forget(Cell &c){free_handle(c.view);free_handle(c.pokemon);}
// After the game's Initialize, which has just set the cell's own shiny icon for this Pokemon.
Cell &remember(void *view,void *pokemon,int m){
 auto it=std::find_if(cells.begin(),cells.end(),[&](const Cell &c){return target(c.view)==view;});
 if(it==cells.end()){
  if(cells.size()>=kCells){forget(cells.front());cells.pop_front();}
  cells.push_back(Cell{});it=cells.end()-1;it->view=weak(view);
 }
 free_handle(it->pokemon);it->pokemon=weak(pokemon);it->drawn=m;it->stock_hidden=false;return *it;
}
// Draws the cells again that were drawn for another mode. A cell that is gone is forgotten; one that
// cannot be drawn is reported and tried again at the next change, and the others go on.
void redraw(int m){
 for(size_t i=0;i<cells.size();){
  Cell &c=cells[i];if(c.drawn==m){i++;continue;}
  Root view(target(c.view)),pokemon(target(c.pokemon));bool keep=false;
  if(view.get()){
   bool alive=false;try{call(view.get(),"get_transform");alive=true;}catch(const Failure&){}  // destroyed with its list
   if(alive){
    keep=true;c.drawn=m;
    draw_sparkles(view.get(),pokemon.get(),m,c.stock_hidden);
    try{render(view.get(),pokemon.get());}
    catch(const Failure &f){status("warning",std::string("Storage IV cell not redrawn: ")+f.where);}
   }
  }
  if(keep)i++;else{forget(c);cells.erase(cells.begin()+long(i));}
 }
}
void hook_initialize(void *self,void *initializer,const void *info){
 original.load(std::memory_order_acquire)(self,initializer,info);
 if(!self||!pokemon_arg)return;
 void *pokemon=nullptr;
 try{pokemon=initializer?field<void*>(initializer,"PokemonProto","Holoholo.Rpc.PokemonProto"):nullptr;}
 catch(...){if(!faulted.exchange(true))status("error","Storage IVs stopped: PokemonProto");return;}
 if(pgr_storage_background_cell)pgr_storage_background_cell(self,pokemon);  // never throws
 if(faulted.load(std::memory_order_acquire))return;
 const int m=mode.load(std::memory_order_acquire);
 try{draw_sparkles(self,pokemon,m,remember(self,pokemon,m).stock_hidden);render(self,pokemon);}
 catch(const Failure &f){faulted.store(true,std::memory_order_release);status("error",std::string("Storage IVs stopped: ")+f.where);}
 catch(...){faulted.store(true,std::memory_order_release);status("error","Storage IVs stopped: native failure");}
}

void install(){
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api&&api->resolve_class&&api->validate_method,"metadata API");
 require(boot.module_base,"il2cpp module");
 PgrMetaClassQuery cq{};cq.version=1;cq.size=sizeof(cq);cq.name_space="Niantic.Holoholo.UI";cq.name="PokemonInventoryCellView";cq.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult cr{};require(api->resolve_class(&cq,&cr)==0,"PokemonInventoryCellView");
 static const uint8_t prologue[]=PGR_GAME_STORAGE_IV_CPP_POKEMONINVENTORYCELLVIEW_INITIALIZE_FINGERPRINT;
 PgrMetaMethodQuery q{};q.version=1;q.size=sizeof(q);q.owner=cr.klass;q.name="Initialize";q.return_type="System.Void";q.return_match=PGR_MD_MATCH_EXACT;q.param_count=1;
 q.expected_code=static_cast<const char*>(boot.module_base)+PGR_GAME_STORAGE_IV_CPP_POKEMONINVENTORYCELLVIEW_INITIALIZE_RVA;q.prologue=prologue;q.prologue_len=sizeof(prologue);
 PgrMetaMethodResult r{};const int rc_validate=api->validate_method(&q,&r);
 if(rc_validate!=0||!r.code){
  // Name the signature the game has, so a changed method can be told from a moved one.
  static std::string why;why="Initialize signature (code "+std::to_string(rc_validate)+")";
  if(void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(const_cast<void*>(cr.klass),"Initialize",1))
   why+=" "+typename_of(fn<const void*(*)(void*)>(exp("method_get_return_type"))(m))+"("+typename_of(fn<const void*(*)(void*,unsigned)>(exp("method_get_param"))(m,0))+")";
  require(false,why.c_str());
 }
 const void *param=fn<const void*(*)(const void*,unsigned)>(exp("method_get_param"))(r.method,0);require(param,"Initialize parameter");
 const std::string types=typename_of(param);
 static std::string unexpected;unexpected="Initialize takes "+types;
 require(types=="Niantic.Holoholo.UI.PokemonInventoryCellView.Initializer"&&register_sized(param),unexpected.c_str());
 pokemon_arg=true;
 instantiate=overload("UnityEngine","Object","Instantiate","UnityEngine.Object","UnityEngine.Transform");
 get_component=overload("UnityEngine","Component","GetComponent","System.Type");
 new_game_object=overload("UnityEngine","GameObject",".ctor","System.String","System.Type[]");
 set_parent=overload("UnityEngine","Transform","SetParent","UnityEngine.Transform","System.Boolean");
 find_child=overload("UnityEngine","Transform","Find","System.String");
 void *orig=nullptr;const int rc=pgrazor_hook(const_cast<void*>(r.code),reinterpret_cast<void*>(hook_initialize),&orig);
 if(orig)original.store(reinterpret_cast<Init>(orig),std::memory_order_release);
 require(rc==0&&orig,"Initialize hook");
 installed.store(true,std::memory_order_release);status("ready","Storage IVs ready ("+types+")");
}
}  // namespace

void pgr_storage_iv_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;owner=tid;md=metadata;
 const int configured=configured_mode(),m=configured==kModeUnknown?0:configured;mode.store(m,std::memory_order_release);
 if(installed.load(std::memory_order_acquire)){
  if(!faulted.load(std::memory_order_acquire)){
   if(m)tick_levels();
   // Not while the mode is unknown (the game was in the background): cells on screen keep what they show.
   if(configured!=kModeUnknown){
    try{redraw(m);}
    catch(const Failure &f){faulted.store(true,std::memory_order_release);status("error",std::string("Storage IVs stopped: ")+f.where);}
    catch(...){faulted.store(true,std::memory_order_release);status("error","Storage IVs stopped: native failure");}
   }
  }
  // Backgrounds follow the overlay: off with Storage IVs off or overlays hidden. Unknown mode keeps the last answer.
  if(configured!=kModeUnknown&&pgr_storage_background_allow)pgr_storage_background_allow(m!=0);
  if(pgr_storage_background_tick)pgr_storage_background_tick(tid,metadata);
  return;
 }
 if(install_failed)return;
 try{
  if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
  install();
 }catch(const Failure &f){install_failed=true;faulted.store(true,std::memory_order_release);status("error",std::string("Storage IVs unavailable: ")+f.where);}
 catch(...){install_failed=true;faulted.store(true,std::memory_order_release);status("error","Storage IVs unavailable: native failure");}
}
void pgr_storage_iv_stop(){mode.store(0,std::memory_order_release);}
