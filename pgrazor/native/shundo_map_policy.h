#pragma once
#include "battery.h"
#include "menu_visibility.h"

// Hide the 3D world clears the camera mask that normally tells Sniper the map is visible.
// The game's map controls still update. Require a clear, settled screen just as Incense does.
// An unsupported observer (-1), stale sample or covered map (0) cannot authorize a scan.
inline bool shundo_map_ready(bool active, bool camera_visible) {
    if (!active) return false;
    if (!pgr_battery_world_hidden()) return camera_visible;
    return pgr_menu_map_clear_ms() >= 350;
}
