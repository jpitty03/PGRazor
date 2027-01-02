#include "pvp_combat.cpp"

#include <cassert>
#include <cstdio>
#include <cstring>
#include <map>
#include <string>
#include <vector>

namespace fake {

struct Obj {
    void *klass = nullptr;
    bool alive = true;
    void *gesture = nullptr;
    uint8_t enabled = 0;
    void *tap = nullptr;
    bool blocked = false;
};

int k_vsseeker, k_npc, k_rocket, k_rvui, k_rvgest, k_bool;
int m_alive, m_blocked, m_fast;
int f_gest, f_en, f_tap;

struct BoxBool {
    void *klass = &k_bool;
    uint8_t val = 0;
};

std::map<void *, void *> roots;
uintptr_t next_handle = 1;
unsigned allocated = 0, freed = 0;
BoxBool box_pool[64];
size_t box_idx = 0;

bool dailies_active = false;
int fast_taps = 0;
void *last_fast_tap = nullptr;
bool throw_on_fast = false;
int ex_token = 1;

bool snap_fresh = true;
int active_flag = 1;
int pvp_allowed_flag = 1;
std::string cfg_str = "P1|1";
uint64_t seq = 1;
bool tear_seq = false;
std::vector<std::string> statuses;

void *gc_new(void *o, int) {
    if (!o) return nullptr;
    void *h = reinterpret_cast<void *>(next_handle++);
    roots[h] = o;
    ++allocated;
    return h;
}
void *gc_target(void *h) {
    auto it = roots.find(h);
    return it == roots.end() ? nullptr : it->second;
}
void gc_free(void *h) {
    if (!h) return;
    if (roots.erase(h)) ++freed;
}
void *obj_class(void *o) {
    return o ? *reinterpret_cast<void **>(o) : nullptr;
}
void *obj_unbox(void *o) {
    return &static_cast<BoxBool *>(o)->val;
}
void field_get(void *o, void *f, void *out) {
    auto *obj = static_cast<Obj *>(o);
    if (f == &f_gest) *reinterpret_cast<void **>(out) = obj->gesture;
    else if (f == &f_en) *reinterpret_cast<uint8_t *>(out) = obj->enabled;
    else if (f == &f_tap) *reinterpret_cast<void **>(out) = obj->tap;
}
void *box_bool(bool v) {
    BoxBool &b = box_pool[box_idx++ % 64];
    b.klass = &k_bool;
    b.val = v ? 1 : 0;
    return &b;
}
void *invoke(void *m, void *o, void **params, void **exc) {
    *exc = nullptr;
    if (m == &m_alive) {
        auto *obj = static_cast<Obj *>(params[0]);
        return box_bool(obj && obj->alive);
    }
    auto *obj = static_cast<Obj *>(o);
    if (m == &m_blocked) return box_bool(obj->blocked);
    if (m == &m_fast) {
        if (throw_on_fast) { *exc = &ex_token; return nullptr; }
        ++fast_taps;
        last_fast_tap = params ? params[0] : nullptr;
        return nullptr;
    }
    return nullptr;
}

int tr_sample(PgrRuntimeTransportSample *out) {
    std::memset(out, 0, sizeof(*out));
    out->snapshot_fresh = snap_fresh ? 1u : 0u;
    out->snapshot_seq = tear_seq ? ++seq : seq;
    return 0;
}
int tr_get_bool(uint32_t id, int *out) {
    if (id == 3) { *out = active_flag; return 0; }
    if (id == 44) { *out = pvp_allowed_flag; return 0; }
    return -1;
}
int tr_get_string(uint32_t id, char *buf, uint32_t cap, uint32_t *out_len) {
    if (id != 32) return -1;
    if (cfg_str.size() > cap) return -1;
    std::memcpy(buf, cfg_str.data(), cfg_str.size());
    *out_len = static_cast<uint32_t>(cfg_str.size());
    return 0;
}
int tr_emit(uint32_t opcode, const int64_t *, uint32_t, const PgrRuntimeTransportString *strs, uint32_t n) {
    if (opcode == 62 && n == 1 && strs && strs[0].ptr) {
        statuses.emplace_back(strs[0].ptr, strs[0].len);
    }
    return 0;
}

PgrRuntimeTransportApi transport_api{};

PgrPvpCombatConfig make_cfg() {
    PgrPvpCombatConfig c{};
    c.version = PGR_PVP_API_VERSION;
    c.size = sizeof(c);
    c.gchandle_new = reinterpret_cast<void *>(gc_new);
    c.gchandle_get_target = reinterpret_cast<void *>(gc_target);
    c.gchandle_free = reinterpret_cast<void *>(gc_free);
    c.object_get_class = reinterpret_cast<void *>(obj_class);
    c.object_unbox = reinterpret_cast<void *>(obj_unbox);
    c.runtime_invoke = reinterpret_cast<void *>(invoke);
    c.field_get_value = reinterpret_cast<void *>(field_get);
    c.m_alive = &m_alive;
    c.vm_blocked = &m_blocked;
    c.vm_fast = &m_fast;
    c.vf_gesture = &f_gest;
    c.vf_enabled = &f_en;
    c.vf_tap = &f_tap;
    c.class_vsseeker = &k_vsseeker;
    c.class_npc = &k_npc;
    c.class_rvui = &k_rvui;
    c.class_rvgest = &k_rvgest;
    c.class_bool = &k_bool;
    return c;
}

void reset_counters() {
    fast_taps = 0;
    last_fast_tap = nullptr;
    throw_on_fast = false;
    dailies_active = false;
    snap_fresh = true;
    active_flag = 1;
    pvp_allowed_flag = 1;
    cfg_str = "P1|1";
    tear_seq = false;
    statuses.clear();
}

}  // namespace fake

extern "C" const void *pgrazor_runtime_transport_api(uint32_t version) {
    if (version != 1) return nullptr;
    fake::transport_api.sample = fake::tr_sample;
    fake::transport_api.get_bool = fake::tr_get_bool;
    fake::transport_api.get_string = fake::tr_get_string;
    fake::transport_api.emit = fake::tr_emit;
    return &fake::transport_api;
}

bool pgr_dailies_training_battle() {
    return fake::dailies_active;
}

int main() {
    // Config parser checks including ugly inputs.
    assert(pgr_pvp_parse_config(nullptr, 0) == 0u);
    assert(pgr_pvp_parse_config("", 0) == 0u);
    assert(pgr_pvp_parse_config("P1|0", 4) == 0u);
    assert(pgr_pvp_parse_config("P1|1", 4) == 1u);
    assert(pgr_pvp_parse_config("P1|2", 4) == 0u);
    assert(pgr_pvp_parse_config("P1|7", 4) == 0u);
    assert(pgr_pvp_parse_config("P1|10", 5) == 0u);
    assert(pgr_pvp_parse_config("P1|-1", 5) == 0u);
    assert(pgr_pvp_parse_config("P1|1\n", 5) == 0u);
    assert(pgr_pvp_parse_config("P1|\t", 4) == 0u);
    assert(pgr_pvp_parse_config("\x01|1", 4) == 0u);
    assert(pgr_pvp_parse_config("P2|1", 4) == 0u);

    const auto *api = static_cast<const PgrPvpCombatApi *>(pgrazor_pvp_combat_api(PGR_PVP_API_VERSION));
    assert(api != nullptr);
    assert(pgrazor_pvp_combat_api(999) == nullptr);

    const uint64_t tid = static_cast<uint64_t>(static_cast<pid_t>(gettid()));
    assert(api->tick(tid, 0) == PGR_PVP_ERR_NOT_INSTALLED);
    assert(api->configure(nullptr) == PGR_PVP_ERR_NULL_ARG);
    PgrPvpCombatConfig bad = fake::make_cfg();
    bad.class_rvgest = nullptr;
    assert(api->configure(&bad) == PGR_PVP_ERR_BAD_CONFIG);

    PgrPvpCombatConfig cfg = fake::make_cfg();
    assert(api->configure(&cfg) == PGR_PVP_OK);
    assert(api->configure(&cfg) == PGR_PVP_OK);
    bad.class_rvgest = &fake::k_rvgest;
    bad.class_npc = nullptr;
    assert(api->configure(&bad) == PGR_PVP_ERR_ALREADY_BOUND);
    assert(api->tick(tid, 0) == PGR_PVP_OK);

    fake::Obj vs{&fake::k_vsseeker};
    fake::Obj npc{&fake::k_npc};
    fake::Obj rocket{&fake::k_rocket};
    fake::Obj tap{};
    fake::Obj gest{&fake::k_rvgest, true, nullptr, 1, &tap};
    fake::Obj ui{&fake::k_rvui, true, &gest, 0, nullptr, false};

    PgrPvpCombatSample s{};

    // Non-PvP scopes (e.g. Rocket) are ignored.
    fake::reset_counters();
    api->observe(PGR_PVP_OBS_SCOPE_ENTER, &rocket, tid);
    api->observe(PGR_PVP_OBS_VNEXT_UPDATE, &ui, tid);
    api->tick(tid, 0);
    assert(api->sample(&s) == PGR_PVP_OK && s.scope_active == 0 && s.ui_active == 0 && fake::fast_taps == 0);

    // GBL scope: disabled config, stale snapshot, torn snapshot, and pvpAllowed=0 all fail closed.
    fake::reset_counters();
    api->observe(PGR_PVP_OBS_SCOPE_ENTER, &vs, tid);
    api->observe(PGR_PVP_OBS_VNEXT_UPDATE, &ui, tid);
    fake::cfg_str = "P1|0";
    api->tick(tid, 0);
    assert(fake::fast_taps == 0);
    fake::cfg_str = "P1|1";
    fake::snap_fresh = false;
    api->tick(tid, 0);
    assert(fake::fast_taps == 0);
    fake::snap_fresh = true;
    fake::tear_seq = true;
    api->tick(tid, 0);
    assert(fake::fast_taps == 0);
    fake::tear_seq = false;
    fake::pvp_allowed_flag = 0;
    api->tick(tid, 0);
    assert(fake::fast_taps == 0);

    // Enabled: fast attack fires once immediately and respects cadence.
    fake::pvp_allowed_flag = 1;
    api->tick(tid, 0);
    assert(fake::fast_taps == 1 && fake::last_fast_tap == &tap);
    assert(api->sample(&s) == PGR_PVP_OK && s.active_mask == 1 && s.action_serial == 1);
    api->tick(tid, 0);
    assert(fake::fast_taps == 1);

    // UI close drops UI root and stops tapping.
    api->observe(PGR_PVP_OBS_VNEXT_CLOSE, &ui, tid);
    assert(api->sample(&s) == PGR_PVP_OK && s.ui_active == 0 && s.scope_active == 1);

    // Scope exit with wrong object does nothing; matching exit clears everything cleanly.
    api->observe(PGR_PVP_OBS_SCOPE_EXIT, &npc, tid);
    assert(api->sample(&s) == PGR_PVP_OK && s.scope_active == 1);
    api->observe(PGR_PVP_OBS_SCOPE_EXIT, &vs, tid);
    assert(api->sample(&s) == PGR_PVP_OK && s.scope_active == 0 && s.owned_roots == 0);

    // Team Leader training yields while EZ Dailies runs it.
    fake::reset_counters();
    fake::dailies_active = true;
    api->observe(PGR_PVP_OBS_SCOPE_ENTER, &npc, tid);
    api->observe(PGR_PVP_OBS_VNEXT_UPDATE, &ui, tid);
    api->tick(tid, 0);
    assert(fake::fast_taps == 0);
    assert(fake::statuses.empty());
    api->observe(PGR_PVP_OBS_SCOPE_EXIT, &npc, tid);

    // Blocked UI and disabled gesture handler do not tap.
    fake::reset_counters();
    ui.blocked = true;
    api->observe(PGR_PVP_OBS_SCOPE_ENTER, &vs, tid);
    api->observe(PGR_PVP_OBS_VNEXT_UPDATE, &ui, tid);
    api->tick(tid, 0);
    assert(fake::fast_taps == 0);
    ui.blocked = false;
    gest.enabled = 0;
    api->tick(tid, 0);
    assert(fake::fast_taps == 0);
    gest.enabled = 1;

    // Managed exception faults closed and stop releases all roots cleanly.
    fake::throw_on_fast = true;
    api->tick(tid, 0);
    assert(api->sample(&s) == PGR_PVP_OK && s.failed == 1);
    assert(!fake::statuses.empty() && fake::statuses.back() == "PvP paused: managed call failed");
    api->stop(tid);
    assert(api->sample(&s) == PGR_PVP_OK && s.scope_active == 0 && s.ui_active == 0 && s.owned_roots == 0);
    assert(fake::allocated == fake::freed && fake::roots.empty());

    std::printf("pvp_combat_test: ok (roots=%u)\n", fake::allocated);
    return 0;
}
