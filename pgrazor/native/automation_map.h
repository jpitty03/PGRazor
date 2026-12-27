#pragma once
#include "battery.h"
#include "menu_visibility.h"

// Unity thread only. Hide the 3D world clears the camera mask. While we hold it,
// require the game's map controls to be on top, even if the last camera sample was visible.
// Keep the raw camera signal for drawing markers and projecting screen coordinates.
inline bool pgr_automation_map_ready(bool active, bool camera_visible) {
    if (!active) return false;
    if (!pgr_battery_world_hidden()) return camera_visible;
    return pgr_menu_map_clear_ms() >= 350;
}
