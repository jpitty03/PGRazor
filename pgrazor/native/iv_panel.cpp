#include "iv_display.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "pvp_icons.h"
#include "background_icon.h"
#include "encounter_card_art.h"
#include "scene_cache.h"
#include "pvp_keep.h"
#include <cstdio>
#include <cstring>
#include <initializer_list>
#include <map>
#include <set>
#include <dlfcn.h>
#include <string>
#include <time.h>
// Encounter and Pokemon-details IVs in the storage list's style. iv_display.cpp decides when an
// IV overlay is applied or restored; this draws it. Instead of re-texting the game's CP label,
// a soft off-white panel named PGRazorIvLine is added next to the label (under it in encounters,
// above it on the Pokemon details screen, where the level arc runs just below the CP) and holds a
// smaller copy of it reading "Lv 25 · IV 91.1% · 15/14/12", or the chosen part of that, with the
// percent colored by tier. Restoring hides the panel;
// the game's label is never changed. The panel is a child of the CP label, so it follows the
// label through layout and animation. Any managed failure stops the panel for the process and
// iv_display falls back to re-texting the label.
// In an encounter the panel is a card instead: a rounded, see-through dark fill (a pink-to-green
// gradient when the Pokemon has a special background, with the landscape icon before the line), white
// text, and below a thin rule the player's Candy and XL Candy for the Pokemon's family. The candy row is
// left out whenever the counts cannot be read; that never stops the panel.
namespace {
struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(void *p){require(p,"missing runtime export");return reinterpret_cast<F>(p);}
PgrBootBinding boot{};
bool ready=false,faulted=false,busy=false,announced=false,announced_owned=false;
void *instantiate=nullptr,*get_component=nullptr,*get_components=nullptr,*find_child=nullptr,*new_game_object=nullptr,*set_parent=nullptr;
const char *kName="PGRazorIvLine";

void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
void *klass(void *o){require(o,"null object");return fn<void*(*)(void*)>(boot.runtime.object_get_class)(o);}
std::string typename_of(const void *type){char *p=fn<char*(*)(const void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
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
// The non-generic overload of ns.owner.name whose parameters are exactly `params`.
void *overload_of(const char *ns,const char *owner,const char *name,std::initializer_list<const char*> params){
 void *k=class_of(ns,owner);const unsigned count=unsigned(params.size());void *iter=nullptr;
 while(void *m=fn<void*(*)(const void*,void**)>(exp("class_get_methods"))(k,&iter)){
  if(std::strcmp(fn<const char*(*)(void*)>(exp("method_get_name"))(m),name)!=0)continue;
  if(fn<bool(*)(void*)>(boot.meta.method_is_generic)(m)||fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=count)continue;
  unsigned i=0;bool same=true;
  for(const char *p:params){if(typename_of(fn<const void*(*)(void*,unsigned)>(exp("method_get_param"))(m,i++))!=p){same=false;break;}}
  if(same)return m;
 }
 require(false,name);return nullptr;
}
// The non-generic overload of ns.owner.name whose parameters are exactly p0[, p1[, p2]].
void *overload(const char *ns,const char *owner,const char *name,const char *p0,const char *p1=nullptr,const char *p2=nullptr){
 return p2?overload_of(ns,owner,name,{p0,p1,p2}):p1?overload_of(ns,owner,name,{p0,p1}):overload_of(ns,owner,name,{p0});
}
void *class_type(const char *ns,const char *name){
 return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(class_of(ns,name)));
}
void *type_object(void *o){return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(klass(o)));}
void set_vector(void *o,const char *setter,float x,float y){float v[2]={x,y};void *a[]={v};call(o,setter,1,a);}
void set_bool(void *o,const char *setter,bool value){void *a[]={&value};call(o,setter,1,a);}
void set_color(void *graphic,float r,float g,float b,float a){float c[4]={r,g,b,a};void *args[]={c};call(graphic,"set_color",1,args);}

const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}
void status(const char *phase,const std::string &message){
 auto tr=transport();if(!tr)return;
 const std::string json=std::string("{\"phase\":\"")+phase+"\",\"message\":\""+message+"\"}";
 PgrRuntimeTransportString strings[]={{"iv-panel",8},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,strings,2);
}

void init(){
 if(ready)return;
 auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);
 require(api&&api->snapshot(&boot)==0&&boot.handle,"Runtime unavailable");
 instantiate=overload("UnityEngine","Object","Instantiate","UnityEngine.Object","UnityEngine.Transform");
 get_component=overload("UnityEngine","Component","GetComponent","System.Type");
 get_components=overload("UnityEngine","Component","GetComponents","System.Type");
 new_game_object=overload("UnityEngine","GameObject",".ctor","System.String","System.Type[]");
 set_parent=overload("UnityEngine","Transform","SetParent","UnityEngine.Transform","System.Boolean");
 find_child=overload("UnityEngine","Transform","Find","System.String");
 ready=true;
}

// The storage list's IV tiers (storage_iv.cpp tier_color): darker shades for a light backing, or
// (card) the encounter label's lighter shades (iv_display.cpp iv_color) for the dark card.
std::string tier_color(int sum,bool card=false){
 const double percent=sum/45.0*100.0;
 auto shade=[](const int a[3],const int b[3],double t){
  char out[8];int c[3];for(int i=0;i<3;i++)c[i]=int(a[i]+(b[i]-a[i])*t+0.5);
  std::snprintf(out,sizeof(out),"#%02x%02x%02x",c[0]&0xff,c[1]&0xff,c[2]&0xff);return std::string(out);};
 if(card){
  static const int c90a[3]={200,160,255},c90b[3]={235,200,255},c80a[3]={120,225,150},c80b[3]={170,250,185};
  if(sum==45)return "#ff5c5c";
  if(percent>=90.0)return shade(c90a,c90b,(percent-90.0)/10.0);
  if(percent>=80.0)return shade(c80a,c80b,(percent-80.0)/10.0);
  return "";
 }
 static const int g90a[3]={125,70,215},g90b[3]={160,95,245},g80a[3]={35,140,75},g80b[3]={55,175,95};
 if(sum==45)return "#e53935";
 if(percent>=90.0)return shade(g90a,g90b,(percent-90.0)/10.0);
 if(percent>=80.0)return shade(g80a,g80b,(percent-80.0)/10.0);
 return "";
}
// The format chosen for this screen from "S2|<storage>|<encounter>|<details>": 1 level and
// attack/defense/stamina, 2 level and percent, 3 all three. Level and percent when unreadable.
int format(bool owned){
 auto tr=transport();char s[16];uint32_t n=0;PgrRuntimeTransportSample a{};
 if(!tr||tr->sample(&a)||!a.snapshot_fresh||a.fault)return 2;
 if(tr->get_string(14,s,sizeof(s),&n)||n!=8||std::memcmp(s,"S2|",3)!=0)return 2;
 const char c=s[owned?7:5];return c>='1'&&c<='4'?c-'0':2;
}
// "Lv 25 · IV 91.1% · 15/14/12", the same numbers iv_display used on the label (one decimal, '--'
// unknown), without the stats for format 2 and without the percent for format 1. The percent, or
// the stats when they stand alone, takes the tier color.
std::string line(int32_t level_half,int atk,int def,int sta,int fmt,bool card=false){
 std::string lv="--";
 if(level_half!=PGR_IV_LEVEL_UNKNOWN&&level_half>0)lv=std::to_string(level_half/2)+(level_half%2?".5":"");
 const bool valid=atk>=0&&atk<=15&&def>=0&&def<=15&&sta>=0&&sta<=15;
 std::string iv="IV --";
 if(valid){
  const int sum=atk+def+sta;const long tenths=long(sum/45.0*1000.0+0.5);
  char pct[16];if(tenths%10==0)std::snprintf(pct,sizeof(pct),"%ld%%",tenths/10);else std::snprintf(pct,sizeof(pct),"%ld.%ld%%",tenths/10,tenths%10);
  iv=std::string("IV ")+pct;
 }
 const std::string stats=valid?std::to_string(atk)+"/"+std::to_string(def)+"/"+std::to_string(sta):"--/--/--";
 const std::string color=valid?tier_color(atk+def+sta,card):"";
 auto paint=[&](const std::string &s){return color.empty()?s:"<color="+color+">"+s+"</color>";};
 const char *dot=" \xc2\xb7 ";
 // Format 4 is format 3 with a second row of PvP crests and ranks, drawn by separate pieces.
 return "Lv "+lv+dot+(fmt==1?paint(stats):fmt==2?paint(iv):paint(iv)+dot+stats);
}

// PvP pieces of a format-4 line, per league (Great, Ultra, Master): the crest (an Image) and the rank
// (a further text copy), children of the panel after the main text.
const char *const kRankNames[]={"PGRazorPvpRank0","PGRazorPvpRank1","PGRazorPvpRank2"};
const char *const kIconNames[]={"PGRazorPvpIcon0","PGRazorPvpIcon1","PGRazorPvpIcon2"};
const char *const kLeagueColor[]={"#2a63c4","#a87405","#6a3fb5"};
const char *const kCardLeagueColor[]={"#8fbaff","#ffd25e","#d2b4ff"};  // the same leagues on the dark card
const char *const kBgTextName="PGRazorBgText",*const kBgIconName="PGRazorBgIcon";
// The encounter card's candy row: a thin rule above it, then [candy] count [XL candy] count.
// Each icon is three stacked Images (body, swirl, detail), tinted with the family's candy colors.
const char *const kRuleName="PGRazorCardRule";
const char *const kCandyIconNames[]={"PGRazorCandyIcon0","PGRazorCandyIcon1","PGRazorCandyIcon2"};
const char *const kXlIconNames[]={"PGRazorXlIcon0","PGRazorXlIcon1","PGRazorXlIcon2"};
const char *const kCandyTextName="PGRazorCandyText",*const kXlTextName="PGRazorXlText";
struct Line {void *panel=nullptr,*text=nullptr,*rank[3]={},*icon[3]={},*bg_text=nullptr,*bg_icon=nullptr;
 void *rule=nullptr,*candy_icon[3]={},*xl_icon[3]={},*candy_text=nullptr,*xl_text=nullptr;
 void *game[2]={nullptr,nullptr};  // the game's own PokemonCandyWidget / PokemonXlCandyWidget, when used
 void *game_art[2]={nullptr,nullptr};};  // the card's Images showing those widgets' candy art
void find_game_widgets(void *panel_transform,struct Line &out);
void *child_named(void *transform,const char *name){void *args[]={managed_string(name)};return invoke(find_child,transform,args);}
// On the Pokemon details screen the panel sits just above the Pokemon's name (PokemonInfoPanel.nameText),
// below the model and clear of the status bar; null when that label cannot be found, and the panel then
// stays above the CP label.
void *name_label(void *cp_text){
 static void *in_parent=nullptr,*info_class=nullptr,*name_field=nullptr;static bool tried=false;
 try{
 if(!tried){
  tried=true;
  in_parent=overload("UnityEngine","Component","GetComponentInParent","System.Type");
  info_class=class_of("Niantic.Holoholo.UI.Pokemon","PokemonInfoPanel");
  void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(info_class,"nameText");
  if(f&&!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)&&typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))=="UnityEngine.UI.Text")name_field=f;
 }
 if(!name_field)return nullptr;
 void *type_args[]={fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(info_class))};
 void *info=invoke(in_parent,cp_text,type_args);if(!info||klass(info)!=info_class)return nullptr;
 void *name=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(info,name_field,&name);
 return name&&klass(name)==klass(cp_text)?name:nullptr;
 }catch(...){name_field=nullptr;return nullptr;}
}
// What the panel is attached to: the name label on the details screen when found, else the CP label.
void *anchor_of(bool owned,void *cp_text){void *name=owned?name_label(cp_text):nullptr;return name?name:cp_text;}
// The panel under this label (the CP label, or the name label it is attached to), or null. Its first
// child is the text copy.
Line find_line(void *anchor,void *cp_text){
 Line out;void *found=child_named(call(anchor,"get_transform"),kName);if(!found)return out;
 require(unbox<int>(call(found,"get_childCount"))>=1,"IV line text");int first=0;void *index[]={&first};
 void *component_args[]={type_object(cp_text)};
 out.text=invoke(get_component,call(found,"GetChild",1,index),component_args);require(out.text,"IV line component");
 for(int i=0;i<3;i++){
  if(void *rank=child_named(found,kRankNames[i]))out.rank[i]=invoke(get_component,rank,component_args);
  if(void *icon=child_named(found,kIconNames[i])){void *image_type[]={class_type("UnityEngine.UI","Image")};out.icon[i]=invoke(get_component,icon,image_type);}
 }
 if(void *t=child_named(found,kBgTextName))out.bg_text=invoke(get_component,t,component_args);
 if(void *i=child_named(found,kBgIconName)){void *image_type[]={class_type("UnityEngine.UI","Image")};out.bg_icon=invoke(get_component,i,image_type);}
 {
  void *image_type[]={class_type("UnityEngine.UI","Image")};
  if(void *r=child_named(found,kRuleName))out.rule=invoke(get_component,r,image_type);
  for(int k=0;k<3;k++){
   if(void *i=child_named(found,kCandyIconNames[k]))out.candy_icon[k]=invoke(get_component,i,image_type);
   if(void *i=child_named(found,kXlIconNames[k]))out.xl_icon[k]=invoke(get_component,i,image_type);
  }
  if(void *t=child_named(found,kCandyTextName))out.candy_text=invoke(get_component,t,component_args);
  if(void *t=child_named(found,kXlTextName))out.xl_text=invoke(get_component,t,component_args);
 }
 find_game_widgets(found,out);
 out.panel=call(found,"get_gameObject");return out;
}

// League crest sprites (Great, Ultra, Master) and the background badge icon (3), made once from the
// bundled PNGs and kept for the process. Resources.UnloadUnusedAssets (which the game runs from time to
// time) destroys made textures and sprites unless they are flagged DontUnloadUnusedAsset: a GC handle is
// not a use. An Image left with a destroyed sprite draws a plain white box, invisible on the panel, so the
// crests vanished for the rest of the session. A destroyed sprite is also made again.
// 0-2 league crests, 3 background badge, 4 card fill, 5 card gradient (both 9-sliced), 6-8 candy layers
// (body, swirl, detail), 9-11 XL candy layers.
constexpr int kSprites=12,kCardSprite=4,kCardBgSprite=5,kCandySprite=6,kXlSprite=9;
uintptr_t sprites[kSprites]={};
// The PNG bytes behind sprite(index).
const unsigned char *sprite_png(int index,unsigned &length){
 namespace art=pgr_encounter_card_art;
 switch(index){
  case 3:length=pgr_background_icon::size;return pgr_background_icon::png;
  case kCardSprite:length=art::card_size;return art::card;
  case kCardBgSprite:length=art::card_bg_size;return art::card_bg;
  case kCandySprite:length=art::candy_body_size;return art::candy_body;
  case kCandySprite+1:length=art::candy_swirl_size;return art::candy_swirl;
  case kCandySprite+2:length=art::candy_detail_size;return art::candy_detail;
  case kXlSprite:length=art::xl_body_size;return art::xl_body;
  case kXlSprite+1:length=art::xl_swirl_size;return art::xl_swirl;
  case kXlSprite+2:length=art::xl_detail_size;return art::xl_detail;
  default:length=pgr_pvp_icons::size[index];return pgr_pvp_icons::png[index];
 }
}
bool alive(void *o){
 static void *m=nullptr;if(!m)m=overload("UnityEngine","Object","op_Implicit","UnityEngine.Object");
 void *a[]={o};return unbox<bool>(invoke(m,nullptr,a));
}
void keep_loaded(void *o){int keep=32;void *a[]={&keep};call(o,"set_hideFlags",1,a);}  // HideFlags.DontUnloadUnusedAsset
void *sprite(int crest){
 require(crest>=0&&crest<kSprites,"PvP crest");
 if(sprites[crest]){
  void *value=fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(sprites[crest]);
  if(value&&alive(value))return value;
  fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(sprites[crest]);sprites[crest]=0;
 }
 {
  void *texture_class=class_of("UnityEngine","Texture2D");
  void *texture=fn<void*(*)(void*)>(boot.runtime.object_new)(texture_class);require(texture,"PvP texture");
  int two=2;void *size[]={&two,&two};invoke(overload("UnityEngine","Texture2D",".ctor","System.Int32","System.Int32"),texture,size);
  unsigned length=0;const unsigned char *png=sprite_png(crest,length);
  void *bytes=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("System","Byte"),length);require(bytes,"PvP crest bytes");
  std::memcpy(static_cast<char*>(bytes)+32,png,length);
  void *load[]={texture,bytes};
  require(unbox<bool>(invoke(overload("UnityEngine","ImageConversion","LoadImage","UnityEngine.Texture2D","System.Byte[]"),nullptr,load)),"PvP crest decode");
  keep_loaded(texture);
  const float w=float(unbox<int>(call(texture,"get_width"))),h=float(unbox<int>(call(texture,"get_height")));
  float rect[4]={0,0,w,h},pivot[2]={0.5f,0.5f};void *create[]={texture,rect,pivot};
  void *made=nullptr;
  if(crest==kCardSprite||crest==kCardBgSprite){
   // The card fills are 9-sliced (the same border on all four sides), 100 pixels per unit, full-rect mesh.
   if(void *m=optional_method(texture,"set_wrapMode",1)){int clamp=1;void *a[]={&clamp};invoke(m,texture,a);}  // TextureWrapMode.Clamp
   float ppu=100.f;uint32_t extrude=0;int full_rect=0;const float b=float(pgr_encounter_card_art::card_border);float border[4]={b,b,b,b};
   void *sliced[]={texture,rect,pivot,&ppu,&extrude,&full_rect,border};
   made=invoke(overload_of("UnityEngine","Sprite","Create",{"UnityEngine.Texture2D","UnityEngine.Rect","UnityEngine.Vector2","System.Single","System.UInt32","UnityEngine.SpriteMeshType","UnityEngine.Vector4"}),nullptr,sliced);
  }else made=invoke(overload("UnityEngine","Sprite","Create","UnityEngine.Texture2D","UnityEngine.Rect","UnityEngine.Vector2"),nullptr,create);
  require(made,"PvP crest sprite");keep_loaded(made);
  sprites[crest]=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(made,0);require(sprites[crest],"PvP crest root");
 }
 void *value=fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(sprites[crest]);require(value,"PvP crest sprite");return value;
}
// Puts sprite(index) on an existing Image unless it already shows it (it may hold a destroyed one).
void use_sprite(void *image,int index){
 void *s=sprite(index);if(call(image,"get_sprite")==s)return;
 void *a[]={s};call(image,"set_sprite",1,a);
}
// Adds one league's rank text and crest image to a panel that lacks them.
void add_pvp_pieces(Line &l,int league){
 void *panel_transform=call(l.panel,"get_transform");
 if(!l.rank[league]){
  void *copy_args[]={l.text,panel_transform};void *rank=invoke(instantiate,nullptr,copy_args);require(rank&&klass(rank)==klass(l.text),"PvP rank copy");
  void *name[]={managed_string(kRankNames[league])};call(call(rank,"get_gameObject"),"set_name",1,name);l.rank[league]=rank;
 }
 if(!l.icon[league]){
  void *types=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("System","Type"),2);require(types,"PvP icon types");
  void *components[]={class_type("UnityEngine","RectTransform"),class_type("UnityEngine.UI","Image")};
  for(int i=0;i<2;i++){void **slot=reinterpret_cast<void**>(static_cast<char*>(types)+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types,slot,components[i]);}
  void *icon=fn<void*(*)(void*)>(boot.runtime.object_new)(class_of("UnityEngine","GameObject"));require(icon,"PvP icon");
  void *ctor_args[]={managed_string(kIconNames[league]),types};invoke(new_game_object,icon,ctor_args);
  void *icon_transform=call(icon,"get_transform");
  bool keep_world=false;void *parent_args[]={panel_transform,&keep_world};invoke(set_parent,icon_transform,parent_args);
  void *image_type[]={class_type("UnityEngine.UI","Image")};l.icon[league]=invoke(get_component,icon_transform,image_type);require(l.icon[league],"PvP icon image");
  set_bool(l.icon[league],"set_raycastTarget",false);set_bool(l.icon[league],"set_preserveAspect",true);
 }
 use_sprite(l.icon[league],league);
}
// A new child Image named `name` under the panel showing sprite(index), or a plain filled rect for index -1.
void *new_icon(void *panel_transform,const char *name,int index){
 void *types=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("System","Type"),2);require(types,"icon types");
 void *components[]={class_type("UnityEngine","RectTransform"),class_type("UnityEngine.UI","Image")};
 for(int i=0;i<2;i++){void **slot=reinterpret_cast<void**>(static_cast<char*>(types)+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types,slot,components[i]);}
 void *icon=fn<void*(*)(void*)>(boot.runtime.object_new)(class_of("UnityEngine","GameObject"));require(icon,"icon");
 void *ctor_args[]={managed_string(name),types};invoke(new_game_object,icon,ctor_args);
 void *icon_transform=call(icon,"get_transform");
 bool keep_world=false;void *parent_args[]={panel_transform,&keep_world};invoke(set_parent,icon_transform,parent_args);
 void *image_type[]={class_type("UnityEngine.UI","Image")};void *image=invoke(get_component,icon_transform,image_type);require(image,"icon image");
 set_bool(image,"set_raycastTarget",false);
 if(index<0)return image;
 set_bool(image,"set_preserveAspect",true);
 void *sprite_args[]={sprite(index)};call(image,"set_sprite",1,sprite_args);
 return image;
}
// Adds the background badge's text and icon to a panel that lacks them.
void add_background_pieces(Line &l){
 void *panel_transform=call(l.panel,"get_transform");
 if(!l.bg_text){
  void *copy_args[]={l.text,panel_transform};void *t=invoke(instantiate,nullptr,copy_args);require(t&&klass(t)==klass(l.text),"background text copy");
  void *name[]={managed_string(kBgTextName)};call(call(t,"get_gameObject"),"set_name",1,name);l.bg_text=t;
  void *text_args[]={managed_string("<b><color=#1f7a5c>Background</color></b>")};call(t,"set_text",1,text_args);
 }
 if(!l.bg_icon)l.bg_icon=new_icon(panel_transform,kBgIconName,3);
 else use_sprite(l.bg_icon,3);
}
void set_active(void *component,bool on){if(component){void *a[]={&on};call(call(component,"get_gameObject"),"SetActive",1,a);}}
// A new UI GameObject with a RectTransform, an Image and a LayoutElement, not yet parented.
void *new_panel(){
 void *types=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("System","Type"),3);require(types,"IV panel types");
 void *components[]={class_type("UnityEngine","RectTransform"),class_type("UnityEngine.UI","Image"),class_type("UnityEngine.UI","LayoutElement")};
 for(int i=0;i<3;i++){void **slot=reinterpret_cast<void**>(static_cast<char*>(types)+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types,slot,components[i]);}
 void *panel=fn<void*(*)(void*)>(boot.runtime.object_new)(class_of("UnityEngine","GameObject"));require(panel,"IV panel");
 void *ctor_args[]={managed_string(kName),types};invoke(new_game_object,panel,ctor_args);
 return panel;
}
Line create_line(void *cp_text,void *anchor,bool owned){
 Line out;out.panel=new_panel();void *panel_transform=call(out.panel,"get_transform");
 void *image_type[]={class_type("UnityEngine.UI","Image")};void *image=invoke(get_component,panel_transform,image_type);require(image,"IV panel image");
 // The storage cells' off-white, a little see-through.
 set_color(image,247/255.f,254/255.f,244/255.f,0.85f);set_bool(image,"set_raycastTarget",false);
 void *layout_type[]={class_type("UnityEngine.UI","LayoutElement")};
 if(void *layout=invoke(get_component,panel_transform,layout_type))set_bool(layout,"set_ignoreLayout",true);
 // Copy the label before the panel joins it, so the copy never contains the panel.
 void *copy_args[]={cp_text,panel_transform};void *text=invoke(instantiate,nullptr,copy_args);require(text&&klass(text)==klass(cp_text),"IV line copy");
 out.text=text;set_bool(text,"set_raycastTarget",false);
 void *copy_transform=call(text,"get_transform");
 set_vector(copy_transform,"set_anchorMin",0,0);set_vector(copy_transform,"set_anchorMax",1,1);
 set_vector(copy_transform,"set_pivot",0.5f,0.5f);set_vector(copy_transform,"set_sizeDelta",0,0);set_vector(copy_transform,"set_anchoredPosition",0,0);
 // The label's own children (a separate small "CP" prefix) are not part of the line.
 const int children=unbox<int>(call(copy_transform,"get_childCount"));require(children>=0&&children<=16,"IV line children");
 for(int i=0;i<children;i++){void *index[]={&i};void *child=call(copy_transform,"GetChild",1,index);bool off=false;void *active[]={&off};call(call(child,"get_gameObject"),"SetActive",1,active);}
 // Outlines and shadows that keep white text readable over the scene are not wanted on the panel.
 void *effect_type[]={class_type("UnityEngine.UI","BaseMeshEffect")};
 if(void *effects=invoke(get_components,copy_transform,effect_type)){
  const uintptr_t count=*reinterpret_cast<uintptr_t*>(static_cast<char*>(effects)+24);require(count<=16,"IV line effects");
  for(uintptr_t i=0;i<count;i++){void *effect=*reinterpret_cast<void**>(static_cast<char*>(effects)+32+i*8);if(effect)set_bool(effect,"set_enabled",false);}
 }
 // Dark text (white on the encounter card), one centered line however long, the percent colored by tier.
 if(owned)set_color(text,52/255.f,64/255.f,72/255.f,1.f);
 else set_color(text,0.98f,0.98f,0.98f,1.f);
 if(void *m=optional_method(text,"set_supportRichText",1)){bool rich=true;void *a[]={&rich};invoke(m,text,a);}
 if(void *m=optional_method(text,"set_resizeTextForBestFit",1)){bool fit=false;void *a[]={&fit};invoke(m,text,a);}
 if(void *m=optional_method(text,"set_horizontalOverflow",1)){int overflow=1;void *a[]={&overflow};invoke(m,text,a);}
 if(void *m=optional_method(text,"set_verticalOverflow",1)){int overflow=1;void *a[]={&overflow};invoke(m,text,a);}
 if(class_name(text)=="Text"||optional_method(text,"set_alignment",1)){int middle_center=4;void *a[]={&middle_center};call(text,"set_alignment",1,a);}
 bool keep_world=false;void *parent_args[]={call(anchor,"get_transform"),&keep_world};invoke(set_parent,panel_transform,parent_args);
 return out;
}
// Half the label's font, a one-line panel hugging the text, just below the label's glyphs in an
// encounter and just above them on the details screen. The label's alignment says where its glyphs
// sit relative to its rectangle (the rectangle can be zero wide when the text overflows), so the
// panel is anchored at that point.
// A rect centered in the panel at x with the given size.
void put(void *component,float x,float y,float w,float h){
 void *t=call(component,"get_transform");
 set_vector(t,"set_anchorMin",0.5f,0.5f);set_vector(t,"set_anchorMax",0.5f,0.5f);set_vector(t,"set_pivot",0.5f,0.5f);
 set_vector(t,"set_sizeDelta",w,h);set_vector(t,"set_anchoredPosition",x,y);
 float one[3]={1,1,1};void *scale_args[]={one};call(t,"set_localScale",1,scale_args);
}
// shown[league]: that league's crest and rank go on the second row.
// The font follows the CP label; the position follows the anchor's glyphs.
void place(void *cp_text,void *anchor,const Line &l,bool owned,const bool shown[3],bool background){
 const int label_font=unbox<int>(call(cp_text,"get_fontSize"));
 int font=int(label_font*(owned?0.45f:0.5f));if(font<10)font=10;if(font>40)font=40;
 {void *a[]={&font};call(l.text,"set_fontSize",1,a);}
 if(background){void *a[]={&font};call(l.bg_text,"set_fontSize",1,a);}
 const bool pvp=shown[0]||shown[1]||shown[2];
 for(int i=0;i<3;i++)if(shown[i]){void *a[]={&font};call(l.rank[i],"set_fontSize",1,a);}
 const float glyph_w=unbox<float>(call(anchor,"get_preferredWidth"));float glyph_h=unbox<float>(call(anchor,"get_preferredHeight"));
 if(anchor!=cp_text){
  // The name label shrinks long names to fit (best fit); its preferred height is for the nominal size,
  // which would leave the panel far above the visible name and in front of tall models' area.
  const int nominal=unbox<int>(call(anchor,"get_fontSize"));int used=nominal;bool fit=false;
  if(void *m=optional_method(anchor,"get_resizeTextForBestFit",0))fit=unbox<bool>(invoke(m,anchor));
  if(fit)if(void *m=optional_method(anchor,"get_cachedTextGenerator",0))if(void *generator=invoke(m,anchor))
   if(void *u=optional_method(generator,"get_fontSizeUsedForBestFit",0))used=unbox<int>(invoke(u,generator));
  if(fit&&used>0&&nominal>0&&used<nominal)glyph_h*=float(used)/float(nominal);
 }
 int alignment=4;if(void *m=optional_method(anchor,"get_alignment",0))alignment=unbox<int>(invoke(m,anchor));
 if(alignment<0||alignment>8)alignment=4;
 const int column=alignment%3,row=alignment/3;  // TextAnchor: Upper/Middle/Lower x Left/Center/Right
 const float ax=column*0.5f,ay=row==0?1.f:row==1?0.5f:0.f;
 const float x=column==0?glyph_w*0.5f:column==2?-glyph_w*0.5f:0.f;
 const float glyph_bottom=row==0?-glyph_h:row==1?-glyph_h*0.5f:0.f,glyph_top=glyph_bottom+glyph_h;
 const float line_h=font*1.3f,text_w=unbox<float>(call(l.text,"get_preferredWidth"));
 float width=text_w+font*0.9f,height=line_h;
 void *text_transform=call(l.text,"get_transform");
 if(pvp){
  // Second row: [crest] [rank] per league, centered under the IVs.
  const float icon=font*1.25f,gap=font*0.25f,spacing=font*0.7f;
  float rank_w[3]={0,0,0},row_w=0;int count=0;
  for(int i=0;i<3;i++)if(shown[i]){rank_w[i]=unbox<float>(call(l.rank[i],"get_preferredWidth"));row_w+=(count?spacing:0.f)+icon+gap+rank_w[i];++count;}
  if(row_w+font*0.9f>width)width=row_w+font*0.9f;
  height=line_h*2;
  put(l.text,0,line_h*0.5f,text_w+2,line_h);
  float at=-row_w*0.5f;count=0;
  for(int i=0;i<3;i++)if(shown[i]){
   if(count++)at+=spacing;
   put(l.icon[i],at+icon*0.5f,-line_h*0.5f,icon,icon);at+=icon+gap;
   put(l.rank[i],at+rank_w[i]*0.5f,-line_h*0.5f,rank_w[i]+2,line_h);at+=rank_w[i];
  }
 }else if(background){
  height=line_h;
  put(l.text,0,0,text_w+2,line_h);
 }else{
  // The text fills the panel.
  set_vector(text_transform,"set_anchorMin",0,0);set_vector(text_transform,"set_anchorMax",1,1);
  set_vector(text_transform,"set_pivot",0.5f,0.5f);set_vector(text_transform,"set_sizeDelta",0,0);set_vector(text_transform,"set_anchoredPosition",0,0);
 }
 if(background){
  // A badge row on top: [landscape icon] Background. The rows below keep their places relative to
  // each other; everything moves down half a row.
  const float icon=font*1.25f,gap=font*0.3f,bg_w=unbox<float>(call(l.bg_text,"get_preferredWidth"));
  const float row_w=icon+gap+bg_w;if(row_w+font*0.9f>width)width=row_w+font*0.9f;
  const float shift=-line_h*0.5f;
  put(l.text,0,(pvp?line_h*0.5f:0.f)+shift,text_w+2,line_h);
  for(int i=0;i<3;i++)if(shown[i]){
   void *t=call(l.rank[i],"get_transform");float p[2];
   void *pos=call(t,"get_anchoredPosition");std::memcpy(p,fn<void*(*)(void*)>(boot.runtime.object_unbox)(pos),sizeof(p));
   set_vector(t,"set_anchoredPosition",p[0],p[1]+shift);
   t=call(l.icon[i],"get_transform");pos=call(t,"get_anchoredPosition");std::memcpy(p,fn<void*(*)(void*)>(boot.runtime.object_unbox)(pos),sizeof(p));
   set_vector(t,"set_anchoredPosition",p[0],p[1]+shift);
  }
  const float top=height*0.5f;  // the old rows sit lower by half a row; the badge takes the top row
  put(l.bg_icon,-row_w*0.5f+icon*0.5f,top,icon,icon);
  put(l.bg_text,-row_w*0.5f+icon+gap+bg_w*0.5f,top,bg_w+2,line_h);
  height+=line_h;
 }
 void *panel_transform=call(l.panel,"get_transform");
 set_vector(panel_transform,"set_anchorMin",ax,ay);set_vector(panel_transform,"set_anchorMax",ax,ay);
 set_vector(panel_transform,"set_pivot",0.5f,owned?0.f:1.f);set_vector(panel_transform,"set_sizeDelta",width,height);
 set_vector(panel_transform,"set_anchoredPosition",x,owned?glyph_top+font*0.1f:glyph_bottom-font*0.2f);
 float one[3]={1,1,1};void *scale_args[]={one};call(panel_transform,"set_localScale",1,scale_args);
}

// The details screen shows the 3D Pokemon as a RawImage (a render texture) later in the same canvas
// as the card, so it covers anything on the card above the name. A nested canvas with override
// sorting one above the screen's canvas draws the panel after it.
void draw_in_front(const Line &l,void *anchor){
 void *canvas_type[]={class_type("UnityEngine","Canvas")};
 void *panel_transform=call(l.panel,"get_transform");
 // A canvas is drawn by the cameras whose culling mask has its GameObject's layer; the panel is a new
 // object on the Default layer, which the UI camera does not draw. Use the name label's layer.
 const int layer=unbox<int>(call(call(anchor,"get_gameObject"),"get_layer"));
 void *panel_object=call(panel_transform,"get_gameObject");
 if(unbox<int>(call(panel_object,"get_layer"))!=layer){
  void *layer_args[]={const_cast<int*>(&layer)};call(panel_object,"set_layer",1,layer_args);
  const int children=unbox<int>(call(panel_transform,"get_childCount"));
  for(int i=0;i<children&&i<16;i++){void *index[]={&i};void *child=call(call(panel_transform,"GetChild",1,index),"get_gameObject");call(child,"set_layer",1,layer_args);}
 }
 {
  // The screen's order is higher when the details screen opens over another screen (from the
  // Pokedex, say), and the panel is reused: so its order is set on every show, and only the canvas
  // itself is added once. The screen canvas is looked up from the panel's parent, because a lookup
  // from the panel would return its own nested canvas.
  static void *in_parent=nullptr,*add=nullptr;
  if(!in_parent)in_parent=overload("UnityEngine","Component","GetComponentInParent","System.Type");
  if(!add)add=overload("UnityEngine","GameObject","AddComponent","System.Type");
  void *canvas=invoke(get_component,panel_transform,canvas_type);
  void *parent=call(panel_transform,"get_parent");
  void *screen=invoke(in_parent,parent?parent:anchor,canvas_type);if(!screen)return;
  const int order=unbox<int>(call(screen,"get_sortingOrder"));
  if(!canvas){
   canvas=invoke(add,l.panel,canvas_type);require(canvas,"IV panel canvas");
   bool on=true;void *override_args[]={&on};call(canvas,"set_overrideSorting",1,override_args);
  }
  int above=order+1;
  if(unbox<int>(call(canvas,"get_sortingOrder"))!=above){void *order_args[]={&above};call(canvas,"set_sortingOrder",1,order_args);}
 }
 // The scroll view's RectMask2D cannot clip into a nested canvas and culls it instead, so the panel's
 // graphics opt out of masking (they stay on the card, above the name).
 void *graphic_type[]={class_type("UnityEngine.UI","MaskableGraphic")};
 static void *in_children=nullptr;
 if(!in_children)in_children=overload("UnityEngine","Component","GetComponentsInChildren","System.Type","System.Boolean");
 bool inactive=true;void *children_args[]={graphic_type[0],&inactive};
 if(void *list=invoke(in_children,panel_transform,children_args)){
  const uintptr_t n=*reinterpret_cast<uintptr_t*>(static_cast<char*>(list)+24);require(n<=32,"IV panel graphics");
  for(uintptr_t i=0;i<n;i++)if(void *g=*reinterpret_cast<void**>(static_cast<char*>(list)+32+i*8))set_bool(g,"set_maskable",false);
 }
}

// ---- encounter card ------------------------------------------------------------------------------
// The player's Candy and XL Candy for a family, read from the game's IPlayerService
// (PlayerService.GetCandyCountForPokemonFamily / GetXlCandyCountForPokemonFamily), resolved through the
// map scene's Zenject container as the other features do. Counts are re-read at most once a second (the
// panel is re-placed every 150 ms while the screen settles). No map scene or service yet: no row this time.
// A failing read hides the row; three failures in a row switch the row off for the process. Never faults
// the panel.
uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
struct CandyCache {int family=0,candy=-1,xl=-1;uint64_t at=0;} candy_cache;
bool candy_off=false,candy_announced=false;int candy_failures=0;
void *map_class=nullptr,*find_object=nullptr,*get_container=nullptr,*container_resolve=nullptr;
// The map scene's Zenject container; null while there is no map scene. Throws when the lookup methods
// cannot be resolved.
void *scene_container(){
 if(!container_resolve){
  void *map=class_of("Niantic.Holoholo","MapSceneContext");
  void *find=overload("UnityEngine","Object","FindObjectOfType","System.Type");
  void *container=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(class_of("Zenject","SceneContext"),"get_Container",0);
  require(container,"get_Container");
  void *resolve=overload("Zenject","DiContainer","Resolve","System.Type");
  map_class=map;find_object=find;get_container=container;container_resolve=resolve;
 }
 void *scene=pgr_scene_map(map_class,find_object);if(!scene)return nullptr;
 return invoke(get_container,scene);
}
// A game service (by its contract's namespace and name) from that container; null without a map scene.
void *service(const char *ns,const char *name){
 void *container=scene_container();if(!container)return nullptr;
 void *contract_type[]={class_type(ns,name)};
 return invoke(container_resolve,container,contract_type);
}
bool read_candy(int family,int &candy,int &xl){
 if(family<=0||candy_off)return false;
 const uint64_t now=clock_ms();
 if(candy_cache.family==family&&candy_cache.candy>=0&&now-candy_cache.at<1000){candy=candy_cache.candy;xl=candy_cache.xl;return true;}
 try{
  void *player=service("Niantic.Holoholo","IPlayerService");if(!player)return false;
  int f=family;void *args[]={&f};
  const int c=unbox<int>(call(player,"GetCandyCountForPokemonFamily",1,args));
  const int x=unbox<int>(call(player,"GetXlCandyCountForPokemonFamily",1,args));
  require(c>=0&&c<100000000&&x>=0&&x<100000000,"candy count");
  candy_cache={family,c,x,now};candy_failures=0;candy=c;xl=x;
  if(!candy_announced){candy_announced=true;status("candy","Candy row ready");}
  return true;
 }catch(const Failure &f){if(++candy_failures>=3){candy_off=true;status("candy",std::string("Candy row off: ")+f.where);}}
 catch(...){if(++candy_failures>=3){candy_off=true;status("candy","Candy row off: native failure");}}
 return false;
}
// The family for the candy row: PokemonProto.GetFamilyId(IGameMasterData). 0 when unreadable.
int32_t family_of(void *pokemon,void *game_master){
 if(faulted||busy||!pokemon||!game_master||candy_off)return 0;
 try{
  init();
  if(klass(pokemon)!=class_of("Holoholo.Rpc","PokemonProto"))return 0;
  void *args[]={game_master};
  const int family=unbox<int>(call(pokemon,"GetFamilyId",1,args));
  return family>0?family:0;
 }catch(...){return 0;}
}
// ---- the family's candy colors ---------------------------------------------------------------------
// As the details screen's PokemonCandyWidget / PokemonXlCandyWidget get them: the game's
// IPokemonCandySpritesService.FamilyColor(HoloPokemonFamilyId) returns an AssetRequest<CandyColor>
// (the colors are an addressable asset, loaded on first use). Its _assetPromise (Niantic.Promises.Promise)
// says completeCalled / errorCalled, and completedValue is the CandyColor {FamilyId, PrimaryColor,
// SecondaryColor}. One request is in flight at a time, for one family, held by a GC handle; results are
// kept per family for the process. A result is applied only to a card showing that family (show() and
// card_tick() look the family up when they paint), so a late answer never lands on another Pokemon's
// card. Errors, a 10 s wait, a missing service or member: that family keeps the generic colors.
struct Tint {float primary[4],secondary[4];};
const Tint kGenericTint={{244/255.f,247/255.f,252/255.f,1},{88/255.f,150/255.f,226/255.f,1}};
std::map<int,Tint> tints;std::set<int> tint_failed;
int pending_family=0;uintptr_t pending_request=0;uint64_t pending_since=0;bool tint_off=false,tint_announced=false;
int card_family=0;bool card_tint_wait=false;  // the shown card's family; true while it shows generic colors awaiting a result
// Gives our FamilyColor request back to the game and drops its root. Each FamilyColor call returns a new
// AssetRequest owned by the caller (the game's own candy widgets release theirs before asking again), so
// releasing ours balances our load; the colors already read are kept in `tints`. Release (or Dispose)
// is looked up by name on the request and any exception it throws is ignored.
void drop_pending(){
 if(pending_request){
  if(void *request=fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(pending_request)){
   for(const char *name:{"Release","Dispose"}){
    void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(fn<void*(*)(void*)>(boot.runtime.object_get_class)(request),name,0);
    if(m){void *ex=nullptr;fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,request,nullptr,&ex);break;}
   }
  }
  fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(pending_request);
 }
 pending_request=0;pending_family=0;
}
// The instance field `name` of `o` read into `out`; false when missing, static or (with type) of another type.
bool read_field(void *o,const char *name,void *out,const char *type=nullptr){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);
 if(!f||(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10))return false;
 if(type&&typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))!=type)return false;
 fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,out);return true;
}
void tint_failure(int family,const std::string &why){
 tint_failed.insert(family);drop_pending();
 static int logged=0;if(logged<5){++logged;status("candy-color","Family "+std::to_string(family)+" candy colors unavailable: "+why);}
}
// The family's colors once known (true), else starts or polls the request (false: use the generic colors).
bool family_tint(int family,Tint &out){
 if(family<=0||tint_off)return false;
 auto known=tints.find(family);if(known!=tints.end()){out=known->second;return true;}
 if(tint_failed.count(family))return false;
 try{
  if(pending_family!=family){
   drop_pending();
   void *sprites_service=service("Niantic.Holoholo.UI","IPokemonCandySpritesService");if(!sprites_service)return false;
   int f=family;void *args[]={&f};void *request=call(sprites_service,"FamilyColor",1,args);
   if(!request){tint_failure(family,"no request");return false;}
   pending_request=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(request,0);require(pending_request,"color request root");
   pending_family=family;pending_since=clock_ms();
  }
  void *request=fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(pending_request);
  if(!request){tint_failure(family,"request lost");return false;}
  void *promise=nullptr;if(!read_field(request,"_assetPromise",&promise)||!promise){tint_failure(family,"no promise");return false;}
  bool error=false,complete=false;
  if(!read_field(promise,"errorCalled",&error,"System.Boolean")||!read_field(promise,"completeCalled",&complete,"System.Boolean")){tint_failure(family,"promise state");return false;}
  if(error){tint_failure(family,"load failed");return false;}
  if(!complete){if(clock_ms()-pending_since>10000)tint_failure(family,"timed out");return false;}
  void *color=nullptr;if(!read_field(promise,"completedValue",&color)||!color){tint_failure(family,"no value");return false;}
  if(class_name(color)!="CandyColor"){tint_failure(family,"not a CandyColor");return false;}
  Tint t{};int got_family=0;
  if(!read_field(color,"PrimaryColor",t.primary,"UnityEngine.Color")||!read_field(color,"SecondaryColor",t.secondary,"UnityEngine.Color")){tint_failure(family,"color fields");return false;}
  read_field(color,"FamilyId",&got_family);
  for(float *c:{t.primary,t.secondary})for(int i=0;i<3;i++)if(!(c[i]>=0.f&&c[i]<=1.001f)){tint_failure(family,"color range");return false;}
  t.primary[3]=t.secondary[3]=1.f;
  if(got_family!=family){
   static int logged=0;if(logged<5){++logged;status("candy-color","Family "+std::to_string(family)+" got the colors of "+std::to_string(got_family)+" (the game's default)");}
  }
  tints[family]=t;drop_pending();out=t;
  if(!tint_announced){tint_announced=true;status("candy-color","Candy colors ready");}
  return true;
 }catch(const Failure &f){tint_off=true;drop_pending();status("candy-color",std::string("Candy colors off: ")+f.where);}
 catch(...){tint_off=true;drop_pending();status("candy-color","Candy colors off: native failure");}
 return false;
}
// Paints the card's two icons: body layers in the primary color, swirl layers in the secondary (the
// detail layer keeps its own colors).
void paint_tint(const Line &l,const Tint &t){
 for(void *const *icon:{l.candy_icon,l.xl_icon}){
  if(icon[0])set_color(icon[0],t.primary[0],t.primary[1],t.primary[2],1.f);
  if(icon[1])set_color(icon[1],t.secondary[0],t.secondary[1],t.secondary[2],1.f);
 }
}
// Every tick while the encounter card is shown (iv_display): paints the family's colors as soon as they
// arrive, if the card still shows that family. Cheap when nothing is pending.
void tint_tick(void *cp_text){
 if(!card_tint_wait||!ready||faulted||busy||!cp_text)return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 Tint t;
 if(!family_tint(card_family,t)){if(pending_family!=card_family)card_tint_wait=false;return;}
 card_tint_wait=false;
 try{const Line l=find_line(cp_text,cp_text);if(l.panel)paint_tint(l,t);}
 catch(const Failure &f){status("candy-color",std::string("Candy colors not painted: ")+f.where);}
 catch(...){}
}

// Game widget timing (see the widget check below) and small array helpers.
uint64_t game_diag_at=0,game_check_at=0;bool game_diag_done=false;int canvas_channels_before=-1;
void *components_in_children(void *component,const char *ns,const char *name,bool inactive){
 static void *in_children=nullptr;if(!in_children)in_children=overload("UnityEngine","Component","GetComponentsInChildren","System.Type","System.Boolean");
 void *a[]={class_type(ns,name),&inactive};return invoke(in_children,component,a);
}
uintptr_t array_length(void *a){return a?*reinterpret_cast<uintptr_t*>(static_cast<char*>(a)+24):0;}
void *array_at(void *a,uintptr_t i){return *reinterpret_cast<void**>(static_cast<char*>(a)+32+i*8);}

// ---- the game's own candy icons ----------------------------------------------------------------------
// The card shows the same Candy / XL Candy art as the catch summary (EncounterSummaryGuiController's
// pokemonCandyWidget / pokemonXlCandyWidget): instances of the game's PokemonCandyWidget and
// PokemonXlCandyWidget prefabs, which GlobalGuiInstaller holds in pokemonCandyWidgetPrefab /
// pokemonXlCandyWidgetPrefab (found once with Resources.FindObjectsOfTypeAll). They are made with the
// map scene's Zenject DiContainer.InstantiatePrefab(prefab, card) so the game injects their services, and
// colored with the widget's own ColorizeCandy(HoloPokemonFamilyId, false) (false: no Pokemon icon on the
// candy). The widget loads the family colors itself and drops its previous request when colored again,
// so a late answer never paints another family; it is colored again only when the card's family changes.
// The widgets themselves are kept on the card at zero scale: on MuMu (0.441.2) they stayed inactive with a
// zero rect however they were activated, so the card draws their art with its own Images instead. Each
// mirrors the widget's candyPrimaryImg[0]: its sprite (the XL widget has none: the art is the material's
// texture), its material (the widget swaps in a per-family copy of GeneralCandyMat, shader
// NianticCustom/UI/TriColorSplat, with the family colors once they load) and its color. The copy is
// refreshed on every show and every 200 ms for 5 s after it, so the colored material is picked up.
// Any failure switches the game icons off for the process; the drawn, tinted icons take their place.
const char *const kGameWidgetNames[]={"PGRazorGameCandy","PGRazorGameXl"};
const char *const kGameArtNames[]={"PGRazorGameCandyArt","PGRazorGameXlArt"};
uint64_t mirror_until=0,next_mirror=0;bool mirror_logged=false;
const char *const kWidgetClasses[]={"PokemonCandyWidget","PokemonXlCandyWidget"};
const char *const kWidgetTypes[]={"Niantic.Holoholo.UI.UIWidgets.PokemonCandyWidget","Niantic.Holoholo.UI.UIWidgets.PokemonXlCandyWidget"};
const char *const kPrefabFields[]={"pokemonCandyWidgetPrefab","pokemonXlCandyWidgetPrefab"};
uintptr_t game_prefabs[2]={},colored_widget[2]={};int colored_family[2]={0,0};
bool game_icons_off=false,game_icons_announced=false;int prefab_tries=0;uint64_t next_prefab_try=0;
void *handle_target(uintptr_t h){return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
void handle_free(uintptr_t &h){if(h)fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);h=0;}
// True once both prefabs are held. Looked for at most every 5 s, a dozen times, then given up.
bool load_prefabs(){
 if(handle_target(game_prefabs[0])&&handle_target(game_prefabs[1]))return true;
 const uint64_t now=clock_ms();if(now<next_prefab_try)return false;next_prefab_try=now+5000;
 if(++prefab_tries>12){game_icons_off=true;status("candy-icons","Game candy icons off: prefabs not found");return false;}
 void *find_all=overload("UnityEngine","Resources","FindObjectsOfTypeAll","System.Type");
 void *args[]={class_type("Niantic.Holoholo.UI","GlobalGuiInstaller")};
 void *list=invoke(find_all,nullptr,args);if(!list)return false;
 const uintptr_t n=*reinterpret_cast<uintptr_t*>(static_cast<char*>(list)+24);
 for(uintptr_t i=0;i<n&&i<16;i++){
  void *installer=*reinterpret_cast<void**>(static_cast<char*>(list)+32+i*8);if(!installer)continue;
  void *prefab[2]={nullptr,nullptr};
  for(int w=0;w<2;w++)read_field(installer,kPrefabFields[w],&prefab[w],kWidgetTypes[w]);
  if(!prefab[0]||!prefab[1])continue;
  for(int w=0;w<2;w++){handle_free(game_prefabs[w]);game_prefabs[w]=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(prefab[w],0);require(game_prefabs[w],"prefab root");}
  return true;
 }
 return false;
}
void *widget_type(int w){return class_type("Niantic.Holoholo.UI.UIWidgets",kWidgetClasses[w]);}
// The card's game widgets (made earlier), when the game icons are on. Never throws.
void find_game_widgets(void *panel_transform,Line &out){
 if(game_icons_off)return;
 try{
  for(int w=0;w<2;w++){
   if(void *t=child_named(panel_transform,kGameWidgetNames[w])){void *a[]={widget_type(w)};out.game[w]=invoke(get_component,t,a);}
   if(void *t=child_named(panel_transform,kGameArtNames[w])){void *a[]={class_type("UnityEngine.UI","Image")};out.game_art[w]=invoke(get_component,t,a);}
  }
 }catch(...){out.game[0]=out.game[1]=out.game_art[0]=out.game_art[1]=nullptr;}
}
// The widget's candy Image: candyPrimaryImg[0], else its first Image.
void *widget_image(void *widget){
 void *images=nullptr;
 if(read_field(widget,"candyPrimaryImg",&images,"UnityEngine.UI.Image[]")&&images&&array_length(images)>0)if(void *i=array_at(images,0))return i;
 void *graphics=components_in_children(widget,"UnityEngine.UI","Image",true);
 return array_length(graphics)?array_at(graphics,0):nullptr;
}
// Copies each widget's candy art onto the card's Image for it. True once both show the family-colored
// material: the widget's material is no longer the prefab's shared one (GeneralCandyMat).
bool mirror_art(const Line &l){
 bool colored=true;
 for(int w=0;w<2;w++){
  if(!l.game[w]||!l.game_art[w]){colored=false;continue;}
  void *src=widget_image(l.game[w]);if(!src){colored=false;continue;}
  void *prefab=handle_target(game_prefabs[w]);void *prefab_image=prefab?widget_image(prefab):nullptr;
  void *shared=prefab_image?call(prefab_image,"get_material"):nullptr;
  void *current=call(src,"get_material");if(!current||current==shared)colored=false;
  void *sprite=call(src,"get_sprite");if(call(l.game_art[w],"get_sprite")!=sprite){void *a[]={sprite};call(l.game_art[w],"set_sprite",1,a);}
  void *material=call(src,"get_material");if(call(l.game_art[w],"get_material")!=material){void *a[]={material};call(l.game_art[w],"set_material",1,a);}
  float c[4];std::memcpy(c,fn<void*(*)(void*)>(boot.runtime.object_unbox)(call(src,"get_color")),sizeof(c));
  set_color(l.game_art[w],c[0],c[1],c[2],c[3]<0.02f?1.f:c[3]);
 }
 return colored;
}
// Hides a widget's own drawing (its art is shown by the card's Image).
void hide_widget(void *widget){
 void *t=call(widget,"get_transform");float zero[3]={0,0,1};void *a[]={zero};call(t,"set_localScale",1,a);
 set_vector(t,"set_anchoredPosition",0,0);
}
// Whether the card's art Image has something to draw: a sprite, or a material with its own texture.
bool art_visible(void *art){
 if(!art||!unbox<bool>(call(call(art,"get_gameObject"),"get_activeInHierarchy")))return false;
 if(call(art,"get_sprite"))return true;
 void *m=call(art,"get_material");if(!m)return false;
 void *tex=call(m,"get_mainTexture");if(!tex)return false;
 return true;
}
// Settings a widget made from the prefab needs on the card: the card's layer (the prefab's own may not be
// drawn by this canvas's camera), every CanvasGroup opaque, Animators off (nothing triggers their show
// animation here, so the prefab's authored pose is kept), and the card canvas's extra shader channels
// (the candy material may read UV1-3, normals or tangents, which a canvas leaves out unless asked).
void prepare_widget(const Line &l,void *transform){
 const int layer=unbox<int>(call(call(l.panel,"get_gameObject"),"get_layer"));
 void *transforms=components_in_children(transform,"UnityEngine","Transform",true);
 for(uintptr_t i=0;i<array_length(transforms)&&i<64;i++)if(void *t=array_at(transforms,i)){void *a[]={const_cast<int*>(&layer)};call(call(t,"get_gameObject"),"set_layer",1,a);}
 void *groups=components_in_children(transform,"UnityEngine","CanvasGroup",true);
 for(uintptr_t i=0;i<array_length(groups)&&i<8;i++)if(void *g=array_at(groups,i)){float one=1.f;void *a[]={&one};call(g,"set_alpha",1,a);}
 void *animators=components_in_children(transform,"UnityEngine","Animator",true);
 for(uintptr_t i=0;i<array_length(animators)&&i<8;i++)if(void *a=array_at(animators,i))set_bool(a,"set_enabled",false);
 static void *in_parent=nullptr;if(!in_parent)in_parent=overload("UnityEngine","Component","GetComponentInParent","System.Type");
 void *canvas_args[]={class_type("UnityEngine","Canvas")};
 if(void *canvas=invoke(in_parent,call(l.panel,"get_transform"),canvas_args)){
  if(void *get=optional_method(canvas,"get_additionalShaderChannels",0)){
   const int before=unbox<int>(invoke(get,canvas));if(canvas_channels_before<0)canvas_channels_before=before;
   if((before&0x1f)!=0x1f)if(void *set=optional_method(canvas,"set_additionalShaderChannels",1)){int all=before|0x1f;void *a[]={&all};invoke(set,canvas,a);}
  }
 }
}
// Makes (once per card) and colors the game's two widgets; false when they cannot be used now.
bool game_icons(Line &l,int family){
 if(game_icons_off||family<=0)return false;
 try{
  if(!load_prefabs())return false;
  void *container=scene_container();if(!container)return false;
  static void *instantiate_prefab=nullptr,*in_children=nullptr,*colorize[2]={nullptr,nullptr};
  if(!instantiate_prefab){
   void *c0=overload("Niantic.Holoholo.UI.UIWidgets",kWidgetClasses[0],"ColorizeCandy","Holoholo.Rpc.HoloPokemonFamilyId","System.Boolean");
   void *c1=overload("Niantic.Holoholo.UI.UIWidgets",kWidgetClasses[1],"ColorizeCandy","Holoholo.Rpc.HoloPokemonFamilyId","System.Boolean");
   in_children=overload("UnityEngine","Component","GetComponentsInChildren","System.Type","System.Boolean");
   colorize[0]=c0;colorize[1]=c1;
   instantiate_prefab=overload("Zenject","DiContainer","InstantiatePrefab","UnityEngine.Object","UnityEngine.Transform");
  }
  void *panel_transform=call(l.panel,"get_transform");
  for(int w=0;w<2;w++){
   if(!l.game[w]){
    void *prefab=handle_target(game_prefabs[w]);require(prefab,"candy prefab");
    void *a[]={prefab,panel_transform};void *object=invoke(instantiate_prefab,container,a);require(object,"candy widget");
    void *name[]={managed_string(kGameWidgetNames[w])};call(object,"set_name",1,name);
    void *transform=call(object,"get_transform");
    void *type_args[]={widget_type(w)};l.game[w]=invoke(get_component,transform,type_args);require(l.game[w],"candy widget component");
    // The icons are decoration: taps go through to the game.
    bool inactive=true;void *graphics_args[]={class_type("UnityEngine.UI","Graphic"),&inactive};
    if(void *list=invoke(in_children,transform,graphics_args)){
     const uintptr_t n=*reinterpret_cast<uintptr_t*>(static_cast<char*>(list)+24);
     for(uintptr_t i=0;i<n&&i<32;i++)if(void *g=*reinterpret_cast<void**>(static_cast<char*>(list)+32+i*8))set_bool(g,"set_raycastTarget",false);
    }
    prepare_widget(l,transform);
    if(!game_diag_done&&!game_diag_at)game_diag_at=clock_ms()+1000;
    game_check_at=clock_ms()+2000;
   }
   if(handle_target(colored_widget[w])!=l.game[w]||colored_family[w]!=family){
    int f=family;bool icon=false;void *a[]={&f,&icon};invoke(colorize[w],l.game[w],a);
    // Fully opaque, as the catch summary shows it (the widget fades with set_Alpha).
    if(void *m=optional_method(l.game[w],"set_Alpha",1)){float one=1.f;void *alpha[]={&one};invoke(m,l.game[w],alpha);}
    handle_free(colored_widget[w]);colored_widget[w]=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new_weakref)(l.game[w],0);colored_family[w]=family;
    mirror_until=clock_ms()+15000;mirror_logged=false;  // copy until the colored material arrives
   }
  }
  for(int w=0;w<2;w++)if(!l.game_art[w]){
   l.game_art[w]=new_icon(panel_transform,kGameArtNames[w],-1);set_bool(l.game_art[w],"set_preserveAspect",true);
  }
  for(void *widget:l.game)set_active(widget,true);
  if(mirror_art(l))mirror_until=0;
  else if(!mirror_until){mirror_until=clock_ms()+15000;mirror_logged=false;}  // e.g. shown again after hide()
  if(!game_icons_announced){game_icons_announced=true;status("candy-icons","Game candy icons ready");}
  return true;
 }catch(const Failure &f){game_icons_off=true;status("candy-icons",std::string("Game candy icons off: ")+f.where);}
 catch(...){game_icons_off=true;status("candy-icons","Game candy icons off: native failure");}
 for(int w=0;w<2;w++){
  if(l.game[w]){try{set_active(l.game[w],false);}catch(...){}}
  if(l.game_art[w]){try{set_active(l.game_art[w],false);}catch(...){}}
 }
 return false;
}
// ---- game widget check ------------------------------------------------------------------------------
// About 1 s after the first game widget is placed, one "diag" status line describes both widgets (for
// tuning on a device); 2 s after any widget is made, the card checks that each shows something (an active,
// enabled Graphic with alpha, a sprite when it is an Image, a visible CanvasRenderer, a non-zero scale). If
// not, the game icons are switched off for the process and the drawn, tinted icons are shown instead.
std::string utf8(void *s){
 if(!s)return "null";
 const int n=fn<int(*)(void*)>(exp("string_length"))(s);if(n<0||n>256)return "?";
 const uint16_t *p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(s);std::string out;
 for(int i=0;i<n;i++){uint16_t c=p[i];out+=c<128?char(c):'?';}
 return out;
}
std::string object_name(void *o){if(!o)return "null";try{return utf8(call(o,"get_name"));}catch(...){return "?";}}
char fmt_buf[96];
const char *f2(float a,float b){std::snprintf(fmt_buf,sizeof(fmt_buf),"%.3g,%.3g",a,b);return fmt_buf;}
std::string describe_widget(void *widget,void *panel){
 std::string s;
 void *t=call(widget,"get_transform");void *go=call(widget,"get_gameObject");
 s+=object_name(go)+" act="+(unbox<bool>(call(go,"get_activeInHierarchy"))?"1":"0");
 s+=" layer="+std::to_string(unbox<int>(call(go,"get_layer")))+"/"+std::to_string(unbox<int>(call(call(panel,"get_gameObject"),"get_layer")));
 const float *r=nullptr;float rect[4];std::memcpy(rect,fn<void*(*)(void*)>(boot.runtime.object_unbox)(call(t,"get_rect")),sizeof(rect));r=rect;
 s+=std::string(" rect=")+f2(r[2],r[3]);
 float v3[3];std::memcpy(v3,fn<void*(*)(void*)>(boot.runtime.object_unbox)(call(t,"get_localScale")),sizeof(v3));s+=std::string(" ls=")+f2(v3[0],v3[1]);
 std::memcpy(v3,fn<void*(*)(void*)>(boot.runtime.object_unbox)(call(t,"get_lossyScale")),sizeof(v3));s+=std::string(" lossy=")+f2(v3[0],v3[1]);
 float p[2];std::memcpy(p,fn<void*(*)(void*)>(boot.runtime.object_unbox)(call(t,"get_anchoredPosition")),sizeof(p));s+=std::string(" pos=")+f2(p[0],p[1]);
 if(void *groups=components_in_children(widget,"UnityEngine","CanvasGroup",true)){for(uintptr_t i=0;i<array_length(groups)&&i<4;i++)if(void *g=array_at(groups,i)){char b[32];std::snprintf(b,sizeof(b)," cg=%.2f",unbox<float>(call(g,"get_alpha")));s+=b;}}
 if(void *animators=components_in_children(widget,"UnityEngine","Animator",true)){s+=" anim="+std::to_string(array_length(animators));}
 s+=" [";
 if(void *graphics=components_in_children(widget,"UnityEngine.UI","Graphic",true)){
  for(uintptr_t i=0;i<array_length(graphics)&&i<8;i++){
   void *g=array_at(graphics,i);if(!g)continue;
   std::string e=object_name(call(g,"get_gameObject"));
   try{
    float c[4];std::memcpy(c,fn<void*(*)(void*)>(boot.runtime.object_unbox)(call(g,"get_color")),sizeof(c));
    char b[64];std::snprintf(b,sizeof(b)," en=%d act=%d a=%.2f",unbox<bool>(call(g,"get_enabled"))?1:0,unbox<bool>(call(call(g,"get_gameObject"),"get_activeInHierarchy"))?1:0,c[3]);e+=b;
    if(optional_method(g,"get_sprite",0))e+=" spr="+object_name(call(g,"get_sprite"));
    else e+=" tex="+object_name(call(g,"get_mainTexture"));
    void *m=call(g,"get_material");e+=" mat="+object_name(m);if(m)e+="/"+object_name(call(m,"get_shader"));
    void *cr=call(g,"get_canvasRenderer");
    if(cr){std::snprintf(b,sizeof(b)," cull=%d cra=%.2f",unbox<bool>(call(cr,"get_cull"))?1:0,unbox<float>(call(cr,"GetAlpha")));e+=b;}
   }catch(...){e+=" ?";}
   s+=e+";";
  }
 }
 s+="]";
 return s;
}
std::string describe_art(void *art){
 if(!art)return " art=none";
 std::string s=std::string(" art act=")+(unbox<bool>(call(call(art,"get_gameObject"),"get_activeInHierarchy"))?"1":"0");
 float rect[4];std::memcpy(rect,fn<void*(*)(void*)>(boot.runtime.object_unbox)(call(call(art,"get_transform"),"get_rect")),sizeof(rect));
 s+=std::string(" rect=")+f2(rect[2],rect[3]);
 s+=" spr="+object_name(call(art,"get_sprite"));
 void *m=call(art,"get_material");s+=" mat="+object_name(m);
 if(m){s+="/"+object_name(call(m,"get_shader"));s+=" tex="+object_name(call(m,"get_mainTexture"));}
 float c[4];std::memcpy(c,fn<void*(*)(void*)>(boot.runtime.object_unbox)(call(art,"get_color")),sizeof(c));
 char b[32];std::snprintf(b,sizeof(b)," a=%.2f",c[3]);return s+b;
}
// Shows the drawn icons in place of the game widgets on this card.
void use_drawn_icons(const Line &l){
 for(void *w:l.game)if(w)set_active(w,false);
 for(void *a:l.game_art)if(a)set_active(a,false);
 bool row=false;if(l.candy_text)row=unbox<bool>(call(call(l.candy_text,"get_gameObject"),"get_activeSelf"));
 if(!row)return;
 for(int k=0;k<3;k++){set_active(l.candy_icon[k],true);set_active(l.xl_icon[k],true);}
 Tint t=kGenericTint;const bool known=family_tint(card_family,t);paint_tint(l,t);card_tint_wait=!known&&pending_family==card_family;
}
// Every tick while the encounter card is shown (iv_display): the widget diagnostic and check above, then
// the drawn icons' colors once they have loaded (if the card still shows that family).
void card_tick(void *cp_text){
 if(!ready||faulted||busy||!cp_text)return;
 const uint64_t now=clock_ms();
 const bool diag_due=game_diag_at&&now>=game_diag_at,check_due=game_check_at&&now>=game_check_at;
 if(diag_due||check_due){
  struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
  if(diag_due)game_diag_at=0;
  if(check_due)game_check_at=0;
  Line l;
  try{l=find_line(cp_text,cp_text);}
  catch(const Failure &f){status("candy-icons",std::string("Game candy icons check skipped: ")+f.where);return;}
  catch(...){status("candy-icons","Game candy icons check skipped: native failure");return;}
  if(!l.panel){status("candy-icons","Game candy icons check skipped: no card");return;}
  if(diag_due&&!game_diag_done){
   game_diag_done=true;std::string s="diag canvasCh="+std::to_string(canvas_channels_before);
   for(int w=0;w<2;w++){
    if(!l.game[w])continue;
    try{s+=" | "+describe_widget(l.game[w],l.panel)+describe_art(l.game_art[w]);}catch(const Failure &f){s+=std::string(" | ? ")+f.where;}catch(...){s+=" | ?";}
   }
   if(s.size()>1500)s.resize(1500);
   for(char &c:s)if(c=='"'||c=='\\')c='\'';
   status("candy-icons",s);
  }
  if(check_due&&!game_icons_off){
   std::string bad;
   for(int w=0;w<2;w++){bool ok=false;try{mirror_art(l);ok=l.game[w]&&art_visible(l.game_art[w]);}catch(...){ok=false;}if(!ok)bad+=w?" XL":" Candy";}
   if(!bad.empty()){
    game_icons_off=true;status("candy-icons","Game candy icons not visible ("+bad.substr(1)+"); drawn icons used");
    try{use_drawn_icons(l);}catch(...){}
   }else status("candy-icons","Game candy icons visible");
  }
  return;
 }
 // The widgets' colored material arrives after they are colored: keep copying until both show it, at most
 // 15 s after the last coloring (then logged once; the card keeps the uncolored art).
 if(mirror_until&&!game_icons_off&&now>=next_mirror){
  next_mirror=now+200;
  struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
  bool done=false;
  try{const Line l=find_line(cp_text,cp_text);if(l.panel)done=mirror_art(l);}catch(...){}
  if(done)mirror_until=0;
  else if(now>=mirror_until){
   mirror_until=0;
   if(!mirror_logged){mirror_logged=true;status("candy-icons","Game candy colors not applied after 15 s");}
  }
  return;
 }
 tint_tick(cp_text);
}

// Adds the rule, the two icons and the two counts to a card that lacks them.
void add_candy_pieces(Line &l){
 void *panel_transform=call(l.panel,"get_transform");
 if(!l.rule){l.rule=new_icon(panel_transform,kRuleName,-1);set_color(l.rule,1.f,1.f,1.f,0.35f);}
 for(int k=0;k<3;k++){
  if(!l.candy_icon[k])l.candy_icon[k]=new_icon(panel_transform,kCandyIconNames[k],kCandySprite+k);else use_sprite(l.candy_icon[k],kCandySprite+k);
  if(!l.xl_icon[k])l.xl_icon[k]=new_icon(panel_transform,kXlIconNames[k],kXlSprite+k);else use_sprite(l.xl_icon[k],kXlSprite+k);
 }
 for(int i=0;i<2;i++){
  void *&text=i?l.xl_text:l.candy_text;if(text)continue;
  void *copy_args[]={l.text,panel_transform};void *t=invoke(instantiate,nullptr,copy_args);require(t&&klass(t)==klass(l.text),"candy text copy");
  void *name[]={managed_string(i?kXlTextName:kCandyTextName)};call(call(t,"get_gameObject"),"set_name",1,name);text=t;
 }
}
// The card's fill: the 9-sliced rounded sprite, dark and see-through, or the pink-to-green gradient for a
// special background. The corner radius follows the card's height (pixelsPerUnitMultiplier scales the
// slice border, which is in sprite pixels at 100 per unit).
void style_card(const Line &l,bool background,float height,int font,const float *tone){
 void *image_type[]={class_type("UnityEngine.UI","Image")};
 void *image=invoke(get_component,call(l.panel,"get_transform"),image_type);require(image,"card image");
 // Without the card art (it could not be made) the fill is a plain rectangle in the same colors.
 static bool art_off=false;
 if(!art_off){
  try{
   use_sprite(image,background?kCardBgSprite:kCardSprite);
   if(unbox<int>(call(image,"get_type"))!=1){int sliced=1;void *a[]={&sliced};call(image,"set_type",1,a);}
  }catch(const Failure &f){art_off=true;status("card",std::string("Card art off: ")+f.where);}
 }
 if(art_off&&call(image,"get_sprite")){void *a[]={nullptr};call(image,"set_sprite",1,a);}
 if(background)set_color(image,1.f,1.f,1.f,0.86f);
 else if(tone)set_color(image,tone[0],tone[1],tone[2],tone[3]<0.45f?0.45f:tone[3]>0.85f?0.85f:tone[3]);  // the nameplate's own tone
 else set_color(image,0.10f,0.12f,0.15f,0.62f);
 float reference=100.f;
 if(void *canvas=call(image,"get_canvas"))if(void *m=optional_method(canvas,"get_referencePixelsPerUnit",0)){const float r=unbox<float>(invoke(m,canvas));if(r>0.f&&r<10000.f)reference=r;}
 float radius=height*0.42f;if(radius>font*1.6f)radius=font*1.6f;if(radius<2.f)radius=2.f;
 float multiplier=float(pgr_encounter_card_art::card_border)*reference/(100.f*radius);
 if(void *m=optional_method(image,"set_pixelsPerUnitMultiplier",1)){void *a[]={&multiplier};invoke(m,image,a);}
}
// The game's nameplate pill ("(ball) Meowth / CP 54"), as a rectangle in the CP label's local space, so
// the card can hang directly under it at the same width and read as its continuation. The pill is the
// largest active, visible Image under the EncounterNameplate whose rectangle holds the centers of both
// the name and the CP labels (and is not part of the card). Without one, the rectangle around the two
// labels, padded, stands in. ok=false when not even the labels can be measured: the card then hangs
// under the CP label as before.
struct Plate {bool ok=false,from_image=false;float l=0,r=0,b=0,t=0;float color[4]={0,0,0,0};};
bool plate_announced=false;
// The four world corners of a UI component's RectTransform, in `local`'s space: x/y min and max.
bool local_rect(void *component,void *local,float out[4]){
 static void *inverse=nullptr;if(!inverse)inverse=overload("UnityEngine","Transform","InverseTransformPoint","UnityEngine.Vector3");
 void *corners=fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(class_of("UnityEngine","Vector3"),4);require(corners,"corners");
 void *rect=call(component,"get_transform");void *a[]={corners};call(rect,"GetWorldCorners",1,a);
 float xmin=1e30f,xmax=-1e30f,ymin=1e30f,ymax=-1e30f;
 for(int i=0;i<4;i++){
  float world[3];std::memcpy(world,static_cast<char*>(corners)+32+i*12,sizeof(world));
  void *p[]={world};void *boxed=invoke(inverse,local,p);float v[3];std::memcpy(v,fn<void*(*)(void*)>(boot.runtime.object_unbox)(boxed),sizeof(v));
  if(!(v[0]==v[0])||!(v[1]==v[1]))return false;
  if(v[0]<xmin)xmin=v[0];if(v[0]>xmax)xmax=v[0];if(v[1]<ymin)ymin=v[1];if(v[1]>ymax)ymax=v[1];
 }
 out[0]=xmin;out[1]=xmax;out[2]=ymin;out[3]=ymax;return xmax>=xmin&&ymax>=ymin&&xmax-xmin<1e6f&&ymax-ymin<1e6f;
}
Plate find_plate(void *cp_text,void *panel,int font,const float cp_glyphs[4]){
 Plate out;
 static void *in_parent=nullptr,*in_children=nullptr,*plate_class=nullptr,*name_field=nullptr;static bool tried=false;
 if(!tried){
  tried=true;
  in_parent=overload("UnityEngine","Component","GetComponentInParent","System.Type");
  in_children=overload("UnityEngine","Component","GetComponentsInChildren","System.Type","System.Boolean");
  plate_class=class_of("Niantic.Holoholo.Encounter","EncounterNameplate");
  void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(plate_class,"nameText");
  if(f&&!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)&&typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))=="UnityEngine.UI.Text")name_field=f;
 }
 if(!plate_class||!in_parent||!in_children)return out;  // a first lookup failed: no nameplate placement
 void *local=call(cp_text,"get_transform");
 void *type_args[]={fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(plate_class))};
 void *plate=invoke(in_parent,cp_text,type_args);if(!plate||klass(plate)!=plate_class)return out;
 // The labels: the CP glyphs (measured by the caller) and the name label's rectangle.
 float labels[4]={cp_glyphs[0],cp_glyphs[1],cp_glyphs[2],cp_glyphs[3]};
 float name_c[2]={(cp_glyphs[0]+cp_glyphs[1])*0.5f,(cp_glyphs[2]+cp_glyphs[3])*0.5f};bool have_name=false;
 if(name_field){
  void *name=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(plate,name_field,&name);
  float n[4];
  if(name&&unbox<bool>(call(call(name,"get_gameObject"),"get_activeInHierarchy"))&&local_rect(name,local,n)){
   // The name label's rectangle can be wider than its glyphs; its center is what matters.
   have_name=true;name_c[0]=(n[0]+n[1])*0.5f;name_c[1]=(n[2]+n[3])*0.5f;
   const float half=unbox<float>(call(name,"get_preferredWidth"))*0.5f;
   const float nl=n[1]-n[0]>half*2?name_c[0]-half:n[0],nr=n[1]-n[0]>half*2?name_c[0]+half:n[1];
   if(nl<labels[0])labels[0]=nl;if(nr>labels[1])labels[1]=nr;if(n[2]<labels[2])labels[2]=n[2];if(n[3]>labels[3])labels[3]=n[3];
  }
 }
 const float cp_c[2]={(cp_glyphs[0]+cp_glyphs[1])*0.5f,(cp_glyphs[2]+cp_glyphs[3])*0.5f};
 const float labels_w=labels[1]-labels[0],labels_h=labels[3]-labels[2];
 void *image_type=class_type("UnityEngine.UI","Image");
 bool inactive=false;void *children_args[]={image_type,&inactive};
 void *panel_transform=panel?call(panel,"get_transform"):nullptr;
 float best_area=0;
 if(void *list=invoke(in_children,plate,children_args)){
  const uintptr_t n=*reinterpret_cast<uintptr_t*>(static_cast<char*>(list)+24);
  for(uintptr_t i=0;i<n&&i<64;i++){
   void *image=*reinterpret_cast<void**>(static_cast<char*>(list)+32+i*8);if(!image)continue;
   void *t=call(image,"get_transform");
   if(panel_transform){void *a[]={panel_transform};if(unbox<bool>(call(t,"IsChildOf",1,a)))continue;}
   if(!unbox<bool>(call(image,"get_enabled")))continue;
   float c[4];std::memcpy(c,fn<void*(*)(void*)>(boot.runtime.object_unbox)(call(image,"get_color")),sizeof(c));
   if(c[3]<0.05f)continue;
   float r[4];if(!local_rect(image,local,r))continue;
   const float w=r[1]-r[0],h=r[3]-r[2];
   auto holds=[&](const float p[2]){return p[0]>=r[0]&&p[0]<=r[1]&&p[1]>=r[2]&&p[1]<=r[3];};
   if(!holds(cp_c)||(have_name&&!holds(name_c)))continue;
   if(w<labels_w*0.8f||w>labels_w*3.f+font*6.f||h>labels_h*4.f+font*4.f)continue;  // not a full-screen layer
   if(w*h>best_area){best_area=w*h;out.ok=true;out.from_image=true;out.l=r[0];out.r=r[1];out.b=r[2];out.t=r[3];std::memcpy(out.color,c,sizeof(c));}
  }
 }
 if(!out.ok&&labels_w>0){out.ok=true;out.l=labels[0]-font*0.9f;out.r=labels[1]+font*0.9f;out.b=labels[2]-font*0.3f;out.t=labels[3]+font*0.3f;}
 if(out.ok&&!plate_announced){
  plate_announced=true;char msg[160];
  std::snprintf(msg,sizeof(msg),"Card under nameplate (%s, %.0fx%.0f)",out.from_image?"pill":"labels",out.r-out.l,out.t-out.b);
  status("plate",msg);
 }
 return out;
}
// The card's rows from the top: [background icon] line; the PvP crests and ranks (format 4); a rule and
// the candy row. Hung directly under the game's nameplate pill at its width (find_plate), or under the
// CP label's glyphs when the nameplate cannot be measured.
void place_card(void *cp_text,const Line &l,const bool shown[3],bool background,bool candy,bool game){
 const int label_font=unbox<int>(call(cp_text,"get_fontSize"));
 int font=int(label_font*0.5f);if(font<10)font=10;if(font>40)font=40;
 {void *a[]={&font};call(l.text,"set_fontSize",1,a);}
 const bool pvp=shown[0]||shown[1]||shown[2];
 for(int i=0;i<3;i++)if(shown[i]){void *a[]={&font};call(l.rank[i],"set_fontSize",1,a);}
 if(candy){void *a[]={&font};call(l.candy_text,"set_fontSize",1,a);call(l.xl_text,"set_fontSize",1,a);}
 const float glyph_w=unbox<float>(call(cp_text,"get_preferredWidth")),glyph_h=unbox<float>(call(cp_text,"get_preferredHeight"));
 int alignment=4;if(void *m=optional_method(cp_text,"get_alignment",0))alignment=unbox<int>(invoke(m,cp_text));
 if(alignment<0||alignment>8)alignment=4;
 const int column=alignment%3,row=alignment/3;
 const float ax=column*0.5f,ay=row==0?1.f:row==1?0.5f:0.f;
 const float x=column==0?glyph_w*0.5f:column==2?-glyph_w*0.5f:0.f;
 const float glyph_bottom=row==0?-glyph_h:row==1?-glyph_h*0.5f:0.f;
 const float line_h=font*1.3f,pad_x=font*0.9f,pad_y=font*0.3f;
 const float text_w=unbox<float>(call(l.text,"get_preferredWidth"));
 const float bg_icon=background?font*1.15f:0.f,bg_gap=background?font*0.3f:0.f,row1_w=bg_icon+bg_gap+text_w;
 float content_w=row1_w;
 // PvP row widths.
 const float crest=font*1.25f,crest_gap=font*0.25f,spacing=font*0.7f;
 float rank_w[3]={0,0,0},pvp_w=0;
 if(pvp){int count=0;for(int i=0;i<3;i++)if(shown[i]){rank_w[i]=unbox<float>(call(l.rank[i],"get_preferredWidth"));pvp_w+=(count?spacing:0.f)+crest+crest_gap+rank_w[i];++count;}}
 if(pvp_w>content_w)content_w=pvp_w;
 // Candy row widths.
 const float candy_icon=font*1.25f,candy_gap=font*0.25f,candy_spacing=font*1.1f;
 float candy_w=0,count_w[2]={0,0};
 if(candy){
  count_w[0]=unbox<float>(call(l.candy_text,"get_preferredWidth"));count_w[1]=unbox<float>(call(l.xl_text,"get_preferredWidth"));
  candy_w=candy_icon*2+candy_gap*2+count_w[0]+count_w[1]+candy_spacing;
  if(candy_w>content_w)content_w=candy_w;
 }
 const int rows=pvp?2:1;
 // The CP glyphs' left edge and bottom, relative to the anchor point (the label rect at ax, ay); find_plate
 // works in the label's local space (origin at its pivot), so they are shifted by the anchor point.
 const float glyph_left=x-glyph_w*0.5f;
 float anchor_local[2]={0,0};
 {
  void *label_rect=call(cp_text,"get_transform");
  float rect[4];std::memcpy(rect,fn<void*(*)(void*)>(boot.runtime.object_unbox)(call(label_rect,"get_rect")),sizeof(rect));  // x, y, width, height
  anchor_local[0]=rect[0]+rect[2]*ax;anchor_local[1]=rect[1]+rect[3]*ay;
 }
 const float glyphs_local[4]={glyph_left+anchor_local[0],glyph_left+glyph_w+anchor_local[0],glyph_bottom+anchor_local[1],glyph_bottom+glyph_h+anchor_local[1]};
 Plate plate;
 try{plate=find_plate(cp_text,l.panel,font,glyphs_local);}
 catch(const Failure &f){plate=Plate{};if(!plate_announced){plate_announced=true;status("plate",std::string("Nameplate not measured: ")+f.where);}}
 float width=content_w+pad_x*2;if(plate.ok&&plate.r-plate.l>width)width=plate.r-plate.l;
 const float height=pad_y*2+line_h*rows+(candy?font*0.45f+line_h:0.f);
 float y=height*0.5f-pad_y-line_h*0.5f;
 const float x0=-row1_w*0.5f;
 if(background)put(l.bg_icon,x0+bg_icon*0.5f,y,bg_icon,bg_icon);
 put(l.text,x0+bg_icon+bg_gap+text_w*0.5f,y,text_w+2,line_h);
 if(pvp){
  y-=line_h;float at=-pvp_w*0.5f;int count=0;
  for(int i=0;i<3;i++)if(shown[i]){
   if(count++)at+=spacing;
   put(l.icon[i],at+crest*0.5f,y,crest,crest);at+=crest+crest_gap;
   put(l.rank[i],at+rank_w[i]*0.5f,y,rank_w[i]+2,line_h);at+=rank_w[i];
  }
 }
 if(candy){
  const float rule_y=y-line_h*0.5f-font*0.2f;
  float rule_h=font*0.07f;if(rule_h<1.f)rule_h=1.f;
  put(l.rule,0,rule_y,width-pad_x,rule_h);
  const float cy=rule_y-font*0.25f-line_h*0.5f;float at=-candy_w*0.5f;
  if(game){hide_widget(l.game[0]);put(l.game_art[0],at+candy_icon*0.5f,cy,candy_icon,candy_icon);}
  for(void *layer:l.candy_icon)put(layer,at+candy_icon*0.5f,cy,candy_icon,candy_icon);  // also placed while hidden (fallback)
  at+=candy_icon+candy_gap;
  put(l.candy_text,at+count_w[0]*0.5f,cy,count_w[0]+2,line_h);at+=count_w[0]+candy_spacing;
  if(game){hide_widget(l.game[1]);put(l.game_art[1],at+candy_icon*0.5f,cy,candy_icon,candy_icon);}
  for(void *layer:l.xl_icon)put(layer,at+candy_icon*0.5f,cy,candy_icon,candy_icon);
  at+=candy_icon+candy_gap;
  put(l.xl_text,at+count_w[1]*0.5f,cy,count_w[1]+2,line_h);
 }
 style_card(l,background,height,font,plate.from_image?plate.color:nullptr);
 void *panel_transform=call(l.panel,"get_transform");
 set_vector(panel_transform,"set_pivot",0.5f,1.f);set_vector(panel_transform,"set_sizeDelta",width,height);
 if(plate.ok){
  // Anchored at the label's pivot, so the anchored position is in the label's local space.
  float pivot[2];std::memcpy(pivot,fn<void*(*)(void*)>(boot.runtime.object_unbox)(call(call(cp_text,"get_transform"),"get_pivot")),sizeof(pivot));
  set_vector(panel_transform,"set_anchorMin",pivot[0],pivot[1]);set_vector(panel_transform,"set_anchorMax",pivot[0],pivot[1]);
  set_vector(panel_transform,"set_anchoredPosition",(plate.l+plate.r)*0.5f,plate.b-font*0.12f);
 }else{
  set_vector(panel_transform,"set_anchorMin",ax,ay);set_vector(panel_transform,"set_anchorMax",ax,ay);
  set_vector(panel_transform,"set_anchoredPosition",x,glyph_bottom-font*0.25f);
 }
 float one[3]={1,1,1};void *scale_args[]={one};call(panel_transform,"set_localScale",1,scale_args);
}

bool show(bool owned,void *cp_text,int32_t level_half,int atk,int def,int sta,const PgrPvpBest *pvp,bool background,int32_t family){
 if(faulted||busy||!cp_text)return false;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 try{
  init();
  void *anchor=anchor_of(owned,cp_text);
  // A panel left on the CP label (an earlier placement) is hidden once the name label holds it.
  if(anchor!=cp_text){const Line old=find_line(cp_text,cp_text);if(old.panel){bool off=false;void *a[]={&off};call(old.panel,"SetActive",1,a);}}
  Line l=find_line(anchor,cp_text);
  if(!l.panel)l=create_line(cp_text,anchor,owned);
  const int fmt=format(owned);
  bool shown[3]={false,false,false};
  for(int i=0;i<3;i++){
   shown[i]=fmt==4&&pvp&&pvp->rank[i]>0;
   if(!shown[i]){set_active(l.rank[i],false);set_active(l.icon[i],false);continue;}
   add_pvp_pieces(l,i);
   std::string rank="#"+std::to_string(pvp->rank[i]);
   if(pvp->species[i][0])rank+=std::string(" ")+pvp->species[i];
   void *rank_args[]={managed_string("<color="+std::string(owned?kLeagueColor[i]:kCardLeagueColor[i])+">"+rank+"</color>")};call(l.rank[i],"set_text",1,rank_args);
   set_active(l.rank[i],true);set_active(l.icon[i],true);
  }
  void *args[]={managed_string(line(level_half,atk,def,sta,fmt,!owned))};call(l.text,"set_text",1,args);
  if(owned){
   if(background){add_background_pieces(l);set_active(l.bg_text,true);set_active(l.bg_icon,true);}
   else{set_active(l.bg_text,false);set_active(l.bg_icon,false);}
   place(cp_text,anchor,l,owned,shown,background);
  }else{
   // The card: the gradient fill and the landscape icon mark a background (no badge text).
   set_active(l.bg_text,false);
   if(background){if(!l.bg_icon)l.bg_icon=new_icon(call(l.panel,"get_transform"),kBgIconName,3);else use_sprite(l.bg_icon,3);}
   set_active(l.bg_icon,background);
   int candy=0,xl=0;bool candy_row=read_candy(family,candy,xl),game=false;
   if(candy_row){
    try{
     add_candy_pieces(l);
     void *candy_args[]={managed_string(std::to_string(candy))};call(l.candy_text,"set_text",1,candy_args);
     void *xl_args[]={managed_string(std::to_string(xl))};call(l.xl_text,"set_text",1,xl_args);
     game=game_icons(l,family);card_family=family;
     if(game)card_tint_wait=false;
     else{Tint tint=kGenericTint;const bool known=family_tint(family,tint);
      paint_tint(l,tint);card_family=family;card_tint_wait=!known&&pending_family==family;}
    }catch(const Failure &f){candy_row=false;candy_off=true;status("candy",std::string("Candy row off: ")+f.where);}
   }
   for(void *piece:{l.rule,l.candy_text,l.xl_text})set_active(piece,candy_row);
   for(int k=0;k<3;k++){set_active(l.candy_icon[k],candy_row&&!game);set_active(l.xl_icon[k],candy_row&&!game);}
   if(!game_icons_off){for(void *widget:l.game)set_active(widget,candy_row&&game);for(void *art:l.game_art)set_active(art,candy_row&&game);}
   place_card(cp_text,l,shown,background,candy_row,game);
  }
  if(owned&&anchor!=cp_text)draw_in_front(l,anchor);
  bool on=true;void *active[]={&on};call(l.panel,"SetActive",1,active);
  if(!announced||(owned&&!announced_owned)){announced=true;if(owned)announced_owned=true;
   status("ready",std::string("IV panel shown (")+class_name(cp_text)+(owned?anchor!=cp_text?", above name":", above CP":"")+")");}
  return true;
 }catch(const Failure &f){faulted=true;status("error",std::string("IV panel stopped: ")+f.where);}
 catch(...){faulted=true;status("error","IV panel stopped: native failure");}
 return false;
}
void hide(void *cp_text){
 if(!ready||busy||!cp_text)return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 // A candy color request still loading for this card is given back; the next card asks again.
 card_tint_wait=false;drop_pending();mirror_until=0;
 try{
  for(void *anchor:{cp_text,name_label(cp_text)}){
   if(!anchor)continue;
   const Line l=find_line(anchor,cp_text);
   if(l.panel){bool off=false;void *active[]={&off};call(l.panel,"SetActive",1,active);}
  }
 }catch(const Failure &f){faulted=true;status("error",std::string("IV panel stopped: ")+f.where);}
 catch(...){faulted=true;status("error","IV panel stopped: native failure");}
}
bool available(){
 if(faulted||busy)return false;
 try{init();return true;}
 catch(const Failure &f){faulted=true;status("error",std::string("IV panel unavailable: ")+f.where);}
 catch(...){faulted=true;status("error","IV panel unavailable: native failure");}
 return false;
}
// The game's own checks: PokemonDisplayProto.HasLocationCard (location and special backgrounds) and
// IsNaturalArtPokemon (natural-art backgrounds). Read failures are "no background", never a fault.
bool has_background(void *pokemon){
 if(faulted||!pokemon)return false;
 try{
  init();
  static void *display_f=nullptr;
  if(!display_f){
   display_f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(class_of("Holoholo.Rpc","PokemonProto"),"pokemonDisplay_");
   require(display_f,"pokemonDisplay_");
  }
  if(klass(pokemon)!=class_of("Holoholo.Rpc","PokemonProto"))return false;
  void *display=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(pokemon,display_f,&display);
  if(!display)return false;
  return unbox<bool>(call(display,"get_HasLocationCard"))||unbox<bool>(call(display,"get_IsNaturalArtPokemon"));
 }catch(...){return false;}
}
// The details screen's action menu (the round menu button) is a full-screen layer in the screen's own
// canvas, and the panel's nested canvas is drawn above that canvas: so the panel is switched off (its
// canvas, not the object, which the placement keeps active) while the menu shows. The menu's entries sit
// under a CanvasGroup that fades from 0 to 1 as it opens and back as it closes (seen on 0.441.0).
void menu_sync(void *cp_text){
 if(!ready||faulted||busy||!cp_text)return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 static void *in_parent=nullptr,*gui_class=nullptr,*entry_field=nullptr;static bool tried=false;
 try{
  if(!tried){
   tried=true;
   in_parent=overload("UnityEngine","Component","GetComponentInParent","System.Type");
   gui_class=class_of("Niantic.Holoholo.UI.Pokemon","PokemonInfoGuiController");
   void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(gui_class,"actionMenuItemsButton");
   if(f&&!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)&&typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))=="UnityEngine.GameObject")entry_field=f;
   if(!entry_field)status("menu","action menu state unavailable");
  }
  if(!entry_field)return;
  void *name=name_label(cp_text);if(!name)return;
  const Line l=find_line(name,cp_text);if(!l.panel)return;
  void *canvas_type[]={class_type("UnityEngine","Canvas")};
  void *canvas=invoke(get_component,call(l.panel,"get_transform"),canvas_type);if(!canvas)return;
  void *type_args[]={fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(gui_class))};
  void *gui=invoke(in_parent,cp_text,type_args);if(!gui||klass(gui)!=gui_class)return;
  void *entry=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(gui,entry_field,&entry);if(!entry)return;
  void *group_type[]={class_type("UnityEngine","CanvasGroup")};
  void *group=invoke(in_parent,call(entry,"get_transform"),group_type);if(!group)return;
  const bool open=unbox<float>(call(group,"get_alpha"))>0.02f;
  if(unbox<bool>(call(canvas,"get_enabled"))==open)set_bool(canvas,"set_enabled",!open);
 }catch(const Failure &f){entry_field=nullptr;status("menu",std::string("action menu check stopped: ")+f.where);}
 catch(...){entry_field=nullptr;status("menu","action menu check stopped: native failure");}
}
const PgrIvPanelHooks kHooks={&available,&show,&hide,&has_background,&menu_sync,&family_of,&card_tick};
__attribute__((constructor)) void register_panel(){pgr_iv_display_set_panel_hooks(&kHooks);}
}  // namespace

// The Great (0), Ultra (1) or Master (2) League crest sprite for other displays (the storage list), or
// null when it cannot be made. Unity owner only.
extern "C" void *pgr_pvp_crest(int crest){
 if(faulted)return nullptr;
 try{init();return sprite(crest);}
 catch(const Failure &f){status("error",std::string("PvP crest unavailable: ")+f.where);}
 catch(...){status("error","PvP crest unavailable: native failure");}
 return nullptr;
}
