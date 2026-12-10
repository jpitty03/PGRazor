#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// The signed-in trainer's level, read every 10 s on the Unity owner thread from IPlayerService
// (PlayerLevelProgress.CurrLevel, else PlayerStatsProto.Level). Each change is sent to Java as a
// "trainer-level" event (the account list shows it); Egg Preview reads the cached value.
void pgr_trainer_level_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata);
// 1..100, or -1 until known.
int pgr_trainer_level();
// Where the last read came from ("level progress", "player stats") or why it failed.
const char *pgr_trainer_level_note();
