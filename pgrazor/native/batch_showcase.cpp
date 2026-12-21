#include "batch_showcase.h"
// Auto Showcase Enter bindings were verified only for Pokemon GO 0.441.1.
// The current profile targets 0.441.2 and has no verified values for these game methods,
// so the feature stays inert until verified 0.441.2 bindings are added back here.
void pgr_showcase_tick(uint64_t, const PgrSharedMetadataOutput *) {}
void pgr_showcase_stop(uint64_t) {}
bool pgr_showcase_busy() { return false; }
