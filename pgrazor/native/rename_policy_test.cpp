#include "rename_policy.h"
#include <cassert>
#include <cstdio>
using namespace pgr_rename;
static bool ok(const std::string &s, Command &c) { return parse(s.data(), s.size(), c); }
int main() {
  Command c;
  assert(ok("N|42|0|18446744073709551615||e29391", c));
  assert(c.kind == 'N' && c.token == 42 && c.number == 0 && c.ids[0] == UINT64_MAX && c.from.empty() && c.to == "\xe2\x93\x91");
  assert(ok("N|42|3|7|4142|", c) && c.from == "AB" && c.to.empty());
  assert(ok("R|42|1|7,8,9", c) && c.kind == 'R' && c.ids.size() == 3 && c.ids[2] == 9);
  assert(ok("T|42|2|7,8|4142|1", c) && c.kind == 'T' && c.add && c.ids.size() == 2 && c.to == "AB");
  assert(ok("T|42|2|7|4142|0", c) && !c.add);
  for (const char *bad : {"T|42|0|7|4142", "T|42|0|7||1", "T|42|0|7|4142|2", "T|42|0||4142|1", "T|42|0|7|4142|1|1"}) assert(!ok(bad, c));
  for (const char *bad : {"", "N", "N|42|0|7|41", "N|0|0|7|41|42", "N|x|0|7|41|42", "N|42|0|0|41|42", "N|42|0|7,8|41|42", "N|42|0|7|4|42",
                          "N|42|0|7|41|4G", "N|42|0|7|41|0a", "N|42|0|7|41|41", "R|42|0|", "R|42|0|7,", "R|42|0|7|8", "X|42|0|7",
                          "N|42|0|18446744073709551616|41|42"})
    assert(!ok(bad, c));
  std::string many = "R|1|0|1";
  for (size_t i = 1; i < kMaxRanks; ++i) many += ",1";
  assert(ok(many, c) && c.ids.size() == kMaxRanks);
  assert(!ok(many + ",1", c));
  assert(!ok("N|1|0|7||" + std::string(kMaxNameBytes * 2 + 2, '4'), c));
  std::puts("rename policy tests passed");
}
