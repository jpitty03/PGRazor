#include "batch_purify.h"
// Mass Purify and Auto-Purify bindings were verified only for Pokemon GO 0.441.1.
// The current profile targets 0.441.2 and has no verified values for these game methods,
// so the features stay inert until verified 0.441.2 bindings are added back here.
void pgr_purify_tick(uint64_t, const PgrSharedMetadataOutput *) {}
void pgr_purify_stop(uint64_t) {}
bool pgr_purify_busy() { return false; }
