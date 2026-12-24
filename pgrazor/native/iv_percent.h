#pragma once
// The whole IV percent the storage list shows for an attack + defense + stamina sum of 0..45, rounded to
// the nearest. Rules that promise to match what storage shows compare against this, not the exact ratio.
constexpr int pgr_iv_percent_shown(int sum) { return (sum * 100 + 22) / 45; }
