#pragma once
#include <cstdint>
// Coin Bag without a radio. While transport boolean 45 (coinBagActive) is set, the game's
// Niantic.Holoholo.Pgp.BluetoothUtil.get_IsBluetoothEnabled and get_IsMultipleAdvertisementSupported
// answer true, so the Nintendo Switch pairing screen opens on devices that cannot turn Bluetooth
// on (emulators). The virtual Switch never uses the radio. Otherwise the game's own answer is used.
// Called by the encounter host on Unity's thread; installs once, then refreshes the flag.
void pgr_bluetooth_spoof_tick(uint64_t now_ms);
