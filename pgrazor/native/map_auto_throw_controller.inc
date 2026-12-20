// Catch on map: every tap starts its own catch and several run side by side, so the player can tap as fast
// as they like. Shared state machine; the game adapter below is replaced by the runtime fixture.
struct MapTapAdapter {
    std::string (*account)();
    bool (*eligible)(void*);
    uint64_t (*identity)(void*);
    bool (*alive)(void*);
    Root (*encounter)(void*);
    int (*poll_encounter)(void* target,void* promise,uint64_t,Root&);
    int (*active_berry)(void*);
    Root (*berry)(void*,int);
    int (*poll_berry)(void*,uint64_t,Root&,int&);
    bool (*throw_value)(PgrThrowValue&);
    int (*choose_ball)(void*,void*,const PgrCatchChanceOptions&,const PgrThrowValue&);
    Root (*capture)(void*,const PgrThrowValue&);
    int (*poll_capture)(void*,uint64_t,Root&,int&);
    // Takes a caught or fled Pokemon off the map when the game has not done so itself.
    void (*remove)(void*);
    // Hands a confirmed catch to the shared auto-transfer path: 1 handed off, 0 not ready yet
    // (storage not updated or another transfer in flight), -1 cannot be transferred.
    int (*transfer)(void*,uint64_t);
    // The size of the Pokemon on the map: read it once, then shrink or restore it.
    bool (*get_scale)(void*,float*);
    void (*set_scale)(void*,const float*);
};
const MapTapAdapter& map_tap_adapter();
// MapTapWaiting: tapped while VGP+ was mid-request. Nothing has been sent for it; it starts once
// VGP+ is idle and is dropped if the Pokemon leaves, the mode is turned off or VGP+ stays busy.
// MapTapTransfer: caught; the catch response waits for storage to list the Pokemon, then goes to the
// same transfer rules as every other catch. VGP+ stays paused so its own transfer cannot collide.
enum MapTapPhase {MapTapIdle,MapTapEncounter,MapTapBerry,MapTapCapture,MapTapWaiting,MapTapTransfer};
constexpr int64_t kMapTapWaitMs=6000,kMapTransferMs=20000,kMapTransferStepMs=60,kMapLeaseMs=1500;
// The tapped Pokemon swells for a moment, then shrinks to nothing: the tap is answered at once, whatever
// the server's reply takes, and the next tap reaches what stood behind it.
constexpr int64_t kMapShrinkMs=140;
// Requests open at once, and catches waiting or running in all.
constexpr size_t kMapInFlight=6,kMapTaps=32,kMapFinished=4096;
struct MapTapSession {
    Root target,promise,response,berry_response,catch_response;
    std::string account;
    uint64_t id=0;
    MapTapPhase phase=MapTapIdle;
    int attempts=0,active_berry=0,ball=0;
    int actionRadius=0,ballReserve[4]{};
    bool uncertain=false,berry_prepared=false,stop_new=false,ended=false,requested=false,keep=false,inspect=false;
    int64_t next_ms=0,promise_ms=0,wait_ms=0,tap_ms=0,settings_ms=0;
    // scaled: the size was read and is being changed; shrink_ms 0 while it stands at full size.
    bool scaled=false;float scale[3]{};int64_t shrink_ms=0;bool gone=false;
};
// Nodes stay put while other catches are added or finish. A finished one is only marked ended, because the
// step that ends it may still be using it; the next step removes it.
std::list<MapTapSession> map_taps;
int64_t map_last_tap_ms=0;
int64_t map_transfer_next_ms=0,map_transfer_progress_ms=0,map_lease_lost_ms=0;
int area_budget_caught=0,area_budget_throws=0;
// A waiting tap owns nothing yet, so VGP+ keeps running until the tap is started.
bool map_tap_active(){for(const auto& s:map_taps)if(!s.ended&&s.phase!=MapTapWaiting)return true;return false;}
// A catch that still needs the game's map, not only the transfer hand-off.
bool map_tap_catching(){for(const auto& s:map_taps)if(!s.ended&&s.phase!=MapTapTransfer)return true;return false;}
// Tapping fast in a crowded spot easily hits the PokeStop or Gym behind a Pokemon, whose screen would cover the
// map and end the running catches, or the ground. Such taps are dropped during a catch and just after the latest.
constexpr int64_t kMapStrayMs=600;
bool map_stray_tap(int64_t now){return map_tap_catching()||(map_last_tap_ms&&now-map_last_tap_ms<kMapStrayMs);}
MapTapSession* map_tap_find(uint64_t id){for(auto& s:map_taps)if(!s.ended&&s.id==id)return &s;return nullptr;}
size_t map_tap_count(){size_t n=0;for(const auto& s:map_taps)n+=!s.ended;return n;}
size_t map_in_flight(){size_t n=0;for(const auto& s:map_taps)n+=!s.ended&&bool(s.promise);return n;}
// Balls already thrown whose answer, and so the bag, is still outstanding. Throwing side by side costs no
// catches: 128 such throws caught 94 against 95 expected from the server's odds (MuMu, 2026-12-11).
int map_balls_in_flight(int item){int n=0;for(const auto& s:map_taps)n+=!s.ended&&s.phase==MapTapCapture&&bool(s.promise)&&s.ball==item;return n;}
void map_prune(){for(auto it=map_taps.begin();it!=map_taps.end();)if(it->ended)it=map_taps.erase(it);else ++it;}
// No managed roots retained by dedup. Unknown outcomes cannot be replayed by another tap.
// The oldest are forgotten first; their Pokemon have long left the map.
std::set<std::pair<std::string,uint64_t>> map_finished;
// Those among them known to be caught or to have fled: a map refresh the server prepared before the catch
// puts them back for a while, and they are taken off again as they appear.
std::set<std::pair<std::string,uint64_t>> map_left;
std::deque<std::pair<std::string,uint64_t>> map_finished_order;
void map_remember(const std::string& account,uint64_t id){
    if(!map_finished.insert({account,id}).second)return;
    map_finished_order.push_back({account,id});
    while(map_finished_order.size()>kMapFinished){map_finished.erase(map_finished_order.front());map_left.erase(map_finished_order.front());map_finished_order.pop_front();}
}
// A map catch action for the cooldown history.
void map_cooldown(const char* action){
    auto tr=transport();PgrRuntimeTransportString s{action,uint32_t(std::strlen(action))};if(tr&&tr->emit)tr->emit(17,nullptr,0,&s,1);
}
void map_event_for(uint64_t id,int attempts,const char* phase,const std::string& message,int value=0){
    auto tr=transport();if(!tr||!tr->emit)return;
    const std::string json="{\"phase\":"+json_quote(phase)+",\"message\":"+json_quote(message)+
        ",\"encounterId\":"+json_quote(std::to_string(id))+",\"throw\":"+std::to_string(attempts)+
        ",\"value\":"+std::to_string(value)+"}";
    PgrRuntimeTransportString s[]={{"map-auto-throw",14},{json.c_str(),uint32_t(json.size())}};
    tr->emit(19,nullptr,0,s,2);
}
void map_event(const char* phase,const std::string& message,int value=0){map_event_for(0,0,phase,message,value);}
void map_event(const MapTapSession& s,const char* phase,const std::string& message,int value=0){map_event_for(s.id,s.attempts,phase,message,value);}
// Back to full size, for a Pokemon that broke free or whose catch ended without it leaving.
void map_show(MapTapSession& s){
    s.shrink_ms=0;if(!s.scaled||s.gone||!s.target)return;
    try{map_tap_adapter().set_scale(s.target.get(),s.scale);}catch(...){}
}
void map_hide(MapTapSession& s,int64_t now){s.shrink_ms=now;}
void map_draw(MapTapSession& s,int64_t now){
    if(!s.shrink_ms||s.gone||!s.target)return;
    try{
        const auto& a=map_tap_adapter();
        if(!s.scaled){if(!a.get_scale(s.target.get(),s.scale)){s.gone=true;return;}s.scaled=true;}
        const float t=std::min(1.0f,float(now-s.shrink_ms)/float(kMapShrinkMs));
        // Never exactly zero: a zero size makes the engine's matrices singular.
        const float k=t<0.25f?1.0f+0.6f*t:std::max(0.001f,1.15f*(1.0f-(t-0.25f)/0.75f));
        const float v[3]={s.scale[0]*k,s.scale[1]*k,s.scale[2]*k};a.set_scale(s.target.get(),v);
    }catch(...){s.gone=true;}  // only the effect is lost; the catch goes on
}
void map_done(MapTapSession& s,const char* phase,const std::string& why,bool remember=false){
    if(s.ended)return;
    s.ended=true;map_event(s,phase,why);
    // A tap dropped while waiting sent no request, so the same Pokemon can be tapped again.
    if(!s.inspect&&s.phase!=MapTapWaiting&&(remember||s.uncertain||s.attempts)&&s.id)map_remember(s.account,s.id);
    map_show(s);
    s.target.reset();s.promise.reset();s.response.reset();s.berry_response.reset();s.catch_response.reset();
}
void map_block(MapTapSession& s,const std::string& why){map_done(s,"stopped",why,true);}
void map_block_all(const std::string& why){for(auto& s:map_taps)map_block(s,why);}
struct MapTapPermission {PgrCatchChanceOptions config;bool foreground=false,coherent=false;};
MapTapPermission map_permission(){
    MapTapPermission p;auto tr=transport();PgrRuntimeTransportSample a{},z{};char raw[96]{};uint32_t n=0;int fg=0;
    if(!tr||!tr->sample||!tr->get_string||!tr->get_bool||tr->sample(&a)||!a.snapshot_fresh||a.fault)return p;
    if(tr->get_string(15,raw,sizeof(raw),&n)||n>=sizeof(raw)||tr->get_bool(3,&fg))return p;
    if(tr->sample(&z)||!z.snapshot_fresh||z.fault||a.snapshot_seq!=z.snapshot_seq)return p;
    raw[n]=0;p.config=pgr_parse_catch_chance(raw);p.coherent=p.config.valid;p.foreground=fg==1;return p;
}
// Slot 12 always publishes OneShotAutomation's inactive v1 message.
// An empty string is also idle; other command families remain exclusive.
bool map_command_idle(const char* raw,uint32_t n){
    if(!n)return true;
    std::vector<std::string> fields;uint32_t start=0;
    for(uint32_t i=0;i<=n;i++)if(i==n||raw[i]=='|'){fields.emplace_back(raw+start,i-start);start=i+1;}
    if(fields.size()!=8||fields[0]!="1"||fields[2]!="0"||fields[7]!="0")return false;
    for(size_t i=1;i<fields.size();i++){
        if(fields[i].empty()||fields[i].size()>64)return false;
        for(char c:fields[i])if(c<'0'||c>'9')return false;
    }
    return fields[5]=="0"||fields[5]=="1";
}
bool map_mode_on(const MapTapPermission& p){return p.coherent&&p.foreground&&p.config.autothrow&&p.config.onmap;}
bool map_tap_consume(void* tapped,bool gate,bool vgp_busy=false,bool requested=false,bool keep=false,bool inspect=false){
    if(!tapped)return false;
    const auto& a=map_tap_adapter();Root target(tapped);
    const bool catching=map_tap_catching();
    const uint64_t id=gate||catching?a.identity(target.get()):0;
    if(auto* s=id?map_tap_find(id):nullptr){map_event(*s,"busy","Already catching this Pokemon");return true;}
    // A tap during a running catch must NOT open an encounter screen over its pending request.
    const auto refuse=[&](const char* why){if(catching)map_event("busy",why);return catching;};
    if(!gate)return refuse("Finish the current map catches first");
    const auto p=map_permission();
    if((requested?(!p.coherent||!p.foreground):!map_mode_on(p))||p.config.cooldown_ms)return refuse("Map catching is off or waiting for cooldown");
    if(!id||!a.eligible(target.get()))return refuse("Not a Pokemon the map can catch");
    const std::string account=a.account();
    if(account.empty())return refuse("Account not read yet");
    if(map_finished.count({account,id})){
        map_event_for(id,0,"ignored","This encounter already completed or has an unknown outcome; not retried");
        try{if(a.remove&&a.alive(target.get()))a.remove(target.get());}catch(...){}
        return true;
    }
    if(map_tap_count()>=kMapTaps){map_event_for(id,0,"busy","Too many catches at once; tap again in a moment");return true;}
    map_taps.emplace_back();MapTapSession& s=map_taps.back();
    s.target=std::move(target);s.account=account;s.id=id;s.requested=requested;s.keep=keep;s.inspect=inspect;
    s.tap_ms=map_last_tap_ms=clock_ms();if(!inspect)map_hide(s,s.tap_ms);
    if(vgp_busy){
        s.phase=MapTapWaiting;s.wait_ms=s.tap_ms;
        map_event(s,"queued",inspect?"Waiting to inspect Pokémon":"Waiting for Autopilot, then catching on the map");
    }else{s.phase=MapTapEncounter;map_event(s,"tap",inspect?"Reading Pokémon details":"Catching tapped Pokemon on the map");}
    if(!inspect)map_draw(s,s.tap_ms);return true;
}
// One look at the open request. True when it was answered and the catch can take its next step at once.
bool map_poll(MapTapSession& s,uint64_t tid,int64_t now){
    const auto& a=map_tap_adapter();
    Root response;int status=0,rc=0;
    if(s.phase==MapTapEncounter)rc=a.poll_encounter(s.target.get(),s.promise.get(),tid,response);
    else if(s.phase==MapTapBerry)rc=a.poll_berry(s.promise.get(),tid,response,status);
    else rc=a.poll_capture(s.promise.get(),tid,response,status);
    if(s.ended)return false;
    if(rc==PGR_VR_PENDING){if(now-s.promise_ms>=kPromiseTimeoutMs)map_block(s,"Request timed out; outcome unknown, not retried");return false;}
    require(rc==PGR_VR_DONE,"Request rejected; outcome not retried");
    s.promise.reset();s.uncertain=false;
    if(s.phase==MapTapEncounter){
        require(bool(response),"Encounter was not accepted");s.response=std::move(response);
        if(s.inspect){
            pgr_aod_pokemon_details(s.id,s.response.get());
            map_done(s,"inspected","Encounter details requested");return false;
        }
        s.active_berry=a.active_berry(s.response.get());s.phase=MapTapCapture;return true;
    }
    if(s.phase==MapTapBerry){
        require(status==1||status==2,"Berry refused; no automatic retry");
        s.berry_prepared=true;
        if(status==1){require(bool(response),"Berry response missing");s.berry_response=std::move(response);s.active_berry=a.active_berry(s.berry_response.get());}
        map_event(s,"berry-result",status==1?"Berry applied or already active":"Selected berry out of stock",status);
        s.phase=MapTapCapture;return true;
    }
    map_event(s,"catch-result","Confirmed capture response; "+std::to_string(now-s.tap_ms)+" ms after the tap",status);
    if(status==1&&s.actionRadius>0)++area_budget_caught;
    if(status==1&&response){live_catch_record(response.get(),s.target.get());catch_reward(response.get(),s.target.get());}
    if(status==1||status==3){
        // The game removes a wild spawn itself. A lure spawn stays standing after a map catch and
        // would look catchable again; a failure here only leaves it on the map.
        map_show(s);s.gone=true;  // full size again in case the game reuses the object; it is not drawn before it goes
        map_remember(s.account,s.id);map_left.insert({s.account,s.id});
        try{if(a.remove&&s.target&&a.alive(s.target.get()))a.remove(s.target.get());}catch(...){}
        if(s.ended)return false;
        if(status==1&&s.keep){
            map_done(s,"caught","Caught on the map; kept by request",true);return false;
        }
        if(status==1&&response){
            s.catch_response=std::move(response);s.phase=MapTapTransfer;s.wait_ms=now;
            map_event(s,"transfer","Caught on the map; waiting for storage to check transfer rules");return false;
        }
        map_done(s,status==1?"caught":"fled",status==1?"Caught on the map":"Pokemon fled",true);return false;
    }
    require(status==2||status==4,"Unknown catch result; no automatic retry");
    if(status==2){s.active_berry=0;s.berry_response.reset();s.berry_prepared=false;}
    map_show(s);s.next_ms=now+kThrowCadenceMs;return false;
}
// The next request of one catch. True when the same frame can go on with it.
bool map_advance(MapTapSession& s,uint64_t tid,const MapTapPermission& p,bool vgp_busy,int64_t now){
    const auto& a=map_tap_adapter();
    if(s.phase==MapTapTransfer)return false;
    if(s.phase==MapTapWaiting){
        if(s.stop_new){map_done(s,"stopped","Map catching disabled while waiting; tap dropped");return false;}
        if(!a.alive(s.target.get())||a.identity(s.target.get())!=s.id){map_done(s,"gone","Pokemon left or was caught while waiting");return false;}
        if(p.config.cooldown_ms>0){map_done(s,"stopped","Waiting for cooldown; tap again when ready");return false;}
        if(vgp_busy){if(now-s.wait_ms>=kMapTapWaitMs)map_done(s,"stopped","Autopilot stayed busy; tap dropped");return false;}
        // From here the tap owns the map: the host stops ticking VGP+ until it finishes.
        s.phase=MapTapEncounter;map_event(s,"tap",s.inspect?"Reading Pokémon details":"Catching tapped Pokemon on the map");return true;
    }
    // Poll first: the game may already have removed a successfully caught map object.
    if(s.promise)return map_poll(s,tid,now);
    if(s.stop_new){map_done(s,"stopped","Map catching disabled; no new throw sent");return false;}
    if(now<s.next_ms||map_in_flight()>=kMapInFlight)return false;
    if(!a.alive(s.target.get())||a.identity(s.target.get())!=s.id){map_done(s,"gone","Pokemon or map no longer available");return false;}
    if(p.config.cooldown_ms>0){map_done(s,"stopped","Waiting for cooldown; tap again when ready");return false;}
    if(s.attempts>=100){map_done(s,"stopped","Throw limit reached");return false;}
    if(s.phase==MapTapEncounter){
        s.uncertain=true;s.promise_ms=now;
        s.promise=a.encounter(s.target.get());require(bool(s.promise),"Encounter returned no promise; not retried");
        map_event(s,"encounter","Requesting map encounter");return false;
    }
    PgrThrowValue value{};
    if(!a.throw_value(value)){  // can be mid-update for a frame
        if(!s.settings_ms)s.settings_ms=now;
        require(now-s.settings_ms<kMapLeaseMs,"Throw settings unavailable; no throw sent");return false;
    }
    s.settings_ms=0;
    void* rate=s.berry_response?s.berry_response.get():s.response.get();
    value.item=a.choose_ball(s.target.get(),rate,p.config,value);
    if(!value.item){map_done(s,"not-caught","No supported balls available");return false;}
    if(p.config.berry&&!s.active_berry&&!s.berry_prepared){
        s.uncertain=true;s.promise_ms=now;s.phase=MapTapBerry;
        s.promise=a.berry(s.target.get(),p.config.berry);
        if(!s.promise){s.uncertain=false;s.berry_prepared=true;s.phase=MapTapCapture;return true;}
        map_cooldown("Map tap berry");map_event(s,"berry","Applying selected berry",p.config.berry);return false;
    }
    s.uncertain=true;s.promise_ms=now;s.phase=MapTapCapture;++s.attempts;s.ball=value.item;
    if(s.actionRadius>0)++area_budget_throws;
    if(!s.shrink_ms)map_hide(s,now);  // it had popped back out after breaking free
    s.promise=a.capture(s.target.get(),value);require(bool(s.promise),"Capture returned no promise; not retried");
    // Its own name: "Ball throw" is a hand throw, which Java counts only while an encounter screen of a
    // known kind is open, and a map catch opens none.
    map_cooldown("Map tap ball throw");
    map_event(s,"throw",std::string("Always Hit; radius=")+std::to_string(value.radius)+"; curve="+(value.spinning?"true":"false"),value.item);
    return false;
}
// Caught Pokemon wait for one shared transfer slot, so they are offered one at a time in turn. The catch is
// over: mode changes and blocking no longer apply. Giving up counts from the last hand-off that worked.
void map_transfer_step(uint64_t tid,int64_t now){
    if(now<map_transfer_next_ms)return;
    for(auto it=map_taps.begin();it!=map_taps.end();++it){
        MapTapSession& s=*it;if(s.ended||s.phase!=MapTapTransfer)continue;
        map_transfer_next_ms=now+kMapTransferStepMs;
        int handed=-1;std::string why="transfer skipped";
        try{handed=map_tap_adapter().transfer(s.catch_response.get(),tid);}catch(const Failure& f){why=f.where;}catch(...){}
        if(handed>0){map_transfer_progress_ms=now;map_done(s,"caught","Caught on the map; checking transfer rules",true);}
        else if(handed<0)map_done(s,"caught","Caught on the map; "+why,true);
        else if(now-std::max(s.wait_ms,map_transfer_progress_ms)>=kMapTransferMs)map_done(s,"caught","Caught on the map; transfer inventory update timed out",true);
        else map_taps.splice(map_taps.end(),map_taps,it);
        return;
    }
}
void step_map_auto_throw(uint64_t tid,bool blocked,bool vgp_busy=false){
    map_prune();if(map_taps.empty())return;
    const auto p=map_permission();const int64_t now=clock_ms();
    // The settings snapshot can be mid-update for a frame; only a lasting loss ends the catches.
    if(!p.coherent){
        if(!map_lease_lost_ms)map_lease_lost_ms=now;
        if(now-map_lease_lost_ms>=kMapLeaseMs){map_block_all("Settings lease lost; tap abandoned without retry");map_prune();}
        return;
    }
    map_lease_lost_ms=0;
    if(!p.foreground){map_block_all("Foreground lost; tap abandoned without retry");map_prune();return;}
    const std::string account=map_tap_adapter().account();const bool off=blocked||!map_mode_on(p);
    for(auto& s:map_taps){
        if(s.ended)continue;
        if(account!=s.account){map_block(s,"Account changed; tap abandoned without retry");continue;}
        if(blocked||(!s.requested&&off))s.stop_new=true;
        map_draw(s,now);
        // One catch failing must not touch the others.
        try{for(int i=0;i<6&&!s.ended&&map_advance(s,tid,p,vgp_busy,now);++i){}}
        catch(const Failure& f){map_block(s,f.where);}catch(...){map_block(s,"Unexpected native failure; not retried");}
    }
    map_transfer_step(tid,now);map_prune();
}
