#pragma once
#include <cstdint>
// Called by the initialized encounter host on Unity's thread, after shared metadata
// validates the pointer-sized GC handle ABI. Observe the top UI and main menu only;
// never change the game's menu or automation state.
void pgr_menu_visibility_tick(uint64_t now_ms);
// Query the current GUI stack from a live GuiController on the Unity thread.
// Unknown or unreadable screens do not count as research notifications.
bool pgr_menu_research_toast_on_top(void *gui);
// Only for a fully open level-up. Require the exact screen on its own layer,
// no intervening screens, and only research notifications above it.
struct PgrResearchCheck {
 const char *reason="not-checked";
 int32_t screen=-1,notification=-1,blocker=-1;
};
bool pgr_menu_only_research_above(void *gui,PgrResearchCheck *detail=nullptr);
// Borrow the map's current top GUI for immediate use on the Unity thread only.
// Returns null while the stack is unavailable or the screen is still opening.
void *pgr_menu_open_top_gui();
// How long (ms, CLOCK_BOOTTIME) the map controls have been on top with no screen over them (toasts
// allowed), as of the last sample: 0 while anything else is on top or the sample is over 1 s old,
// -1 when this observer is unsupported. Unity thread only.
int64_t pgr_menu_map_clear_ms();
