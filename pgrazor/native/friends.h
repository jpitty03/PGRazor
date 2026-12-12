#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// One friend action per slot-12 command (F1|token|enabled|op|arg): read this account's friend code, send a
// friend request to one code, or accept incoming requests. Java paces and queues; this runs one at a time.
void pgr_friends_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata);
void pgr_friends_stop();
