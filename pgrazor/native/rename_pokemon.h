#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// Renames one owned Pokemon per command, or reads PvP ranks for a few (transport string slot 32). Unity owner only.
void pgr_rename_tick(uint64_t tid, const PgrSharedMetadataOutput *metadata);
