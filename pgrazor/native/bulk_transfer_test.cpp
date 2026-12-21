#include "bulk_transfer.h"
#include <cassert>
#include <cstdio>

int main() {
  using namespace pgr_bulk_transfer;
  assert(parse("B1|1"));
  assert(!parse("B1|0") && !parse("B1|2") && !parse("B1|1|x") && !parse("B2|1") && !parse("") && !parse(nullptr));
  Facts f; f.disabled = true; f.shiny = true;
  assert(lift(f));                                     // a shiny the game greyed out
  f.shiny = false; f.lucky = true; assert(lift(f));    // a lucky one
  f.lucky = false; assert(!lift(f));                   // disabled for some other reason: stays disabled
  f.shiny = true; f.deployed = true; assert(!lift(f)); // gym or Power Spot defender stays blocked
  f.deployed = false; f.mega = true; assert(!lift(f)); // Mega Evolved stays blocked
  Facts ok; ok.shiny = true; assert(!lift(ok));        // never changes an answer that was already "selectable"
  std::puts("bulk transfer: PASS (config, shiny/lucky lifted, defenders and Mega kept)");
}
