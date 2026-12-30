#pragma once
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

static_assert(sizeof(void *) == 8, "PvP combat native ABI requires LP64");

enum PgrPvpCombatInfo {
    PGR_PVP_API_VERSION = 1
};

enum PgrPvpCombatObserve {
    PGR_PVP_OBS_SCOPE_ENTER  = 0,  // obj=VsSeekerCombatState or NpcCombatState
    PGR_PVP_OBS_SCOPE_EXIT   = 1,  // obj=scope; clears when matching live scope
    PGR_PVP_OBS_VNEXT_UPDATE = 2,  // obj=CombatVNextGuiController
    PGR_PVP_OBS_VNEXT_CLOSE  = 3   // obj=CombatVNextGuiController
};

enum PgrPvpCombatStatus {
    PGR_PVP_OK                = 0,
    PGR_PVP_ERR_NULL_ARG      = 1,
    PGR_PVP_ERR_BAD_CONFIG    = 2,
    PGR_PVP_ERR_ALREADY_BOUND = 3,
    PGR_PVP_ERR_NOT_INSTALLED = 4,
    PGR_PVP_ERR_NO_CLOCK      = 5
};

struct PgrPvpCombatConfig {
    uint32_t version;             // == PGR_PVP_API_VERSION
    uint32_t size;                // == sizeof(PgrPvpCombatConfig)

    void *gchandle_new;
    void *gchandle_get_target;
    void *gchandle_free;
    void *object_get_class;
    void *object_unbox;
    void *runtime_invoke;
    void *field_get_value;

    void *m_alive;                // UnityEngine.Object.op_Implicit(Object) -> bool
    void *vm_blocked;             // CombatVNextGuiController.get_IsInputBlocked() -> bool
    void *vm_fast;                // CombatVNextGestureHandler.HandleTap(TapGesture) -> void

    void *vf_gesture;             // CombatVNextGuiController gesture field
    void *vf_enabled;             // BattleGestureHandlerVNext enabled (bool)
    void *vf_tap;                 // BattleGestureHandlerVNext TapGesture

    void *class_vsseeker;         // VsSeekerCombatState
    void *class_npc;              // NpcCombatState
    void *class_rvui;             // CombatVNextGuiController
    void *class_rvgest;           // CombatVNextGestureHandler
    void *class_bool;             // System.Boolean
};

struct PgrPvpCombatSample {
    uint32_t version;
    uint32_t size;
    uint32_t ready;
    uint32_t scope_active;
    uint32_t ui_active;
    uint32_t failed;
    uint32_t owned_roots;
    uint32_t active_mask;         // 1 when active & pvpAllowed & enabled, else 0
    uint64_t action_serial;
    uint64_t scope_serial;
};

struct PgrPvpCombatApi {
    uint32_t version;
    uint32_t size;
    int (*configure)(const PgrPvpCombatConfig *cfg);
    int (*observe)(uint32_t kind, void *obj, uint64_t tid);
    int (*tick)(uint64_t tid, int stopping);
    int (*stop)(uint64_t tid);
    int (*sample)(PgrPvpCombatSample *out);
};

// Parse transport slot 32 ("P1|0" or "P1|1") into 0 or 1. Returns 0 on invalid input.
static inline uint32_t pgr_pvp_parse_config(const char *s, size_t len) {
    if (!s || len != 4 || s[0] != 'P' || s[1] != '1' || s[2] != '|' || s[3] != '1') return 0u;
    return 1u;
}

const void *pgrazor_pvp_combat_api(uint32_t version);

#ifdef __cplusplus
}
#endif
