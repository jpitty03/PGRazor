#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
void pgr_research_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata);
void pgr_research_stop();
// Owner-thread handoff to the new-catch evolution queue. Only begin consumes a goal.
bool pgr_research_evolve_pending();
bool pgr_research_evolve_enabled();
bool pgr_research_begin_evolution(const char *account);
