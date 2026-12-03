#pragma once
#include <stdint.h>
// Trainer-name display override (client side only).
//
// The game's own UnityEngine.UI.Text.set_text is hooked once per process. A text value that exactly
// equals the trainer name reported for this account is replaced before the game stores it:
//   * Hide trainer name on  -> an empty string (no placeholder), whatever the custom name says.
//   * Hide off, custom set  -> the custom name.
//   * Hide off, custom empty-> the real name (the hook simply calls through).
// Nothing is written back to the account, the profile store, the settings file or a backup; only the
// label the game draws on this device changes. Every other set_text call is forwarded untouched.
//
// Live edits are applied to the Text instances that were already seen showing the real name, so
// typing or toggling updates the open profile without waiting for the game to refresh it.
void pgr_trainer_name_tick(uint64_t tid);
void pgr_trainer_name_stop(uint64_t tid);
