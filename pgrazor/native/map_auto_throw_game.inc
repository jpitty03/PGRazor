// Game 0.435.2 adapter. Same silent MapPokemon RPCs as VGP+, explicit tap ownership.
// Included inside map_catch.cpp's anonymous namespace: headers must be included by that file, at
// global scope. Including vgp_marker.h here gave this file a private copy of its shared variable.
bool map_gate=false,map_hook_attempted=false,map_hook_ready=false,map_hook_frame=false;
using MapTapFn=void(*)(void*,void*,void*,void*);
MapTapFn map_original=nullptr;
bool shiny_gate_hold(void* tapped);  // shiny_gate.inc
void* map_wild_class=nullptr;

bool map_vgp_busy(){
    auto api=static_cast<const PgrVgpControllerApi*>(pgrazor_vgp_controller_api(1));
    if(!api||!api->sample)return true;
    PgrVgpControllerSample sample{};sample.version=1;sample.size=sizeof(sample);
    return api->sample(&sample)!=0||sample.phase!=PGR_VGC_PH_NONE;
}
// A walking Auto Rocket, Auto Max or Auto Gym session holds the command slot for its whole run, but
// between its stops the map is free (the same window VGP+ catches in): a tap is caught on the map then.
bool map_window=false;
bool map_command_free(){
    if(map_window)return true;
    auto tr=transport();char command[1280]{};uint32_t n=0;
    return tr&&tr->get_string(12,command,sizeof(command),&n)==0&&n<sizeof(command)&&map_command_idle(command,n,pgr_incense_map_token(owner));
}
// Every tappable map Pokemon derives from MapPokemon: wild spawns, incense spawns, lure spawns and
// event spawn types. Each class is checked once. One is caught on the map only if it has the same
// encounter and capture calls as a wild spawn and exactly one stored encounter response whose
// success value is known; any other class keeps the game's normal encounter screen.
struct MapKind{void* klass=nullptr;bool ok=false;void *m_encounter=nullptr,*f_response=nullptr,*f_status=nullptr;int success=0;};
std::vector<MapKind> map_kinds;
void map_bind_kind(MapKind& k){
    void* base=resolve_class("Niantic.Holoholo.Map","MapPokemon");
    require(fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(base,k.klass),"Not a map Pokemon");
    k.m_encounter=require_map_method(k.klass,"SendEncounterRequest",0,
        "Niantic.Promises.IPromise<Niantic.Holoholo.Map.PokemonEncounterResponse>");
    require_map_method(k.klass,"TryCapture",2,"Niantic.Promises.IPromise<Holoholo.Rpc.CatchPokemonOutProto>",
        "Niantic.Holoholo.Encounter.PokeballThrow","Holoholo.Rpc.ARPlusEncounterValuesProto");
    auto get_field=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name);
    auto field_type=fn<void*(*)(void*)>(boot.meta.field_get_type);
    if(k.klass==map_wild_class){
        k.f_response=find_field_by_name_checked(map_wild_class,PGR_GAME_SMART_CATCH_BINDING_CPP_EMBS_NAME,"Holoholo.Rpc.EncounterOutProto");
    }else{
        auto fields=fn<void*(*)(void*,void**)>(exp_sym("class_get_fields"));
        auto flags=fn<int(*)(void*)>(boot.meta.field_get_flags);
        auto parent=fn<void*(*)(void*)>(exp_sym("class_get_parent"));
        const std::string prefix="Holoholo.Rpc.",suffix="EncounterOutProto";int count=0;void* at=k.klass;
        for(int depth=0;at&&depth<12;++depth,at=parent(at)){
            void* iter=nullptr;
            while(void* f=fields(at,&iter)){
                if(flags(f)&0x10)continue;
                const std::string type=type_name_of(field_type(f));
                if(type.size()<=prefix.size()+suffix.size()||type.compare(0,prefix.size(),prefix)||
                   type.compare(type.size()-suffix.size(),suffix.size(),suffix))continue;
                k.f_response=f;++count;
            }
            if(at==base)break;
        }
        require(count==1,"Encounter response field missing or ambiguous");
    }
    void* response_class=fn<void*(*)(void*)>(boot.meta.class_from_type)(field_type(k.f_response));
    require(response_class!=nullptr,"Encounter response class unavailable");
    k.f_status=get_field(response_class,"Status");if(!k.f_status)k.f_status=get_field(response_class,"Result");
    require(k.f_status!=nullptr,"Encounter response has no status");
    void* status_class=fn<void*(*)(void*)>(boot.meta.class_from_type)(field_type(k.f_status));
    require(status_class!=nullptr,"Encounter status type unavailable");
    const char* found=nullptr;
    for(const char* name:{"EncounterSuccess","IncenseEncounterSuccess","Success"})if(get_field(status_class,name)){found=name;break;}
    require(found!=nullptr,"Encounter success value unknown");
    k.success=read_enum_literal(status_class,found);k.ok=true;
}
const MapKind& map_kind(void* klass){
    static const MapKind unsupported{};
    if(!klass)return unsupported;
    for(const auto& k:map_kinds)if(k.klass==klass)return k;
    if(map_kinds.size()>=16)return unsupported;
    MapKind k;k.klass=klass;std::string why;
    try{map_bind_kind(k);}catch(const Failure& f){k.ok=false;why=f.where;}catch(...){k.ok=false;why="native failure";}
    map_kinds.push_back(k);
    map_event(k.ok?"kind-ready":"kind-unsupported",klass_name_of(klass)+(k.ok?std::string():": "+why));
    return map_kinds.back();
}
bool map_real_alive(void* raw){
    Root target(raw);if(!target||!unity_obj_alive(target.get())||unbox_val<bool>(call_obj(target.get(),"get_Destroyed")))return false;
    // Incense and lure spawns have no VisibleOnMap; the checks below still apply to them.
    if(void* visible=find_method_in_hierarchy(obj_klass(target.get()),"get_VisibleOnMap",0))
        if(!unbox_val<bool>(invoke_method(visible,target.get())))return false;
    void* base=resolve_class("Niantic.Holoholo.Map","MapPokemon");
    // 0.439.0 renamed _selectionEnabled to _isSelectionEnabled; a missing field sent every tap to the encounter.
    const char* selection=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(base,"_isSelectionEnabled")?"_isSelectionEnabled":"_selectionEnabled";
    if(!read_field_val<bool>(target.get(),find_field_by_name_checked(base,selection,"System.Boolean")))return false;
    Root map(read_field_val<void*>(target.get(),find_field_by_name_checked(base,"mapExploreState","Niantic.Holoholo.Map.IMapExploreState")));
    return map&&unbox_val<bool>(call_obj(map.get(),"get_IsActiveAndVisible"));
}
bool map_real_eligible(void* raw){
    if(!raw||!map_kind(obj_klass(raw)).ok||!map_real_alive(raw))return false;
    // A tap or Area Catch can arrive before the next bird scan. Leave bird
    // species to the observer and its verified form/encounter handling.
    if(pgr_incense_map_token(owner)){
        const int species=unbox_val<int32_t>(call_obj(raw,"get_PokemonId"));
        if(species>=144&&species<=146)return false;
    }
    // A sleeping Snorlax has its own wake-up encounter; leave it to the game.
    void* asleep=find_method_in_hierarchy(obj_klass(raw),"get_IsSleepingSnorlax",0);
    return !asleep||!unbox_val<bool>(invoke_method(asleep,raw));
}
uint64_t map_real_id(void* raw){return unbox_val<uint64_t>(call_obj(raw,"get_EncounterId"));}
Root map_real_encounter(void* raw){
    Root target(raw);
    const MapKind& kind=map_kind(obj_klass(target.get()));require(kind.ok,"Unsupported map Pokemon");
    return Root(invoke_method(kind.m_encounter,target.get()));
}
int map_poll_response(void* promise,uint64_t tid,Root& response){
    Root hold(promise);auto api=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));
    require(api&&api->poll,"Promise observer unavailable");PgrVgpResultsResult out{};
    int rc=api->poll(hold.get(),PGR_VR_PHASE_ENCOUNTER,tid,&out);response.h=out.value_handle;return rc;
}
int map_real_poll_encounter(void* raw,void* promise,uint64_t tid,Root& response){
    Root target(raw),wrapper;int rc=map_poll_response(promise,tid,wrapper);if(rc!=PGR_VR_DONE)return rc;
    require(wrapper&&obj_class_name(wrapper.get())=="PokemonEncounterResponse","Unexpected encounter response");
    const MapKind& kind=map_kind(obj_klass(target.get()));require(kind.ok,"Unsupported map Pokemon");
    response=Root(read_field_val<void*>(target.get(),kind.f_response));require(bool(response),"Map encounter response missing");
    const int result=read_field_val<int>(response.get(),kind.f_status);
    if(result!=kind.success){
        map_event("encounter-refused","Server refused map encounter",result);require(false,"Encounter refused (range, storage, or unavailable spawn); no throw sent");
    }
    return rc;
}
int map_real_active_berry(void* response){
    if(!response)return 0;
    void* field=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(obj_klass(response),"ActiveItem");
    return field?read_field_val<int>(response,field):0;
}
int map_stock(int item){
    Root bag=resolve_di_service("Niantic.Holoholo","IItemBag");require(bool(bag),"Inventory unavailable");
    void* args[]={&item};return unbox_val<int>(call_obj(bag.get(),"GetItemCount",1,args));
}
Root map_real_berry(void* raw,int berry){
    Root target(raw);if(map_stock(berry)<=0)return Root();
    // A spawn type the berry call does not accept is thrown at without a berry.
    void* context=resolve_class_optional("Niantic.Holoholo.Map","IItemEncounterContext");
    if(!context||!fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(context,obj_klass(target.get())))return Root();
    real_ensure_berry_ready();
    Root bag=resolve_di_service("Niantic.Holoholo","IItemBag");require(bool(bag),"Berry inventory unavailable");
    void* method=require_map_method(obj_klass(bag.get()),"UseItemForEncounter",2,
        "Niantic.Promises.IPromise<Holoholo.Rpc.UseItemEncounterOutProto>","Holoholo.Rpc.Item","Niantic.Holoholo.Map.IItemEncounterContext");
    void* args[]={&berry,target.get()};Root promise(invoke_method(method,bag.get(),args));
    require(bool(promise),"Berry returned no promise; outcome unknown");return promise;
}
int map_real_poll_berry(void* promise,uint64_t tid,Root& response,int& status){
    int rc=map_poll_response(promise,tid,response);if(rc!=PGR_VR_DONE)return rc;
    require(response&&obj_class_name(response.get())=="UseItemEncounterOutProto","Unexpected berry response");
    const int raw=read_field_val<int>(response.get(),find_field_by_name_checked(obj_klass(response.get()),"Status"));
    status=raw==g_berry_success||raw==g_berry_active_exists?1:raw==g_berry_no_stock?2:0;
    if(status==1)require(map_real_active_berry(response.get())>0,"Berry response omitted effect");return rc;
}
bool map_real_value(PgrThrowValue& value){return pgr_map_throw_value(&value);}
int map_real_ball(void* raw,void* raw_response,const PgrCatchChanceOptions& cfg,const PgrThrowValue& value){
    Root target(raw),response(raw_response);
    if(cfg.autoball&&cfg.safari){
        const int safari=item_literal_opt("WildBall");
        Root display(call_obj(target.get(),"get_PokemonDisplay"));
        if(display&&safari>5){
            bool mighty=read_field_val<bool>(display.get(),find_field_by_name_checked(obj_klass(display.get()),"IsStrongPokemon","System.Boolean"));
            if(mighty&&map_stock(safari)>map_balls_in_flight(safari)&&pgr_catch_chance_offers_ball(response.get(),safari))return safari;
        }
    }
    double base[4]{};const bool rates=pgr_catch_chance_base(response.get(),base);
    int best=0;double best_chance=-1;
    // Server probabilities after a berry already include its effect.
    const double mult=(value.bullseye?2.0-value.radius:1.0)*(value.spinning?1.7:1.0);
    for(int item=1;item<=3;item++){
        if(map_stock(item)<=map_balls_in_flight(item))continue;
        if(!cfg.autoball)return item;
        if(!rates||base[item]<=0)continue;
        const double chance=1-std::pow(1-base[item],mult);
        if(chance*100>=cfg.target)return item;
        if(chance>best_chance){best=item;best_chance=chance;}
    }
    return best;
}
Root map_real_capture(void* raw,const PgrThrowValue& value){
    Root target(raw);
    require(value.item==1||value.item==2||value.item==3||pgr_is_inventory_safari_ball(value.item),"Unsupported map catch ball");
    require(map_stock(value.item)>0,"Selected ball no longer available");
    void* method=require_map_method(obj_klass(target.get()),"TryCapture",2,
        "Niantic.Promises.IPromise<Holoholo.Rpc.CatchPokemonOutProto>",
        "Niantic.Holoholo.Encounter.PokeballThrow","Holoholo.Rpc.ARPlusEncounterValuesProto");
    return invoke_auto_throw_capture(method,target,value);
}
int map_real_poll_capture(void* promise,uint64_t tid,Root& response,int& status){Root hold(promise);return poll_auto_throw(hold,tid,response,status);}
// Same hand-off as research catches: once storage lists the caught Pokemon, encounter_host applies the
// user's transfer rules (protections, keep list, PvP, Evolve first). A tapped catch honors Keep All.
int map_real_transfer(void* raw_response,uint64_t tid){
    Root response(raw_response);require(bool(response),"catch response missing");
    Root bag=resolve_di_service("Niantic.Holoholo","IPokemonBag");require(bool(bag),"Pokemon storage unavailable");
    auto aux=static_cast<const PgrVgpAuxApi*>(pgrazor_vgp_aux_api(1));require(aux&&aux->transfer,"transfer lookup unavailable");
    PgrVgpAuxTransfer out{};out.version=1;out.size=sizeof(out);
    const int rc=aux->transfer(response.get(),bag.get(),tid,2500,&out);
    if(rc==PGR_VX_OK)return 0;
    if(rc!=PGR_VX_SUCCESS)return -1;
    // Map taps follow the main transfer rules: Keep all's button is on the catch screen, which a map tap
    // never opens. Unreadable settings still keep the Pokemon.
    auto tr=transport();int keep_all=0;if(!tr||tr->get_bool(35,&keep_all)!=0)keep_all=1;else keep_all=0;
    if(pgr_research_transfer_caught(out.caught_id,response.h,bag.h,out.pokemon_handle,out.gm_handle,tid,keep_all==1?1:0)){
        response.h=0;bag.h=0;return 1;
    }
    auto free_handle=fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free);
    free_handle(out.pokemon_handle);free_handle(out.gm_handle);return 0;
}
void map_real_remove(void* raw){
    Root target(raw);
    // Every type needs this, wild spawns included: without it a caught wild spawn was still standing
    // (and being tapped) 20 s after its map catch (MuMu, 2026-11-13, maptap-test5).
    void* destroy=find_method_in_hierarchy(obj_klass(target.get()),"Destroy",0);
    if(!destroy){map_event("left-on-map",klass_name_of(obj_klass(target.get()))+": no removal call found");return;}
    invoke_method(destroy,target.get());
    map_event("removed",klass_name_of(obj_klass(target.get()))+" taken off the map");
}
// The root of a map Pokemon carries its model, ring, shadow and tap volume.
struct MapScale{float x,y,z;};
bool map_real_get_scale(void* raw,float* out){
    Root target(raw),transform(call_obj(target.get(),"get_transform"));if(!transform)return false;
    const MapScale v=unbox_val<MapScale>(call_obj(transform.get(),"get_localScale"));
    if(!std::isfinite(v.x)||!std::isfinite(v.y)||!std::isfinite(v.z)||std::fabs(v.x)<0.01f)return false;
    out[0]=v.x;out[1]=v.y;out[2]=v.z;return true;
}
void map_real_set_scale(void* raw,const float* v){
    Root target(raw);if(!unity_obj_alive(target.get()))return;
    Root transform(call_obj(target.get(),"get_transform"));if(!transform)return;
    MapScale value{v[0],v[1],v[2]};void* args[]={&value};call_obj(transform.get(),"set_localScale",1,args);
}
const MapTapAdapter& map_tap_adapter(){
    static const MapTapAdapter adapter{real_read_account_id,map_real_eligible,map_real_id,map_real_alive,map_real_encounter,
        map_real_poll_encounter,map_real_active_berry,map_real_berry,map_real_poll_berry,map_real_value,map_real_ball,
        map_real_capture,map_real_poll_capture,map_real_remove,map_real_transfer,map_real_get_scale,map_real_set_scale};return adapter;
}
// Android's long-press time. Past the upper bound the finger-down is too old to belong to this tap.
constexpr int64_t map_hold_ms=400,map_hold_max_ms=10000;
// The Pokemon last held open, so encounter Auto throw leaves it to the player (pgr_map_held_encounter).
Root map_held;int64_t map_held_at=0;
// Hold feedback: the Pokemon a finger is pressing, taken from its TapGesture (the game's map tap is that
// gesture's Tapped subscriber, MapPokemon.OnTap). Held long enough, the Pokemon grows and Java vibrates, and
// lifting then opens the encounter. TapGesture.isActive drops when the finger lifts or slides off.
struct MapPress{Root gesture,pokemon;int64_t since=0;bool ready=false,scaled=false;float scale[3]{};};
MapPress map_press;
void* map_tapped_f=nullptr;void* map_active_f=nullptr;void* map_pokemon_base=nullptr;
using MapTouchFn=void(*)(void*,void*,void*);
MapTouchFn map_touch_original=nullptr;
constexpr float map_hold_grow=1.3f;
void map_press_end(){
    if(map_press.scaled)try{map_real_set_scale(map_press.pokemon.get(),map_press.scale);}catch(...){}
    map_press=MapPress{};
}
bool map_is_pokemon(void* obj){return obj&&fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(map_pokemon_base,obj_klass(obj));}
// The map Pokemon behind a TapGesture's Tapped subscriber. The game subscribes MapPokemon.OnTap through a
// generic closure (<>c__DisplayClass8_0`1 on MuMu, 0.441.2), so a closure is searched one level deep for the
// delegate field whose target is the Pokemon; the field found is kept per closure class.
std::unordered_map<void*,void*> map_closure_handler;
void* map_tap_owner(void* target){
    if(!target||map_is_pokemon(target))return target;
    void* k=obj_klass(target);
    auto known=map_closure_handler.find(k);
    if(known!=map_closure_handler.end()){
        if(!known->second)return nullptr;
        void* handler=read_field_val<void*>(target,known->second);
        void* owner_obj=handler?call_obj(handler,"get_Target"):nullptr;
        return map_is_pokemon(owner_obj)?owner_obj:nullptr;
    }
    if(klass_name_of(k).find("DisplayClass")==std::string::npos){map_closure_handler[k]=nullptr;return nullptr;}
    auto get_fields=fn<void*(*)(void*,void**)>(exp_sym("class_get_fields"));
    auto get_flags=fn<int(*)(void*)>(boot.meta.field_get_flags);
    auto get_type=fn<void*(*)(void*)>(boot.meta.field_get_type);
    void* delegate_k=resolve_class("System","Delegate");
    void* found=nullptr;void* result=nullptr;void* iter=nullptr;
    while(void* f=get_fields(k,&iter)){
        if(get_flags(f)&0x10)continue;  // static
        const std::string type=type_name_of(get_type(f));
        if(type.rfind("System.EventHandler",0)!=0&&type.rfind("System.Action",0)!=0)continue;
        void* handler=read_field_val<void*>(target,f);
        if(!handler||!fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(delegate_k,obj_klass(handler)))continue;
        void* owner_obj=call_obj(handler,"get_Target");
        if(map_is_pokemon(owner_obj)){found=f;result=owner_obj;break;}
    }
    // Only a found field is remembered: a closure seen first on another gesture may still lead to a Pokemon.
    if(found)map_closure_handler[k]=found;
    return result;
}
void map_touch_hook(void* self,void* touch,void* method){
    map_touch_original(self,touch,method);
    if(owner!=uint64_t(gettid())||!map_tapped_f)return;
    try{
        if(!map_mode_on(map_permission()))return;
        void* invoker=read_field_val<void*>(self,map_tapped_f);if(!invoker)return;
        void* target=map_tap_owner(call_obj(invoker,"get_Target"));if(!target)return;
        map_press_end();
        map_press.gesture=Root(self);map_press.pokemon=Root(target);map_press.since=clock_ms();
    }catch(...){}  // no feedback for this touch; the tap itself is unaffected
}
void map_press_tick(){
    if(!map_press.gesture)return;
    void* gesture=map_press.gesture.get();void* pokemon=map_press.pokemon.get();
    bool pressed=false;
    try{pressed=gesture&&pokemon&&unity_obj_alive(gesture)&&unity_obj_alive(pokemon)&&read_field_val<bool>(gesture,map_active_f);}catch(...){}
    if(!pressed){map_press_end();return;}
    if(map_press.ready||clock_ms()-map_press.since<map_hold_ms)return;
    map_press.ready=true;
    try{
        if(map_real_get_scale(pokemon,map_press.scale)){
            const float big[3]={map_press.scale[0]*map_hold_grow,map_press.scale[1]*map_hold_grow,map_press.scale[2]*map_hold_grow};
            map_real_set_scale(pokemon,big);map_press.scaled=true;
        }
    }catch(...){}
    map_event("hold-ready","Release to open the encounter");
}
void map_install_touch_hook(){
    void* gesture=resolve_class("TouchScript.Gestures","TapGesture");
    map_tapped_f=find_field_by_name_checked(gesture,"tappedInvoker");
    map_active_f=find_field_by_name_checked(gesture,"isActive","System.Boolean");
    map_pokemon_base=resolve_class("Niantic.Holoholo.Map","MapPokemon");
    void* method=require_map_method(gesture,"touchBegan",1,"System.Void","TouchScript.TouchPoint");
    void* code=nullptr;std::memcpy(&code,method,sizeof(code));
    auto api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));
    PgrMetaCodeQuery query{1,sizeof(query),code,16,nullptr,0,0};require(api&&api->validate_code(&query)==0,"code validation failed");
    require(pgrazor_hook(code,reinterpret_cast<void*>(map_touch_hook),reinterpret_cast<void**>(&map_touch_original))==0&&map_touch_original,"hook unavailable");
}
void map_tap_hook(void* self,void* sender,void* event,void* method){
    if(owner==uint64_t(gettid())&&!map_hook_frame&&!busy&&!(pgr_auto_raid_busy&&pgr_auto_raid_busy())){
        struct Guard{Guard(){map_hook_frame=true;}~Guard(){map_hook_frame=false;}} guard;
        try{
            // Block non-shiny looks only at the player's own taps (the game passes its gesture and event;
            // automations pass neither).
            if((sender||event)&&shiny_gate_hold(self))return;
            // Tap and hold: the game reports the tap when the finger lifts. A player's tap held this long
            // opens the game's own encounter instead of catching on the map.
            // The press feedback decides when it saw this Pokemon pressed, so lifting after it opens, and only
            // then; otherwise the finger-down time from Java does.
            const int64_t held=(sender||event)&&pgr_touch_held_ms?pgr_touch_held_ms():-1;
            const bool pressed=(sender||event)&&map_press.pokemon&&map_press.pokemon.get()==self;
            const bool ready=pressed&&map_press.ready;
            if(pressed)map_press_end();
            if(pressed?ready:(held>=map_hold_ms&&held<=map_hold_max_ms)){
                if(map_mode_on(map_permission()))map_event("held",ready?"Held; opening the encounter":"Held "+std::to_string(held)+" ms; opening the encounter");
                map_held=Root(self);map_held_at=clock_ms();
            }else{
                const bool vgp_busy=map_vgp_busy(),command_free=map_command_free();
                // A tap during a VGP+ request waits for it instead of opening the encounter.
                const size_t before=map_tap_count();
                if(map_tap_consume(self,map_gate&&map_hook_ready&&command_free,vgp_busy)){
                    // Area catch: a tap that started a catch also takes the Pokemon around it.
                    if(map_tap_count()>before)area_queue(self);
                    return;
                }
                if(map_mode_on(map_permission()))map_event("fallback",!map_gate?"Another automation owns the game":!command_free?"Another automation command is active":"Unsupported Pokemon type, cooldown, or map not ready");
            }
        }
        catch(const Failure& f){map_event("fallback",f.where);if(map_tap_catching())return;}
        catch(...){map_event("fallback","Map tap unavailable; normal encounter retained");if(map_tap_catching())return;}
    }
    if(map_original)map_original(self,sender,event,method);
}
// A caught Pokemon put back by a map refresh: kept invisible from its first frame and removed on the next tick.
using MapInitFn=void(*)(void*,void*,void*);
MapInitFn map_init_original=nullptr;
std::vector<Root> map_ghosts;
void map_init_hook(void* self,void* proto,void* method){
    map_init_original(self,proto,method);
    if(!self||map_left.empty()||owner!=uint64_t(gettid()))return;
    try{
        Root target(self);const uint64_t id=map_real_id(target.get());if(!id)return;
        bool left=false;for(const auto& f:map_left)if(f.second==id){left=map_left.count({real_read_account_id(),id})>0;break;}
        if(!left)return;
        const float none[3]={0.001f,0.001f,0.001f};map_real_set_scale(target.get(),none);
        map_ghosts.push_back(std::move(target));
    }catch(...){}  // it only stays visible; a tap on it removes it
}
void map_ghost_tick(){
    if(map_ghosts.empty())return;
    std::vector<Root> now;now.swap(map_ghosts);
    for(auto& g:now)try{
        if(!unity_obj_alive(g.get())||unbox_val<bool>(call_obj(g.get(),"get_Destroyed")))continue;
        map_event_for(map_real_id(g.get()),0,"returned","Already caught; put back by a map refresh");map_real_remove(g.get());
    }catch(...){}
}
void map_install_init_hook(){
    void* method=require_map_method(map_wild_class,"Initialize",1,"System.Void","Holoholo.Rpc.WildPokemonProto");
    void* code=nullptr;std::memcpy(&code,method,sizeof(code));
    auto api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));
    PgrMetaCodeQuery query{1,sizeof(query),code,16,nullptr,0,0};require(api&&api->validate_code(&query)==0,"Map spawn code validation failed");
    require(pgrazor_hook(code,reinterpret_cast<void*>(map_init_hook),reinterpret_cast<void**>(&map_init_original))==0&&map_init_original,"Map spawn hook unavailable");
}
// PokeStops, Gyms and Power Spots: OnTap(object sender, EventArgs). The game passes its gesture and event;
// automations pass neither and always go through.
using MapPlaceTapFn=void(*)(void*,void*,void*,void*);
const char* const map_places[]={"MapPokestop","MapGym","MapStation"};
const char* const map_place_spaces[]={"Niantic.Holoholo.Pokestop","Niantic.Holoholo.Gym","Niantic.Holoholo.Map"};
MapPlaceTapFn map_place_original[3]{};
template<int I> void map_place_hook(void* self,void* sender,void* event,void* method){
    if((sender||event)&&owner==uint64_t(gettid())&&map_stray_tap(clock_ms())){map_event("stray-tap",std::string(map_places[I])+" tapped during map catches; not opened");return;}
    // Area spin: a player's tap (automations pass no sender or event) on a PokéStop it can spin.
    if(I==0&&(sender||event)&&pgr_radius_spin_tap&&pgr_radius_spin_tap(self))return;
    map_place_original[I](self,sender,event,method);
}
template<int I> void map_install_place_hook(){
    try{
        void* method=require_map_method(resolve_class(map_place_spaces[I],map_places[I]),"OnTap",2,"System.Void","System.Object","System.EventArgs");
        void* code=nullptr;std::memcpy(&code,method,sizeof(code));
        auto api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));
        PgrMetaCodeQuery query{1,sizeof(query),code,16,nullptr,0,0};require(api&&api->validate_code(&query)==0,"code validation failed");
        require(pgrazor_hook(code,reinterpret_cast<void*>(map_place_hook<I>),reinterpret_cast<void**>(&map_place_original[I]))==0&&map_place_original[I],"hook unavailable");
    }catch(const Failure& f){map_event("place-hook",std::string(map_places[I])+": "+f.where);}
}
void map_install_hook(){
    if(map_hook_attempted)return;map_hook_attempted=true;
    map_wild_class=resolve_class("Niantic.Holoholo.Map","WildMapPokemon");
    // Validate both RPCs before intercepting the first tap.
    require_map_method(map_wild_class,"SendEncounterRequest",0,"Niantic.Promises.IPromise<Niantic.Holoholo.Map.PokemonEncounterResponse>");
    require_map_method(map_wild_class,"TryCapture",2,"Niantic.Promises.IPromise<Holoholo.Rpc.CatchPokemonOutProto>","Niantic.Holoholo.Encounter.PokeballThrow","Holoholo.Rpc.ARPlusEncounterValuesProto");
    void* base=resolve_class("Niantic.Holoholo.Map","MapPokemon");
    g_pgr_vgp_marker_map_pokemon.store(base,std::memory_order_release);
    void* method=require_map_method(base,"OnTap",2,"System.Void","System.Object","System.EventArgs");
    void* code=nullptr;std::memcpy(&code,method,sizeof(code));
    auto api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));
    PgrMetaCodeQuery query{1,sizeof(query),code,16,nullptr,0,0};require(api&&api->validate_code(&query)==0,"Map tap code validation failed");
    require(pgrazor_hook(code,reinterpret_cast<void*>(map_tap_hook),reinterpret_cast<void**>(&map_original))==0&&map_original,"Map tap hook unavailable");
    map_hook_ready=true;map_event("ready","Map tap catch hook installed");
    // Without it, caught Pokemon can come back for a while; catching works the same.
    try{map_install_init_hook();}catch(const Failure& f){map_event("spawn-hook",f.where);}
    map_install_place_hook<0>();map_install_place_hook<1>();map_install_place_hook<2>();
    // Without it a hold still opens the encounter; there is just no feedback before lifting.
    try{map_install_touch_hook();}catch(const Failure& f){map_tapped_f=nullptr;map_event("hold-hook",f.where);}
}
