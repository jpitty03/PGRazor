// Developer probe, included in battery.cpp's namespace. Off unless the debug property
// debug.pgrazor.scene is set (adb shell setprop); read once a second. Commands, ';' separated:
//   dump        list what is drawn: cameras, and renderers grouped by layer / class / place in the scene
//   fps=N       Application.targetFrameRate N with vSync off (to see the frame rate the device can reach)
//   mask=HEX    clear these layer bits from every camera's culling mask
//   far=F       far clip plane of every camera at most F
//   hide=a,b    switch off renderers whose group text contains any of these (more in debug.pgrazor.scene2)
//   ps=0        switch off particle renderers except ones whose group text contains "lure"
// Everything it changed is put back when the property changes or is cleared. Lines go to logcat
// (tag PGRazorScene) with the frame rate every 5 s.
namespace probe {
#define PLOG(...) __android_log_print(ANDROID_LOG_INFO,"PGRazorScene",__VA_ARGS__)
void *c_go=nullptr,*c_tr=nullptr,*go_layer=nullptr,*tr_parent=nullptr,*layer_name=nullptr,*cam_all=nullptr,*cam_get_mask=nullptr,*cam_set_mask=nullptr,
     *cam_get_far=nullptr,*cam_set_far=nullptr,*cam_depth=nullptr,*beh_enabled=nullptr,*vsync_get=nullptr,*vsync_set=nullptr,*class_name=nullptr,*particle_class=nullptr;
bool bound=false;
void *maybe(void *k,const char *name,int n){try{return method(k,name,n);}catch(const Failure&){__android_log_print(ANDROID_LOG_INFO,"PGRazorScene","no %s",name);return nullptr;}}
void bind_probe(){
 void *comp=cls("UnityEngine","Component"),*go=cls("UnityEngine","GameObject"),*tr=cls("UnityEngine","Transform"),*cam=cls("UnityEngine","Camera");
 c_go=method(comp,"get_gameObject",0);c_tr=method(comp,"get_transform",0);go_layer=method(go,"get_layer",0);tr_parent=method(tr,"get_parent",0);
 cam_all=method(cam,"get_allCameras",0);cam_get_mask=method(cam,"get_cullingMask",0);cam_set_mask=method(cam,"set_cullingMask",1);
 cam_get_far=method(cam,"get_farClipPlane",0);cam_set_far=method(cam,"set_farClipPlane",1);cam_depth=maybe(cam,"get_depth",0);
 beh_enabled=maybe(cls("UnityEngine","Behaviour"),"get_enabled",0);
 void *q=cls("UnityEngine","QualitySettings");vsync_get=maybe(q,"get_vSyncCount",0);vsync_set=maybe(q,"set_vSyncCount",1);
 class_name=exp("class_get_name");particle_class=cls("UnityEngine","ParticleSystemRenderer");
 bound=true;
}
std::string utf8(void *s){
 if(!s)return {};const int n=fn<int(*)(void*)>(string_length)(s);const uint16_t *c=static_cast<const uint16_t*>(fn<void*(*)(void*)>(boot.runtime.string_chars)(s));
 std::string out;for(int i=0;i<n&&i<80;++i)out+=c[i]<0x80?char(c[i]):'?';return out;
}
// A name without its numbers and "(Clone)", so pooled copies and map tiles fall into one group.
std::string plain(std::string s){
 const size_t c=s.find("(Clone)");if(c!=std::string::npos)s.erase(c,7);
 std::string out;for(char ch:s){if((ch>='0'&&ch<='9')||ch=='-'||ch=='_'||ch==' '||ch=='('||ch==')'||ch==','||ch=='.'){if(out.empty()||out.back()!='#')out+='#';}else out+=ch;}
 return out;
}
// "layer | class | root/child/.../own": the top three levels and the object's own name.
std::string group_of(void *renderer){
 Root go(invoke(c_go,renderer));int layer=get_int(go_layer,go.get());
 const std::string ln="L"+std::to_string(layer);
 std::vector<std::string> chain;Root t(invoke(c_tr,renderer));
 for(int depth=0;t.get()&&depth<24;++depth){
  chain.push_back(plain(utf8(invoke(o_name,t.get()))));
  void *p=invoke(tr_parent,t.get());if(!p)break;
  Root next(p);t.~Root();new(&t)Root(next.get());
 }
 std::string path;const int n=int(chain.size());
 for(int i=n-1;i>=0&&i>=n-3;--i)path+=(path.empty()?"":"/")+chain[i];
 if(n>3&&klass(renderer)==particle_class){path.clear();for(int i=n-1;i>=0;--i)path+=(path.empty()?"":"/")+chain[i];}
 else if(n>3)path+="/../"+chain[0];
 return ln+" | "+fn<const char*(*)(void*)>(class_name)(klass(renderer))+" | "+path;
}
std::string lower(std::string s){for(char &c:s)if(c>='A'&&c<='Z')c+=32;return s;}
void dump(){
 {Root cams(invoke(cam_all,nullptr));const uintptr_t n=length(cams.get());
  for(uintptr_t i=0;i<n;++i){void *c=element(cams.get(),i);if(!c)continue;
   PLOG("camera %s mask=%08x far=%.0f depth=%.0f enabled=%d",utf8(invoke(o_name,c)).c_str(),unsigned(get_int(cam_get_mask,c)),get_float(cam_get_far,c),cam_depth?get_float(cam_depth,c):-99.f,beh_enabled?int(get_bool(beh_enabled,c)):-1);}}
 Root all=find_all(renderer_class);const uintptr_t count=length(all.get());
 std::map<std::string,std::pair<int,int>> groups;  // group -> {enabled, disabled}
 for(uintptr_t i=0;i<count;++i){void *r=element(all.get(),i);if(!r)continue;
  auto &g=groups[group_of(r)];if(get_bool(r_get_enabled,r))++g.first;else ++g.second;}
 std::vector<std::pair<int,std::string>> order;for(auto &g:groups)order.emplace_back(g.second.first+g.second.second,g.first);
 std::sort(order.rbegin(),order.rend());
 PLOG("renderers %d in %d groups",int(count),int(order.size()));
 int shown=0;for(auto &o:order){if(++shown>160)break;auto &g=groups[o.second];PLOG("%5d on %4d off  %s",g.first,g.second,o.second.c_str());}
}
struct Changed {
 std::unordered_map<void*,uintptr_t> renderers;                     // switched off -> GC handle
 std::vector<std::pair<uintptr_t,std::pair<int,float>>> cameras;   // handle -> {mask, far}
 int fps=0,vsync=-1;bool any=false;
} changed;
void restore(){
 for(auto &r:changed.renderers){void *o=target(r.second);if(o){uint8_t on=1;void *a[]={&on},*ex=nullptr;fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(r_set_enabled,o,a,&ex);}
  fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(r.second);}
 changed.renderers.clear();
 for(auto &c:changed.cameras){void *o=target(c.first);if(o){void *ex=nullptr;int m=c.second.first;float f=c.second.second;void *a[]={&m},*b[]={&f};
   fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(cam_set_mask,o,a,&ex);fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(cam_set_far,o,b,&ex);}
  fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(c.first);}
 changed.cameras.clear();
 if(changed.fps){set_int(app_set_fps,changed.fps);changed.fps=0;}
 if(changed.vsync>=0){set_int(vsync_set,changed.vsync);changed.vsync=-1;}
 changed.any=false;
}
struct Command {bool dump=false,particles=false;int fps=0;unsigned mask=0;float far=0;std::vector<std::string> hide;};
Command parse(const std::string &text){
 Command c;size_t at=0;
 while(at<=text.size()){
  size_t end=text.find(';',at);if(end==std::string::npos)end=text.size();
  const std::string part=text.substr(at,end-at);at=end+1;
  if(part=="dump")c.dump=true;
  else if(part=="ps=0")c.particles=true;
  else if(!part.compare(0,4,"fps="))c.fps=atoi(part.c_str()+4);
  else if(!part.compare(0,5,"mask="))c.mask=unsigned(strtoul(part.c_str()+5,nullptr,16));
  else if(!part.compare(0,4,"far="))c.far=float(atof(part.c_str()+4));
  else if(!part.compare(0,5,"hide=")){size_t p=5;while(p<=part.size()){size_t e=part.find(',',p);if(e==std::string::npos)e=part.size();if(e>p)c.hide.push_back(lower(part.substr(p,e-p)));p=e+1;}}
 }
 return c;
}
// Applied again every 2 s: map tiles and effects keep arriving.
void apply_command(const Command &c){
 if(c.fps&&!changed.fps){changed.fps=get_int(app_get_fps);if(vsync_get&&vsync_set){changed.vsync=get_int(vsync_get);set_int(vsync_set,0);}set_int(app_set_fps,c.fps);changed.any=true;}
 if(c.mask||c.far>0){
  Root cams(invoke(cam_all,nullptr));const uintptr_t n=length(cams.get());
  for(uintptr_t i=0;i<n;++i){void *cam=element(cams.get(),i);if(!cam)continue;
   bool known=false;for(auto &k:changed.cameras)if(target(k.first)==cam)known=true;
   const int mask=get_int(cam_get_mask,cam);const float far=get_float(cam_get_far,cam);
   if(!known){const uintptr_t h=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(cam,0);changed.cameras.push_back({h,{mask,far}});changed.any=true;}
   if(c.mask&&(unsigned(mask)&c.mask))set_int(cam_set_mask,int(unsigned(mask)&~c.mask),cam);
   if(c.far>0&&far>c.far)set_float(cam_set_far,c.far,cam);
  }
 }
 if(c.hide.empty()&&!c.particles)return;
 Root all=find_all(renderer_class);const uintptr_t count=length(all.get());int n=0;
 for(uintptr_t i=0;i<count;++i){
  void *r=element(all.get(),i);if(!r||!get_bool(r_get_enabled,r))continue;
  const std::string g=lower(group_of(r));bool off=false;
  if(c.particles&&klass(r)==particle_class&&g.find("lure")==std::string::npos)off=true;
  for(const std::string &h:c.hide)if(g.find(h)!=std::string::npos){off=true;break;}
  if(!off)continue;
  if(!changed.renderers.count(r)){const uintptr_t h=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(r,0);changed.renderers.emplace(r,h);}
  set_bool(r_set_enabled,false,r);++n;changed.any=true;
 }
 if(n)PLOG("switched off %d renderers (%d held)",n,int(changed.renderers.size()));
}
uint64_t frames=0,read_at=0,fps_at=0,apply_at=0;std::string current;
// Called every frame from the battery tick, on the Unity thread, after the runtime is bound.
void tick(uint64_t now,void (*ensure)()){
 ++frames;
 if(now-read_at<1000)return;read_at=now;
 char a[PROP_VALUE_MAX]{},b[PROP_VALUE_MAX]{};__system_property_get("debug.pgrazor.scene",a);__system_property_get("debug.pgrazor.scene2",b);
 std::string text=a;if(b[0])text+=std::string(";hide=")+b;
 if(text.empty()){if(!current.empty()){current.clear();if(changed.any)restore();PLOG("probe off");}frames=0;fps_at=now;return;}
 ensure();if(!bound)bind_probe();
 if(now-fps_at>=5000){if(fps_at)PLOG("fps %.1f",double(frames)*1000.0/double(now-fps_at));frames=0;fps_at=now;}
 const Command c=parse(text);
 if(text!=current){current=text;if(changed.any)restore();PLOG("probe: %s",text.c_str());if(c.dump)dump();apply_at=0;}
 if(now>=apply_at){apply_at=now+2000;apply_command(c);}
}
#undef PLOG
}  // namespace probe
