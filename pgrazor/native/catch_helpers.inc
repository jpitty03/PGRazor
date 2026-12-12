// Catch primitives shared by auto_raid.cpp (Auto-Raid, encounter Auto throw) and map_catch.cpp (Catch on
// map). Included after managed_helpers.inc inside each file's anonymous namespace.
int32_t g_berry_success=0, g_berry_no_stock=0, g_berry_active_exists=0;
// Use the game's inventory service with the RAID encounter context, rather than
// constructing a wild-encounter berry RPC. Its own continuation updates inventory.
bool real_ensure_berry_ready() {
    void* gui=resolve_class("Niantic.Holoholo.Encounter","EncounterGuiController");
    require_map_method(gui,"bvps",0,"Niantic.Holoholo.Encounter.IEncounterInteractionState");
    void* interaction=resolve_class("Niantic.Holoholo.Encounter","EncounterInteractionState");
    require_map_method(interaction,"get_ActiveBerry",0,"Holoholo.Rpc.Item");
    require_map_method(interaction,"set_ActiveBerry",1,"System.Void","Holoholo.Rpc.Item");
    require_map_method(interaction,"get_CanUseBerry",0,"System.Boolean");
    require_map_method(interaction,"get_IsInPhotoMode",0,"System.Boolean");
    require_map_method(interaction,"get_PokeballInPlay",0,"System.Boolean");
    require_map_method(interaction,"set_CaptureProbability",1,"System.Void","Holoholo.Rpc.CaptureProbabilityProto");
    void* bag=resolve_class("Niantic.Holoholo.Internal","ItemBagImpl");
    require_map_method(bag,"UseItemForEncounter",2,"Niantic.Promises.IPromise<Holoholo.Rpc.UseItemEncounterOutProto>",
                       "Holoholo.Rpc.Item","Niantic.Holoholo.Map.IItemEncounterContext");
    require_map_method(bag,"GetItemCount",1,"System.Int32","Holoholo.Rpc.Item");
    void* response=resolve_class("Holoholo.Rpc","UseItemEncounterOutProto");
    void* status=find_field_by_name_checked(response,"Status");
    void* status_class=fn<void*(*)(void*)>(exp_sym("class_from_type"))(
        fn<void*(*)(void*)>(boot.meta.field_get_type)(status));
    g_berry_success=read_enum_literal(status_class,"Success");
    g_berry_no_stock=read_enum_literal(status_class,"NoItemInInventory");
    g_berry_active_exists=read_enum_literal(status_class,"ActiveItemExists");
    find_field_by_name_checked(response,"ActiveItem","Holoholo.Rpc.Item");
    find_field_by_name_checked(response,"CaptureProbability","Holoholo.Rpc.CaptureProbabilityProto");
    require(item_literal_opt("RazzBerry")==701 && item_literal_opt("GoldenRazzBerry")==706,"Raid berry item metadata mismatch");
    require(fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(
        resolve_class("Niantic.Holoholo.Map","IItemEncounterContext"),
        resolve_class("Niantic.Holoholo.Map","RaidMapPokemon")),"Raid berry context unsupported");
    return true;
}

Root invoke_auto_throw_capture(void* method,Root& target,const PgrThrowValue& requested) {
    alignas(8) PgrThrowValue value=requested;void* args[]={&value,nullptr};
    Root promise(invoke_method(method,target.get(),args));
    require(bool(promise),"Capture returned no promise; outcome unknown (not retried)");return promise;
}

int poll_auto_throw(Root& promise,uint64_t tid,Root& value,int& status) {
    const auto* api=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));
    require(api && api->poll,"Capture promise observer unavailable");
    PgrVgpResultsResult result{};
    const int rc=api->poll(promise.get(),PGR_VR_PHASE_CATCH,tid,&result);
    value.h=result.value_handle;
    if(rc!=PGR_VR_DONE)return rc;
    require(value && obj_class_name(value.get())=="CatchPokemonOutProto","Unexpected capture response");
    status=read_field_val<int32_t>(value.get(),find_field_by_name_checked(obj_klass(value.get()),"Status"));
    return rc;
}
