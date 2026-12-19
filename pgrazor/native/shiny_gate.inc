// Block non-shiny (Catching > Throws). With it on, a tapped wild, lure or incense Pokemon opens only when
// its encounter says it is shiny. The check is the Shiny Scanner's: the map Pokemon's own
// SendEncounterRequest, whose answer the game keeps on it. A non-shiny one stays closed and gets a mark
// above its head; a shiny one is tapped again for the player (Catch on map takes it when that is on).
// A refused encounter is also tapped again, so the game shows its own message. Anything the check
// cannot read opens as usual. Only wild, incense and lure spawns are checked; every other map Pokemon
// (research rewards, Routes, Rocket, raids, a sleeping Snorlax...) is left to the game.
// Included inside map_catch.cpp's anonymous namespace after map_auto_throw_game.inc.
constexpr int64_t kGateAnswerMs=15000,kGateMarkMs=150,kGateMarkRefreshMs=1000;
constexpr size_t kGateChecks=4,kGateMarks=12,kGateKnown=512;
struct GateCheck{uint64_t id=0;int64_t at=0;Root target,promise;};
// head: the top of its tap volume above its feet, in world units; <0 not read yet, 0 unreadable.
struct GateMark{uint64_t id=0;Root target;float head=-1;};
std::vector<GateCheck> gate_checks;
std::vector<GateMark> gate_marks;
std::map<uint64_t,bool> gate_known;  // encounter id -> shiny, for gate_account (each account rolls its own shiny)
std::string gate_account;
// gate_live: a map tick ran since the runtime last stopped. Without ticks a held tap would never be answered.
bool gate_reopening=false,gate_live=false;
int64_t gate_next_draw=0,gate_sent_at=0;
std::string gate_sent;

void gate_event(const char* phase,const std::string& message){
    auto tr=transport();if(!tr||!tr->emit)return;
    const std::string json=std::string("{\"phase\":\"")+phase+"\",\"message\":"+json_quote(message)+"}";
    PgrRuntimeTransportString s[]={{"shiny-gate",10},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,s,2);
}
// "x,y;x,y" (0..1 of the screen, y down); empty hides every mark. Not logged by Java.
void gate_send_marks(const std::string& marks,int64_t now){
    if(marks==gate_sent&&(marks.empty()||now-gate_sent_at<kGateMarkRefreshMs))return;
    auto tr=transport();if(!tr||!tr->emit)return;
    PgrRuntimeTransportString s[]={{"shiny-marks",11},{marks.c_str(),uint32_t(marks.size())}};
    if(tr->emit(19,nullptr,0,s,2)==0){gate_sent=marks;gate_sent_at=now;}
}
bool gate_kind(void* tapped){
    const std::string name=obj_class_name(tapped);
    return name=="WildMapPokemon"||name=="IncenseMapPokemon"||name=="TroyDiskMapPlacePokemon";
}
bool gate_on(const MapTapPermission& p){return p.coherent&&p.foreground&&p.config.nonshiny_block;}
void gate_remember(uint64_t id,bool shiny){if(gate_known.size()>=kGateKnown)gate_known.clear();gate_known[id]=shiny;}

// The Pokemon in a stored encounter answer: a PokemonProto field, or the one inside a WildPokemonProto.
void* gate_pokemon(void* response){
    void* k=obj_klass(response);
    for(int wild=0;wild<2;++wild){
        void* f=nullptr;
        try{f=find_field_by_type_and_offset(k,wild?"Holoholo.Rpc.WildPokemonProto":"Holoholo.Rpc.PokemonProto");}catch(const Failure&){continue;}
        void* v=read_field_val<void*>(response,f);if(!v)continue;
        if(!wild)return v;
        return read_field_val<void*>(v,find_field_by_name_checked(obj_klass(v),"Pokemon","Holoholo.Rpc.PokemonProto"));
    }
    return nullptr;
}
// From the answer the game keeps on the map Pokemon: 1 shiny, 0 not shiny, -1 no answer, -2 refused.
int gate_read(void* target){
    const MapKind& kind=map_kind(obj_klass(target));require(kind.ok,"Unsupported map Pokemon");
    Root response(read_field_val<void*>(target,kind.f_response));if(!response)return -1;
    if(read_field_val<int>(response.get(),kind.f_status)!=kind.success)return -2;
    Root pokemon(gate_pokemon(response.get()));require(bool(pokemon),"No Pokemon in the encounter answer");
    Root display(call_obj(pokemon.get(),"get_PokemonDisplay"));require(bool(display),"No Pokemon display");
    return read_field_val<bool>(display.get(),find_field_by_name_checked(obj_klass(display.get()),"Shiny","System.Boolean"))?1:0;
}
void gate_mark(void* target,uint64_t id){
    for(const auto& m:gate_marks)if(m.id==id)return;
    if(gate_marks.size()>=kGateMarks)gate_marks.erase(gate_marks.begin());
    GateMark m;m.id=id;m.target=Root(target);gate_marks.push_back(std::move(m));gate_next_draw=0;
}
// The player's tap again, for a shiny or a refused encounter. Only a shiny goes to Catch on map: a refused
// one goes straight to the game, which shows why (Catch on map would retry it and then never take it again).
void gate_open(void* target,bool blocked,bool shiny){
    if(blocked){gate_event("held","Another automation is running; tap it again");return;}
    if(shiny&&map_tap_consume(target,map_gate&&map_hook_ready&&map_command_free(),map_vgp_busy()))return;
    void* tap=require_method(resolve_class("Niantic.Holoholo.Map","MapPokemon"),"OnTap",2);
    struct Flag{Flag(){gate_reopening=true;}~Flag(){gate_reopening=false;}} flag;
    void* args[]={nullptr,nullptr};invoke_method(tap,target,args);
}

// From the map tap hook: true when the tap is kept from the game.
bool shiny_gate_hold(void* tapped){
    if(gate_reopening||!gate_live||!tapped||!gate_on(map_permission()))return false;
    try{
        if(!gate_kind(tapped)||!map_real_eligible(tapped))return false;
        const uint64_t id=map_real_id(tapped);if(!id)return false;
        const std::string account=real_read_account_id();
        if(account!=gate_account){gate_known.clear();gate_checks.clear();gate_marks.clear();gate_account=account;}
        auto known=gate_known.find(id);
        if(known==gate_known.end()){
            const int shiny=gate_read(tapped);
            if(shiny>=0){gate_remember(id,shiny==1);known=gate_known.find(id);}
        }
        if(known!=gate_known.end()){
            if(known->second)return false;
            gate_mark(tapped,id);gate_event("not-shiny","Not shiny");return true;
        }
        for(const auto& c:gate_checks)if(c.id==id)return true;
        if(gate_checks.size()>=kGateChecks){gate_event("busy","Still checking; tap again in a moment");return true;}
        GateCheck c;c.id=id;c.at=clock_ms();c.target=Root(tapped);
        c.promise=Root(invoke_method(map_kind(obj_klass(tapped)).m_encounter,tapped));require(bool(c.promise),"Check not sent");
        gate_checks.push_back(std::move(c));gate_event("checking","Checking for shiny");return true;
    }catch(const Failure& f){gate_event("failed",f.where+"; opened as usual");return false;}
    catch(...){gate_event("failed","Check failed; opened as usual");return false;}
}

struct GateVec3{float x,y,z;};
struct GateBounds{GateVec3 center,extents;};
// The height of the Pokemon's tap volume above its feet, read once per mark.
float gate_head(void* target){
    try{
        Root type=type_object_of(resolve_class("UnityEngine","Collider"));void* a[]={type.get()};
        Root collider(call_obj(target,"GetComponentInChildren",1,a));if(!collider)return 0;
        const GateBounds b=unbox_val<GateBounds>(call_obj(collider.get(),"get_bounds"));
        Root transform(call_obj(target,"get_transform"));if(!transform)return 0;
        const GateVec3 base=unbox_val<GateVec3>(call_obj(transform.get(),"get_position"));
        const float top=b.center.y+b.extents.y-base.y;
        return std::isfinite(top)&&top>0&&top<50?top:0;
    }catch(const Failure&){return 0;}
}
// Where the top of its head is on the screen. The main camera must agree with the VGP icon's projection
// of its feet (fx, fy), or this is not the camera the map is drawn with and the feet point is used.
bool gate_head_point(void* target,float head,double fx,double fy,double& x,double& y){
    if(head<=0)return false;
    try{
        Root camera(invoke_method(require_method(resolve_class("UnityEngine","Camera"),"get_main",0),nullptr));if(!camera)return false;
        const int w=unbox_val<int32_t>(call_obj(camera.get(),"get_pixelWidth")),h=unbox_val<int32_t>(call_obj(camera.get(),"get_pixelHeight"));
        if(w<16||h<16)return false;
        auto project=[&](GateVec3 p,double& px,double& py){
            void* a[]={&p};const GateVec3 s=unbox_val<GateVec3>(call_obj(camera.get(),"WorldToScreenPoint",1,a));
            if(!(s.z>0)||!std::isfinite(s.x)||!std::isfinite(s.y))return false;
            px=s.x/w;py=1.0-s.y/h;return true;
        };
        Root transform(call_obj(target,"get_transform"));if(!transform)return false;
        const GateVec3 base=unbox_val<GateVec3>(call_obj(transform.get(),"get_position"));
        double bx=0,by=0;if(!project(base,bx,by)||std::fabs(bx-fx)>0.03||std::fabs(by-fy)>0.03)return false;
        return project(GateVec3{base.x,base.y+head,base.z},x,y)&&y<=by+0.001&&by-y<0.6;
    }catch(const Failure&){return false;}
}
void gate_draw(uint64_t tid,int64_t now,bool map_shown){
    if(now<gate_next_draw)return;
    gate_next_draw=now+kGateMarkMs;
    std::string marks;
    const auto* api=static_cast<const PgrVgpMarkerApi*>(pgrazor_vgp_marker_api(1));
    for(size_t i=0;i<gate_marks.size();){
        GateMark& m=gate_marks[i];void* target=m.target.get();bool alive=false;
        try{alive=target&&unity_obj_alive(target)&&!unbox_val<bool>(call_obj(target,"get_Destroyed"));}catch(const Failure&){}
        if(!alive){gate_marks.erase(gate_marks.begin()+long(i));continue;}
        ++i;
        if(!map_shown||!api||!api->project)continue;
        PgrVgpMarkerResult r{};r.version=1;r.size=sizeof(r);
        if(api->project(target,2500,tid,&r)!=1||!r.visible||!std::isfinite(r.x)||!std::isfinite(r.y))continue;
        if(m.head<0)m.head=gate_head(target);
        // Without a head point the mark goes a little above its feet.
        double x=r.x,y=r.y-0.035;if(!gate_head_point(target,m.head,r.x,r.y,x,y)){x=r.x;y=r.y-0.035;}
        // Java drops the whole update for any point off the screen, so leave this one out instead.
        if(!(x>=0&&x<=1&&y<=1))continue;
        char one[48];std::snprintf(one,sizeof(one),"%s%.4f,%.4f",marks.empty()?"":";",x,y<0?0:y);marks+=one;
    }
    gate_send_marks(marks,now);
}

// Every map tick: follows the checks to their answers and keeps the marks on their Pokemon.
void shiny_gate_tick(uint64_t tid,bool blocked){
    gate_live=true;
    const auto p=map_permission();
    if(!p.coherent)return;  // settings changing this frame: keep checks and marks for the next one
    if(!gate_on(p)){
        gate_checks.clear();gate_marks.clear();
        if(!gate_sent.empty())gate_send_marks("",clock_ms());
        return;
    }
    const int64_t now=clock_ms();
    for(size_t i=0;i<gate_checks.size();){
        GateCheck& c=gate_checks[i];bool done=true;
        try{
            void* target=c.target.get();
            if(!target||!map_real_alive(target))gate_event("gone","Left the map before the check finished");
            else{
                Root wrapper;const int rc=map_poll_response(c.promise.get(),tid,wrapper);
                if(rc==PGR_VR_PENDING&&now-c.at<=kGateAnswerMs)done=false;
                else if(rc!=PGR_VR_DONE)gate_event("failed","No answer; tap it again");
                else{
                    const int shiny=gate_read(target);
                    if(shiny==1){gate_remember(c.id,true);gate_event("shiny","Shiny!");gate_open(target,blocked,true);}
                    else if(shiny==0){gate_remember(c.id,false);gate_mark(target,c.id);gate_event("not-shiny","Not shiny");}
                    else{gate_event("refused","Encounter refused; opened as usual");gate_open(target,blocked,false);}
                }
            }
        }catch(const Failure& f){gate_event("failed",f.where);}
        catch(...){gate_event("failed","Check failed");}
        if(done)gate_checks.erase(gate_checks.begin()+long(i));else ++i;
    }
    int map_shown=0;auto tr=transport();if(!tr||tr->get_bool(38,&map_shown))map_shown=0;
    gate_draw(tid,now,map_shown==1);
}
