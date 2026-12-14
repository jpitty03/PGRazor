#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
void pgr_showcase_tick(uint64_t,const PgrSharedMetadataOutput*);
void pgr_showcase_stop(uint64_t);
bool pgr_showcase_busy();
