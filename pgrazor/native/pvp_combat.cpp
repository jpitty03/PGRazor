#include "pvp_combat.h"
#include "dailies.h"
#include "runtime_transport.h"

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <ctime>
#include <mutex>
#include <unistd.h>

namespace {

constexpr uint64_t kQuickCadenceMs = 150;

std::mutex g_install_mutex;
PgrPvpCombatConfig g_cfg{};
std::atomic<bool> g_installed{false};
std::atomic<uint64_t> g_unity_tid{0};

std::atomic<uint32_t> g_scope_active{0};
std::atomic<uint32_t> g_ui_active{0};
std::atomic<uint32_t> g_failed_pub{0};
std::atomic<uint32_t> g_durable_roots{0};
std::atomic<uint32_t> g_active_frames{0};
std::atomic<uint32_t> g_active_mask_pub{0};
std::atomic<uint64_t> g_action_serial{0};
std::atomic<uint64_t> g_scope_serial{0};
std::atomic<bool> g_stop_requested{false};

// Owner-thread-only combat state.
uint64_t g_epoch = 0;
bool g_in_tick = false;
void *g_state_handle = nullptr;
void *g_vui_handle = nullptr;
bool g_failed = false;
uint64_t g_next_action_ms = 0;
uint64_t g_last_fast_ms = 0;

uint64_t boottime_ms() {
    struct timespec ts {};
#if defined(CLOCK_BOOTTIME)
    if (clock_gettime(CLOCK_BOOTTIME, &ts) != 0) return 0;
#else
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) return 0;
#endif
    if (ts.tv_sec < 0 || ts.tv_nsec < 0) return 0;
    return static_cast<uint64_t>(ts.tv_sec) * 1000ULL +
           static_cast<uint64_t>(ts.tv_nsec) / 1000000ULL;
}

inline uint64_t current_tid() {
    return static_cast<uint64_t>(static_cast<pid_t>(gettid()));
}

inline bool on_unity(uint64_t proven_tid) {
    const uint64_t owner = g_unity_tid.load(std::memory_order_acquire);
    return owner != 0 && proven_tid == owner && current_tid() == proven_tid;
}

inline void *gc_new(void *o) {
    return o ? reinterpret_cast<void *(*)(void *, int)>(g_cfg.gchandle_new)(o, 0) : nullptr;
}
inline void *gc_target(void *h) {
    return h ? reinterpret_cast<void *(*)(void *)>(g_cfg.gchandle_get_target)(h) : nullptr;
}
inline void gc_free(void *h) {
    if (h) reinterpret_cast<void (*)(void *)>(g_cfg.gchandle_free)(h);
}
inline void *obj_class(void *o) {
    return o ? reinterpret_cast<void *(*)(void *)>(g_cfg.object_get_class)(o) : nullptr;
}
inline void *obj_unbox(void *o) {
    return o ? reinterpret_cast<void *(*)(void *)>(g_cfg.object_unbox)(o) : nullptr;
}
inline bool exact(void *o, void *k) {
    return o != nullptr && k != nullptr && obj_class(o) == k;
}
inline bool is_pvp_scope(void *o) {
    return exact(o, g_cfg.class_vsseeker) || exact(o, g_cfg.class_npc);
}
inline void field_get(void *o, void *f, void *out) {
    reinterpret_cast<void (*)(void *, void *, void *)>(g_cfg.field_get_value)(o, f, out);
}
inline void *read_ref(void *o, void *f) {
    void *v = nullptr;
    if (o) field_get(o, f, &v);
    return v;
}
inline bool field_present(void *o, void *f) {
    uint8_t v = 0;
    if (o) field_get(o, f, &v);
    return v == 1;
}

inline void *invoke(void *method, void *obj, void **params, bool *err) {
    void *exc = nullptr;
    void *r = reinterpret_cast<void *(*)(void *, void *, void **, void **)>(g_cfg.runtime_invoke)(
        method, obj, params, &exc);
    if (exc != nullptr) {
        *err = true;
        return nullptr;
    }
    return r;
}

bool invoke_bool(void *method, void *obj, void **params, bool *err) {
    void *box = invoke(method, obj, params, err);
    if (*err) return false;
    void *h = gc_new(box);
    if (box != nullptr && h == nullptr) {
        *err = true;
        return false;
    }
    void *b = gc_target(h);
    bool ok = exact(b, g_cfg.class_bool);
    uint8_t v = 0;
    if (ok) {
        void *raw = obj_unbox(gc_target(h));
        if (raw) v = *reinterpret_cast<uint8_t *>(raw);
        else ok = false;
    }
    gc_free(h);
    if (!ok || v > 1) {
        *err = true;
        return false;
    }
    return v != 0;
}

inline bool m_is_alive(void *obj, bool *err) {
    void *ap[1] = {obj};
    return invoke_bool(g_cfg.m_alive, nullptr, ap, err);
}

struct Root {
    void *h = nullptr;
    Root() = default;
    Root(const Root &) = delete;
    Root &operator=(const Root &) = delete;
    void acquire(void *obj, bool *err) {
        reset();
        if (!obj) {
            *err = true;
            return;
        }
        h = gc_new(obj);
        if (!h) *err = true;
    }
    void *target() const { return h ? gc_target(h) : nullptr; }
    void *release() {
        void *x = h;
        h = nullptr;
        return x;
    }
    void reset() {
        void *x = h;
        h = nullptr;
        if (x) gc_free(x);
    }
    ~Root() { reset(); }
};

void emit_status(const char *msg) {
    if (!msg) return;
    const auto *tr = static_cast<const PgrRuntimeTransportApi *>(pgrazor_runtime_transport_api(1));
    if (!tr || !tr->emit) return;
    PgrRuntimeTransportString s{msg, static_cast<uint32_t>(std::strlen(msg))};
    tr->emit(62, nullptr, 0, &s, 1);  // setPvpStatus(String)
}

void emit_event(const char *json) {
    if (!json) return;
    const auto *tr = static_cast<const PgrRuntimeTransportApi *>(pgrazor_runtime_transport_api(1));
    if (!tr || !tr->emit) return;
    PgrRuntimeTransportString strs[2] = {
        {"pvp-combat", 10},
        {json, static_cast<uint32_t>(std::strlen(json))}
    };
    tr->emit(19, nullptr, 0, strs, 2);
}

void refresh() {
    uint32_t n = 0;
    if (g_state_handle) ++n;
    if (g_vui_handle) ++n;
    g_durable_roots.store(n, std::memory_order_release);
    g_scope_active.store(g_state_handle ? 1u : 0u, std::memory_order_release);
    g_ui_active.store(g_vui_handle ? 1u : 0u, std::memory_order_release);
    g_failed_pub.store(g_failed ? 1u : 0u, std::memory_order_release);
}

inline bool stale(uint64_t epoch) {
    return g_epoch != epoch || g_stop_requested.load(std::memory_order_acquire);
}

void drop_vui() {
    void *h = g_vui_handle;
    g_vui_handle = nullptr;
    refresh();
    gc_free(h);
}

void pvp_clear() {
    void *old[2];
    uint32_t n = 0;
    if (g_state_handle) old[n++] = g_state_handle;
    if (g_vui_handle) old[n++] = g_vui_handle;
    g_state_handle = g_vui_handle = nullptr;
    g_failed = false;
    g_next_action_ms = 0;
    g_last_fast_ms = 0;
    ++g_epoch;
    refresh();
    for (uint32_t i = 0; i < n; ++i) gc_free(old[i]);
}

void fault() {
    g_failed = true;
    refresh();
    emit_event("{\"reason\":\"native-managed-invoke\"}");
    emit_status("PvP paused: managed call failed");
}

void drain_stop() {
    if (!g_stop_requested.load(std::memory_order_acquire)) return;
    pvp_clear();
    g_stop_requested.store(false, std::memory_order_release);
}

struct FrameGuard {
    FrameGuard() { g_active_frames.fetch_add(1, std::memory_order_relaxed); }
    ~FrameGuard() {
        if (g_active_frames.load() == 1) drain_stop();
        g_active_frames.fetch_sub(1, std::memory_order_relaxed);
    }
};

uint32_t read_transport_mask() {
    const auto *tr = static_cast<const PgrRuntimeTransportApi *>(pgrazor_runtime_transport_api(1));
    if (!tr || !tr->sample || !tr->get_bool || !tr->get_string) {
        g_active_mask_pub.store(0, std::memory_order_release);
        return 0;
    }
    PgrRuntimeTransportSample a{}, z{};
    if (tr->sample(&a) != 0 || !a.snapshot_fresh || a.fault) {
        g_active_mask_pub.store(0, std::memory_order_release);
        return 0;
    }
    int active = 0, allowed = 0;
    char buf[32]{};
    uint32_t len = 0;
    if (tr->get_bool(3, &active) != 0 || tr->get_bool(44, &allowed) != 0 ||
        tr->get_string(32, buf, sizeof(buf) - 1, &len) != 0) {
        g_active_mask_pub.store(0, std::memory_order_release);
        return 0;
    }
    if (tr->sample(&z) != 0 || !z.snapshot_fresh || z.snapshot_seq != a.snapshot_seq) {
        g_active_mask_pub.store(0, std::memory_order_release);
        return 0;
    }
    const uint32_t mask = (active == 1 && allowed == 1) ? pgr_pvp_parse_config(buf, len) : 0u;
    g_active_mask_pub.store(mask, std::memory_order_release);
    return mask;
}

bool config_ok(const PgrPvpCombatConfig *c) {
    const void *const ptrs[] = {
        c->gchandle_new, c->gchandle_get_target, c->gchandle_free,
        c->object_get_class, c->object_unbox, c->runtime_invoke, c->field_get_value,
        c->m_alive, c->vm_blocked, c->vm_fast,
        c->vf_gesture, c->vf_enabled, c->vf_tap,
        c->class_rvui, c->class_rvgest, c->class_bool
    };
    for (const void *p : ptrs) if (!p) return false;
    return c->class_vsseeker != nullptr || c->class_npc != nullptr;
}

void vnext_tick(uint64_t epoch, uint64_t now) {
    bool err = false;
    void *gui = gc_target(g_vui_handle);
    if (stale(epoch)) return;
    if (!gui) { drop_vui(); return; }
    Root uiRoot;
    uiRoot.acquire(gui, &err);
    if (stale(epoch)) return;
    if (err) { fault(); return; }
    gui = uiRoot.target();
    if (stale(epoch)) return;
    bool live = gui && m_is_alive(gui, &err);
    if (err) { if (!stale(epoch)) fault(); return; }
    if (stale(epoch) || !g_vui_handle) return;
    if (!live) { drop_vui(); return; }
    gui = uiRoot.target();
    if (stale(epoch)) return;
    bool blocked = invoke_bool(g_cfg.vm_blocked, gui, nullptr, &err);
    if (err) { if (!stale(epoch)) fault(); return; }
    if (stale(epoch) || !g_vui_handle || blocked) return;

    gui = gc_target(g_vui_handle);
    if (!gui || stale(epoch)) return;
    void *gesture = read_ref(gui, g_cfg.vf_gesture);
    if (!gesture || !exact(gesture, g_cfg.class_rvgest)) return;
    Root g;
    g.acquire(gesture, &err);
    if (err) { if (!stale(epoch)) fault(); return; }
    bool galive = m_is_alive(g.target(), &err);
    if (err) { if (!stale(epoch)) fault(); return; }
    if (stale(epoch) || !g_vui_handle) return;
    if (!galive || !field_present(g.target(), g_cfg.vf_enabled)) return;
    void *tap = read_ref(g.target(), g_cfg.vf_tap);
    if (!tap) return;
    Root tp;
    tp.acquire(tap, &err);
    if (err) { if (!stale(epoch)) fault(); return; }
    if (stale(epoch)) return;
    void *target = g.target();
    void *tapv = tp.target();
    if (!target || !tapv) return;
    g_next_action_ms = now + kQuickCadenceMs;
    void *params[1] = {tapv};
    invoke(g_cfg.vm_fast, target, params, &err);
    if (err) { if (!stale(epoch)) fault(); return; }
    g_action_serial.fetch_add(1, std::memory_order_release);
    if (!g_last_fast_ms || (now >= g_last_fast_ms && now - g_last_fast_ms > 5000)) {
        g_last_fast_ms = now;
        emit_status("PvP: quick");
    }
}

void tick_body(uint64_t now) {
    const uint32_t mask = read_transport_mask();
    if (g_failed || !g_state_handle || !g_vui_handle || mask == 0 || now == 0 || now < g_next_action_ms) return;
    if (pgr_dailies_training_battle()) return;

    const uint64_t epoch = g_epoch;
    void *scope = gc_target(g_state_handle);
    if (stale(epoch)) return;
    if (!is_pvp_scope(scope)) {
        pvp_clear();
        return;
    }
    vnext_tick(epoch, now);
}

int api_configure(const PgrPvpCombatConfig *cfg) {
    if (!cfg) return PGR_PVP_ERR_NULL_ARG;
    std::lock_guard<std::mutex> lock(g_install_mutex);
    if (cfg->version != PGR_PVP_API_VERSION ||
        cfg->size != sizeof(PgrPvpCombatConfig) || !config_ok(cfg)) {
        return PGR_PVP_ERR_BAD_CONFIG;
    }
    if (g_installed.load(std::memory_order_acquire)) {
        return std::memcmp(&g_cfg, cfg, sizeof(g_cfg)) == 0
                   ? PGR_PVP_OK
                   : PGR_PVP_ERR_ALREADY_BOUND;
    }
    if (boottime_ms() == 0) return PGR_PVP_ERR_NO_CLOCK;
    g_cfg = *cfg;
    g_installed.store(true, std::memory_order_release);
    return PGR_PVP_OK;
}

int api_observe(uint32_t kind, void *obj, uint64_t tid) {
    if (!g_installed.load(std::memory_order_acquire) || !on_unity(tid) ||
        g_stop_requested.load(std::memory_order_acquire)) {
        return PGR_PVP_OK;
    }
    FrameGuard guard;
    const uint64_t epoch = ++g_epoch;
    const bool capture = kind == PGR_PVP_OBS_SCOPE_ENTER || kind == PGR_PVP_OBS_VNEXT_UPDATE;
    bool err = false;
    Root incoming;
    if (capture) {
        if (kind == PGR_PVP_OBS_SCOPE_ENTER) {
            if (!is_pvp_scope(obj) || stale(epoch)) return PGR_PVP_OK;
        } else {
            if (!g_state_handle || !exact(obj, g_cfg.class_rvui) || stale(epoch)) return PGR_PVP_OK;
        }
        incoming.acquire(obj, &err);
        if (stale(epoch)) return PGR_PVP_OK;
        if (err) {
            fault();
            return PGR_PVP_OK;
        }
    }

    switch (kind) {
        case PGR_PVP_OBS_SCOPE_ENTER: {
            pvp_clear();
            if (stale(epoch + 1)) break;
            g_state_handle = incoming.release();
            g_scope_serial.fetch_add(1, std::memory_order_release);
            refresh();
            if (!pgr_dailies_training_battle()) {
                emit_event("{\"active\":true}");
                emit_status("PvP battle active");
            }
            break;
        }
        case PGR_PVP_OBS_SCOPE_EXIT: {
            void *cur = gc_target(g_state_handle);
            if (stale(epoch)) break;
            if (cur && cur == obj) {
                pvp_clear();
                if (!stale(epoch + 1) && !pgr_dailies_training_battle()) {
                    emit_event("{\"active\":false}");
                    emit_status("Ready");
                }
            }
            break;
        }
        case PGR_PVP_OBS_VNEXT_UPDATE: {
            void *cur = gc_target(g_vui_handle);
            if (stale(epoch)) break;
            void *in = incoming.target();
            if (stale(epoch)) break;
            if (cur != in) {
                drop_vui();
                if (stale(epoch)) break;
                g_vui_handle = incoming.release();
                refresh();
            }
            break;
        }
        case PGR_PVP_OBS_VNEXT_CLOSE: {
            void *cur = gc_target(g_vui_handle);
            if (stale(epoch)) break;
            if (cur && cur == obj) drop_vui();
            break;
        }
        default:
            break;
    }
    return PGR_PVP_OK;
}

int api_tick(uint64_t tid, int stopping) {
    if (!g_installed.load(std::memory_order_acquire)) return PGR_PVP_ERR_NOT_INSTALLED;
    if (stopping) g_stop_requested.store(true, std::memory_order_release);
    if (tid == 0 || current_tid() != tid) return PGR_PVP_OK;
    uint64_t expected = 0;
    g_unity_tid.compare_exchange_strong(expected, tid, std::memory_order_acq_rel);
    if (g_unity_tid.load(std::memory_order_acquire) != tid) return PGR_PVP_OK;
    if (g_in_tick || g_active_frames.load(std::memory_order_acquire) != 0) return PGR_PVP_OK;

    g_in_tick = true;
    FrameGuard guard;
    const uint64_t now = boottime_ms();
    if (!g_stop_requested.load(std::memory_order_acquire)) {
        tick_body(now);
    }
    g_in_tick = false;
    return PGR_PVP_OK;
}

int api_stop(uint64_t tid) {
    if (!g_installed.load(std::memory_order_acquire)) return PGR_PVP_ERR_NOT_INSTALLED;
    g_stop_requested.store(true, std::memory_order_release);
    g_active_mask_pub.store(0, std::memory_order_release);
    if (tid != 0 && current_tid() == tid &&
        g_unity_tid.load(std::memory_order_acquire) == tid &&
        !g_in_tick && g_active_frames.load(std::memory_order_acquire) == 0) {
        drain_stop();
    }
    return PGR_PVP_OK;
}

int api_sample(PgrPvpCombatSample *out) {
    if (!out) return PGR_PVP_ERR_NULL_ARG;
    out->version = PGR_PVP_API_VERSION;
    out->size = sizeof(PgrPvpCombatSample);
    out->ready = g_installed.load(std::memory_order_acquire) ? 1u : 0u;
    out->scope_active = g_scope_active.load(std::memory_order_acquire);
    out->ui_active = g_ui_active.load(std::memory_order_acquire);
    out->failed = g_failed_pub.load(std::memory_order_acquire);
    out->owned_roots = g_durable_roots.load(std::memory_order_acquire) +
                       g_active_frames.load(std::memory_order_acquire);
    out->active_mask = g_active_mask_pub.load(std::memory_order_acquire);
    out->action_serial = g_action_serial.load(std::memory_order_acquire);
    out->scope_serial = g_scope_serial.load(std::memory_order_acquire);
    return PGR_PVP_OK;
}

const PgrPvpCombatApi g_api = {
    PGR_PVP_API_VERSION,
    sizeof(PgrPvpCombatApi),
    api_configure,
    api_observe,
    api_tick,
    api_stop,
    api_sample
};

}  // namespace

extern "C" const void *pgrazor_pvp_combat_api(uint32_t version) {
    return version == PGR_PVP_API_VERSION ? &g_api : nullptr;
}
