// Map detail, included in battery.cpp's namespace: parts of the map scene that are switched off while
// Battery usage > Minimal graphics (the first four) or Hide the 3D world (the last) is on, and put back
// when it goes off.
//   buildings: every map tile's Building meshes, and the far skyline around the ground disc
//   ground:    every map tile's other meshes (roads, water, parks, piers and their outlines); the plain
//              ground disc under them stays
//   sky:       the sky dome, clouds and stars
//   effects:   particle effects in the 3D world, except a lure's (they show which lure a stop has) and
//              the rings under map Pokemon; the world's pollen and confetti too
//   world:     the map camera draws nothing at all; menus stay
// The scene was read on a live game (0.441.2): WorldMapRenderer/MapTile/<Water|Road|Pier|Park|Extra|
// Building>[/<..Border|RoadOutlines|BuildingDepth>], and MapScene/GroundDisc/<SkydomeParent|Dense..|
// WorldFX>. Tiles are reused as the player moves and the game may switch a renderer back on, so each
// pass (2 s) switches the wanted ones off again. A renderer this switched off is held by a GC handle
// and switched back on when no longer wanted; one the game destroyed meanwhile is just let go.
struct MapConfig {bool buildings=false,ground=false,sky=false,effects=false,world=false;
 bool any()const{return buildings||ground||sky||effects||world;}};
constexpr uint64_t kEffectsEveryMs=6000;  // the search for particle effects walks the whole scene
void *go_children=nullptr,*go_transform=nullptr,*go_get_layer=nullptr,*comp_object=nullptr,*comp_transform=nullptr,
     *tr_count=nullptr,*tr_child=nullptr,*tr_up=nullptr,*cam_list=nullptr,*cam_mask_get=nullptr,*cam_mask_set=nullptr,
     *particle_renderer=nullptr;
bool map_bound=false;
// The overload of name on k with exactly these parameter type names.
void *overload(void *k,const char *name,std::initializer_list<const char*> types){
 void *iter=nullptr;
 while(void *m=fn<void*(*)(void*,void**)>(exp("class_get_methods"))(k,&iter)){
  if(std::strcmp(fn<const char*(*)(void*)>(exp("method_get_name"))(m),name)||fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=types.size())continue;
  if(fn<bool(*)(void*)>(exp("method_is_generic"))(m))continue;
  unsigned i=0;bool ok=true;
  for(const char *t:types){
   char *n=fn<char*(*)(void*)>(boot.meta.type_get_name)(fn<void*(*)(void*,unsigned)>(exp("method_get_param"))(m,i++));
   if(!n||std::strcmp(n,t))ok=false;
   if(n)fn<void(*)(void*)>(boot.meta.mem_free)(n);
  }
  if(ok)return m;
 }
 require(false,name);return nullptr;
}
void bind_map(){
 void *go=cls("UnityEngine","GameObject"),*comp=cls("UnityEngine","Component"),*tr=cls("UnityEngine","Transform"),*cam=cls("UnityEngine","Camera");
 go_children=overload(go,"GetComponentsInChildren",{"System.Type","System.Boolean"});
 go_transform=method(go,"get_transform",0);go_get_layer=method(go,"get_layer",0);
 comp_object=method(comp,"get_gameObject",0);comp_transform=method(comp,"get_transform",0);
 tr_count=method(tr,"get_childCount",0);tr_child=method(tr,"GetChild",1);tr_up=method(tr,"get_parent",0);
 cam_list=method(cam,"get_allCameras",0);cam_mask_get=method(cam,"get_cullingMask",0);cam_mask_set=method(cam,"set_cullingMask",1);
 particle_renderer=cls("UnityEngine","ParticleSystemRenderer");
 map_bound=true;
}
bool alive(void *o){if(!o)return false;void *a[]={o};return unbox<uint8_t>(invoke(o_alive,nullptr,a))!=0;}
// A managed name in lower case ASCII (other characters become '?'), at most 63 characters.
std::string lower_name(void *object){
 void *s=invoke(o_name,object);if(!s)return {};
 const int n=fn<int(*)(void*)>(string_length)(s);const uint16_t *c=static_cast<const uint16_t*>(fn<void*(*)(void*)>(boot.runtime.string_chars)(s));
 std::string out;for(int i=0;i<n&&i<63;++i){uint16_t ch=c[i];if(ch>='A'&&ch<='Z')ch+=32;out+=ch<0x80?char(ch):'?';}
 return out;
}
bool begins(const std::string &s,const char *p){return s.compare(0,std::strlen(p),p)==0;}
// The renderers one option has switched off.
struct Hidden {
 std::unordered_map<void*,std::pair<uintptr_t,uint32_t>> off;uint32_t pass=0;
 void begin(){++pass;}
 void hide(void *r){
  auto it=off.find(r);
  if(it==off.end()){const uintptr_t h=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(r,0);require(h,"GC root");it=off.emplace(r,std::make_pair(h,pass)).first;}
  it->second.second=pass;set_bool(r_set_enabled,false,r);
 }
 // Lets go of what this pass did not ask for again, switching it back on when it still exists.
 int end(){
  int shown=0;
  for(auto it=off.begin();it!=off.end();){
   if(it->second.second==pass){++it;continue;}
   void *r=target(it->second.first);
   if(alive(r)){set_bool(r_set_enabled,true,r);++shown;}
   fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(it->second.first);it=off.erase(it);
  }
  return shown;
 }
 int clear(){begin();return end();}
};
Hidden tiles_hidden,disc_hidden,effects_hidden;
// Whether a renderer is building or ground, or an effect to keep, read once per object (by name).
std::unordered_map<void*,uint8_t> tile_kind,effect_kind;uint64_t kinds_at=0,effects_at=0;
// A scene object found once and held. The game names its roots with suffixes ("(Clone)"), so they are
// not looked up by path: discover() finds them from a renderer that sits under them.
struct Anchor {
 uintptr_t h=0;
 void *get(){
  void *o=h?target(h):nullptr;if(o&&alive(o))return o;
  if(h){fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);h=0;}
  return nullptr;
 }
 void set(void *game_object){h=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(game_object,0);}
};
Anchor world_anchor,disc_anchor;uint64_t discover_at=0;
// Looks for the map tile root (the top parent of a tile mesh) and the ground disc (a parent of the sky
// dome), by one walk over the scene's renderers; at most every 15 s while one is missing.
void discover(uint64_t now,bool want_world,bool want_disc){
 want_world=want_world&&!world_anchor.get();want_disc=want_disc&&!disc_anchor.get();
 if((!want_world&&!want_disc)||now<discover_at)return;
 discover_at=now+15000;
 Root arr=find_all(renderer_class);const uintptr_t n=length(arr.get());
 for(uintptr_t i=0;i<n&&(want_world||want_disc);++i){
  void *r=element(arr.get(),i);if(!r)continue;
  const std::string own=lower_name(r);
  const bool tile=want_world&&(begins(own,"building")||begins(own,"road")||begins(own,"water")||begins(own,"park"));
  const bool sky=want_disc&&(begins(own,"clouds")||begins(own,"dome")||begins(own,"stars"));
  if(!tile&&!sky)continue;
  Root t(invoke(comp_transform,r));std::string top;
  for(int depth=0;t.get()&&depth<24;++depth){
   top=lower_name(t.get());
   if(sky&&begins(top,"grounddisc")){Root go(invoke(comp_object,t.get()));disc_anchor.set(go.get());want_disc=false;break;}
   void *p=invoke(tr_up,t.get());
   if(!p){if(tile&&begins(top,"worldmaprenderer")){Root go(invoke(comp_object,t.get()));world_anchor.set(go.get());want_world=false;}break;}
   Root next(p);t.~Root();new(&t)Root(next.get());
  }
 }
}
Root renderers_under(void *game_object){
 Root type(fn<void*(*)(void*)>(type_object)(fn<void*(*)(void*)>(boot.meta.class_get_type)(renderer_class)));
 uint8_t inactive=1;void *a[]={type.get(),&inactive};return Root(invoke(go_children,game_object,a));
}
// A particle effect to keep: on the UI layer, the ring under a map Pokemon, or one that sits in a
// map cell outside a Gym, which is a PokeStop's (a lure's petals, leaves, snow or rain; weather rain is
// elsewhere and goes).
bool keep_effect(void *renderer){
 Root go(invoke(comp_object,renderer));if(get_int(go_get_layer,go.get())==5)return true;
 Root t(invoke(comp_transform,renderer));
 for(int depth=0;t.get()&&depth<12;++depth){
  const std::string n=lower_name(t.get());
  if(depth==0&&n=="ring")return true;
  if(n.find("gym")!=std::string::npos)return false;
  for(const char *w:{"troy","lure","pokestop","mapentitycell"})if(n.find(w)!=std::string::npos)return true;
  void *p=invoke(tr_up,t.get());if(!p)break;
  Root next(p);t.~Root();new(&t)Root(next.get());
 }
 return false;
}
WorldMasks world_masks;int unrestored=0;  // cameras whose mask could not be put back in the last pass
bool map_held(){return !tiles_hidden.off.empty()||!disc_hidden.off.empty()||!effects_hidden.off.empty()||world_masks.held();}
void *main_camera(){
 Root cams(invoke(cam_list,nullptr));const uintptr_t n=length(cams.get());
 for(uintptr_t i=0;i<n;++i){void *c=element(cams.get(),i);if(c&&lower_name(c)=="main camera")return c;}
 return nullptr;
}
// One pass. Returns a short note when something changed, for the log.
std::string map_detail(const MapConfig &c,uint64_t now){
 if(!c.any()&&!map_held())return {};
 if(!map_bound)bind_map();
 if(now-kinds_at>60000){kinds_at=now;tile_kind.clear();effect_kind.clear();}  // addresses can be reused
 int off_before=int(tiles_hidden.off.size()+disc_hidden.off.size()+effects_hidden.off.size()),shown=0;
 discover(now,c.buildings||c.ground,c.buildings||c.sky||c.effects);
 // Map tiles.
 tiles_hidden.begin();
 if(c.buildings||c.ground){
  if(void *world=world_anchor.get()){
   Root arr=renderers_under(world);const uintptr_t n=length(arr.get());
   for(uintptr_t i=0;i<n;++i){
    void *r=element(arr.get(),i);if(!r)continue;
    auto it=tile_kind.find(r);if(it==tile_kind.end())it=tile_kind.emplace(r,begins(lower_name(r),"building")?1:2).first;
    if(it->second==1?c.buildings:c.ground)tiles_hidden.hide(r);
   }
  }else for(auto &e:tiles_hidden.off)e.second.second=tiles_hidden.pass;  // not found this pass: keep what is held
 }
 shown+=tiles_hidden.end();
 // The ground disc's surroundings.
 disc_hidden.begin();
 if(c.buildings||c.sky||c.effects){
  if(void *disc=disc_anchor.get()){
   Root t(invoke(go_transform,disc));const int n=get_int(tr_count,t.get());
   for(int i=0;i<n&&i<32;++i){
    void *a[]={&i};Root child(invoke(tr_child,t.get(),a));if(!child.get())continue;
    const std::string name=lower_name(child.get());
    const bool want=begins(name,"skydome")?c.sky:begins(name,"dense")?c.buildings:begins(name,"worldfx")?c.effects:false;
    if(!want)continue;
    Root go(invoke(comp_object,child.get()));Root arr=renderers_under(go.get());const uintptr_t m=length(arr.get());
    for(uintptr_t j=0;j<m;++j)if(void *r=element(arr.get(),j))disc_hidden.hide(r);
   }
  }else for(auto &e:disc_hidden.off)e.second.second=disc_hidden.pass;
 }
 shown+=disc_hidden.end();
 // Particle effects: found by a search of the whole scene, so less often.
 if(c.effects){
  if(now>=effects_at){
   effects_at=now+kEffectsEveryMs;effects_hidden.begin();
   Root arr=find_all(particle_renderer);const uintptr_t n=length(arr.get());
   for(uintptr_t i=0;i<n;++i){
    void *r=element(arr.get(),i);if(!r)continue;
    auto it=effect_kind.find(r);if(it==effect_kind.end())it=effect_kind.emplace(r,keep_effect(r)?1:2).first;
    if(it->second==2)effects_hidden.hide(r);
   }
   // Ones not found this time are inactive or gone; they stay held until the option goes off.
   for(auto &e:effects_hidden.off)e.second.second=effects_hidden.pass;
  }
 }else{effects_at=0;shown+=effects_hidden.clear();}
 // Only Hide the 3D world changes the camera. A shorter far plane cuts through the ground disc.
 bool camera_changed=false;
 auto free_root=[](uintptr_t h){fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);};
 if(c.world){
  world_masks.prune([&](uintptr_t h){if(alive(target(h)))return false;free_root(h);return true;});
  Root cam(main_camera());
  if(void *o=cam.get())camera_changed=world_masks.hide(o,get_int(cam_mask_get,o),
   [](void *p){const uintptr_t h=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(p,0);require(h,"GC root");return h;},
   [&](int v){set_int(cam_mask_set,v,o);});
 }else{
  const auto shown_cameras=world_masks.show([](uintptr_t h,int mask){void *o=target(h);if(alive(o))set_int(cam_mask_set,mask,o);},free_root);
  camera_changed=shown_cameras.restored||shown_cameras.failed!=unrestored;unrestored=shown_cameras.failed;
  if(unrestored&&camera_changed)event("map camera not restored ("+std::to_string(unrestored)+"), trying again");
 }
 const int off_now=int(tiles_hidden.off.size()+disc_hidden.off.size()+effects_hidden.off.size());
 if(off_now==off_before&&!shown&&!camera_changed)return {};
 char text[160];
 std::snprintf(text,sizeof(text),"map detail: %d tile parts, %d sky and skyline parts, %d effects off; world %s",
  int(tiles_hidden.off.size()),int(disc_hidden.off.size()),int(effects_hidden.off.size()),world_masks.held()?"not drawn":"drawn");
 return text;
}
