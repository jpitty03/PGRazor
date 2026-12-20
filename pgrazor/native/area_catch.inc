// Area catch (Catching > Auto throw). With Catch on map on and a radius chosen, tapping a Pokemon catches it
// and every other wild, lure and incense Pokemon within that radius of it, each as its own Catch on map catch
// (they run side by side like fast taps). A ring is shown around the tapped Pokemon. Ground taps are left
// alone (walk / teleport keep working). With Block non-shiny on, the others are taken only when already
// known to be shiny: an area tap never checks them.
// The tap hook queues the tapped Pokemon; the search runs on the next map tick.
// Included inside map_catch.cpp's anonymous namespace after shiny_gate.inc.
constexpr size_t kAreaPending=4,kAreaScan=512,kAreaRingPoints=36;
constexpr int64_t kAreaStaleMs=1500;
struct AreaVec3{float x,y,z;};
struct AreaLatLng{double lat,lon;};
struct AreaTap{Root target;int64_t ms=0;int limit=0,reserve[4]{};};
std::deque<AreaTap> area_taps;

// From the map tap hook, after the tapped Pokemon started its own catch.
void area_queue(void* tapped){
    if(!tapped||area_taps.size()>=kAreaPending)return;
    const auto p=map_permission();
    if(!map_mode_on(p)||p.config.area_m<=0||p.config.cooldown_ms||!gate_kind(tapped))return;
    AreaTap a;a.target=Root(tapped);a.ms=clock_ms();area_taps.push_back(std::move(a));
}

double area_meters(AreaLatLng a,AreaLatLng b){
    constexpr double kR=6371000.0,kRad=3.14159265358979323846/180.0;
    const double dlat=(b.lat-a.lat)*kRad,dlon=(b.lon-a.lon)*kRad;
    const double h=std::sin(dlat/2)*std::sin(dlat/2)+std::cos(a.lat*kRad)*std::cos(b.lat*kRad)*std::sin(dlon/2)*std::sin(dlon/2);
    return 2*kR*std::asin(std::min(1.0,std::sqrt(h)));
}
bool area_where(void* target,AreaLatLng& at,AreaVec3& pos){
    at=unbox_val<AreaLatLng>(call_obj(target,"get_Location"));
    if(!std::isfinite(at.lat)||!std::isfinite(at.lon)||std::fabs(at.lat)>90||std::fabs(at.lon)>180)return false;
    Root transform(call_obj(target,"get_transform"));if(!transform)return false;
    pos=unbox_val<AreaVec3>(call_obj(transform.get(),"get_position"));
    return std::isfinite(pos.x)&&std::isfinite(pos.y)&&std::isfinite(pos.z);
}

// The ring as the map camera sees it: "cx,cy;x,y;..." (0..1 of the screen, y down; the centre first). The camera
// must put the centre where the VGP marker projection puts the Pokemon, or it is not the camera the map is drawn with.
void area_ring(void* target,AreaVec3 center,float radius,uint64_t tid){
    const auto* api=static_cast<const PgrVgpMarkerApi*>(pgrazor_vgp_marker_api(1));
    PgrVgpMarkerResult r{};r.version=1;r.size=sizeof(r);
    if(!api||!api->project||api->project(target,2500,tid,&r)!=1||!r.visible){map_event("area-ring","Pokemon not on screen");return;}
    Root camera(invoke_method(require_method(resolve_class("UnityEngine","Camera"),"get_main",0),nullptr));
    if(!camera){map_event("area-ring","No map camera");return;}
    const int w=unbox_val<int32_t>(call_obj(camera.get(),"get_pixelWidth")),h=unbox_val<int32_t>(call_obj(camera.get(),"get_pixelHeight"));
    if(w<16||h<16)return;
    auto project=[&](AreaVec3 p,double& px,double& py){
        void* args[]={&p};const AreaVec3 s=unbox_val<AreaVec3>(call_obj(camera.get(),"WorldToScreenPoint",1,args));
        if(!(s.z>0)||!std::isfinite(s.x)||!std::isfinite(s.y))return false;
        px=s.x/w;py=1.0-s.y/h;return true;
    };
    double cx=0,cy=0;
    if(!project(center,cx,cy)||std::fabs(cx-r.x)>0.03||std::fabs(cy-r.y)>0.03){
        char why[96];std::snprintf(why,sizeof(why),"Camera mismatch (%.3f,%.3f vs %.3f,%.3f)",cx,cy,double(r.x),double(r.y));
        map_event("area-ring",why);return;
    }
    std::string ring;char one[40];
    std::snprintf(one,sizeof(one),"%.4f,%.4f",cx,cy);ring+=one;
    size_t points=0;
    for(size_t i=0;i<kAreaRingPoints;++i){
        const double t=2*3.14159265358979323846*double(i)/kAreaRingPoints;
        double x=0,y=0;
        if(!project(AreaVec3{center.x+radius*float(std::cos(t)),center.y,center.z+radius*float(std::sin(t))},x,y))continue;
        if(!(x>-2&&x<3&&y>-2&&y<3))continue;
        std::snprintf(one,sizeof(one),";%.4f,%.4f",x,y);ring+=one;++points;
    }
    if(points<8){map_event("area-ring","Ring off the screen");return;}
    auto tr=transport();if(!tr||!tr->emit)return;
    PgrRuntimeTransportString s[]={{"area-ring",9},{ring.c_str(),uint32_t(ring.size())}};tr->emit(19,nullptr,0,s,2);
}

// The game's own Sound effects setting, 0..100: 0 when muted. -1 when it cannot be read.
int area_sfx_percent(){
    static void *muted=nullptr,*volume=nullptr;
    try{
        if(!muted){
            void* k=resolve_class("Niantic.Holoholo.PersistentData","Preferences");
            volume=require_map_method(k,"get_SfxChannelVolume",0,"System.Single");
            muted=require_map_method(k,"get_SfxChannelMuted",0,"System.Boolean");
        }
        if(unbox_val<bool>(invoke_method(muted,nullptr)))return 0;
        const float v=unbox_val<float>(invoke_method(volume,nullptr));
        if(!std::isfinite(v)||v<0)return -1;
        return int(std::lround(std::min(100.0,v<=1.0f?v*100.0:double(v))));
    }catch(const Failure&){return -1;}
}
// The scoop sound: "pokemon,volume" (volume 0..100, the game's Sound effects level; -1 unknown). Java plays it.
void area_sound(int pokemon,int sfx){
    auto tr=transport();if(!tr||!tr->emit)return;
    const std::string s=std::to_string(pokemon)+","+std::to_string(sfx);
    PgrRuntimeTransportString parts[]={{"area-sound",10},{s.c_str(),uint32_t(s.size())}};tr->emit(19,nullptr,0,parts,2);
}

// Every MapPokemon in the scene (one search per area tap).
Root area_find_all(){
    Root type=type_object_of(resolve_class("Niantic.Holoholo.Map","MapPokemon"));
    if(void* unsorted=pgr_scene_find_all_method()){
        int32_t none=0;void* args[]={type.get(),&none};return Root(invoke_method(unsorted,nullptr,args));
    }
    static void* find=nullptr;
    if(!find)find=require_map_method(resolve_class("UnityEngine","Object"),"FindObjectsOfType",1,"UnityEngine.Object[]","System.Type");
    void* args[]={type.get()};return Root(invoke_method(find,nullptr,args));
}

void area_catch(const AreaTap& a,uint64_t tid){
    const auto p=map_permission();
    if(!map_mode_on(p)||p.config.cooldown_ms||p.config.area_m<=0)return;
    void* tapped=a.target.get();
    if(!tapped||!unity_obj_alive(tapped))return;
    const uint64_t tapped_id=map_real_id(tapped);
    if(a.limit){
        auto *seed=map_tap_find(tapped_id);
        if(!seed||seed->stop_new||seed->actionRadius!=p.config.area_m||!map_gate||!map_command_free())return;
    }
    AreaLatLng center{};AreaVec3 center_pos{};
    if(!area_where(tapped,center,center_pos)){map_event("area","Tapped Pokemon position unreadable");return;}
    Root all=area_find_all();
    if(!all)return;
    auto length=fn<size_t(*)(void*)>(exp_sym("array_length"));
    const size_t n=std::min<size_t>(length(all.get()),kAreaScan);
    std::vector<std::pair<double,Root>> near;
    // The world scale comes from the farthest other Pokemon: metres apart on the map against world units apart.
    double scale_m=0,scale_world=0;
    for(size_t i=0;i<n;++i){
        void** items=reinterpret_cast<void**>(static_cast<char*>(all.get())+32);
        Root target(items[i]);
        try{
            if(!target||target.get()==tapped||!gate_kind(target.get())||!map_real_alive(target.get()))continue;
            AreaLatLng at{};AreaVec3 pos{};if(!area_where(target.get(),at,pos))continue;
            const double m=area_meters(center,at),world=std::hypot(pos.x-center_pos.x,pos.z-center_pos.z);
            if(std::isfinite(m)&&std::isfinite(world)&&world>scale_world&&m>1){scale_world=world;scale_m=m;}
            if(std::isfinite(m)&&m<=p.config.area_m&&map_real_id(target.get())!=tapped_id&&map_real_eligible(target.get()))near.emplace_back(m,std::move(target));
        }catch(const Failure&){}
    }
    if(scale_world>0)try{area_ring(tapped,center_pos,float(p.config.area_m*scale_world/scale_m),tid);}catch(const Failure& f){map_event("area-ring",f.where);}
    std::sort(near.begin(),near.end(),[](const auto& l,const auto& r){return l.first<r.first;});
    const bool shiny_only=gate_on(p);const std::string account=shiny_only?real_read_account_id():std::string();
    int started=0,skipped=0;
    for(auto& c:near){
        if(shiny_only){
            const auto known=account==gate_account?gate_known.find(map_real_id(c.second.get())):gate_known.end();
            if(known==gate_known.end()||!known->second){++skipped;continue;}
        }
        if(a.limit&&started+1>=a.limit)break;
        const size_t before=map_tap_count();
        map_tap_consume(c.second.get(),map_gate&&map_hook_ready&&map_command_free(),map_vgp_busy());
        if(map_tap_count()==before)continue;
        ++started;
        if(a.limit){
            auto &session=map_taps.back();
            session.actionRadius=p.config.area_m;
            for(int i=1;i<=3;i++)session.ballReserve[i]=a.reserve[i];
        }
    }
    std::string msg=std::to_string(near.size())+" more within "+std::to_string(p.config.area_m)+" m, "+std::to_string(started)+" started";
    if(skipped)msg+=", "+std::to_string(skipped)+" not known shiny";
    if(started>0){
        const int sfx=area_sfx_percent();area_sound(started+1,sfx);
        msg+=sfx<0?", sound: game setting unread":", sound "+std::to_string(sfx)+"%";
    }
    map_event("area",msg,started);
}
// One waiting area tap per map tick.
void area_tick(uint64_t tid){
    if(area_taps.empty())return;
    AreaTap a=std::move(area_taps.front());area_taps.pop_front();
    if(clock_ms()-a.ms>kAreaStaleMs){map_event("area","Area tap expired");return;}
    try{area_catch(a,tid);}catch(const Failure& f){map_event("area",f.where);}
}
