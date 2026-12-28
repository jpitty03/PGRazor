#pragma once
#include "automation_map.h"

// Isolated runtime fixtures have no Unity camera or GUI stack.
namespace map_fixture {
inline bool masked=false;
inline int64_t clear_ms=0;
}
bool pgr_battery_world_hidden(){return map_fixture::masked;}
int64_t pgr_menu_map_clear_ms(){return map_fixture::clear_ms;}
