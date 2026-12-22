#pragma once
// "Dark game menus". While on, each finished frame gets one more drawing step before it is shown: light, pale
// areas (page backgrounds, cards) turn dark and dark text on them turns light. Colours keep their hue, and
// pictures and coloured buttons stay as they are. It works on the picture and not on the game's screens, so it
// does not depend on the game version.
//
// The step runs in Unity's own eglSwapBuffers call. The first switch-on replaces that one entry in libunity.so's
// import table; no code is patched. Without the first switch-on nothing is changed.
// PGRazor's Java side decides when a game menu covers the map (the last field of the battery config, slot 20).
void pgr_dark_menu_set(bool on);
// The reason why it does not work on this phone, or nullptr. Each reason is returned once.
const char *pgr_dark_menu_problem();
