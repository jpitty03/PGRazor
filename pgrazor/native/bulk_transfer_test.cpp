#include "bulk_transfer.h"
#include <cassert>
#include <cstdio>

int main() {
  using namespace pgr_bulk_transfer;
  assert(parse("B1|1"));
  assert(!parse("B1|0") && !parse("B1|2") && !parse("B1|1|x") && !parse("B2|1") && !parse("") && !parse(nullptr));
  assert(selection_disabled(Facts{}));  // unknown favorite status
  for (int flags = 0; flags < 8; ++flags) {
    Facts f;
    f.shiny = flags & 1;
    f.lucky = flags & 2;
    f.disabled = flags & 4;
    f.favorite = true;
    assert(selection_disabled(f));  // even when another check would allow selection
    f.favorite = false;
    assert(selection_disabled(f) == (f.disabled && !f.shiny && !f.lucky));
    f.deployed = true;
    assert(selection_disabled(f) == f.disabled);
    f.deployed = false; f.mega = true;
    assert(selection_disabled(f) == f.disabled);
  }
  std::puts("bulk transfer: PASS (config, favorites, shiny/lucky, defenders and Mega)");
}
