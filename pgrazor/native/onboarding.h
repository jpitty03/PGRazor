#pragma once
#include <stdint.h>
// Sets up a new imported account: taps the game's own first screens (terms, look, starter, trainer name).
// Runs only while the settings snapshot carries a trainer name for it (slot 17, "K5|...|name").
// Also: after Skip cutscenes taps a character's speech box, a message box with one button that the same
// scene opens next (the Daily Adventure Egg note after the professor) is answered.
void pgr_onboarding_tick(uint64_t tid);
