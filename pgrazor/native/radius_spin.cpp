// Area spin: a player's tap on a PokéStop the game has in range (blue, no Team GO Rocket) spins it and every
// other PokéStop in range instead of opening it, with no zoom and no spin screen. map_catch.cpp's MapPokestop.OnTap
// hook asks pgr_radius_spin_tap; purple, out-of-range and Rocket stops open as usual. The range is the game's own
// (the server refused every stop past 80 m in testing, and the game's in-range flag matched each answer).
//
// Each spin is the game's FortSearch request (the one Auto-spin Gym discs sends) with the player's position,
// sent one at a time through IItemBag's IRpcHandler.SendRpc. A success sets the stop's cooldown time so it turns
// purple and is recorded for the cooldown estimate. Each answer is logged with the stop's distance from the player.
#include <deque>
#include "radius_spin.h"
#include "rewards.h"
#include "scene_cache.h"
#include "game_bindings.h"
#include "safari_ball_policy.h"
#include "shared_metadata.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "bag_priority.h"
#include "vgp_results.h"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <map>
#include <string>
#include <time.h>
#include <unistd.h>
#include <vector>

namespace {

struct Failure {std::string where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(const void *p){require(p!=nullptr,"missing runtime export");return reinterpret_cast<F>(const_cast<void*>(p));}

PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
uint64_t owner=0;bool busy=false,ready=false;

int64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return int64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
int64_t wall_ms(){timespec t{};clock_gettime(CLOCK_REALTIME,&t);return int64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
uintptr_t root(void *o){return o?fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(o,0):0;}
void *target(uintptr_t h){return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
void unroot(uintptr_t &h){if(h){fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);h=0;}}
struct Root {
 uintptr_t h=0;Root()=default;explicit Root(void *v):h(root(v)){}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;
 Root(Root&&o)noexcept:h(o.h){o.h=0;}
 Root& operator=(Root&&o)noexcept{if(this!=&o){unroot(h);h=o.h;o.h=0;}return *this;}
 ~Root(){unroot(h);}
 void reset(){unroot(h);}
 void *get()const{return target(h);}explicit operator bool()const{return get()!=nullptr;}
};
void *klass(void *o){require(o,"null object");return fn<void*(*)(void*)>(boot.runtime.object_get_class)(o);}
void *cls(const char *ns,const char *name){
 static std::map<std::string,void*> cache;std::string key=std::string(ns)+"."+name;auto it=cache.find(key);if(it!=cache.end())return it->second;
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api,"metadata API");
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space=ns;q.name=name;q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult out{};require(api->resolve_class(&q,&out)==0,name);return cache[key]=const_cast<void*>(out.klass);
}
std::string typename_of(void *type){char *p=fn<char*(*)(void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
void *field_info(void *k,const char *name,const char *type){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);
 require(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f))==type,name);
 require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);return f;
}
template<class T>T field(void *o,const char *name,const char *type){T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,field_info(klass(o),name,type),&v);return v;}
template<class T>void put(void *o,const char *name,const char *type,T v){fn<void(*)(void*,void*,void*)>(boot.runtime.field_set_value)(o,field_info(klass(o),name,type),&v);}
void putref(void *o,const char *name,const char *type,void *v){fn<void(*)(void*,void*,void*)>(exp("field_set_value_object"))(o,field_info(klass(o),name,type),v);}
void *method(void *k,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);return m;}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
// A method of the object's class or one it derives from (a stop can be a subclass of MapPokestop).
void *method_up(void *k,const char *name,int count){
 auto get=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name);auto parent=fn<void*(*)(void*)>(exp("class_get_parent"));
 for(int depth=0;k&&depth<12;++depth,k=parent(k))if(void *m=get(k,name,count))return m;
 require(false,name);return nullptr;
}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method_up(klass(o),name,n),o,args);}
template<class T>T unbox(void *o){require(o,"boxed value");T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");std::memcpy(&v,p,sizeof(v));return v;}
bool alive(void *o){
 if(!o)return false;void *args[]={o};
 static void *m=nullptr;if(!m)m=method(cls("UnityEngine","Object"),"op_Implicit",1);
 return unbox<bool>(invoke(m,nullptr,args));
}
void *type_object(void *k){return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k));}
size_t array_length(void *a){return a?fn<size_t(*)(void*)>(exp("array_length"))(a):0;}
void *element(void *a,size_t i){return reinterpret_cast<void**>(static_cast<char*>(a)+32)[i];}
std::string text(void *s){
 if(!s)return {};const int n=fn<int(*)(void*)>(exp("string_length"))(s);if(n<=0||n>256)return {};
 const uint16_t *p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(s);std::string out;
 for(int i=0;i<n;++i){uint32_t c=p[i];out+=c<0x80?char(c):'?';}
 return out;
}
int literal(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)==0x8050,name);int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);return n;}
double meters(double lat1,double lon1,double lat2,double lon2){
 const double rad=0.017453292519943295,dlat=(lat2-lat1)*rad,dlon=(lon2-lon1)*rad;
 const double a=std::sin(dlat/2)*std::sin(dlat/2)+std::cos(lat1*rad)*std::cos(lat2*rad)*std::sin(dlon/2)*std::sin(dlon/2);
 return 12742000.0*std::asin(std::sqrt(a<1.0?a:1.0));
}

// --- Log ------------------------------------------------------------------------------------
const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}
void event(const std::string &detail){
 auto tr=transport();if(!tr||!tr->emit)return;
 PgrRuntimeTransportString s[]={{"radius-spin",11},{detail.c_str(),uint32_t(detail.size())}};tr->emit(19,nullptr,0,s,2);
}
// A spin, for the cooldown estimate (the same record Quick spin's "Pokestop spin" makes).
void cooldown_record(){
 auto tr=transport();if(!tr||!tr->emit)return;
 static const char label[]="Pokestop spin";PgrRuntimeTransportString s{label,sizeof(label)-1};tr->emit(17,nullptr,0,&s,1);
}

// --- Permission -----------------------------------------------------------------------------
// ok: Area spin or Quick spin is on and the snapshot is usable. off: a valid config with both off. Neither: the
// snapshot could not be read this frame (brief), or the game is not on the map in the foreground. radius 0 with
// ok: Quick spin alone, so a tap spins only the tapped stop.
struct Permission {bool ok=false,off=false,rewards=false;int radius=0;double lat=0,lon=0;};
Permission read_permission(){
 Permission p;auto tr=transport();
 if(!tr||!tr->sample||!tr->get_string||!tr->get_bool||!tr->get_double)return p;
 PgrRuntimeTransportSample a{},z{};if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return p;
 char raw[96]{};uint32_t n=0;int fg=0,map=0,shown=0,quick=0,hl=0,ho=0;double lat=0,lon=0;
 if(tr->get_string(15,raw,sizeof(raw),&n)||n>=sizeof(raw))return p;raw[n]=0;
 if(tr->get_bool(3,&fg)||tr->get_bool(16,&map)||tr->get_bool(38,&shown)||tr->get_bool(24,&quick)||tr->get_double(0,&lat,&hl)||tr->get_double(1,&lon,&ho))return p;
 if(tr->sample(&z)||!z.snapshot_fresh||z.fault||a.snapshot_seq!=z.snapshot_seq)return p;
 const auto c=pgr_parse_catch_chance(raw);
 if(c.valid&&c.spin_m<=0&&quick!=1){p.off=true;return p;}
 if(!c.valid||fg!=1||map!=1||shown!=1||hl!=1||ho!=1||!std::isfinite(lat)||!std::isfinite(lon)||std::fabs(lat)>90||std::fabs(lon)>180||(lat==0&&lon==0))return p;
 p.ok=true;p.rewards=c.rewards;p.radius=c.spin_m;p.lat=lat;p.lon=lon;return p;
}

// --- Game -----------------------------------------------------------------------------------
struct Fort {std::string id;double lat=0,lon=0;};
bool fort_of(void *stop,Fort &out){
 Root fort(call(stop,"get_FortData"));if(!fort)return false;
 out.id=text(field<void*>(fort.get(),"FortId","System.String"));
 out.lat=field<double>(fort.get(),"Latitude","System.Double");out.lon=field<double>(fort.get(),"Longitude","System.Double");
 return !out.id.empty()&&std::isfinite(out.lat)&&std::isfinite(out.lon);
}
void *handle(unsigned id){return md?const_cast<void*>(md->opt_handles[id]):nullptr;}
// A method of the game's map-place interface (VGP's bindings), called on the object's own implementation.
void *place_call(void *o,unsigned id,void **args=nullptr){void *m=handle(id);require(m,"place method");void *v=fn<void*(*)(void*,void*)>(exp("object_get_virtual_method"))(o,m);require(v,"virtual method");return invoke(v,o,args);}
bool place_flag(void *o,unsigned id,bool fallback){try{return unbox<bool>(place_call(o,id));}catch(const Failure&){return fallback;}}
Root service(void *contract){
 using namespace pgr_shared_meta;
 void *map_cls=handle(H_IL_MAP),*find=handle(H_IL_FIND_M),*get=handle(H_IL_CONTAINER_M),*res=handle(H_IL_RESOLVE_M);
 require(map_cls&&find&&get&&res,"service lookup unavailable");
 Root map(pgr_scene_map(map_cls,find));require(bool(map),"map unavailable");
 Root container(invoke(get,map.get()));require(bool(container),"service container unavailable");
 void *rargs[]={type_object(contract)};return Root(invoke(res,container.get(),rargs));
}

// --- Batch ---------------------------------------------------------------------------------
constexpr int64_t kResultTimeoutMs=12000,kGapMs=300,kTapStaleMs=30000;  // taps wait while a batch runs
constexpr size_t kMaxStops=100,kMaxTaps=4;
constexpr int64_t kBagFullMs=60000;  // after an InventoryFull answer, taps open the stop instead
constexpr int64_t kNoPermissionMs=10000;  // a batch without a usable snapshot this long stops
struct Target {Root stop;Fort fort;double from_player=0;bool in_range=false;};
struct Batch {
 bool active=false;std::vector<Target> targets;size_t next=0;
 Root promise,reflection,rpc;void *send=nullptr;int64_t sent=0,wait_until=0;
 int spun=0,refused=0,failed=0;std::map<std::string,int> reasons;
 PgrRewards rewards;  // what the successful spins gave, shown when the batch ends
 bool bubble_logged=false;
};
struct Tap {Root stop;int64_t ms=0;};
Batch batch;
std::deque<Tap> taps;     // player taps taken by the hook, started by the tick
bool spin_on=false;       // the last tick's permission: Area spin on and the game on the map
bool show_rewards=false;  // the last usable permission's Show rewards
int64_t unusable_since=0;
int64_t failed_until=0;   // after an error, taps go back to the game for a while
int64_t bag_full_until=0; // the server said the bag is full: taps open stops for a while
constexpr int64_t kFailureBackoffMs=60000;

// FortSearchProto -> FortSearchOutProto through the game's typed RPC handler, closed once per batch.
void *sender(){
 if(batch.send&&batch.rpc)return batch.send;
 Root bag=service(cls("Niantic.Holoholo","IItemBag"));require(bool(bag),"item bag unavailable");
 batch.rpc=Root(field<void*>(bag.get(),PGR_GAME_GYM_RUNTIME_CPP_ERHP_NAME,"Niantic.Holoholo.Rpc.IRpcHandler"));require(bool(batch.rpc),"RPC unavailable");
 void *open=method(klass(batch.rpc.get()),"SendRpc",5);require(fn<bool(*)(void*)>(boot.meta.method_is_generic)(open),"generic RPC");
 Root reflected(fn<void*(*)(void*,void*)>(exp("method_get_object"))(open,klass(batch.rpc.get())));
 Root types(fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(cls("System","Type"),2));
 void *ks[]={cls("Holoholo.Rpc","FortSearchProto"),cls("Holoholo.Rpc","FortSearchOutProto")};
 for(int i=0;i<2;i++){Root t(type_object(ks[i]));void **slot=reinterpret_cast<void**>(static_cast<char*>(types.get())+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types.get(),slot,t.get());}
 void *args[]={types.get()};batch.reflection=Root(call(reflected.get(),"MakeGenericMethod",1,args));
 void *closed=fn<void*(*)(void*)>(exp("method_get_from_reflection"))(batch.reflection.get());
 require(closed&&fn<bool(*)(void*)>(boot.meta.method_is_inflated)(closed),"closed RPC");
 return batch.send=closed;
}
// The name of an enum field's value ("Success", "PokeBall"): its literal, read from the enum class.
std::string enum_name(void *response,const char *name){
 auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(response),name);require(f,name);
 void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 int n=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(response,f,&n);
 auto fields=fn<void*(*)(void*,void**)>(exp("class_get_fields"));auto name_of=fn<const char*(*)(void*)>(exp("field_get_name"));
 void *iter=nullptr;
 for(int i=0;i<256;i++){void *e=fields(k,&iter);if(!e)break;if((fn<int(*)(void*)>(boot.meta.field_get_flags)(e)&0x8050)!=0x8050)continue;
  int v=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(e,&v);if(v==n){const char *s=name_of(e);if(s)return s;}}
 return "value "+std::to_string(n);
}
std::string result_words(void *response){return enum_name(response,"Result");}
// A field holding an object (a message or a list), with only its type name's tail checked.
void *object_field(void *o,const char *name,const char *type_tail){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);
 const std::string t=typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 require(t.size()>=std::strlen(type_tail)&&t.compare(t.size()-std::strlen(type_tail),std::string::npos,type_tail)==0,name);
 require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);
 void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;
}
// A spin's rewards: its items (by the game's Item names), XP, and an egg or gift when one came.
void add_rewards(void *response,PgrRewards &r){
 r.xp+=field<int32_t>(response,"XpAwarded","System.Int32");
 if(void *items=object_field(response,"Items","AwardItemProto>")){
  const int n=unbox<int32_t>(call(items,"get_Count"));
  for(int i=0;i<n&&i<64;i++){
   void *args[]={&i};void *award=call(items,"get_Item",1,args);if(!award)continue;
   r.item(enum_name(award,"Item"),field<int32_t>(award,"ItemCount","System.Int32"));
  }
 }
 if(object_field(response,"EggPokemon","PokemonProto"))r.item("Egg",1);
 if(object_field(response,"GiftBox","GiftBoxProto"))r.item("Gift",1);
}
void emit_rewards(const PgrRewards &r){
 if(r.count<=0)return;
 auto tr=transport();if(!tr||!tr->emit)return;
 const std::string s=r.wire("spin");
 PgrRuntimeTransportString parts[]={{"rewards",7},{s.c_str(),uint32_t(s.size())}};tr->emit(19,nullptr,0,parts,2);
}
std::string describe(const Target &t){
 char b[64];std::snprintf(b,sizeof(b),"%d m from you, game range %s",int(t.from_player+0.5),t.in_range?"yes":"no");
 return b;
}
void finish(const char *why){
 std::string s=std::string(why)+": "+std::to_string(batch.spun)+" spun, "+std::to_string(batch.refused)+" refused, "+std::to_string(batch.failed)+" failed";
 for(auto &r:batch.reasons)s+=", "+r.first+" x"+std::to_string(r.second);
 event(s);if(show_rewards)emit_rewards(batch.rewards);batch=Batch{};  // only spins the bubbles did not show
}
// --- Ring ----------------------------------------------------------------------------------
// The spin range drawn like Area catch's ring (AreaRing in Java draws "area-ring"): a circle of the game's 80 m
// around the player. The map's world units are fitted to metres from nearby PokéStops (their latitude/longitude
// against their transform positions): world = s*geo + t over complex numbers, geo in metres east/north of the
// player, so t is the player's spot and |s| the world units per metre. A poor fit draws nothing.
struct Vec3 {float x,y,z;};
struct Fix {double east,north;Vec3 pos;};
constexpr size_t kRingPoints=48,kFitStops=12;
bool position(void *stop,Vec3 &out){
 Root tr(call(stop,"get_transform"));if(!tr)return false;
 out=unbox<Vec3>(call(tr.get(),"get_position"));
 return std::isfinite(out.x)&&std::isfinite(out.y)&&std::isfinite(out.z);
}
void geo(double lat0,double lon0,double lat,double lon,double &east,double &north){
 const double rad=0.017453292519943295,R=6371000.0;
 north=(lat-lat0)*rad*R;east=(lon-lon0)*rad*R*std::cos(lat0*rad);
}
void ring(const std::vector<Fix> &fix,double reach_m){
 if(fix.size()<3){event("ring: too few PokéStops to place it");return;}
 double ge=0,gn=0,wx=0,wz=0,y=0;for(auto &f:fix){ge+=f.east;gn+=f.north;wx+=f.pos.x;wz+=f.pos.z;y+=f.pos.y;}
 const double n=double(fix.size());ge/=n;gn/=n;wx/=n;wz/=n;y/=n;
 double best_rms=1e9,best_sr=0,best_si=0,best_tx=0,best_tz=0;bool best_mirror=false;
 for(int mirror=0;mirror<2;++mirror){
  // s = sum (w-w̄)·conj(g-ḡ) / sum |g-ḡ|²   (g mirrored: north negated)
  double nr=0,ni=0,den=0;
  for(auto &f:fix){const double a=f.east-ge,b=(mirror?-1:1)*(f.north-gn),c=f.pos.x-wx,d=f.pos.z-wz;nr+=c*a+d*b;ni+=d*a-c*b;den+=a*a+b*b;}
  if(den<1)continue;
  const double sr=nr/den,si=ni/den,sm=std::hypot(sr,si);if(!(sm>1e-6))continue;
  const double tx=wx-(sr*ge-si*(mirror?-gn:gn)),tz=wz-(si*ge+sr*(mirror?-gn:gn));
  double err=0;
  for(auto &f:fix){const double a=f.east,b=(mirror?-1:1)*f.north;const double px=sr*a-si*b+tx,pz=si*a+sr*b+tz;err+=(px-f.pos.x)*(px-f.pos.x)+(pz-f.pos.z)*(pz-f.pos.z);}
  const double rms=std::sqrt(err/n)/sm;
  if(rms<best_rms){best_rms=rms;best_sr=sr;best_si=si;best_tx=tx;best_tz=tz;best_mirror=mirror==1;}
 }
 if(best_rms>4){char b[80];std::snprintf(b,sizeof(b),"ring: map fit off by %.1f m; not drawn",best_rms);event(b);return;}
 static void *main_m=nullptr;if(!main_m)main_m=method(cls("UnityEngine","Camera"),"get_main",0);
 Root camera(invoke(main_m,nullptr));if(!camera){event("ring: no map camera");return;}
 const int w=unbox<int32_t>(call(camera.get(),"get_pixelWidth")),h=unbox<int32_t>(call(camera.get(),"get_pixelHeight"));
 if(w<16||h<16)return;
 auto project=[&](Vec3 v,double &px,double &py){
  void *args[]={&v};const Vec3 s=unbox<Vec3>(call(camera.get(),"WorldToScreenPoint",1,args));
  if(!(s.z>0)||!std::isfinite(s.x)||!std::isfinite(s.y))return false;
  px=s.x/w;py=1.0-s.y/h;return true;
 };
 const float radius=float(std::hypot(best_sr,best_si)*reach_m);
 const Vec3 centre{float(best_tx),float(y),float(best_tz)};
 double cx=0,cy=0;if(!project(centre,cx,cy)){event("ring: player not on screen");return;}
 std::string out;char one[40];std::snprintf(one,sizeof(one),"%.4f,%.4f",cx,cy);out+=one;
 size_t points=0;
 for(size_t i=0;i<kRingPoints;++i){
  const double a=2*3.14159265358979323846*double(i)/kRingPoints;double x=0,yy=0;
  if(!project(Vec3{centre.x+radius*float(std::cos(a)),centre.y,centre.z+radius*float(std::sin(a))},x,yy))continue;
  if(!(x>-2&&x<3&&yy>-2&&yy<3))continue;
  std::snprintf(one,sizeof(one),";%.4f,%.4f",x,yy);out+=one;++points;
 }
 if(points<8){event("ring: off the screen");return;}
 {char b[96];std::snprintf(b,sizeof(b),"ring: drawn, map fit within %.1f m over %zu PokéStops%s",best_rms,fix.size(),best_mirror?" (mirrored)":"");event(b);}
 auto tr=transport();if(!tr||!tr->emit)return;
 PgrRuntimeTransportString s[]={{"area-ring",9},{out.c_str(),uint32_t(out.size())}};tr->emit(19,nullptr,0,s,2);
}

// Whether a player's tap on this stop is Area spin's: in range, not cooling down, no Team GO Rocket.
bool spinnable(void *stop){
 if(!place_flag(stop,pgr_shared_meta::H_VGP_M_RANGE,false))return false;
 if(place_flag(stop,pgr_shared_meta::H_VGP_M_COOLING,true))return false;
 try{if(unbox<bool>(call(stop,"get_IsIncidentActive")))return false;}
 catch(const Failure &f){static bool logged=false;if(!logged){logged=true;event("Team GO Rocket check failed ("+f.where+"); taps on such stops open them");}return false;}
 return true;
}
void start(Tap &tap,const Permission &p){
 Fort tapped;
 if(!tap.stop||!alive(tap.stop.get())||!fort_of(tap.stop.get(),tapped)){event("skipped: the tapped PokéStop could not be read");return;}
 // Spun by the batch before it: its neighbours are still scanned (the player may have moved).
 const bool tapped_cooling=place_flag(tap.stop.get(),pgr_shared_meta::H_VGP_M_COOLING,true);
 static void *find=nullptr;if(!find)find=method(cls("UnityEngine","Object"),"FindObjectsOfType",1);
 void *args[]={type_object(cls("Niantic.Holoholo.Pokestop","MapPokestop"))};Root arr(invoke(find,nullptr,args));
 Batch b;int cooling=0,far=0;
 if(p.radius<=0){  // Quick spin alone: only the tapped stop, no ring
  if(tapped_cooling){event("skipped: the tapped PokéStop already spun");return;}
  Target t;t.fort=tapped;t.from_player=meters(p.lat,p.lon,tapped.lat,tapped.lon);t.in_range=true;t.stop=std::move(tap.stop);
  b.targets.push_back(std::move(t));event("start: the tapped PokéStop (Quick spin)");b.active=true;batch=std::move(b);return;
 }
 std::vector<std::pair<double,Fix>> near;  // stops within 200 m of the player, for the ring's map fit
 if(!tapped_cooling){Target t;t.fort=tapped;t.from_player=meters(p.lat,p.lon,tapped.lat,tapped.lon);t.in_range=true;t.stop=std::move(tap.stop);b.targets.push_back(std::move(t));}
 std::vector<Target> others;
 const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<800;++i){
  Root stop(element(arr.get(),i));if(!stop||!alive(stop.get()))continue;
  Target t;try{if(!fort_of(stop.get(),t.fort))continue;}catch(const Failure&){continue;}
  {Fix f{};geo(p.lat,p.lon,t.fort.lat,t.fort.lon,f.east,f.north);const double d=std::hypot(f.east,f.north);
   if(d<=200)try{if(position(stop.get(),f.pos))near.push_back({d,f});}catch(const Failure&){}}
  if(t.fort.id==tapped.id)continue;
  if(!place_flag(stop.get(),pgr_shared_meta::H_VGP_M_RANGE,false)){++far;continue;}
  if(place_flag(stop.get(),pgr_shared_meta::H_VGP_M_COOLING,true)){++cooling;continue;}
  t.from_player=meters(p.lat,p.lon,t.fort.lat,t.fort.lon);t.in_range=true;
  t.stop=std::move(stop);others.push_back(std::move(t));
 }
 std::sort(others.begin(),others.end(),[](const Target &a,const Target &c){return a.from_player<c.from_player;});
 for(auto &o:others){if(b.targets.size()>=kMaxStops)break;b.targets.push_back(std::move(o));}
 const size_t wanted=others.size()+(tapped_cooling?0:1),over=wanted>b.targets.size()?wanted-b.targets.size():0;
 char s[220];std::snprintf(s,sizeof(s),"start: %s and %zu more in range, %d in range but cooling down, %d out of range, %zu not tried",
  tapped_cooling?"the tapped PokéStop already spun":"the tapped PokéStop",b.targets.size()-(tapped_cooling?0:1),cooling,far,over);
 event(s);
 std::sort(near.begin(),near.end(),[](const std::pair<double,Fix> &a,const std::pair<double,Fix> &c){return a.first<c.first;});
 std::vector<Fix> fix;for(auto &f:near){if(fix.size()>=kFitStops)break;fix.push_back(f.second);}
 try{ring(fix,p.radius);}catch(const Failure &f){event("ring: "+f.where);}
 if(b.targets.empty())return;
 b.active=true;batch=std::move(b);
}
void send_next(const Permission &p){
 if(!pgr_bag_priority::spin_allowed()){finish("paused for ball reserves");return;}
 Target &t=batch.targets[batch.next];
 if(!t.stop||!alive(t.stop.get())){++batch.failed;batch.reasons["gone from the map"]++;++batch.next;return;}
 // Measured at send time, from the position this request carries; a stop now out of range is sent anyway, so the
 // log shows what the server says.
 t.from_player=meters(p.lat,p.lon,t.fort.lat,t.fort.lon);t.in_range=place_flag(t.stop.get(),pgr_shared_meta::H_VGP_M_RANGE,false);
 void *send=sender();
 Root req(fn<void*(*)(void*)>(boot.runtime.object_new)(cls("Holoholo.Rpc","FortSearchProto")));require(bool(req),"request allocation");call(req.get(),".ctor");
 Root id(fn<void*(*)(const char*)>(boot.runtime.string_new)(t.fort.id.c_str()));
 putref(req.get(),"Id","System.String",id.get());
 put(req.get(),"PlayerLatDegrees","System.Double",p.lat);put(req.get(),"PlayerLngDegrees","System.Double",p.lon);
 put(req.get(),"FortLatDegrees","System.Double",t.fort.lat);put(req.get(),"FortLngDegrees","System.Double",t.fort.lon);
 int mid=literal(cls("Holoholo.Rpc","Method"),"FortSearch"),zero=0,timeout=10000;void *args[]={&mid,req.get(),&zero,&timeout,&zero};
 batch.promise=Root(invoke(send,batch.rpc.get(),args));require(bool(batch.promise),"spin outcome unknown");
 batch.sent=clock_ms();
}
int bubbles(void *stop,void *response);  // below
void read_result(uint64_t tid){
 Target &t=batch.targets[batch.next];
 auto vr=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));require(vr&&vr->poll,"results API");
 PgrVgpResultsResult out{};const int rc=vr->poll(batch.promise.get(),PGR_VR_PHASE_ENCOUNTER,tid,&out);
 if(rc==PGR_VR_PENDING){
  if(clock_ms()-batch.sent<kResultTimeoutMs)return;
  ++batch.failed;batch.reasons["no answer"]++;event(describe(t)+": no answer");
 }else if(rc!=PGR_VR_DONE){
  ++batch.failed;batch.reasons["rejected"]++;event(describe(t)+": request rejected ("+std::to_string(rc)+")");
 }else{
  Root response;response.h=out.value_handle;
  require(response&&klass(response.get())==cls("Holoholo.Rpc","FortSearchOutProto"),"spin response identity");
  const std::string words=result_words(response.get());
  if(words=="OutOfRange"&&t.in_range&&t.from_player<=40){
   auto tr=transport();
   if(tr&&tr->emit){
    const std::string &id=t.fort.id;
    PgrRuntimeTransportString args[]={{"spin-range-refused",18},{id.c_str(),uint32_t(id.size())}};
    tr->emit(19,nullptr,0,args,2);
   }
  }
  if(words=="Success"){
   ++batch.spun;cooldown_record();
   PgrRewards got;got.count=1;try{add_rewards(response.get(),got);}catch(const Failure &f){event("rewards unreadable: "+f.where);}
   int n=0;
   if(show_rewards){
    std::string why;
    try{n=bubbles(t.stop.get(),response.get());}catch(const Failure &f){why=f.where;}
    if(!batch.bubble_logged){batch.bubble_logged=true;event(n>0?"bubbles: "+std::to_string(n)+" over the stop":why.empty()?"bubbles: none for this spin":"bubbles unavailable: "+why);}
   }
   if(n<=0)batch.rewards.add(got);  // no bubbles for this spin: it goes in the pop-up
   const int64_t deadline=field<int64_t>(response.get(),"CooldownComplete","System.Int64");
   if(deadline>wall_ms()&&deadline-wall_ms()<=24LL*60*60*1000){int64_t d=deadline;void *args[]={&d};try{place_call(t.stop.get(),pgr_shared_meta::H_VGP_M_COOLDOWN,args);}catch(const Failure&){}}
  }else{++batch.refused;batch.reasons[words]++;if(words=="InventoryFull")bag_full_until=clock_ms()+kBagFullMs;}
  event(describe(t)+": "+words);
 }
 batch.promise.reset();batch.sent=0;++batch.next;batch.wait_until=clock_ms()+kGapMs;
}
// --- Bubbles -------------------------------------------------------------------------------
// The spin screen's own reward bubbles: AwardItemBubbleService turns the spin response into bubble data
// (GatherBubbleData) and floats it up from a canvas position (SpawnBubbles), here the spun stop on the map.
struct Vec2 {float x,y;};
Root bubble_scope;  // a RecyclableScope the bubbles live in, kept for the session
int bubbles(void *stop,void *response){
 Root svc=service(cls("Niantic.Holoholo.UI","IAwardItemBubbleService"));require(bool(svc),"bubble service");
 void *k=klass(svc.get());
 void *gather=method(k,"GatherBubbleData",2),*spawn=method(k,"SpawnBubbles",2),*canvas=method(k,"WorldToCanvasPosition",1);
 auto param=fn<void*(*)(void*,uint32_t)>(exp("method_get_param"));auto from_type=fn<void*(*)(void*)>(boot.meta.class_from_type);
 auto object_new=fn<void*(*)(void*)>(boot.runtime.object_new);
 Root list(object_new(from_type(param(gather,0))));require(bool(list),"bubble list");call(list.get(),".ctor");
 {void *args[]={list.get(),response};invoke(gather,svc.get(),args);}
 const int n=unbox<int32_t>(call(list.get(),"get_Count"));if(n<=0)return 0;
 Vec3 world{};require(position(stop,world),"stop position");
 void *pargs[]={&world};const Vec2 at=unbox<Vec2>(invoke(canvas,svc.get(),pargs));
 require(std::isfinite(at.x)&&std::isfinite(at.y),"canvas position");
 if(!bubble_scope){bubble_scope=Root(object_new(cls("Niantic.Holoholo","RecyclableScope")));require(bool(bubble_scope),"bubble scope");call(bubble_scope.get(),".ctor");}
 void *cfg_k=from_type(param(spawn,1));const bool value=fn<bool(*)(void*)>(exp("class_is_valuetype"))(cfg_k);
 Root cfg(object_new(cfg_k));require(bool(cfg),"bubble config");if(!value)call(cfg.get(),".ctor");
 put(cfg.get(),"Position","UnityEngine.Vector2",at);put(cfg.get(),"IsAdditive","System.Boolean",true);
 putref(cfg.get(),"Scope","Niantic.Holoholo.IScope",bubble_scope.get());
 void *cfg_arg=value?fn<void*(*)(void*)>(boot.runtime.object_unbox)(cfg.get()):cfg.get();
 void *args[]={list.get(),cfg_arg};invoke(spawn,svc.get(),args);
 return n;
}
void step(uint64_t tid){
 const int64_t now=clock_ms();
 const Permission p=read_permission();
 spin_on=p.ok;if(p.ok)show_rewards=p.rewards;
 {const int mode=p.ok?(p.radius>0?2:1):p.off?0:-1;static int logged=-2;
  if(mode>=0&&mode!=logged){logged=mode;event(mode==2?"on: taps spin every stop in range":mode==1?"on: Quick spin taps spin the tapped stop":"off");}}
 if(p.off){taps.clear();if(batch.active&&!batch.sent){finish("stopped: Area spin and Quick spin turned off");return;}}
 if(p.ok)unusable_since=0;else if(!unusable_since)unusable_since=now;
 while(!taps.empty()&&now-taps.front().ms>kTapStaleMs)taps.pop_front();
 if(!batch.active){
  if(taps.empty()||!p.ok)return;
  Tap tap=std::move(taps.front());taps.pop_front();start(tap,p);return;
 }
 if(batch.sent){read_result(tid);return;}
 if(!p.ok){if(now-unusable_since>=kNoPermissionMs){taps.clear();finish("stopped: the game left the map");}return;}
 if(now<batch.wait_until)return;
 if(batch.next>=batch.targets.size()){finish("done");return;}
 send_next(p);
}

}  // namespace

void pgr_radius_spin_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid()))return;
 if(owner&&owner!=tid)return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 owner=tid;md=metadata;
 try{
  if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);if(!api||api->snapshot(&boot)!=0)return;ready=true;}
  step(tid);
 }catch(const Failure &f){
  // Taps go back to the game for a minute, so a lasting failure never swallows taps without spinning.
  failed_until=clock_ms()+kFailureBackoffMs;taps.clear();
  if(batch.active){batch.reasons[f.where]++;finish("error; taps open stops for 1 min");}else event("error: "+f.where+"; taps open stops for 1 min");
 }catch(...){failed_until=clock_ms()+kFailureBackoffMs;taps.clear();batch=Batch{};event("error: native failure; taps open stops for 1 min");}
}
void pgr_radius_spin_stop(uint64_t tid){
 if(owner!=tid||busy)return;
 batch=Batch{};taps.clear();spin_on=false;bubble_scope.reset();
}
// map_catch.cpp installs the map tap hook while this is true (Area spin or Quick spin on, on the map).
extern "C" bool pgr_radius_spin_wants_hook(){return ready&&spin_on;}
// MapPokestop.OnTap from a player (map_catch.cpp's hook, Unity owner thread). True: queued here, so the game does
// not open the stop. Any doubt (off, not ready, wrong thread, a read failing) leaves the tap to the game.
extern "C" bool pgr_radius_spin_tap(void *stop){
 if(!pgr_bag_priority::spin_allowed())return false;
 if(!stop||!ready||!spin_on||busy||owner!=uint64_t(gettid())||clock_ms()<failed_until)return false;
 if(taps.size()>=kMaxTaps)return false;  // a burst past the queue: the game opens this one
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;  // spinnable() calls into the game
 try{
  if(!spinnable(stop)||!spin_on){
   const bool range=place_flag(stop,pgr_shared_meta::H_VGP_M_RANGE,false),cooling=place_flag(stop,pgr_shared_meta::H_VGP_M_COOLING,true);
   event(std::string("tap left to the game: ")+(!range?"out of range":cooling?"already spun":"Team GO Rocket or unreadable"));return false;
  }
  // A full bag: a spin gives nothing, so the stop opens as usual (the game's own screen says why).
  bool full=clock_ms()<bag_full_until;
  if(!full){try{Root bag=service(cls("Niantic.Holoholo.Services","IItemBagService"));full=bag&&unbox<bool>(call(bag.get(),"get_IsFull"));}catch(const Failure&){}}
  if(full){event("tap left to the game: bag full");return false;}
  Tap tap;tap.stop=Root(stop);tap.ms=clock_ms();taps.push_back(std::move(tap));return true;
 }catch(...){return false;}
}
