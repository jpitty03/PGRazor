#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// Storage list location backgrounds: a Pokemon with a location card (GO Fest, city backgrounds; the
// game shows them only on the detail screen) gets that picture softly behind it in its storage cell.
// Called from storage_iv.cpp's PokemonInventoryCellView.Initialize hook and tick, Unity owner thread
// only. It follows the Storage IV overlay (and Hide Overlay) and the game's own "location backgrounds"
// preference; either turns it off. Every
// failure leaves the cell without a backdrop.
void pgr_storage_background_cell(void *cell,void *pokemon);
// Storage IV overlay on and overlays not hidden; off hides every backdrop at the next tick.
void pgr_storage_background_allow(bool on);
void pgr_storage_background_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata);
