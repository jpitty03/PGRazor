#pragma once
#include <cstdint>
#include <cstdio>

struct PgrSharedMetadataOutput;

// Bulk transfer any Pokemon: while enabled, the game's own storage multi-select can pick and transfer
// shiny, lucky, legendary, mythical, Ultra Beast and Mega-levelled Pokemon. Three game checks are answered
// "no" for storage multi-select only:
//  * PokemonProto.IsSelectionDisabled (used only by storage multi-select): favorites always stay disabled.
//    A shiny or lucky non-favorite may be selected unless defending a gym / Power Spot or Mega Evolved.
//  * PokemonProto.IsLegendaryOrMythicOrUltraBeast and PokemonMegaLevelsExt.HasMegaLevel: answered "no" only
//    for calls made from PokemonInventoryMultiSelect / PokemonInventoryListLine code (found at install by
//    scanning those classes for direct calls); gym screens, trading and the transfer warning keep the
//    game's answer. Favorites, the buddy, fused Pokemon and Pokemon the game marks untransferable stay out.
// Settings ride transport string slot 31 ("B1|<0|1>"). Unity owner thread only; the hooks are installed
// the first time the setting is on and stay installed, inert while off.
void pgr_bulk_transfer_tick(uint64_t tid, const PgrSharedMetadataOutput *metadata);
void pgr_bulk_transfer_stop(uint64_t tid);

namespace pgr_bulk_transfer {

// "B1|0" or "B1|1"; anything else means off.
inline bool parse(const char *s) {
  int on = 0, end = 0;
  return s && std::sscanf(s, "B1|%d%n", &on, &end) == 1 && !s[end] && on == 1;
}

// What the game's own check found, plus the two reasons this feature may lift.
struct Facts {
  bool disabled = false;   // the game's IsSelectionDisabled answer
  bool favorite = true;    // require an explicit non-favorite before allowing selection
  bool deployed = false;   // gym or Power Spot defender
  bool mega = false;       // a current or locked temporary evolution
  bool shiny = false;
  bool lucky = false;
};

// The game can report several reasons for a block through the same boolean.
inline bool selection_disabled(const Facts &f) {
  return f.favorite || (f.disabled && (f.deployed || f.mega || (!f.shiny && !f.lucky)));
}

}  // namespace pgr_bulk_transfer
