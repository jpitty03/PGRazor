#include "trainer_progress_policy.h"
#include <cassert>
#include <cstdio>
#include <string>
using namespace pgr_progress;
static uint64_t of(const std::string &s) { return parse(s.data(), s.size()); }
int main() {
  assert(of("P|42") == 42 && of("P|1766400000000") == 1766400000000ull);
  for (const char *bad : {"", "P", "P|", "P|x", "P|4 ", "R|42", "N|42|0|7|41|42", "P|-1", "P|42|0", "P|99999999999999999999"}) assert(!of(bad));
  assert(lasting_medal(1) && lasting_medal(999) && !lasting_medal(0) && !lasting_medal(1000) && !lasting_medal(2013));
  assert(dex_mark(false, false, false, false) == '0' && dex_mark(true, false, false, false) == '1');
  assert(dex_mark(true, true, false, false) == '3' && dex_mark(true, true, true, false) == '7' && dex_mark(true, true, true, true) == 'f');
  std::puts("trainer progress policy tests passed");
}
