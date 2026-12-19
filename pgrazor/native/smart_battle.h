#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// Smart battling: picks counters for the Pokemon you are fighting. Before a gym, raid or typed Rocket
// grunt battle the game's recommended party is replaced with the best counters from storage. During
// gym and Team GO Rocket battles the team member best suited to the current opponent is swapped in,
// when a new opponent appears or yours faints. One setting, off by default, on transport string slot
// 21 ("F1|enabled"). Unity owner thread only.
void pgr_smart_battle_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata);
void pgr_smart_battle_stop(uint64_t tid);
bool pgr_smart_battle_enabled();
// Rocket "choose your next Pokemon" prompt: of these SwapButtonVNext buttons (all usable), the index
// of the best counter to the current opponent, or -1 when that cannot be worked out.
int pgr_smart_battle_pick_prompt(void *const *buttons,int count);
// In battle (battle_tactics.h), with Smart battling on: one engine for every battle, told which battle
// it is so only the tactics that apply there are used (shields in trainer battles, dodges in gyms, raids
// and Max Battles). Same values as pgr_tactics::Battle.
enum { PGR_TACTICS_TRAINING = 0, PGR_TACTICS_ROCKET = 1, PGR_TACTICS_GYM = 2, PGR_TACTICS_RAID = 3, PGR_TACTICS_MAX = 4 };
// displays: this battle's charged-attack buttons, the VNext ones (ChargeAttackDisplayVNext) or the
// older gym ones (Battle.ChargeAttackDisplay); ready[i]: that button can be pressed now. Returns the
// index to press, -1 to keep fast attacking for now, or -2 when it cannot be worked out (press the first
// ready one, as before).
int pgr_smart_battle_pick_charge(void *const *displays,const bool *ready,int count,int battle);
// "Use a Protect Shield?": 1 use one, 0 keep it, -1 cannot be worked out (use one, as before).
int pgr_smart_battle_shield(void *const *displays,int count,int shields_left,int battle);
// A dodge cue: 1 dodge, 0 keep attacking, -1 cannot be worked out (dodge, as before).
int pgr_smart_battle_dodge(void *const *displays,int count,int battle);

// Optional read-only telemetry. The caller keeps the display rooted for the call.
void pgr_aod_battle_sample(void *display,int battle) __attribute__((weak));
