#include "auto_raid.h"
#include "nearby_policy.h"
#include "wild_sighting.h"
#ifdef __ANDROID__
#include <android/log.h>
#include <sys/system_properties.h>
#endif
#include "pulse_perf.h"
#include "scene_cache.h"
#include "auto_throw.h"
#include "incense_guard.h"
#include "vgp_controller.h"
extern int pgrazor_hook(void*,void*,void**);
#include "auto_throw_values.h"
#include "catch_chance.h"
#include "safari_ball_policy.h"
#include "auto_raid_policy.h"
#include "game_bindings.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "shared_metadata.h"
#include "throws.h"
#include "vgp_results.h"
#include "vgp_marker.h"
#include "vgp_aux.h"
#include "smart_catch.h"

#include <atomic>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <limits>
#include <map>
#include <set>
#include <string>
#include <time.h>
#include <unistd.h>
#include <vector>

// encounter_host.cpp: the shared caught-Pokemon transfer hand-off (adopts all four handles on 1).
extern "C" int pgr_research_transfer_caught(uint64_t,uint64_t,uint64_t,uint64_t,uint64_t,uint64_t,int);
// auto_rocket.cpp (weak: a build without Auto Rocket has no session keeping its catches).
extern "C" int pgr_auto_rocket_keeps_catches() __attribute__((weak));
extern "C" int pgr_auto_rocket_may_throw(void* map_pokemon) __attribute__((weak));
// map_catch.cpp: the encounter of a Pokemon the player held open on the map (thrown by hand). Weak: not in every build.
extern "C" bool pgr_map_held_encounter(void* pokemon) __attribute__((weak));
// map_catch.cpp: hands a confirmed catch to the transfer rules (1 handed off, 0 not yet, -1 kept).
extern "C" int pgr_map_catch_transfer(void* response,uint64_t tid) __attribute__((weak));

// Auto-Raid runs on the proven Unity main thread. Java owns explicit session tokens,
// settings and movement; this controller owns discovery, authorized local pass selection,
// lobby decisions and confirmed battle/catch outcomes. Transport/account/lifecycle loss
// revokes game work. Managed objects are rooted only for the active session.
// Game adapters live in auto_raid_game_map.inc and auto_raid_game_catch.inc; il2cpp helpers in
// managed_helpers.inc and the capture/berry primitives in catch_helpers.inc (both shared with map_catch.cpp).
// auto_throw_game.inc shares the capture primitive with the separately controlled
// manual encounter loop in auto_throw_controller.inc, using these same rooted helpers.
// fixture tests replace those adapters and do not establish live binding correctness.

namespace {

using namespace pgr_shared_meta;

#include "managed_helpers.inc"

uint64_t owner = 0;
bool busy = false;
bool boot_ready = false;

constexpr int64_t kHeartbeatIntervalMs    = 4500;  // <= 5000ms so Java never expires 45s silence
constexpr int64_t kRaidLobbyReportMs      = 15000; // lobby size for the live map (Java sends on changes, at most once a minute otherwise)
constexpr int64_t kDiscoveryScanMs        = 1500;
constexpr int64_t kVerifyPassStepMs       = 100;
constexpr int64_t kActionStepMs           = 500;
constexpr int64_t kTravelTimeoutMs        = 7200000;
constexpr int64_t kApproachTimeoutMs      = 25000;
constexpr int64_t kLeaveStepMs            = 1000;
constexpr int64_t kLeaveTimeoutMs         = 30000;
constexpr int64_t kGymRetapMs             = 5000;   // re-tap a gym that did not open
constexpr int64_t kMapSettleMs            = 2000;   // let the catch screen close before moving on
// A lobby left for lack of players costs no pass (it is spent when the battle starts),
// and a gym that failed to open is usually a transient UI state: retry both soon.
constexpr int64_t kUnderMinRetryMs        = 180000;
constexpr int64_t kTransientRetryMs       = 120000;
constexpr int64_t kPassConfirmTimeoutMs   = 15000;
constexpr int64_t kPassAwardWaitMs        = 5000;   // the game's free-pass award lands just after the raid screen opens
constexpr int64_t kBattleTimeoutMs        = 360000;
constexpr int64_t kBattleLoadGraceMs      = 8000;
constexpr int64_t kGymReturnConfirmMs     = 5000;
constexpr int64_t kResolveTimeoutMs       = 45000;
constexpr int64_t kEncounterTimeoutMs     = 300000;
constexpr int64_t kPromiseTimeoutMs       = 15000;
constexpr int64_t kThrowCadenceMs         = 1200;
constexpr int64_t kEncounterRecoveryMs    = 10000;
constexpr int     kMaxRaidThrows          = 24;
constexpr int     kMaxPassCurrencyCycles  = 4;

int64_t wall_clock_ms() {
    if (test_clock_override_ms > 0) return test_clock_override_ms;
    timespec t{};
    if (clock_gettime(CLOCK_REALTIME, &t) != 0) return clock_ms();
    return static_cast<int64_t>(t.tv_sec) * 1000LL + static_cast<int64_t>(t.tv_nsec) / 1000000LL;
}

void emit_raw_event(const std::string& json) {
    const PgrRuntimeTransportApi* tr = transport();
    if (!tr || !tr->emit) return;
    PgrRuntimeTransportString strs[2] = {
        {"auto-raid", 9},
        {json.c_str(), static_cast<uint32_t>(json.size())},
    };
    tr->emit(19, nullptr, 0, strs, 2);
}

struct TransportPermission {
    bool snapshot_coherent = false; // sample A and Z both fresh, non-faulted, equal seq
    bool retry_snapshot = false; // Fresh host update overlapped the read; do no game work this tick.
    bool empty_command = false;     // coherent snapshot with empty slot-12 command (revoked)
    bool valid = false;             // coherent snapshot + valid R1..R4 command
    bool foreground = false;        // bool 3: app active in foreground
    bool item_access = false;       // bool 16: map itemAccessReady
    bool map_visible = false;       // bool 38: fresh map camera sample (also visible at the gym)
    bool has_coords = false;        // valid player coordinates in doubles 0, 1
    double latitude = 0.0;
    double longitude = 0.0;
    int64_t cooldown_ms = 0;
    pgr_auto_raid::Command command{};
};

TransportPermission read_permission() {
    TransportPermission p{};
    const PgrRuntimeTransportApi* tr = transport();
    if (!tr || !tr->sample || !tr->get_string || !tr->get_bool || !tr->get_double) return p;

    PgrRuntimeTransportSample a{}, z{};
    if (tr->sample(&a) != 0 || !a.snapshot_fresh || a.fault) return p;

    char raw[pgr_auto_raid::kMaxCommandBytes + 128]{};
    uint32_t raw_len = 0;
    if (tr->get_string(12, raw, sizeof(raw), &raw_len) != 0 || raw_len >= sizeof(raw)) {
        return p;
    }

    int active_flag = 0;
    int ready_flag = 0;
    int has_lat = 0;
    int has_lon = 0;
    double lat = 0.0;
    double lon = 0.0;
    if (tr->get_bool(3, &active_flag) != 0 || tr->get_bool(16, &ready_flag) != 0) return p;
    int map_flag = 0;
    p.map_visible = tr->get_bool(38, &map_flag) == 0 && map_flag == 1;
    if (tr->get_double(0, &lat, &has_lat) != 0 || tr->get_double(1, &lon, &has_lon) != 0) return p;

    if (tr->sample(&z) != 0 || !z.snapshot_fresh || z.fault) {
        return p;
    }
    if (a.snapshot_seq != z.snapshot_seq) {p.retry_snapshot=true;return p;}

    p.snapshot_coherent = true;
    p.foreground        = (active_flag == 1);
    p.item_access       = (ready_flag == 1);
    p.has_coords        = (has_lat == 1 && has_lon == 1 && pgr_auto_raid::valid_coordinates(lat, lon));
    p.latitude          = lat;
    p.longitude         = lon;

    if (raw_len == 0) {
        p.empty_command = true;
        return p;
    }

    if (!pgr_auto_raid::parse_command(raw, raw_len, p.command)) {
        return p;
    }

    p.valid       = true;
    p.cooldown_ms = p.command.cooldown_ms;
    return p;
}

// ============================================================================
// Lifecycle Stage & Session State
// ============================================================================
enum class RaidStage {
    Idle = 0,
    Scan,
    Travel,
    OpenGym,
    VerifyPass,
    ConfirmModalPass,
    Lobby,
    Battle,
    Resolve,
    Encounter,
    CatchSummary,
    Leave,
};

struct ActiveSession {
    bool active = false;
    bool stop_requested = false;
    RaidStage stage = RaidStage::Idle;
    pgr_auto_raid::Command command{};
    int64_t cooldown_ms = 0;
    std::string account;

    // Distance limit: where the session started, and whether it already went back there to look again.
    bool has_anchor = false;
    bool returned_to_anchor = false;
    double anchor_lat = 0.0;
    double anchor_lon = 0.0;

    // Selected raid target
    pgr_auto_raid::RaidCandidate target{};
    std::string target_key;
    Root target_gym;

    // Active UI / state roots (released when leaving stage or session)
    Root gym_root_state;
    Root raid_state;
    Root approach_ui;
    Root ticket_modal;
    Root lobby_ui;
    Root resolve_ui;
    Root raid_map_pokemon;
    Root coord_encounter;
    Root pending_promise;
    Root berry_promise;
    Root berry_interaction;
    int berry_item = 0;
    int64_t berry_wait_started_ms = 0;
    unsigned berry_unavailable = 0;
    bool berry_prepared = false;

    // Pass verification state
    pgr_auto_raid::PassSelectionResult pass_decision{};
    int modal_cycle_attempts = 0;
    bool join_invoked = false;

    // Lobby / battle / resolve / encounter tracking
    int64_t stage_started_ms = 0;
    int64_t last_step_ms = 0;
    int64_t last_dialogue_check_ms = 0;
    int64_t last_dialogue_tap_ms = 0;
    int64_t last_tap_ms = 0;
    int64_t last_heartbeat_ms = 0;
    int64_t last_raid_lobby_ms = 0;  // its own clock: the general heartbeat is also reset between lobby polls
    std::string raid_lobby_key;      // the raid (target_key) whose lobby size was last reported
    int64_t lobby_entered_ms = 0;
    int64_t gym_return_since_ms = 0;
    int64_t promise_started_ms = 0;
    int64_t encounter_missing_ms = 0;
    const char* outcome = "none";
    int throws_made = 0;
    bool resolve_confirmed = false;
    bool rejoin_sent = false;
    bool boss_shiny = false;
    bool uncertain_action = false;
    bool completion_shiny = false;
    std::string completion_message;
    std::string leave_message;
    std::string last_phase;
    std::string last_message;

    void release_roots() {
        rejoin_sent = false;
        encounter_missing_ms = 0;
        berry_promise.reset();
        berry_interaction.reset();
        berry_item = 0;
        berry_wait_started_ms = 0;
        berry_unavailable = 0;
        berry_prepared = false;
        pending_promise.reset();
        coord_encounter.reset();
        raid_map_pokemon.reset();
        resolve_ui.reset();
        lobby_ui.reset();
        ticket_modal.reset();
        approach_ui.reset();
        raid_state.reset();
        gym_root_state.reset();
        target_gym.reset();
    }

    void reset() {
        release_roots();
        active = false;
        stop_requested = false;
        stage = RaidStage::Idle;
        outcome = "none";
        command = pgr_auto_raid::Command{};
        cooldown_ms = 0;
        account.clear();
        has_anchor = returned_to_anchor = false;
        anchor_lat = anchor_lon = 0.0;
        target = pgr_auto_raid::RaidCandidate{};
        target_key.clear();
        pass_decision = pgr_auto_raid::PassSelectionResult{};
        modal_cycle_attempts = 0;
        join_invoked = false;
        stage_started_ms = 0;
        last_step_ms = 0;
        last_dialogue_check_ms = 0;
        last_dialogue_tap_ms = 0;
        last_tap_ms = 0;
        last_heartbeat_ms = 0;
        last_raid_lobby_ms = 0;
        raid_lobby_key.clear();
        lobby_entered_ms = 0;
        gym_return_since_ms = 0;
        promise_started_ms = 0;
        throws_made = 0;
        resolve_confirmed = false;
        boss_shiny = false;
        uncertain_action = false;
        completion_shiny = false;
        completion_message.clear();
        leave_message.clear();
        last_phase.clear();
        last_message.clear();
    }
};

pgr_auto_raid::SessionTracker tracker{};
ActiveSession session{};

void emit_status(uint64_t token, const char* phase, const std::string& message, int completed) {
    if (token == 0 || !phase) return;
    const std::string tok_str = std::to_string(token);
    std::string json = "{\"token\":" + json_quote(tok_str) +
                       ",\"phase\":" + json_quote(phase) +
                       ",\"message\":" + json_quote(message) +
                       ",\"outcome\":" + json_quote(session.outcome) +
                       ",\"completed\":" + std::to_string(completed) + "}";
    emit_raw_event(json);
    if (session.active && session.command.token == token) {
        session.last_phase = phase;
        session.last_message = message;
        session.last_heartbeat_ms = clock_ms();
    }
}

// The lobby's player count for the live map's raid list (LiveShare reports it only while sharing).
bool emit_raid_lobby(int players) {
    const pgr_auto_raid::RaidCandidate& t = session.target;
    const PgrRuntimeTransportApi* tr = transport();
    if (!tr || !tr->emit || t.fort_id.empty() || players <= 0 || t.end_ms <= 0) return false;
    char buf[192]{};
    std::snprintf(buf, sizeof(buf), ",\"lat\":%.7f,\"lon\":%.7f,\"battle\":%lld,\"end\":%lld,\"boss\":%d,\"players\":%d}",
                  t.latitude, t.longitude, static_cast<long long>(t.battle_ms), static_cast<long long>(t.end_ms),
                  t.boss_pokemon_id, players);
    const std::string json = "{\"fort\":" + json_quote(t.fort_id) + buf;
    PgrRuntimeTransportString strs[2] = {{"raid-lobby", 10}, {json.c_str(), static_cast<uint32_t>(json.size())}};
    tr->emit(19, nullptr, 0, strs, 2);
    return true;
}

void emit_travel(uint64_t token, uint64_t travel_seq, double lat, double lon, const std::string& message, int completed) {
    if (token == 0) return;
    char coord_buf[128]{};
    std::snprintf(coord_buf, sizeof(coord_buf),
                  ",\"travel\":%llu,\"latitude\":%.7f,\"longitude\":%.7f",
                  static_cast<unsigned long long>(travel_seq), lat, lon);
    const std::string tok_str = std::to_string(token);
    std::string json = "{\"token\":" + json_quote(tok_str) +
                       ",\"phase\":\"travel\"" +
                       coord_buf +
                       ",\"message\":" + json_quote(message) +
                       ",\"completed\":" + std::to_string(completed) + "}";
    emit_raw_event(json);
    if (session.active && session.command.token == token) {
        session.last_phase = "travel";
        session.last_message = message;
        session.last_heartbeat_ms = clock_ms();
    }
}

void finish_session(const char* terminal_phase, const std::string& message) {
    const uint64_t tok = session.active ? session.command.token : tracker.active_token;
    const int completed = tracker.completed_raids;
    if (tok != 0) {
        tracker.finished_token = std::max(tracker.finished_token,tok);
        emit_status(tok, terminal_phase, message, completed);
    }
    tracker.clear_active();
    session.reset();
}

void maybe_emit_heartbeat(int64_t now_ms) {
    if (!session.active || session.command.token == 0) return;
    if (session.last_heartbeat_ms != 0 && now_ms - session.last_heartbeat_ms < kHeartbeatIntervalMs) {
        return;
    }
    const char* phase = session.last_phase.empty() ? "scanning" : session.last_phase.c_str();
    // Travel events include coordinates; subsequent heartbeats while waiting for arrival/cooldown
    // emit phase "walking" or "approaching" so Java does not re-trigger a duplicate teleport.
    if (std::strcmp(phase, "travel") == 0) {
        phase = session.command.walk ? "walking" : "approaching";
    }
    const std::string msg = session.last_message.empty() ? "Auto-Raid active" : session.last_message;
    emit_status(session.command.token, phase, msg, tracker.completed_raids);
}

// ============================================================================
// Runtime & Managed Reflection Helpers (with Test Seam for Runtime Fixture)
// ============================================================================
struct RaidBerrySnapshot {
    int active = 0, razz = 0, golden = 0;
    bool can_feed = false;
};
enum RaidBerryResult { BerryAccepted = 0, BerryNoStock = 1, BerryRefused = 2 };
enum class RaidRejoin { Hidden, Visible, Pressed };

struct RuntimeAdapter {
    bool (*ensure_ready)() = nullptr;
    std::string (*read_account_id)() = nullptr;
    int64_t (*read_game_time_ms)() = nullptr;
    void (*scan_gyms)(std::vector<pgr_auto_raid::RaidCandidate>& out_candidates,
                      std::vector<Root>& out_gym_roots) = nullptr;
    bool (*is_gym_alive)(void* gym) = nullptr;
    void (*click_gym_poi)(void* gym) = nullptr;
    bool (*advance_to_raid_approach)(void* target_gym, Root& out_gym_root, Root& out_raid_state, Root& out_approach_ui) = nullptr;
    bool (*inspect_approach_costs)(void* approach_ui,
                                   bool raid_is_free,
                                   bool& out_ticket_used,
                                   bool& out_remote_used,
                                   std::vector<pgr_auto_raid::EntryCostOption>& out_options) = nullptr;
    void (*press_approach_join)(void* approach_ui) = nullptr;
    void (*exit_raid_or_gym)(void* approach_ui, void* raid_state, void* gym_root_state) = nullptr;
    bool (*inspect_ticket_modal)(void* approach_ui,
                                 Root& out_modal,
                                 pgr_auto_raid::EntryCostOption& out_selected_cost,
                                 bool& out_coin_flag) = nullptr;
    void (*cycle_modal_currency)(void* modal) = nullptr;
    void (*confirm_modal_ticket)(void* modal) = nullptr;
    void (*dismiss_modal_ticket)(void* modal) = nullptr;
    bool (*poll_lobby_state)(Root& out_lobby_ui,
                             bool& out_battle_started,
                             int& out_player_count,
                             bool& out_has_countdown,
                             int64_t& out_countdown_ms) = nullptr;
    void (*leave_lobby)(void* lobby_ui, void* raid_state) = nullptr;
    bool (*is_battle_active)() = nullptr;
    bool (*poll_resolve_state)(Root& out_resolve_ui, int& out_battle_status, bool& out_advanced_to_encounter) = nullptr;
    bool (*poll_raid_encounter)(Root& io_coord_enc,
                                Root& io_raid_pokemon,
                                bool& out_is_shiny,
                                int& out_default_ball) = nullptr;
    Root (*submit_raid_throw)(void* coord_enc, void* raid_pokemon, int ball_id) = nullptr;
    int (*poll_catch_promise)(void* promise, uint64_t tid, int& out_catch_status) = nullptr;
    void (*close_encounter_summary)() = nullptr;
    bool (*map_ready)() = nullptr;
    bool (*ensure_berry_ready)() = nullptr;
    bool (*inspect_raid_berry)(void* state, void* pokemon, RaidBerrySnapshot& out) = nullptr;
    Root (*submit_raid_berry)(void* state, void* pokemon, int item) = nullptr;
    int (*poll_berry_promise)(void* promise, uint64_t tid, int& result) = nullptr;
    void (*clear_raid_berry)() = nullptr;
    // Taps a Team GO Rocket dialogue screen (IncidentInvasionDialogGui) open over the raid screens once;
    // true when it tapped. Optional: a null entry does nothing.
    bool (*press_invasion_dialogue)() = nullptr;
    bool (*target_approach_open)() = nullptr;
    RaidRejoin (*poll_battle_rejoin)(bool already_sent) = nullptr;
};

RuntimeAdapter* g_test_adapter = nullptr;

void* resolve_raid_class(const char* name) {
    if (void* k = resolve_class_optional("Niantic.Holoholo.Raid", name)) return k;
    if (void* k = resolve_class_optional("Niantic.Holoholo.Raid.Internal", name)) return k;
    require(false, name);
    return nullptr;
}

Root find_live_unity_object(void* klass, bool open_only = false) {
    if (!klass) return {};
    require(fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(resolve_class("UnityEngine","Object"),klass),
            "FindObjectsOfType requires a UnityEngine.Object subclass");
    void* find_all_m = (md && md->opt_handles[H_CS_FIND])
                           ? const_cast<void*>(md->opt_handles[H_CS_FIND])
                           : require_method(resolve_class("UnityEngine", "Resources"), "FindObjectsOfTypeAll", 1);
    Root t_obj = type_object_of(klass);
    void* args[] = {t_obj.get()};
    Root arr(invoke_method(find_all_m, nullptr, args));
    if (!arr) return {};

    auto arr_len_fn = fn<size_t (*)(void*)>(exp_sym("array_length"));
    const size_t n = std::min<size_t>(arr_len_fn(arr.get()), 64);
    for (size_t i = 0; i < n; ++i) {
        void** elems = reinterpret_cast<void**>(static_cast<char*>(arr.get()) + 32);
        Root candidate(elems[i]);
        if (candidate && unity_obj_alive(candidate.get()) &&
            (!open_only || unbox_val<bool>(call_obj(candidate.get(), "get_IsOpen", 0)))) {
            return candidate;
        }
    }
    return {};
}

// Single-tick EncounterGuiController lookup cache (always cleared by BusyGuard at tick exit).
// Eliminates redundant FindObjectsOfType scene walks within one encounter action frame while
// preserving live-object and exact EncounterState ownership checks before every operation.
Root tick_encounter_gui;

Root find_tick_encounter_gui() {
    if (tick_encounter_gui && unity_obj_alive(tick_encounter_gui.get())) {
        return Root(tick_encounter_gui.get());
    }
    tick_encounter_gui.reset();
    if (void* gui_k = resolve_class_optional("Niantic.Holoholo.Encounter", "EncounterGuiController")) {
        tick_encounter_gui = find_live_unity_object(gui_k);
        if (tick_encounter_gui && unity_obj_alive(tick_encounter_gui.get())) {
            return Root(tick_encounter_gui.get());
        }
        tick_encounter_gui.reset();
    }
    return {};
}

void real_validate_catch_bindings();
// Live map catch record for a confirmed capture (defined below, after the catch controllers).
void live_catch_record(void* response,void* target,const char* kind=nullptr);
#include "catch_helpers.inc"
#include "auto_raid_game_map.inc"
#include "auto_throw_game.inc"
#include "auto_raid_game_catch.inc"

RuntimeAdapter kRealAdapter = {
    real_ensure_ready,
    real_read_account_id,
    real_read_game_time_ms,
    real_scan_gyms,
    real_is_gym_alive,
    real_click_gym_poi,
    real_advance_to_raid_approach,
    real_inspect_approach_costs,
    real_press_approach_join,
    real_exit_raid_or_gym,
    real_inspect_ticket_modal,
    real_cycle_modal_currency,
    real_confirm_modal_ticket,
    real_dismiss_modal_ticket,
    real_poll_lobby_state,
    real_leave_lobby,
    real_is_battle_active,
    real_poll_resolve_state,
    real_poll_raid_encounter,
    real_submit_raid_throw,
    real_poll_catch_promise,
    real_close_encounter_summary,
    real_map_ready,
    real_ensure_berry_ready,
    real_inspect_raid_berry,
    real_submit_raid_berry,
    real_poll_berry_promise,
    real_clear_raid_berry,
    real_press_invasion_dialogue,
    real_target_approach_open,
    real_poll_battle_rejoin,
};

RuntimeAdapter& adapter() {
    return g_test_adapter ? *g_test_adapter : kRealAdapter;
}

// ============================================================================
// Stage Execution Helpers
// ============================================================================
void transition_stage(RaidStage next_stage, int64_t now_ms, const char* phase = nullptr, const std::string& msg = "") {
    // A terminal error or revocation must carry the risk even if earlier events were lost.
    if (next_stage == RaidStage::Lobby || next_stage == RaidStage::Battle ||
        next_stage == RaidStage::Resolve || next_stage == RaidStage::Encounter)
        session.outcome = "unresolved";
    session.stage = next_stage;
    session.stage_started_ms = now_ms;
    session.gym_return_since_ms = 0;
    session.last_step_ms = 0;
    session.last_dialogue_check_ms = 0;
    if (phase) {
        emit_status(session.command.token, phase, msg, tracker.completed_raids);
    }
}

void handle_raid_completion(bool caught_shiny, const std::string& summary_msg, int64_t now_ms) {
    const auto cont = tracker.record_completion(session.command, session.target_key, caught_shiny,
                                                session.target.boss_pokemon_id);
    session.release_roots();
    session.target = pgr_auto_raid::RaidCandidate{};
    session.target_key.clear();
    session.join_invoked = false;
    session.resolve_confirmed = false;
    session.boss_shiny = false;
    session.throws_made = 0;
    session.uncertain_action = false;

    if (cont == pgr_auto_raid::SessionContinuation::DoneShinyCaught) {
        finish_session("done", "Shiny raid boss caught; Auto-Raid complete");
        return;
    }
    if (cont == pgr_auto_raid::SessionContinuation::DoneMaxRaids) {
        finish_session("done", "Completed maximum configured raids (" +
                                   std::to_string(tracker.completed_raids) + ")");
        return;
    }
    if (cont == pgr_auto_raid::SessionContinuation::DoneBossLimits) {
        finish_session("done", "Reached every boss limit (" + std::to_string(tracker.completed_raids) + " raids)");
        return;
    }
    if (session.stop_requested) {
        finish_session("stopped", "Auto-Raid stopped after completing current raid");
        return;
    }
    transition_stage(RaidStage::Scan, now_ms, "scanning", summary_msg);
}

// Leaving a gym, lobby or result screen is asynchronous in the game (leaving a lobby
// is a server request). The Leave stage keeps the target and its roots, asks the game
// to close whatever raid screen is still open, and only rescans once the map is back.
void begin_leave(const std::string& reason, int64_t now_ms) {
    if (session.stage == RaidStage::Lobby) session.outcome = "none"; // Left before battle.
    session.join_invoked = false;
    session.resolve_confirmed = false;
    session.uncertain_action = false;
    session.leave_message = reason;
    transition_stage(RaidStage::Leave, now_ms, "leaving", reason);
    session.last_step_ms = now_ms; // give the game one step before the first close request
}

void step_leave(const TransportPermission& perm, int64_t now_ms) {
    if (session.last_step_ms != 0 && now_ms - session.last_step_ms < kLeaveStepMs) {
        maybe_emit_heartbeat(now_ms);
        return;
    }
    session.last_step_ms = now_ms;
    if (perm.item_access && adapter().map_ready()) {
        const std::string message = session.leave_message;
        session.release_roots();
        session.target = pgr_auto_raid::RaidCandidate{};
        session.target_key.clear();
        if (session.stop_requested) {
            finish_session("stopped", "Auto-Raid stopped by user");
            return;
        }
        transition_stage(RaidStage::Scan, now_ms, "scanning", message);
        return;
    }
    if (now_ms - session.stage_started_ms >= kLeaveTimeoutMs) {
        finish_session("error", "Left the raid, but the game did not return to the map; check the game");
        return;
    }
    adapter().exit_raid_or_gym(session.approach_ui.get(), session.raid_state.get(), session.gym_root_state.get());
    maybe_emit_heartbeat(now_ms);
}

void handle_raid_loss(const std::string& reason, int64_t now_ms) {
    session.outcome = "lost";
    const auto cont = tracker.record_loss(session.target_key, now_ms);
    if (cont == pgr_auto_raid::SessionContinuation::StopConsecutiveLosses) {
        adapter().exit_raid_or_gym(session.approach_ui.get(), session.raid_state.get(), session.gym_root_state.get());
        finish_session("error", "Stopped after 2 consecutive raid losses (" + reason + ")");
        return;
    }
    begin_leave("Raid lost (" + reason + "); scanning for next active raid", now_ms);
}

void quarantine_and_rescan(const std::string& reason, int64_t now_ms,
                           int64_t retry_ms = pgr_auto_raid::SessionTracker::kDefaultQuarantineMs) {
    tracker.quarantine_raid(session.target_key, now_ms, retry_ms);
    begin_leave(reason, now_ms);
}

constexpr double kAnchorReturnM = 300.0;

std::string radius_text(int radius_m) {
    return radius_m % 1000 == 0 ? std::to_string(radius_m / 1000) + " km" : std::to_string(radius_m) + " m";
}

void step_scan(const TransportPermission& perm, int64_t now_ms) {
    if (session.stop_requested) {
        finish_session("stopped", "Auto-Raid stopped by user");
        return;
    }
    if (session.last_step_ms != 0 && now_ms - session.last_step_ms < kDiscoveryScanMs) {
        maybe_emit_heartbeat(now_ms);
        return;
    }
    session.last_step_ms = now_ms;
    PGR_SCOPE("raid_scan");
    if (!perm.item_access || !perm.has_coords || !adapter().map_ready()) {
        if(now_ms-session.stage_started_ms>=kApproachTimeoutMs){
            finish_session("error","Game did not return to map readiness after the raid action; check the game");
            return;
        }
        maybe_emit_heartbeat(now_ms);
        return;
    }
    if (!session.has_anchor) {
        session.has_anchor = true;
        session.anchor_lat = perm.latitude;
        session.anchor_lon = perm.longitude;
    }

    std::vector<pgr_auto_raid::RaidCandidate> candidates;
    std::vector<Root> gym_roots;
    adapter().scan_gyms(candidates, gym_roots);

    const int64_t game_now_ms = adapter().read_game_time_ms();
    double dist_m = 0.0;
    size_t beyond = 0;
    // A raid that ends before the cooldown does cannot be entered, so it is not worth walking to.
    const int64_t min_remaining_ms = std::max(pgr_auto_raid::kDefaultMinRemainingRaidMs, perm.cooldown_ms);
    const int idx = pgr_auto_raid::select_nearest_raid(
        candidates, session.command, tracker, perm.latitude, perm.longitude, game_now_ms, &dist_m,
        min_remaining_ms, now_ms, session.anchor_lat, session.anchor_lon, &beyond);
    if (idx < 0 && perm.cooldown_ms > 0 &&
        pgr_auto_raid::select_nearest_raid(
            candidates, session.command, tracker, perm.latitude, perm.longitude, game_now_ms, nullptr,
            pgr_auto_raid::kDefaultMinRemainingRaidMs, now_ms, session.anchor_lat, session.anchor_lon) >= 0) {
        const std::string message = "Cooldown " + std::to_string((perm.cooldown_ms + 59999) / 60000) +
                                    " min: raids here end sooner";
        if (session.last_message != message) {
            emit_status(session.command.token, "scanning", message, tracker.completed_raids);
        } else {
            maybe_emit_heartbeat(now_ms);
        }
        return;
    }

    if (idx < 0 || static_cast<size_t>(idx) >= candidates.size()) {
        // The game only loads gyms around the player, so look again from the start point once
        // before waiting for a new raid inside the limit.
        if (session.command.radius_m > 0 && !session.returned_to_anchor &&
            pgr_auto_raid::haversine_meters(perm.latitude, perm.longitude, session.anchor_lat, session.anchor_lon) > kAnchorReturnM) {
            session.returned_to_anchor = true;
            session.stage_started_ms = now_ms;
            emit_travel(session.command.token, ++tracker.travel_seq, session.anchor_lat, session.anchor_lon,
                        "No raid within " + radius_text(session.command.radius_m) + " of the start point; returning there",
                        tracker.completed_raids);
            return;
        }
            size_t active=0, eggs=0, complete=0, eligible=0;
            for(const auto& c:candidates){
                active+=c.is_raid_boss_active;eggs+=c.is_raid_egg_active;complete+=c.is_complete;
                eligible+=pgr_auto_raid::is_raid_candidate_eligible(c,session.command,game_now_ms)&&
                          !tracker.boss_done(session.command,c.boss_pokemon_id);
            }
            const std::string message="Scanning: "+std::to_string(candidates.size())+" gyms, "+
                        std::to_string(active)+" active raids, "+std::to_string(eggs)+" eggs, "+
                        std::to_string(complete)+" completed, "+std::to_string(eligible)+" matching"+
                        (beyond?", "+std::to_string(beyond)+" beyond "+radius_text(session.command.radius_m):"");
        if(session.last_message!=message){
            std::string detail="{\"token\":"+json_quote(std::to_string(session.command.token))+",\"phase\":\"scan-diagnostic\",\"gameTimeMs\":"+std::to_string(game_now_ms)+",\"samples\":[";
            size_t count=0;
            for(const auto& c:candidates){
                if(!c.raid_seed||count>=3)continue;
                if(count++)detail+=",";
                detail+="{\"level\":"+std::to_string(c.raid_level)+",\"boss\":"+std::to_string(c.boss_pokemon_id)+",\"spawn\":"+std::to_string(c.spawn_ms)+",\"battle\":"+std::to_string(c.battle_ms)+",\"end\":"+std::to_string(c.end_ms)+",\"hidden\":"+(c.is_raid_hidden?"true":"false")+"}";
            }
            emit_raw_event(detail+"]}");
            emit_status(session.command.token, "scanning",message,
                        tracker.completed_raids);
        } else {
            maybe_emit_heartbeat(now_ms);
        }
        return;
    }

    session.returned_to_anchor = false;
    session.outcome = "none";
    session.target = candidates[static_cast<size_t>(idx)];
    session.target_key = pgr_auto_raid::make_raid_key(session.target.fort_id, session.target.raid_seed);
    if (static_cast<size_t>(idx) < gym_roots.size()) {
        session.target_gym = std::move(gym_roots[static_cast<size_t>(idx)]);
    }

    const uint64_t seq = ++tracker.travel_seq;
    session.stage = RaidStage::Travel;
    session.stage_started_ms = now_ms;
    session.last_step_ms = now_ms;
    emit_travel(session.command.token, seq, session.target.latitude, session.target.longitude,
                session.command.walk ? "Walking to raid gym" : "Teleporting to raid gym",
                tracker.completed_raids);
}

void step_travel(const TransportPermission& perm, int64_t now_ms) {
    if (session.stop_requested) {
        finish_session("stopped", "Auto-Raid stopped during travel");
        return;
    }
    if (now_ms - session.stage_started_ms >= kTravelTimeoutMs) {
        quarantine_and_rescan("Timed out waiting to arrive and clear cooldown at gym", now_ms);
        return;
    }
    const int64_t game_now=adapter().read_game_time_ms();
    if(game_now>=session.target.end_ms || session.target.end_ms-game_now<=perm.cooldown_ms){
        quarantine_and_rescan("Raid expires before entry is possible; looking for another raid",now_ms);
        return;
    }
    if (!perm.has_coords) {
        maybe_emit_heartbeat(now_ms);
        return;
    }

    const double dist_m = pgr_auto_raid::haversine_meters(
        perm.latitude, perm.longitude, session.target.latitude, session.target.longitude);
    if (dist_m > pgr_auto_raid::kLocalGymInteractionRangeM) {
        maybe_emit_heartbeat(now_ms);
        return;
    }
    // Join with a little cooldown left; step_lobby leaves if the battle could start before it ends.
    if (perm.cooldown_ms > pgr_auto_raid::kCooldownJoinGraceMs) {
        if (session.last_phase != "cooldown" ||
            now_ms - session.last_heartbeat_ms >= kHeartbeatIntervalMs) {
            emit_status(session.command.token, "cooldown",
                        "Waiting for cooldown (" + std::to_string((perm.cooldown_ms - pgr_auto_raid::kCooldownJoinGraceMs + 999) / 1000) + "s)",
                        tracker.completed_raids);
        }
        return;
    }
    if (!perm.item_access) {
        maybe_emit_heartbeat(now_ms);
        return;
    }

    // Re-verify raid has not expired while traveling/cooling down.
    const int64_t game_now_ms = adapter().read_game_time_ms();
    if (!pgr_auto_raid::is_raid_candidate_eligible(session.target, session.command, game_now_ms, 15000)) {
        quarantine_and_rescan("Target raid expired before entry; scanning for next raid", now_ms);
        return;
    }
    if (!session.target_gym || !adapter().is_gym_alive(session.target_gym.get())) {
        quarantine_and_rescan("Target gym unloaded; rescanning", now_ms);
        return;
    }

    adapter().click_gym_poi(session.target_gym.get());
    session.last_tap_ms = now_ms;
    transition_stage(RaidStage::OpenGym, now_ms, "approaching", "Opening local raid gym");
}

void step_open_gym(int64_t now_ms) {
    if (session.stop_requested) {
        adapter().exit_raid_or_gym(session.approach_ui.get(), session.raid_state.get(), session.gym_root_state.get());
        finish_session("stopped", "Auto-Raid stopped before raid entry");
        return;
    }
    if (now_ms - session.stage_started_ms >= kApproachTimeoutMs) {
        quarantine_and_rescan("Timed out waiting for gym raid approach screen", now_ms, kTransientRetryMs);
        return;
    }
    if (session.last_step_ms != 0 && now_ms - session.last_step_ms < kActionStepMs) {
        maybe_emit_heartbeat(now_ms);
        return;
    }
    session.last_step_ms = now_ms;

    if (adapter().advance_to_raid_approach(
            session.target_gym.get(), session.gym_root_state, session.raid_state, session.approach_ui)) {
        transition_stage(RaidStage::VerifyPass, now_ms, "approaching", "Verifying allowed raid pass");
        return;
    }
    // The game can ignore a tap made while it is still closing another screen. If no gym
    // has opened (the map is still showing), tap the target again.
    if (now_ms - session.last_tap_ms >= kGymRetapMs && adapter().map_ready() &&
        session.target_gym && adapter().is_gym_alive(session.target_gym.get())) {
        session.last_tap_ms = now_ms;
        adapter().click_gym_poi(session.target_gym.get());
        emit_status(session.command.token, "approaching", "Gym did not open; tapping it again",
                    tracker.completed_raids);
        return;
    }
    maybe_emit_heartbeat(now_ms);
}

void step_verify_pass(int64_t now_ms) {
    if (session.stop_requested) {
        adapter().exit_raid_or_gym(session.approach_ui.get(), session.raid_state.get(), session.gym_root_state.get());
        finish_session("stopped", "Auto-Raid stopped before spending raid pass");
        return;
    }
    if (now_ms - session.stage_started_ms >= kApproachTimeoutMs) {
        quarantine_and_rescan("Timed out waiting for RaidApproachUIController readiness", now_ms);
        return;
    }
    if (session.last_step_ms != 0 && now_ms - session.last_step_ms < kVerifyPassStepMs) {
        maybe_emit_heartbeat(now_ms);
        return;
    }
    session.last_step_ms = now_ms;

    bool ticket_used = false;
    bool remote_used = false;
    std::vector<pgr_auto_raid::EntryCostOption> options;
    if (!adapter().inspect_approach_costs(
            session.approach_ui.get(), session.target.is_free, ticket_used, remote_used, options)) {
        maybe_emit_heartbeat(now_ms);
        return;
    }

    session.pass_decision = pgr_auto_raid::evaluate_pass_selection(
        session.command, ticket_used, remote_used, session.target.is_free, options);

    switch (session.pass_decision.status) {
        case pgr_auto_raid::PassDecisionStatus::RejoinAlreadyPaid:
            session.outcome = "unresolved";
            session.join_invoked = true;
            adapter().press_approach_join(session.approach_ui.get());
            session.lobby_entered_ms = now_ms;
            transition_stage(RaidStage::Lobby, now_ms, "lobby", "Rejoining paid local raid lobby");
            return;

        case pgr_auto_raid::PassDecisionStatus::SelectFreePass:
        case pgr_auto_raid::PassDecisionStatus::SelectPremiumPass:
            // Free entry can bypass confirmation. From this press a timeout is ambiguous.
            session.outcome = "unresolved";
            session.join_invoked = true;
            session.modal_cycle_attempts = 0;
            adapter().press_approach_join(session.approach_ui.get());
            transition_stage(RaidStage::ConfirmModalPass, now_ms, "approaching",
                             session.pass_decision.status == pgr_auto_raid::PassDecisionStatus::SelectFreePass
                                 ? "Selecting Free Daily Raid Pass"
                                 : "Selecting Premium Battle Pass");
            return;

        case pgr_auto_raid::PassDecisionStatus::NoAllowedPassAvailable:
            // A gym opened without a daily pass awards one a moment after its raid screen opens
            // ("You received a free raid pass!"), so look again briefly before giving up.
            if (session.command.free_pass && now_ms - session.stage_started_ms < kPassAwardWaitMs) {
                static const std::string kWaitMessage = "Checking for a newly awarded free raid pass";
                if (session.last_message != kWaitMessage) {
                    emit_status(session.command.token, "approaching", kWaitMessage, tracker.completed_raids);
                } else {
                    maybe_emit_heartbeat(now_ms);
                }
                return;
            }
            adapter().exit_raid_or_gym(session.approach_ui.get(), session.raid_state.get(), session.gym_root_state.get());
            finish_session("stopped", "Out of allowed raid passes; Auto-Raid finished");
            return;

        case pgr_auto_raid::PassDecisionStatus::ForbiddenRemotePass:
            adapter().exit_raid_or_gym(session.approach_ui.get(), session.raid_state.get(), session.gym_root_state.get());
            finish_session("error", "Refused raid entry: Remote Raid Pass is forbidden");
            return;

        case pgr_auto_raid::PassDecisionStatus::ForbiddenShopPurchase:
            adapter().exit_raid_or_gym(session.approach_ui.get(), session.raid_state.get(), session.gym_root_state.get());
            finish_session("error", "Refused raid entry: shop/coin pass purchase is forbidden");
            return;

        case pgr_auto_raid::PassDecisionStatus::UnsupportedOrAmbiguous:
        default:
            adapter().exit_raid_or_gym(session.approach_ui.get(), session.raid_state.get(), session.gym_root_state.get());
            finish_session("error", "Refused raid entry: unsupported or ambiguous raid entry cost");
            return;
    }
}

void step_confirm_modal_pass(int64_t now_ms) {
    if (session.stop_requested) {
        adapter().dismiss_modal_ticket(session.ticket_modal.get());
        adapter().exit_raid_or_gym(session.approach_ui.get(), session.raid_state.get(), session.gym_root_state.get());
        finish_session("stopped", "Auto-Raid stopped before confirming raid pass");
        return;
    }

    if (now_ms - session.stage_started_ms >= kPassConfirmTimeoutMs) {
        adapter().dismiss_modal_ticket(session.ticket_modal.get());
        finish_session("error", "Raid entry did not reach a confirmed lobby; check the game before restarting");
        return;
    }
    if (session.last_step_ms != 0 && now_ms - session.last_step_ms < kActionStepMs) {
        maybe_emit_heartbeat(now_ms);
        return;
    }
    session.last_step_ms = now_ms;

    // Check if free entry bypassed the ticket modal and went straight to lobby.
    bool battle_started = false;
    int players = 0;
    bool has_cd = false;
    int64_t cd_ms = 0;
    if (adapter().poll_lobby_state(session.lobby_ui, battle_started, players, has_cd, cd_ms)) {
        session.lobby_entered_ms = now_ms;
        transition_stage(RaidStage::Lobby, now_ms, "lobby", "Entered raid lobby");
        return;
    }

    pgr_auto_raid::EntryCostOption modal_cost{};
    bool coin_flag = false;
    if (!adapter().inspect_ticket_modal(
            session.approach_ui.get(), session.ticket_modal, modal_cost, coin_flag)) {
        maybe_emit_heartbeat(now_ms);
        return;
    }

    // The window's flag only says that one of the raid's entry costs is Max Particles (item 1410, offered
    // by Mega Enhanced raids). It does not describe the selected cost, so it must not veto a selected
    // pass: the selected cost itself is checked (one allowed pass, held in the bag), and a Max Particle
    // or any other cost is still refused there.
    if (pgr_auto_raid::verify_modal_selected_cost(
            session.command,
            session.pass_decision.expected_cost_kind,
            modal_cost,
            session.target.is_free,
            false)) {
        session.uncertain_action = true;
        adapter().confirm_modal_ticket(session.ticket_modal.get());
        session.lobby_entered_ms = now_ms;
        transition_stage(RaidStage::Lobby, now_ms, "lobby", "Confirmed raid pass; entering lobby");
        return;
    }

    if (session.modal_cycle_attempts < kMaxPassCurrencyCycles) {
        ++session.modal_cycle_attempts;
        adapter().cycle_modal_currency(session.ticket_modal.get());
        return;
    }

    adapter().dismiss_modal_ticket(session.ticket_modal.get());
    adapter().exit_raid_or_gym(session.approach_ui.get(), session.raid_state.get(), session.gym_root_state.get());
    session.outcome = "none"; // An observed but disallowed ticket was never confirmed.
    finish_session("error", coin_flag ? "The allowed raid pass could not be selected (raid also takes Max Particles); aborted"
                                    : "The allowed raid pass could not be selected; aborted");
}

void step_lobby(int64_t now_ms) {
    if (!session.stop_requested && session.last_step_ms != 0 && now_ms - session.last_step_ms < kActionStepMs) {
        maybe_emit_heartbeat(now_ms);
        return;
    }
    session.last_step_ms = now_ms;
    if (adapter().is_battle_active()) {
        session.uncertain_action = false;
        transition_stage(RaidStage::Battle, now_ms, "battle", "Raid battle in progress");
        return;
    }

    bool battle_started = false;
    int current_players = 0;
    bool has_countdown = false;
    int64_t countdown_ms = 0;
    if (!adapter().poll_lobby_state(session.lobby_ui, battle_started, current_players, has_countdown, countdown_ms)) {
        if (now_ms - session.stage_started_ms >= kApproachTimeoutMs) {
            finish_session("error", "Raid lobby did not open; entry outcome is unknown, so no retry was sent");
        } else {
            maybe_emit_heartbeat(now_ms);
        }
        return;
    }

    const int64_t lobby_elapsed_ms = std::max<int64_t>(0, now_ms - session.lobby_entered_ms);
    require(current_players>=0&&current_players<=100,"Raid lobby player count invalid");
    const auto dec = pgr_auto_raid::evaluate_lobby_decision(
        session.command,
        session.stop_requested,
        battle_started,
        current_players,
        lobby_elapsed_ms,
        has_countdown,
        countdown_ms,
        session.cooldown_ms);

    switch (dec) {
        case pgr_auto_raid::LobbyDecision::EnterBattle:
            session.uncertain_action = false;
            transition_stage(RaidStage::Battle, now_ms, "battle", "Raid battle started");
            return;

        case pgr_auto_raid::LobbyDecision::LeaveStopRequested:
            adapter().leave_lobby(session.lobby_ui.get(), session.raid_state.get());
            adapter().exit_raid_or_gym(session.approach_ui.get(), session.raid_state.get(), session.gym_root_state.get());
            finish_session("stopped", "Left raid lobby before battle start");
            return;

        case pgr_auto_raid::LobbyDecision::LeaveUnderMin: {
            adapter().leave_lobby(session.lobby_ui.get(), session.raid_state.get());
            tracker.quarantine_raid(session.target_key, now_ms, kUnderMinRetryMs);
            begin_leave(
                "Left lobby: players (" + std::to_string(current_players) + "/" +
                    std::to_string(session.command.min_players) + ") below minimum; "+
                    (has_countdown?"deadline reached":"countdown unavailable"),
                now_ms);
            return;
        }

        case pgr_auto_raid::LobbyDecision::LeaveCooldown:
            // Passes are spent when the battle starts, so leaving here costs nothing. Skip this raid until
            // the cooldown is over, so it isn't joined and left again on every scan.
            adapter().leave_lobby(session.lobby_ui.get(), session.raid_state.get());
            tracker.quarantine_raid(session.target_key, now_ms, session.cooldown_ms + 1000);
            begin_leave(has_countdown ? "Left lobby: battle would start before the cooldown ends"
                                      : "Left lobby: on cooldown and the start time is unknown",
                        now_ms);
            return;

        case pgr_auto_raid::LobbyDecision::WaitForPlayers:
        case pgr_auto_raid::LobbyDecision::StayReady:
        default:
            // At once for a new raid's lobby, then every kRaidLobbyReportMs; the clock starts only once one was sent.
            if ((session.raid_lobby_key != session.target_key || now_ms - session.last_raid_lobby_ms >= kRaidLobbyReportMs)
                && emit_raid_lobby(current_players)) {
                session.last_raid_lobby_ms = now_ms;
                session.raid_lobby_key = session.target_key;
            }
            if (now_ms - session.last_heartbeat_ms >= kHeartbeatIntervalMs) {
                emit_status(session.command.token, "lobby",
                            "Lobby players: " + std::to_string(current_players) + "/" +
                                std::to_string(session.command.min_players),
                            tracker.completed_raids);
            }
            return;
    }
}

void step_resolve(int64_t now_ms);

// A party defeat can lead to the same raid's replacement-team screen.
bool take_raid_loss(int battle_status, int64_t now_ms) {
    if (battle_status != pgr_auto_raid::BATTLE_STATUS_TIMED_OUT) return false;
    handle_raid_loss("timed out", now_ms);
    return true;
}

bool enter_visible_raid_encounter(int64_t now_ms) {
    bool shiny = false;
    int default_ball = 5;
    if (!adapter().poll_raid_encounter(session.coord_encounter, session.raid_map_pokemon, shiny, default_ball))
        return false;
    session.boss_shiny = shiny;
    transition_stage(RaidStage::Encounter, now_ms, "catching",
                     shiny ? "Shiny raid boss encountered!" : "Catching raid boss");
    return true;
}

const char* ambiguous_result_message(int status) {
    if (status == pgr_auto_raid::BATTLE_STATUS_QUIT) return "Raid result was Quit; waiting for a bonus encounter";
    if (status == pgr_auto_raid::BATTLE_STATUS_ERROR) return "Raid result was Error; waiting for a bonus encounter";
    return nullptr;
}

void step_battle(const TransportPermission& perm, int64_t now_ms) {
    if (now_ms - session.stage_started_ms >= kBattleTimeoutMs) {
        finish_session("error", "Battle progress timed out; outcome not confirmed, so no retry was sent");
        return;
    }
    if (session.last_step_ms != 0 && now_ms - session.last_step_ms < kActionStepMs) {
        maybe_emit_heartbeat(now_ms);
        return;
    }
    // A long gap between polls is not continuous evidence of a visible gym.
    if (now_ms - session.last_step_ms > 3 * kActionStepMs) session.gym_return_since_ms = 0;
    session.last_step_ms = now_ms;
    PGR_SCOPE("raid_battle");

    if (enter_visible_raid_encounter(now_ms)) return;

    int battle_status = pgr_auto_raid::BATTLE_STATUS_ACTIVE;
    bool advanced = false;
    const bool resolving = adapter().poll_resolve_state(session.resolve_ui, battle_status, advanced);
    if (resolving && battle_status != pgr_auto_raid::BATTLE_STATUS_DEFEAT &&
        battle_status != pgr_auto_raid::BATTLE_STATUS_ACTIVE) {
        const char* ambiguous = ambiguous_result_message(battle_status);
        transition_stage(RaidStage::Resolve, now_ms, "rewards",
                         ambiguous ? ambiguous : "Raid battle finished; resolving outcome");
        if (ambiguous) return;
        if (!take_raid_loss(battle_status, now_ms)) step_resolve(now_ms);
        return;
    }

    if (adapter().poll_battle_rejoin) {
        const auto rejoin = adapter().poll_battle_rejoin(session.rejoin_sent);
        if (rejoin == RaidRejoin::Pressed) {
            session.rejoin_sent = true;
            emit_status(session.command.token, "battle", "Rejoining the raid with the selected party",
                        tracker.completed_raids);
        } else if (rejoin == RaidRejoin::Hidden) {
            session.rejoin_sent = false;
        }
        if (rejoin != RaidRejoin::Hidden) {
            session.gym_return_since_ms = 0;
            maybe_emit_heartbeat(now_ms);
            return;
        }
    }
    if (resolving && battle_status == pgr_auto_raid::BATTLE_STATUS_DEFEAT) {
        constexpr const char* message = "Party defeated; waiting for the raid to offer Rejoin";
        if (session.last_message != message)
            emit_status(session.command.token, "battle", message, tracker.completed_raids);
    }

    // The lobby can signal BattleStarted and then return to the raid entry screen.
    // Only a sustained return to this exact raid can end the wait early. Neither
    // a missing lobby nor a visible map proves that the pass was used or refunded.
    if (perm.map_visible && now_ms - session.stage_started_ms >= kBattleLoadGraceMs &&
        adapter().target_approach_open && adapter().target_approach_open()) {
        if (!session.gym_return_since_ms) session.gym_return_since_ms = now_ms;
        if (now_ms - session.gym_return_since_ms >= kGymReturnConfirmMs) {
            finish_session("error", "Back at the raid gym without a result. No retry sent.");
            return;
        }
    } else {
        session.gym_return_since_ms = 0;
    }
    maybe_emit_heartbeat(now_ms);
}

// Giovanni's lines after a Shadow raid open a dialogue screen over the raid results (MuMu,
// 2026-11-28), which waits for taps whatever Skip cutscenes says. It is tapped through with its own
// handler, one tap per kDialogueTapMs, as a player would; the results then carry on as usual.
constexpr int64_t kDialogueTapMs = 400;
bool tap_invasion_dialogue(int64_t now_ms) {
    if (!adapter().press_invasion_dialogue ||
        (session.last_dialogue_check_ms != 0 && now_ms - session.last_dialogue_check_ms < kDialogueTapMs)) {
        return false;
    }
    session.last_dialogue_check_ms = now_ms;
    if (!adapter().press_invasion_dialogue()) return false;
    // Reported once per dialogue (taps come every kDialogueTapMs while it is open).
    if (now_ms - session.last_dialogue_tap_ms > 10000) emit_status(session.command.token, "rewards", "Tapping through a Team GO Rocket dialogue", tracker.completed_raids);
    session.last_dialogue_tap_ms = now_ms;
    return true;
}

void step_resolve(int64_t now_ms) {
    if (now_ms - session.stage_started_ms >= kResolveTimeoutMs) {
        if (enter_visible_raid_encounter(now_ms)) return;
        finish_session("error", "Raid rewards did not finish; check this account for a bonus encounter");
        return;
    }
    if (tap_invasion_dialogue(now_ms)) return;
    if (session.last_step_ms != 0 && now_ms - session.last_step_ms < kActionStepMs) {
        maybe_emit_heartbeat(now_ms);
        return;
    }
    session.last_step_ms = now_ms;
    PGR_SCOPE("raid_resolve");

    if (enter_visible_raid_encounter(now_ms)) return;

    int battle_status = pgr_auto_raid::BATTLE_STATUS_UNSET;
    bool advanced = false;
    if (!adapter().poll_resolve_state(session.resolve_ui, battle_status, advanced)) {
        maybe_emit_heartbeat(now_ms);
        return;
    }

    if (const char* ambiguous = ambiguous_result_message(battle_status)) {
        if (session.last_message != ambiguous)
            emit_status(session.command.token, "rewards", ambiguous, tracker.completed_raids);
        else
            maybe_emit_heartbeat(now_ms);
        return;
    }
    if (take_raid_loss(battle_status, now_ms)) return;
    if (advanced) {
        session.resolve_confirmed = true;
    }
    maybe_emit_heartbeat(now_ms);
}

void await_catch_summary(bool shiny,const std::string& message,int64_t now_ms){
    session.completion_shiny=shiny;session.completion_message=message;
    transition_stage(RaidStage::CatchSummary,now_ms,"summary",message+"; waiting for the map");
}

void step_catch_summary(const TransportPermission& perm,int64_t now_ms){
    if(tap_invasion_dialogue(now_ms))return;
    if(now_ms-session.stage_started_ms>=kResolveTimeoutMs){
        finish_session("error","Catch result received, but the game did not return to the map; check the result screen");
        return;
    }
    if(session.last_step_ms!=0 && now_ms-session.last_step_ms<kActionStepMs){
        maybe_emit_heartbeat(now_ms);
        return;
    }
    session.last_step_ms=now_ms;
    if(now_ms-session.stage_started_ms>=kMapSettleMs && perm.item_access && adapter().map_ready()){
        handle_raid_completion(session.completion_shiny,session.completion_message,now_ms);
        return;
    }
    adapter().close_encounter_summary();
    maybe_emit_heartbeat(now_ms);
}

void step_encounter(uint64_t tid, int64_t now_ms) {
    if (session.berry_promise) {
        int result = BerryRefused;
        const int rc = adapter().poll_berry_promise(session.berry_promise.get(), tid, result);
        if (rc == PGR_VR_PENDING) {
            if (now_ms - session.promise_started_ms >= kPromiseTimeoutMs)
                finish_session("error", "Berry request timed out; check the encounter (not retried)");
            else maybe_emit_heartbeat(now_ms);
            return;
        }
        session.berry_promise.reset();
        session.uncertain_action = false;
        if (rc != PGR_VR_DONE || result == BerryRefused) {
            finish_session("error", "Berry request failed; check the encounter (not retried)");
            return;
        }
        if (result == BerryNoStock) {
            session.berry_unavailable |= session.berry_item == 706 ? 2u : 1u;
            emit_status(session.command.token, "catching", "Selected berry unavailable; checking fallback", tracker.completed_raids);
        } else {
            session.berry_prepared = true;
            session.last_step_ms = now_ms;
            emit_status(session.command.token, "catching", "Berry applied; catching raid boss", tracker.completed_raids);
        }
        return;
    }
    if (session.pending_promise) {
        int catch_status = 0;
        const int rc = adapter().poll_catch_promise(session.pending_promise.get(), tid, catch_status);
        if (rc == PGR_VR_PENDING) {
            if (now_ms - session.promise_started_ms >= kPromiseTimeoutMs) {
                session.pending_promise.reset();
                session.uncertain_action = false;
                finish_session("error", "Catch request timed out; check the game before restarting (not retried)");
            } else {
                maybe_emit_heartbeat(now_ms);
            }
            return;
        }
        session.pending_promise.reset();
        session.uncertain_action = false;
        session.last_step_ms = now_ms;

        if (rc != PGR_VR_DONE) {
            finish_session("error", "Catch request failed; check the game before restarting (not retried)");
            return;
        }

        // CatchPokemonOutProto.Types.Status: 1=CatchSuccess, 2=CatchEscape, 3=CatchFlee, 4=CatchMissed
        if (catch_status == 1) {
            session.outcome = "caught";
            await_catch_summary(session.boss_shiny,
                                   session.boss_shiny ? "Caught shiny raid boss!" : "Caught raid boss",
                                   now_ms);
            return;
        }
        if (catch_status == 3) {
            session.outcome = "fled";
            await_catch_summary(false, "Raid boss fled after bonus challenge; raid completed", now_ms);
            return;
        }
        if ((catch_status == 2 || catch_status == 4) && session.throws_made < kMaxRaidThrows) {
            if (session.command.berry_mode) {
                if (catch_status == 2) adapter().clear_raid_berry();
                session.berry_prepared = false;
                session.berry_wait_started_ms = 0;
            }
            maybe_emit_heartbeat(now_ms);
            return;
        }
        if(catch_status!=2 && catch_status!=4){finish_session("error","Unknown catch result "+std::to_string(catch_status)+"; completion not confirmed");return;}
        finish_session("error", "Bonus catch safety limit reached; check the encounter (completion not confirmed)");
        return;
    }

    if (now_ms - session.stage_started_ms >= kEncounterTimeoutMs) {
        finish_session("error", "Timed out in raid bonus encounter; check the game before restarting");
        return;
    }
    // Only re-poll readiness. An unanswered throw/berry stays on the promise paths above.
    if (session.encounter_missing_ms && now_ms - session.encounter_missing_ms >= kEncounterRecoveryMs) {
        finish_session("error", "Raid bonus encounter unavailable for 10 seconds. Check the encounter manually.");
        return;
    }
    if (session.last_step_ms != 0 && now_ms - session.last_step_ms < kThrowCadenceMs) {
        maybe_emit_heartbeat(now_ms);
        return;
    }
    PGR_SCOPE("raid_enc_act");

    bool shiny = false;
    int default_ball = 5;
    if (!adapter().poll_raid_encounter(session.coord_encounter, session.raid_map_pokemon, shiny, default_ball)) {
        session.last_step_ms = now_ms;
        if (!session.encounter_missing_ms) {
            session.encounter_missing_ms = now_ms;
            emit_status(session.command.token, "catching", "Waiting for raid encounter controls", tracker.completed_raids);
        } else maybe_emit_heartbeat(now_ms);
        return;
    }
    session.encounter_missing_ms = 0;
    if (shiny) session.boss_shiny = true;

    if (session.command.berry_mode && !session.berry_prepared) {
        RaidBerrySnapshot stock{};
        const bool ready = adapter().inspect_raid_berry(session.coord_encounter.get(), session.raid_map_pokemon.get(), stock);
        if (!ready || (!stock.active && !stock.can_feed)) {
            if (!session.berry_wait_started_ms) {
                session.berry_wait_started_ms = now_ms;
                emit_status(session.command.token, "catching", "Waiting for raid berry controls", tracker.completed_raids);
            } else if (now_ms - session.berry_wait_started_ms >= kPromiseTimeoutMs) {
                finish_session("error", "Raid berry controls did not become ready; no berry or throw sent");
            }
            return;
        }
        session.berry_wait_started_ms = 0;
        const int item = stock.active ? 0 : pgr_auto_raid::select_raid_berry(session.command.berry_mode,
            (session.berry_unavailable & 1u) ? 0 : stock.razz,
            (session.berry_unavailable & 2u) ? 0 : stock.golden);
        emit_raw_event("{\"token\":"+json_quote(std::to_string(session.command.token))+
            ",\"phase\":\"berry-choice\",\"preferred\":"+std::to_string(session.command.berry_mode)+
            ",\"selected\":"+std::to_string(item)+",\"active\":"+std::to_string(stock.active)+
            ",\"razzStock\":"+std::to_string(stock.razz)+",\"goldenStock\":"+std::to_string(stock.golden)+
            ",\"unavailableMask\":"+std::to_string(session.berry_unavailable)+"}");
        if (item) {
            session.berry_item = item;
            session.promise_started_ms = now_ms;
            session.uncertain_action = true;
            session.berry_promise = adapter().submit_raid_berry(session.coord_encounter.get(), session.raid_map_pokemon.get(), item);
            require(bool(session.berry_promise), "Berry request returned no promise; check the encounter (not retried)");
            emit_status(session.command.token, "catching", item == 706 ? "Applying Golden Razz Berry" :
                session.command.berry_mode == 706 ? "Golden Razz unavailable; applying Razz Berry" : "Applying Razz Berry", tracker.completed_raids);
            return;
        }
        session.berry_prepared = true;
        emit_status(session.command.token, "catching", stock.active ? "Keeping active berry; catching raid boss" :
                    "No selected berries in stock; catching without a berry", tracker.completed_raids);
    }

    session.last_step_ms = now_ms;
    session.promise_started_ms = now_ms;
    session.uncertain_action = true;
    ++session.throws_made;
    session.pending_promise = adapter().submit_raid_throw(
        session.coord_encounter.get(), session.raid_map_pokemon.get(), default_ball);
    require(bool(session.pending_promise), "Raid catch throw promise null; outcome unknown");
    maybe_emit_heartbeat(now_ms);
}

bool step_controller(uint64_t tid) {
    const int64_t now_ms = clock_ms();
    const TransportPermission perm = read_permission();

    // Fast-exit BEFORE resolving bootstrap or game services when no session is active
    // and command is absent, invalid, disabled, or already finished for this token.
    if (!session.active) {
        if (!perm.valid) return false;
        if (perm.command.token <= tracker.finished_token) return false;
        if (!perm.command.enabled) {
            tracker.finished_token = perm.command.token;
            emit_status(perm.command.token, "stopped", "Auto-Raid stopped", 0);
            return false;
        }
        if (!perm.foreground) return false;

        adapter().ensure_ready();
        if (perm.command.berry_mode)
            require(adapter().ensure_berry_ready(), "Raid berry bindings unavailable; no raid started");
        const std::string account = adapter().read_account_id();

        tracker.reset_for_token(perm.command.token);
        session.reset();
        session.active         = true;
        session.command        = perm.command;
        session.cooldown_ms    = perm.cooldown_ms;
        session.account        = account;
        transition_stage(RaidStage::Scan, now_ms, "scanning", "Auto-Raid started; scanning nearby gyms");
    } else {
        // A concurrent fresh snapshot is retried, but never licenses game actions.
        if (perm.retry_snapshot) return true;
        // Lease loss, account/foreground teardown and missing commands revoke ALL
        // game work, including promise polling. Only owned GC handles are released.
        if (!perm.snapshot_coherent || !perm.valid || !perm.foreground) {
            finish_session("stopped", !perm.snapshot_coherent ? "Auto-Raid transport expired" :
                           !perm.valid ? "Auto-Raid command revoked" : "Auto-Raid left foreground");
            return false;
        }
        if (perm.command.token != session.command.token) {
            finish_session("stopped", "Auto-Raid session changed; old actions revoked");
            return false;
        }
        session.cooldown_ms = perm.cooldown_ms;
        if (!perm.command.enabled) session.stop_requested = true;
        // Spending/filter settings are frozen for the token. Only cooldown and Stop update live.

        const std::string current_account = adapter().read_account_id();
        if (current_account != session.account) {
            finish_session("stopped", "Account changed; Auto-Raid session terminated");
            return false;
        }
    }

    switch (session.stage) {
        case RaidStage::Scan:
            step_scan(perm, now_ms);
            break;
        case RaidStage::Travel:
            step_travel(perm, now_ms);
            break;
        case RaidStage::OpenGym:
            step_open_gym(now_ms);
            break;
        case RaidStage::VerifyPass:
            step_verify_pass(now_ms);
            break;
        case RaidStage::ConfirmModalPass:
            step_confirm_modal_pass(now_ms);
            break;
        case RaidStage::Lobby:
            step_lobby(now_ms);
            break;
        case RaidStage::Battle:
            step_battle(perm, now_ms);
            break;
        case RaidStage::Resolve:
            step_resolve(now_ms);
            break;
        case RaidStage::Encounter:
            step_encounter(tid, now_ms);
            break;
        case RaidStage::CatchSummary:
            step_catch_summary(perm,now_ms);
            break;
        case RaidStage::Leave:
            step_leave(perm, now_ms);
            break;
        case RaidStage::Idle:
        default:
            finish_session("stopped", "Auto-Raid idle");
            break;
    }

    return session.active;
}

#include "auto_throw_controller.inc"
int map_real_transfer(void* raw_response,uint64_t tid){return pgr_map_catch_transfer?pgr_map_catch_transfer(raw_response,tid):-1;}

} // namespace

bool pgr_auto_raid_tick(uint64_t tid, const PgrSharedMetadataOutput* metadata) {
    if (busy || tid == 0 || tid != static_cast<uint64_t>(gettid()) || (owner != 0 && owner != tid)) {
        return session.active;
    }
    struct BusyGuard {
        BusyGuard() { busy = true; }
        ~BusyGuard() {
            tick_encounter_gui.reset();
            busy = false;
        }
    } guard;

    owner = tid;
    md = metadata;

    try {
        return step_controller(tid);
    } catch (const Failure& e) {
        if (!session.active) {
            const TransportPermission perm = read_permission();
            if (perm.valid && perm.command.token != 0) {
                tracker.finished_token = perm.command.token;
                emit_status(perm.command.token, "error",
                            std::string("Auto-Raid stopped: ") + e.where,
                            tracker.completed_raids);
            }
            return false;
        }
        finish_session("error", std::string("Auto-Raid stopped: ") + e.where);
        return false;
    } catch (...) {
        if (session.active) {
            finish_session("error", "Auto-Raid stopped: unexpected native failure");
        }
        return false;
    }
}

void pgr_auto_raid_stop(uint64_t tid) {
    if (tid == 0 || (owner != 0 && owner != tid) || tid != static_cast<uint64_t>(gettid())) {
        return;
    }
    if (busy) {
        session.stop_requested = true;
        return;
    }
    if (session.active) {
        finish_session("stopped", "Auto-Raid stopped on lifecycle cleanup");
    } else {
        session.reset();
    }
}

// ---- Live map catch records ------------------------------------------------------------------------
// Each path that confirms a capture (hand throws, Auto throw, map tap, VGP+, Auto-Raid, field research)
// passes its success response and the encounter kind to pgr_catch_record. Once storage lists the caught
// Pokemon, its species, form, costume, shiny, IVs, CP and CP multiplier go to Java as one "catch-record"
// event; LiveShare.java forwards it only while Live map sharing is on. A catch two paths report (Auto throw
// and the hand-throw observer) goes out once, by caught id. Lookups that fail are dropped, never retried
// past 15 s, and never affect the catch itself.
namespace {  // same unnamed namespace as the helpers and the forward declaration above
// The caught id is read from the response when it is queued. A transfer path that already holds the
// caught Pokemon (VGP+/research/map-tap transfers in encounter_host, summary transfers in shared_host)
// hands it over through pgr_catch_record_pokemon before releasing it: with Auto transfer on, a later
// storage lookup would find it gone. Every waiting entry is tried each tick, so one that storage never
// lists only holds itself up, for at most 15 s.
// Where the Pokemon was: the caught MapPokemon's own location (get_Location, a Niantic.LatLng), not the
// player's. Hand throws are reported from inside the ball hook, where no managed call is made, so their
// encounter's MapPokemon is looked up on the next tick instead (need_encounter).
struct CatchRecordPending{Root response;std::string kind;uint64_t id=0,encounter_id=0;int64_t since=0,despawn_ms=0;bool placed=false,need_encounter=false;double lat=0,lon=0;};
std::vector<CatchRecordPending> catch_records;
uint64_t catch_record_sent[64]{};
int catch_record_next=0;
uint64_t encounter_record_sent[256]{};
int encounter_record_next=0;

std::string catch_kind_of_class(const std::string& cls){
    if(cls.find("Raid")!=std::string::npos)return "raid";
    if(cls.find("Incident")!=std::string::npos)return "rocket";
    if(cls.find("Quest")!=std::string::npos)return "research";
    if(cls.find("Station")!=std::string::npos||cls.find("Bread")!=std::string::npos)return "max";
    if(cls.find("Incense")!=std::string::npos||cls.find("DailyEncounter")!=std::string::npos)return "incense";
    if(cls.find("TroyDisk")!=std::string::npos||cls.find("Lure")!=std::string::npos)return "lure";
    if(cls.find("Wild")!=std::string::npos)return "wild";
    return "other";
}

bool is_wild_encounter_kind(const std::string& kind){
    return kind=="wild"||kind=="incense"||kind=="lure";
}

bool catch_record_was_sent(uint64_t id){for(uint64_t sent:catch_record_sent)if(id&&sent==id)return true;return false;}
bool encounter_record_was_sent(uint64_t id){for(uint64_t sent:encounter_record_sent)if(id&&sent==id)return true;return false;}

uint64_t map_pokemon_encounter_id(void* target){
    if(!target)return 0;
    try{return unbox_val<uint64_t>(call_obj(target,"get_EncounterId"));}
    catch(...){return 0;}
}

// Missing timers are normal. Never add TimeTillHiddenMs to the report time.
struct WildTimer {
    int64_t modified=0;
    int32_t left=0;
    const char* status="absent";
};
int64_t wild_proto_expiry(void* proto,uint64_t id,WildTimer& raw){
    if(!proto||!id)return 0;
    try{
        void* k=obj_klass(proto);
        raw.status="unreadable";
        raw.modified=read_field_val<int64_t>(proto,find_field_by_name_checked(k,"LastModifiedMs","System.Int64"));
        raw.left=read_field_val<int32_t>(proto,find_field_by_name_checked(k,"TimeTillHiddenMs","System.Int32"));
        const auto eid=read_field_val<uint64_t>(proto,find_field_by_name_checked(k,"EncounterId","System.UInt64"));
        raw.status=eid==id?"match":"mismatch";
        return eid==id?pgr_nearby::expiry_ms(raw.modified,raw.left):0;
    }catch(...){return 0;}
}

int64_t wild_expiry(uint64_t id,void* proto,void* target,const char* source){
    if(!id)return 0;
    timespec ts{};clock_gettime(CLOCK_REALTIME,&ts);
    const int64_t now=int64_t(ts.tv_sec)*1000+ts.tv_nsec/1000000;
    auto valid=[&](int64_t v){return pgr_nearby::plausible_expiry(v,now)?v:int64_t(0);};
    WildTimer response,map;
    int64_t encounter=valid(wild_proto_expiry(proto,id,response)),mapped=0,despawn=0;
    bool log=false;
#ifdef __ANDROID__
    constexpr const char* tag="PGRazorExpiry";
    char setting[PROP_VALUE_MAX]{};
    log=__system_property_get("log.tag.PGRazorExpiry",setting)>0&&std::strcmp(setting,"DEBUG")==0;
#endif
    if(target&&(!encounter||log)&&map_pokemon_encounter_id(target)==id){
        try{
            auto f=find_field_by_type_and_offset(obj_klass(target),"Holoholo.Rpc.WildPokemonProto");
            Root map_proto(read_field_val<void*>(target,f));
            mapped=valid(wild_proto_expiry(map_proto.get(),id,map));
        }catch(...){}
        if(!mapped||log)try{
            void* value=call_obj(target,"get_DespawnTime");
            if(value&&obj_class_name(value)=="Int64")despawn=valid(unbox_val<int64_t>(value));
        }catch(...){}
    }
#ifdef __ANDROID__
    if(log)__android_log_print(ANDROID_LOG_DEBUG,tag,
        "%s response=%lld map=%lld getter=%lld now=%lld reply_fields=%s,%lld,%d map_fields=%s,%lld,%d",
        source,(long long)encounter,(long long)mapped,(long long)despawn,(long long)now,
        response.status,(long long)response.modified,response.left,map.status,(long long)map.modified,map.left);
#else
    (void)source;
#endif
    return encounter?encounter:(mapped?mapped:despawn);
}

bool map_pokemon_place(void* target,double& lat,double& lon){
    if(!target)return false;
    try{
        struct LatLng{double lat,lon;};
        void* boxed=call_obj(target,"get_Location");if(!boxed)return false;
        const LatLng at=unbox_val<LatLng>(boxed);
        if(!std::isfinite(at.lat)||!std::isfinite(at.lon)||std::fabs(at.lat)>90||std::fabs(at.lon)>180||(at.lat==0&&at.lon==0))return false;
        lat=at.lat;lon=at.lon;return true;
    }catch(...){return false;}
}

// The MapPokemon of the encounter on screen, if any (the same lookup Auto throw uses).
Root encounter_map_pokemon(){
    try{
        Root gui=find_live_unity_object(resolve_class("Niantic.Holoholo.Encounter","EncounterGuiController"));if(!gui)return Root();
        Root state(call_obj(gui.get(),"bvpx"));if(!state)return Root();
        return Root(call_obj(state.get(),"get_MapPokemon"));
    }catch(...){return Root();}
}

uint64_t caught_id_of(void* response){
    try{return read_field_val<uint64_t>(response,find_field_by_name_checked(obj_klass(response),"CapturedPokemonId","System.UInt64"));}
    catch(...){return 0;}
}

void catch_record_queue(void* response,const std::string& kind,void* target=nullptr,bool need_encounter=false){
    if(!response)return;
    for(auto& p:catch_records)if(p.response.get()==response)return;
    const uint64_t id=caught_id_of(response);
    if(id)for(auto& p:catch_records)if(p.id==id)return;
    if(catch_record_was_sent(id))return;
    if(catch_records.size()>=16)catch_records.erase(catch_records.begin());  // oldest gives way
    CatchRecordPending pending;pending.response=Root(response);pending.kind=kind;pending.id=id;pending.since=clock_ms();
    pending.encounter_id=map_pokemon_encounter_id(target);
    if(kind=="wild")pending.despawn_ms=wild_expiry(pending.encounter_id,nullptr,target,"catch");
    pending.placed=map_pokemon_place(target,pending.lat,pending.lon);
    pending.need_encounter=!target&&need_encounter;
    catch_records.push_back(std::move(pending));
}

bool emit_pokemon_record(const char* event_kind,void* pk,const std::string& kind,uint64_t encounter_id,bool placed,double lat,double lon,int64_t despawn_ms){
    if(!pk)return false;
    auto i32=[&](const char* getter){return unbox_val<int32_t>(call_obj(pk,getter));};
    const int dex=i32("get_PokemonId"),cp=i32("get_Cp");
    const int atk=i32("get_IndividualAttack"),def=i32("get_IndividualDefense"),sta=i32("get_IndividualStamina");
    if(dex<1||dex>1025||cp<10||atk<0||atk>15||def<0||def>15||sta<0||sta>15)return false;
    const float cpm=unbox_val<float>(call_obj(pk,"get_CpMultiplier"));
    const float extra=unbox_val<float>(call_obj(pk,"get_AdditionalCpMultiplier"));
    int form=0,costume=0;bool shiny=false;
    Root display(call_obj(pk,"get_PokemonDisplay"));
    if(display){
        void* dk=obj_klass(display.get());
        shiny=read_field_val<uint8_t>(display.get(),find_field_by_name_checked(dk,"Shiny","System.Boolean"))!=0;
        form=read_field_val<int32_t>(display.get(),find_field_by_name_checked(dk,"Form"));
        costume=read_field_val<int32_t>(display.get(),find_field_by_name_checked(dk,"Costume"));
    }
    char eid_part[48]="";
    if(encounter_id)std::snprintf(eid_part,sizeof(eid_part),",\"eid\":\"%llu\"",static_cast<unsigned long long>(encounter_id));
    char place[80]="";
    if(placed&&std::isfinite(lat)&&std::isfinite(lon)&&std::fabs(lat)<=90&&std::fabs(lon)<=180&&!(lat==0&&lon==0))
        std::snprintf(place,sizeof(place),",\"lat\":%.7f,\"lon\":%.7f",lat,lon);
    char expiry[48]="";
    if(despawn_ms>0)std::snprintf(expiry,sizeof(expiry),",\"despawn_ms\":%lld",(long long)despawn_ms);
    char json[480];
    std::snprintf(json,sizeof(json),"{\"dex\":%d,\"form\":%d,\"costume\":%d,\"shiny\":%s,\"iv\":[%d,%d,%d],\"cp\":%d,\"cpm\":%.8f,\"kind\":%s%s%s%s}",
        dex,form,costume,shiny?"true":"false",atk,def,sta,cp,double(cpm)+double(extra),json_quote(kind).c_str(),eid_part,place,expiry);
    auto tr=transport();if(!tr||!tr->emit)return false;
    PgrRuntimeTransportString strings[]={{event_kind,uint32_t(std::strlen(event_kind))},{json,uint32_t(std::strlen(json))}};
    tr->emit(19,nullptr,0,strings,2);
    return true;
}

// Reads the caught Pokemon and emits the record once per caught id.
void emit_catch_record(void* pk,uint64_t id,const CatchRecordPending& p){
    if(!pk||!id||catch_record_was_sent(id))return;
    catch_record_sent[catch_record_next]=id;catch_record_next=(catch_record_next+1)%64;
    emit_pokemon_record("catch-record",pk,p.kind,p.encounter_id,p.placed,p.lat,p.lon,p.despawn_ms);
}

// Extracts the confirmed PokemonProto from a map Pokemon's stored *EncounterOutProto (never preview data).
Root extract_confirmed_encounter(void* target,bool& placed,double& lat,double& lon,Root& proto){
    void* k=obj_klass(target);
    void* iter=nullptr;
    while(void* f=fn<void*(*)(void*,void**)>(exp_sym("class_get_fields"))(k,&iter)){
        if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
        const std::string tname=type_name_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
        if(tname!="Holoholo.Rpc.EncounterOutProto"&&tname!="Holoholo.Rpc.IncenseEncounterOutProto"&&tname!="Holoholo.Rpc.DiskEncounterOutProto")continue;
        void* resp=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(target,f,&resp);
        if(!resp)continue;
        Root r(resp);
        void* rk=obj_klass(r.get());
        if(tname=="Holoholo.Rpc.EncounterOutProto"){
            void* sf=find_field_by_name_checked(rk,"Status");
            void* sk=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(sf));
            if(read_field_val<int32_t>(r.get(),sf)!=read_enum_literal(sk,"EncounterSuccess"))continue;
            Root wild(read_field_val<void*>(r.get(),find_field_by_name_checked(rk,"Pokemon","Holoholo.Rpc.WildPokemonProto")));
            if(!wild)continue;
            void* wk=obj_klass(wild.get());
            const double wlat=read_field_val<double>(wild.get(),find_field_by_name_checked(wk,"Latitude","System.Double"));
            const double wlon=read_field_val<double>(wild.get(),find_field_by_name_checked(wk,"Longitude","System.Double"));
            if(std::isfinite(wlat)&&std::isfinite(wlon)&&std::fabs(wlat)<=90&&std::fabs(wlon)<=180&&!(wlat==0&&wlon==0)){lat=wlat;lon=wlon;placed=true;}
            proto=Root(wild.get());
            return Root(read_field_val<void*>(wild.get(),find_field_by_name_checked(wk,"Pokemon","Holoholo.Rpc.PokemonProto")));
        }
        void* rf=find_field_by_name_checked(rk,"Result");
        void* ek=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(rf));
        const char* ok_name=(tname=="Holoholo.Rpc.IncenseEncounterOutProto")?"IncenseEncounterSuccess":"Success";
        if(read_field_val<int32_t>(r.get(),rf)!=read_enum_literal(ek,ok_name))continue;
        if(!placed)placed=map_pokemon_place(target,lat,lon);
        return Root(read_field_val<void*>(r.get(),find_field_by_name_checked(rk,"Pokemon","Holoholo.Rpc.PokemonProto")));
    }
    return Root();
}

void emit_encounter_record(uint64_t encounter_id,void* pk,const std::string& kind,bool placed,double lat,double lon,
                           void* proto,void* target,const char* source){
    if(!pk||!encounter_id||!is_wild_encounter_kind(kind)||encounter_record_was_sent(encounter_id))return;
    const auto expiry=kind=="wild"?wild_expiry(encounter_id,proto,target,source):0;
    if(emit_pokemon_record("encounter-record",pk,kind,encounter_id,placed,lat,lon,expiry)){
        encounter_record_sent[encounter_record_next]=encounter_id;
        encounter_record_next=(encounter_record_next+1)%256;
    }
}

void pump_catch_records(uint64_t tid){
    if(catch_records.empty())return;
    const int64_t now=clock_ms();
    catch_records.erase(std::remove_if(catch_records.begin(),catch_records.end(),[&](const CatchRecordPending& p){
        return now-p.since>15000||catch_record_was_sent(p.id);}),catch_records.end());
    if(catch_records.empty())return;
    // Hand throws: name and place the catch from the encounter still on screen.
    for(auto& p:catch_records)if(p.need_encounter){
        p.need_encounter=false;
        Root found=encounter_map_pokemon();if(!found)continue;
        const std::string from_class=catch_kind_of_class(obj_class_name(found.get()));
        if(p.kind=="encounter"||from_class=="research")p.kind=from_class;  // a Max ball keeps "max" unless it is a reward
        if(!p.encounter_id)p.encounter_id=map_pokemon_encounter_id(found.get());
        p.placed=map_pokemon_place(found.get(),p.lat,p.lon);
        if(p.kind=="wild")p.despawn_ms=wild_expiry(p.encounter_id,nullptr,found.get(),"catch");
    }
    Root bag=resolve_di_service("Niantic.Holoholo","IPokemonBag");if(!bag)return;
    auto aux=static_cast<const PgrVgpAuxApi*>(pgrazor_vgp_aux_api(1));if(!aux||!aux->transfer)return;
    for(size_t i=0;i<catch_records.size()&&i<4;){
        PgrVgpAuxTransfer out{};out.version=1;out.size=sizeof(out);
        const int rc=aux->transfer(catch_records[i].response.get(),bag.get(),tid,2500,&out);
        if(rc==PGR_VX_OK){++i;continue;}  // storage has not listed it yet (or the lookup was refused): next tick
        CatchRecordPending pending=std::move(catch_records[i]);
        catch_records.erase(catch_records.begin()+i);
        if(rc!=PGR_VX_SUCCESS)continue;
        Root pokemon,gm;pokemon.h=out.pokemon_handle;gm.h=out.gm_handle;  // adopted: freed at scope end
        if(out.caught_id&&pokemon)emit_catch_record(pokemon.get(),out.caught_id,pending);
    }
}

// A transfer path's caught Pokemon, before it is released: records the waiting entry for that id.
void catch_record_pokemon(uint64_t id,void* pokemon){
    if(!id||!pokemon||catch_record_was_sent(id))return;
    for(size_t i=0;i<catch_records.size();++i)if(catch_records[i].id==id){
        CatchRecordPending pending=std::move(catch_records[i]);
        catch_records.erase(catch_records.begin()+i);
        emit_catch_record(pokemon,id,pending);
        return;
    }
}

void live_catch_record(void* response,void* target,const char* kind){
    try{
        const std::string given=kind?kind:"other";
        if(target)catch_record_queue(response,catch_kind_of_class(obj_class_name(target)),target);
        else catch_record_queue(response,given,nullptr,given!="research");
    }
    catch(...){}
}
} // namespace
// Called by the other catch paths (catch_observers, vgp_controller, research) on the Unity owner thread.
// `target` is the caught MapPokemon when known (its class gives the kind), else `kind` is used.
extern "C" void pgr_catch_record(void* response,void* target,const char* kind){
    if(!boot_ready||!response||owner!=static_cast<uint64_t>(gettid()))return;
    live_catch_record(response,target,kind);
}
// Called by encounter_host and shared_host with the caught Pokemon before a transfer releases it.
extern "C" void pgr_catch_record_pokemon(uint64_t caught_id,void* pokemon){
    if(!boot_ready||!pokemon||owner!=static_cast<uint64_t>(gettid()))return;
    try{catch_record_pokemon(caught_id,pokemon);}catch(...){}
}
// Called by wild/scanned encounter paths (shiny_scan, shundo, iv_display) on the Unity owner thread.
extern "C" void pgr_encounter_record(uint64_t encounter_id,void* pokemon,void* proto,void* target,double lat,double lon,const char* source){
    if(!boot_ready||!pokemon||!encounter_id||owner!=static_cast<uint64_t>(gettid()))return;
    try{emit_encounter_record(encounter_id,pokemon,"wild",true,lat,lon,proto,target,source);}catch(...){}
}
// Called by VGP+ and non-wild map encounter paths with a MapPokemon target (and optional confirmed PokemonProto).
extern "C" void pgr_encounter_record_map(void* target,void* pokemon){
    if(!boot_ready||!target||owner!=static_cast<uint64_t>(gettid()))return;
    try{
        const std::string kind=catch_kind_of_class(obj_class_name(target));
        if(!is_wild_encounter_kind(kind))return;
        const uint64_t eid=map_pokemon_encounter_id(target);
        if(!eid||encounter_record_was_sent(eid))return;
        double lat=0,lon=0;bool placed=false;
        Root extracted,proto;
        void* pk=pokemon;
        if(!pk){extracted=extract_confirmed_encounter(target,placed,lat,lon,proto);pk=extracted.get();}
        if(!pk)return;
        if(!placed)placed=map_pokemon_place(target,lat,lon);
        emit_encounter_record(eid,pk,kind,placed,lat,lon,proto.get(),target,"map");
    }catch(...){}
}

// catch_observers.cpp: Quick catch threw a ball, the Pokemon fled and the (sped-up) ball animation has
// finished. Like Auto throw, close the encounter now instead of playing the game's run-away scene.
// Raid/Rocket, Max and reward encounters keep the game's own ending.
std::atomic<int64_t> quick_flee_ms{0};
extern "C" void pgr_quick_catch_fled(){quick_flee_ms.store(clock_ms(),std::memory_order_release);}
void step_quick_flee(){
    const int64_t at=quick_flee_ms.exchange(0,std::memory_order_acq_rel);
    if(!at||clock_ms()-at>2000)return;
    Root gui=find_live_unity_object(resolve_class("Niantic.Holoholo.Encounter","EncounterGuiController"));
    if(!gui)return;
    Root state(call_obj(gui.get(),"bvpx"));
    if(!state||unbox_val<bool>(call_obj(state.get(),"get_IsRaidOrIncidentEncounter")))return;
    Root pokemon(call_obj(state.get(),"get_MapPokemon"));
    if(!pokemon||!unity_obj_alive(pokemon.get()))return;
    const std::string kind=obj_class_name(pokemon.get());
    if(kind=="QuestMapPokemon"||kind=="RaidMapPokemon"||kind.find("Max")!=std::string::npos)return;
    int32_t result=read_enum_literal(resolve_class("Niantic.Holoholo.Encounter","EncounterResult"),"PokemonFled");
    void* args[]={&result};
    throw_event("quick-flee","Pokemon fled; encounter closed");
    call_obj(state.get(),"EncounterStateComplete",1,args);
}

// Called on demand for hand throws and the encounter berry handler. Auto Throw
// already has a checked owner and uses that directly. No classification survives
// an exit, a switch of interaction, or a change of automation ownership.
bool pgr_manual_raid_premium(void* interaction, void* ball, void* state, int item) {
    if(!boot_ready || owner!=static_cast<uint64_t>(gettid()) || busy || session.active ||
       !manual_throw.interaction || manual_throw.blocked) return false;
    struct Guard { Guard(){busy=true;} ~Guard(){busy=false;} } guard;
    try { return premium_for_hand_throw(interaction,ball,state,item); }
    catch(...) { return false; }
}

bool pgr_manual_pinap_target(void* interaction, void* ball, void* state, int item) {
    if(!boot_ready || owner!=static_cast<uint64_t>(gettid()) || busy || session.active ||
       !manual_throw.interaction) return false;
    // Unlike the raid premium gate, this never consults manual_throw.blocked:
    // Auto Throw blocks QuestMapPokemon on its first tick, but the berry layer
    // still needs to feed Pinap berries to hand throws of those rewards.
    struct Guard { Guard(){busy=true;} ~Guard(){busy=false;} } guard;
    try { return pinap_target_for_hand_throw(interaction,ball,state,item); }
    catch(...) { return false; }
}

void pgr_auto_throw_tick(uint64_t tid,const PgrSharedMetadataOutput* metadata,bool raid_owns_game) {
    if(busy||!tid||tid!=static_cast<uint64_t>(gettid())||(owner&&owner!=tid))return;
    struct Guard {Guard(){busy=true;}~Guard(){busy=false;}} guard;
    owner=tid;md=metadata;
    try {
        if(!boot_ready){
            const auto* api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));
            boot.version=1;boot.size=sizeof(boot);
            if(!md||!api||api->snapshot(&boot)!=0)return;
            boot_ready=true;
        }
        try{pump_catch_records(tid);}catch(...){if(!catch_records.empty())catch_records.erase(catch_records.begin());}
        try{step_quick_flee();}catch(...){throw_event("quick-flee","Could not close the fled encounter; left to the game");}
        step_manual_throw(tid,raid_owns_game);
    } catch(const Failure& f){throw_block(f.where);}
    catch(...){throw_block("Unexpected native failure; no automatic retry");}
}
void pgr_auto_throw_enter(void* interaction) {
    if(!boot_ready||!interaction||owner!=static_cast<uint64_t>(gettid()))return;
    if(manual_throw.interaction.get()==interaction)return;
    ++manual_throw_generation;manual_throw=ManualThrowSession{};
    manual_throw.interaction=Root(interaction);manual_throw.next_ms=clock_ms()+1200;
}
void pgr_auto_throw_exit(void* interaction) {
    if(!boot_ready||owner!=static_cast<uint64_t>(gettid()))return;
    if(manual_throw.interaction.get()==interaction){++manual_throw_generation;manual_throw=ManualThrowSession{};}
}
void pgr_auto_throw_stop() {
    if(owner&&owner==static_cast<uint64_t>(gettid())){++manual_throw_generation;manual_throw=ManualThrowSession{};}
}
// map_catch.cpp: its tap hook leaves taps made by these ticks to the game, as when it lived here.
extern "C" bool pgr_auto_raid_busy(){return busy;}
bool pgr_auto_throw_pending() {return manual_throw.uncertain&&!manual_throw.blocked;}
// catch_observers.cpp: a Max Battle catch thrown by hand, confirmed caught; handed to the transfer rules
// on the next Auto throw tick, like Auto throw's own Max catches.
extern "C" void pgr_queue_caught_transfer(void* response) {
    if(!boot_ready||!response||owner!=static_cast<uint64_t>(gettid()))return;
    try{if(queue_caught_transfer(response,clock_ms()))throw_event("transfer","Max Battle catch queued for the transfer rules");}
    catch(...){}
}
