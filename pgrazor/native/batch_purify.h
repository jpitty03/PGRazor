#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
void pgr_purify_tick(uint64_t,const PgrSharedMetadataOutput*);
void pgr_purify_stop(uint64_t);
bool pgr_purify_busy();
