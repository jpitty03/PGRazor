// Manual encounter controller. Shares rooted IL2CPP helpers and submit_auto_throw
// with Auto-Raid, but no raid command, pass, target, or session state.
struct ManualThrowSession {
    Root interaction,state,pokemon,promise;
    std::string account,last_message;
    int attempts=0,berry_item=0;
    uint64_t bird_id=0;
    bool golden_unavailable=false, razz_unavailable=false, premium_berry=false;
    bool blocked=false,uncertain=false,berry_prepared=false;
    int64_t next_ms=0,promise_ms=0;
};
ManualThrowSession manual_throw;
uint64_t manual_throw_generation=0;
// Catches whose summary is left to the game never reach Quick catch's transfer, so they are handed to the
// transfer rules from here: Auto Rocket's shadow catches when it asks for that, and every Max Battle
// (Dynamax / Gigantamax) catch, whose Keep Dynamax / Keep Gigantamax options decide. The encounter closes
// right after the catch, so the response is held here (outside the encounter's session) until storage
// lists the Pokemon, then handed to the same transfer path map catches use (map_auto_throw_game.inc),
// which applies Auto transfer being off and Keep All as usual.
int map_real_transfer(void* raw_response,uint64_t tid);  // auto_raid.cpp, through map_catch.cpp
Root rocket_transfer_response;
int64_t rocket_transfer_since=0;
Root recent_transfer_response;  // the last response queued, so the same catch is never queued twice
// Queues a confirmed catch's response for the transfer rules. Auto throw and the catch observer (hand
// throws) can both report the same catch; only the first is queued.
bool queue_caught_transfer(void* response,int64_t now) {
    if(!response||rocket_transfer_response)return false;
    if(recent_transfer_response&&recent_transfer_response.get()==response)return false;
    rocket_transfer_response=Root(response);rocket_transfer_since=now;
    recent_transfer_response=Root(response);
    return true;
}

void throw_event(const char* phase,const std::string& message,int value=0) {
    auto tr=transport();if(!tr||!tr->emit)return;
    const std::string json="{\"phase\":"+json_quote(phase)+",\"message\":"+json_quote(message)+
        ",\"throw\":"+std::to_string(manual_throw.attempts)+",\"value\":"+std::to_string(value)+"}";
    PgrRuntimeTransportString strings[]={{"auto-throw",10},{json.c_str(),uint32_t(json.size())}};
    tr->emit(19,nullptr,0,strings,2);
}
void throw_wait(const char* reason) {
    if(manual_throw.last_message!=reason){manual_throw.last_message=reason;throw_event("waiting",reason);}
}
void throw_block(const std::string& reason) {
    manual_throw.blocked=true;manual_throw.promise.reset();
    throw_event("stopped",reason);
}

struct ManualThrowPermission {PgrCatchChanceOptions config;bool foreground=false,coherent=false,premium=false,berries_allowed=false,pinap=false,scatterbug=false;};
ManualThrowPermission throw_permission() {
    ManualThrowPermission p;auto tr=transport();
    if(!tr||!tr->sample||!tr->get_string||!tr->get_bool)return p;
    PgrRuntimeTransportSample a{},z{};int foreground=0;char raw[96]{};uint32_t n=0;
    if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return p;
    if(tr->get_string(15,raw,sizeof(raw),&n)||n>=sizeof(raw)||tr->get_bool(3,&foreground))return p;
    int premium=0,berries=0,pinap=0,scatterbug=0;
    p.berries_allowed=tr->get_bool(7,&berries)==0 && berries==1;
    p.premium=tr->get_bool(41,&premium)==0 && premium==1;
    p.pinap=tr->get_bool(42,&pinap)==0 && pinap==1;
    p.scatterbug=tr->get_bool(43,&scatterbug)==0 && scatterbug==1;
    raw[n]=0;
    if(tr->sample(&z)||!z.snapshot_fresh||z.fault||a.snapshot_seq!=z.snapshot_seq)return p;
    p.config=pgr_parse_catch_chance(raw);p.coherent=p.config.valid;p.foreground=foreground==1;
    return p;
}

// The existing manual owner check ties the state, Pokemon and account to the
// current interaction. A missing classification falls back to ordinary settings.
bool premium_raid_boss(void* state,void* pokemon) {
    try {
        return state && pokemon && obj_class_name(pokemon)=="RaidMapPokemon" &&
               unbox_val<bool>(call_obj(state,"get_IsRaidOrIncidentEncounter")) &&
               pgr_smart_rare_species(unbox_val<int32_t>(call_obj(pokemon,"get_PokemonId")));
    } catch(...) { return false; }
}

// A hand throw may arrive before the first controller tick. Check its live owner
// without changing the pending Auto Throw session or retaining any scene roots.
bool pinap_target_for_hand_throw(void* interaction,void* ball,void* state,int item) {
    if(!manual_throw.interaction || (!ball&&!state) ||
       (interaction&&interaction!=manual_throw.interaction.get()))return false;
    // Read the toggles before the ~10 ms live-object lookup: with both features off
    // (the default) a hand throw does no Pinap work at all. Fail closed when unknown.
    const auto permission=throw_permission();
    if (!permission.coherent || !permission.foreground || !permission.berries_allowed ||
        (!permission.pinap && !permission.scatterbug)) return false;
    const auto generation=manual_throw_generation;
    Root gui=find_live_unity_object(resolve_class("Niantic.Holoholo.Encounter","EncounterGuiController"));
    if(!gui)return false;
    Root current(call_obj(gui.get(),"bvpy"));
    if(!current||current.get()!=manual_throw.interaction.get())return false;
    Root active(call_obj(gui.get(),"bvpx"));
    if(!active||(state&&state!=active.get())||(manual_throw.state&&manual_throw.state.get()!=active.get()))return false;
    if(ball&&call_obj(current.get(),"get_Pokeball")!=ball)return false;
    Root pokemon(call_obj(active.get(),"get_MapPokemon"));
    if(!pokemon||!unity_obj_alive(pokemon.get()))return false;
    if(manual_throw.pokemon && manual_throw.pokemon.get()!=pokemon.get())return false;
    const std::string kind=obj_class_name(pokemon.get());
    const int32_t species_id=unbox_val<int32_t>(call_obj(pokemon.get(),"get_PokemonId"));
    // Scatterbug has 12 regional forms; completing all of them takes 2250 candies, so every
    // catch should be fed a Pinap berry (Silver Pinap first) to maximize candy.
    if(species_id==PGR_SMART_SCATTERBUG_SPECIES)return permission.scatterbug && generation==manual_throw_generation;
    if(!permission.pinap)return false;
    if(!pgr_smart_rare_species(species_id))return false;
    // Research rewards never flee, so any legendary/mythical/Ultra Beast qualifies.
    if(kind=="QuestMapPokemon")return generation==manual_throw_generation;
    // Shiny raid bosses are caught 100% of the time, so the same applies.
    return kind=="RaidMapPokemon" &&
           unbox_val<bool>(call_obj(active.get(),"get_IsRaidOrIncidentEncounter")) &&
           unbox_val<bool>(call_obj(active.get(),"get_IsEncounteredPokemonShiny")) &&
           generation==manual_throw_generation;
}

bool premium_for_hand_throw(void* interaction,void* ball,void* state,int item) {
    if(item<=4 || !manual_throw.interaction || (!ball&&!state) ||
       (interaction&&interaction!=manual_throw.interaction.get()))return false;
    const auto permission=throw_permission();
    if(!permission.coherent||!permission.foreground||!permission.premium)return false;
    if(item!=item_literal_opt("PremierBall")&&item!=item_literal_opt("BeastBall"))return false;
    const auto generation=manual_throw_generation;
    Root gui=find_live_unity_object(resolve_class("Niantic.Holoholo.Encounter","EncounterGuiController"));
    if(!gui)return false;
    Root current(call_obj(gui.get(),"bvpy"));
    if(!current||current.get()!=manual_throw.interaction.get())return false;
    Root active(call_obj(gui.get(),"bvpx"));
    if(!active||(state&&state!=active.get())||(manual_throw.state&&manual_throw.state.get()!=active.get()))return false;
    if(ball&&call_obj(current.get(),"get_Pokeball")!=ball)return false;
    Root pokemon(call_obj(active.get(),"get_MapPokemon"));
    return pokemon && unity_obj_alive(pokemon.get()) &&
           (!manual_throw.pokemon||manual_throw.pokemon.get()==pokemon.get()) &&
           premium_raid_boss(active.get(),pokemon.get()) && generation==manual_throw_generation;
}

bool manual_throw_owner() {
    Root gui=find_live_unity_object(resolve_class("Niantic.Holoholo.Encounter","EncounterGuiController"));
    if(!gui)return false;
    Root interaction(call_obj(gui.get(),"bvpy"));
    if(!interaction||interaction.get()!=manual_throw.interaction.get())return false;
    Root state(call_obj(gui.get(),"bvpx"));
    if(!state)return false;
    if(manual_throw.state && state.get()!=manual_throw.state.get())return false;
    if(!manual_throw.state)manual_throw.state=std::move(state);
    Root pokemon(call_obj(manual_throw.state.get(),"get_MapPokemon"));
    if(!pokemon||!unity_obj_alive(pokemon.get()))return false;
    if(manual_throw.pokemon && pokemon.get()!=manual_throw.pokemon.get())return false;
    if(!manual_throw.pokemon)manual_throw.pokemon=std::move(pokemon);
    const std::string account=real_read_account_id();
    if(manual_throw.account.empty())manual_throw.account=account;
    return manual_throw.account==account;
}

void finish_manual_throw(bool caught) {
    const int32_t result=read_enum_literal(resolve_class("Niantic.Holoholo.Encounter","EncounterResult"),caught?"CapturedPokemon":"PokemonFled");
    int32_t mutable_result=result;void* args[]={&mutable_result};
    // Completion can synchronously invoke ExitState. Hold an independent root.
    Root state(manual_throw.state.get());manual_throw.blocked=true;
    call_obj(state.get(),"EncounterStateComplete",1,args);
}

void poll_manual_throw(uint64_t tid,int64_t now) {
    const uint64_t generation=manual_throw_generation;
    Root response;int result=0;int rc=PGR_VR_PENDING;
    if(manual_throw.berry_item){
        const auto* api=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));
        require(api&&api->poll,"Berry promise observer unavailable");
        PgrVgpResultsResult out{};rc=api->poll(manual_throw.promise.get(),PGR_VR_PHASE_ENCOUNTER,tid,&out);response.h=out.value_handle;
    }else rc=poll_auto_throw(manual_throw.promise,tid,response,result);
    if(generation!=manual_throw_generation)return;
    if(rc==PGR_VR_PENDING){
        if(now-manual_throw.promise_ms>=kPromiseTimeoutMs)throw_block("Request timed out; outcome unknown, no retry in this encounter");
        return;
    }
    require(rc==PGR_VR_DONE && response,"Request rejected; no automatic retry");
    manual_throw.promise.reset();manual_throw.uncertain=false;
    if(manual_throw.berry_item){
        require(obj_class_name(response.get())=="UseItemEncounterOutProto","Unexpected berry response");
        const int status=read_field_val<int32_t>(response.get(),find_field_by_name_checked(obj_klass(response.get()),"Status"));
        const int requested=manual_throw.berry_item;
        manual_throw.berry_item=0;
        throw_event("berry-result","Berry response",status);
        require(status==g_berry_success||status==g_berry_active_exists||status==g_berry_no_stock,"Berry refused; check encounter");
        if(status!=g_berry_no_stock){
            int active=read_field_val<int32_t>(response.get(),find_field_by_name_checked(obj_klass(response.get()),"ActiveItem","Holoholo.Rpc.Item"));
            require(active>0,"Berry response omitted active effect");
            void* args[]={&active};call_obj(manual_throw.interaction.get(),"set_ActiveBerry",1,args);
            Root probability(read_field_val<void*>(response.get(),find_field_by_name_checked(obj_klass(response.get()),"CaptureProbability","Holoholo.Rpc.CaptureProbabilityProto")));
            if(probability){void* args2[]={probability.get()};call_obj(manual_throw.interaction.get(),"set_CaptureProbability",1,args2);}
        }
        // Keep a rejected stack out of later breakout attempts even if the bag is stale.
        const bool depleted=status==g_berry_no_stock;
        const bool fallback=depleted && requested==PGR_SMART_BERRY_GOLDEN_RAZZ &&
                            (manual_throw.bird_id||manual_throw.premium_berry);
        if(fallback)manual_throw.golden_unavailable=true;
        if(depleted && manual_throw.premium_berry && requested==PGR_SMART_BERRY_RAZZ)
            manual_throw.razz_unavailable=true;
        manual_throw.premium_berry=false;
        manual_throw.berry_prepared=!fallback;manual_throw.next_ms=now+500;return;
    }
    throw_event("catch-result","Confirmed capture response",result);
    if(result==1)live_catch_record(response.get(),manual_throw.pokemon.get(),"encounter");
    // Completing the encounter directly skips the catch summary, which is where Quick catch hands a
    // catch to the transfer rules, so every Auto Throw catch is handed off here (Auto transfer, Keep All
    // and the protections still decide). An Auto Rocket session set to keep every catch keeps them.
    const bool rocket_keeps=pgr_auto_rocket_keeps_catches&&pgr_auto_rocket_keeps_catches();
    if(result==1&&!rocket_transfer_response&&!rocket_keeps)queue_caught_transfer(response.get(),now);
    if(result==1||result==3){
        if(manual_throw.bird_id)pgr_incense_throw_finished(tid,manual_throw.bird_id);
        finish_manual_throw(result==1);return;
    }
    require(result==2||result==4,"Unknown catch result; no automatic retry");
    if(unbox_val<bool>(call_obj(manual_throw.state.get(),"get_IsRaidOrIncidentEncounter")) &&
       unbox_val<int32_t>(call_obj(manual_throw.state.get(),"get_RaidBallCount"))<=0){finish_manual_throw(false);return;}
    manual_throw.berry_prepared=false;
    if(result==2){int none=0;void* args[]={&none};call_obj(manual_throw.interaction.get(),"set_ActiveBerry",1,args);}
    manual_throw.next_ms=now+kThrowCadenceMs;
    // Direct capture doesn't animate a ball in flight. Re-arm Auto Ball explicitly.
    pgr_catch_chance_enter(manual_throw.interaction.get());
}

void pump_rocket_transfer(uint64_t tid) {
    if(!rocket_transfer_response)return;
    if(clock_ms()-rocket_transfer_since>15000){rocket_transfer_response.reset();throw_event("transfer","Storage did not list the catch in time; kept");return;}
    const int rc=map_real_transfer(rocket_transfer_response.get(),tid);
    if(rc==0)return;  // storage lookup pending, or another transfer still running
    rocket_transfer_response.reset();
    throw_event("transfer",rc==1?"Handed to the transfer rules":"Catch could not be looked up; kept");
}

void step_manual_throw(uint64_t tid,bool raid_owns_game) {
    try{pump_rocket_transfer(tid);}catch(const Failure& f){rocket_transfer_response.reset();throw_event("transfer",std::string("Transfer hand-off failed; kept: ")+f.where);}
    const auto permission=throw_permission();
    if(!permission.coherent||!permission.foreground||raid_owns_game){
        if(manual_throw.uncertain&&!manual_throw.blocked)throw_block("Automation ownership or foreground lost while request pending; no retry");
        return;
    }
    if(!manual_throw.interaction||manual_throw.blocked)return;
    const uint64_t bird=pgr_incense_throw_id(tid);
    if(!permission.config.autothrow&&!bird&&!manual_throw.promise)return;
    const int64_t now=clock_ms();if(now<manual_throw.next_ms)return;
    manual_throw.next_ms=now+250;
    if(!manual_throw_owner()){
        if(manual_throw.state)throw_block("Encounter or account changed; request ownership lost");
        else throw_wait("Waiting for encounter owner");
        return;
    }
    if(manual_throw.promise){poll_manual_throw(tid,now);return;}
    // The observer checks the Galarian form before opening. Authorize only that
    // encounter, including retries. Never fall through to a different target.
    if(bird||manual_throw.bird_id){
        if(!bird||(manual_throw.bird_id&&manual_throw.bird_id!=bird))return;
        const auto type=obj_class_name(manual_throw.pokemon.get());
        if(type!="IncenseMapPokemon"&&type!="WildMapPokemon")return;
        if(unbox_val<uint64_t>(call_obj(manual_throw.pokemon.get(),"get_EncounterId"))!=bird)return;
        manual_throw.bird_id=bird;
    }
    // A reward Pokemon collected from a menu (Go Pass, research) is thrown by hand. Ending that
    // encounter directly, as finish_manual_throw does, skips the game's own ending; with another
    // reward still waiting, the screen it returned to stopped responding (MuMu, 2026-11-13).
    // Tap and hold on the map opens an encounter for the player to throw in.
    if(!manual_throw.attempts&&pgr_map_held_encounter&&pgr_map_held_encounter(manual_throw.pokemon.get())){
        manual_throw.blocked=true;throw_event("manual","Held open on the map: throw by hand");return;
    }
    if(!manual_throw.attempts&&obj_class_name(manual_throw.pokemon.get())=="QuestMapPokemon"){
        manual_throw.blocked=true;throw_event("manual","Reward Pokemon: throw by hand; Auto Throw skips these");return;
    }
    // Auto Rocket catching only chosen Pokemon confirms the reward first, and leaves one it does not want.
    if(pgr_auto_rocket_may_throw&&!pgr_auto_rocket_may_throw(manual_throw.pokemon.get())){
        throw_wait("Auto Rocket is leaving this Pokemon: not confirmed as one to catch");return;
    }
    if(permission.config.cooldown_ms>0){throw_wait("Waiting for cooldown");return;}
    if(manual_throw.attempts>=100){throw_block("Throw limit reached; reopen encounter to continue");return;}
    if(!unbox_val<bool>(call_obj(manual_throw.state.get(),"get_EncounterStrategyReady"))||
       unbox_val<bool>(call_obj(manual_throw.interaction.get(),"get_IsInPhotoMode"))||
       unbox_val<bool>(call_obj(manual_throw.interaction.get(),"get_PokeballInPlay"))){throw_wait("Waiting for encounter controls or current throw");return;}
    Root ball(call_obj(manual_throw.interaction.get(),"get_Pokeball"));
    if(!ball){throw_wait("Waiting for selected ball");return;}
    int item=unbox_val<int32_t>(call_obj(ball.get(),"get_BallType"));
    const int premier=item_literal_opt("PremierBall"),beast=item_literal_opt("BeastBall"),safari=item_literal_opt("WildBall");
    const bool supplied=item==premier||item==beast;
    if(item<=0){throw_wait("Waiting for selected ball");return;}
    if(!supplied&&item!=1&&item!=2&&item!=3&&item!=safari){throw_wait("Selected ball is not supported for automatic throwing (Master Ball excluded)");return;}
    Root bag=resolve_di_service("Niantic.Holoholo","IItemBag");require(bool(bag),"Inventory unavailable");
    auto count=[&](int id){void* args[]={&id};return unbox_val<int32_t>(call_obj(bag.get(),"GetItemCount",1,args));};
    if(bird){
        if(supplied)return;
        for(item=3;item>0&&count(item)<=0;--item){}
        if(!item){throw_wait("No standard balls remain for the bird");return;}
    }
    const int stock=supplied?unbox_val<int32_t>(call_obj(manual_throw.state.get(),"get_RaidBallCount")):count(item);
    if(stock<=0){throw_wait("No selected balls remain");return;}
    const auto owner_generation=manual_throw_generation;
    const bool premium=permission.premium && supplied && !bird &&
        premium_raid_boss(manual_throw.state.get(),manual_throw.pokemon.get());
    if(owner_generation!=manual_throw_generation)return;
    // Premium raids and incense birds use Golden Razz, then Razz, independently
    // of the regular priority. Only the bird automation has its own berry permission.
    if((bird||(permission.berries_allowed&&(premium||permission.config.berry)))&&!manual_throw.berry_prepared&&
       !unbox_val<int32_t>(call_obj(manual_throw.interaction.get(),"get_ActiveBerry"))){
        int berry=0;
        if(bird||premium){
            if(!manual_throw.golden_unavailable&&count(PGR_SMART_BERRY_GOLDEN_RAZZ)>0)
                berry=PGR_SMART_BERRY_GOLDEN_RAZZ;
            else if(!manual_throw.razz_unavailable&&count(PGR_SMART_BERRY_RAZZ)>0)
                berry=PGR_SMART_BERRY_RAZZ;
        }else if(count(permission.config.berry)>0){
            berry=permission.config.berry;
        }
        if(berry){
            if(!unbox_val<bool>(call_obj(manual_throw.interaction.get(),"get_CanUseBerry"))){throw_wait("Waiting for berry controls");return;}
            real_ensure_berry_ready();
            void* use=require_map_method(obj_klass(bag.get()),"UseItemForEncounter",2,
                "Niantic.Promises.IPromise<Holoholo.Rpc.UseItemEncounterOutProto>","Holoholo.Rpc.Item","Niantic.Holoholo.Map.IItemEncounterContext");
            manual_throw.premium_berry=premium;
            manual_throw.berry_item=berry;manual_throw.uncertain=true;manual_throw.promise_ms=now;
            void* args[]={&berry,manual_throw.pokemon.get()};manual_throw.promise=Root(invoke_method(use,bag.get(),args));
            require(bool(manual_throw.promise),"Berry request returned no promise; not retried");
            const char* message=premium ? (berry==PGR_SMART_BERRY_GOLDEN_RAZZ?"Applying raid Golden Razz":"Applying raid Razz")
                                        : "Applying selected berry";
            throw_event("berry",message,berry);return;
        }
    }
    PgrThrowValue value{};
    if(bird)value=pgr_excellent_curve(item);
    else{
        const auto* throws=static_cast<const PgrThrowApi*>(pgrazor_throws_api(1));
        require(pgr_manual_throw_value(throws,ball.get(),item,value),"Throw settings unavailable; no throw sent");
        // Apply the grade to this throw alone, preserving the player's curve preference.
        if(premium){value.radius=0.1f;value.bullseye=1;}
    }
    manual_throw.uncertain=true;manual_throw.promise_ms=now;++manual_throw.attempts;
    const uint64_t generation=manual_throw_generation;
    Root promise=submit_auto_throw(manual_throw.state,manual_throw.pokemon,value);
    if(generation!=manual_throw_generation)return;
    manual_throw.promise=std::move(promise);
    PgrRuntimeTransportString action{"Ball throw",10};if(auto tr=transport())tr->emit(17,nullptr,0,&action,1);
    manual_throw.last_message.clear();throw_event("throw",std::string("Always Hit; radius=")+std::to_string(value.radius)+
        "; curve="+(value.spinning?"true":"false"),item);
}
