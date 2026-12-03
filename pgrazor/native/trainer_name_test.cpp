// Pure display-policy fixtures for the trainer-name override: parsing, hiding priority, exact
// matching and the registry rewrite guard. No IL2CPP, transport or hook is involved.
#include <cassert>
#include <cstdio>
#include <cstring>
#include <string>

#include "trainer_name_policy.h"

namespace p {

using namespace pgr_trainer_name;

Policy parsed(const std::string &wire) {
  Policy policy;
  assert(parse(wire.data(), uint32_t(wire.size()), policy));
  return policy;
}

void reject(const std::string &wire) {
  Policy policy;
  assert(!parse(wire.data(), uint32_t(wire.size()), policy));
}

void test_parse() {
  Policy policy = parsed("N1\n0\nRocket\nAsh");
  assert(!policy.hide && policy.active && policy.custom == "Rocket" && policy.real == "Ash");
  assert(policy.real16 == u"Ash");
  assert(effective(policy) == "Rocket");

  policy = parsed("N1\n1\nRocket\nAsh");
  assert(policy.hide && policy.active && effective(policy).empty());

  policy = parsed("N1\n0\n\nAsh");
  assert(!policy.hide && !policy.active && effective(policy) == "Ash");

  policy = parsed("N1\n0\n\n");
  assert(!policy.active && policy.real16.empty() && effective(policy).empty());

  policy = parsed("N1\n1\n\nAsh");
  assert(policy.hide && policy.active && effective(policy).empty());

  reject("");
  reject("N1");
  reject("N1\n");
  reject("N1\n2\nRocket\nAsh");
  reject("N1\n0\nRocket");             // missing real-name separator
  reject("N1\n0\nRocket\nAsh\n");      // trailing field / truncated wire
  reject("N1\n0\nRocket\nAsh\nmore");
  reject("N2\n0\nRocket\nAsh");
  reject("N1\n0\nRoc\rket\nAsh");      // Java sanitises these; a malformed slot is refused
  reject("N1\n0\nRocket\nA\nsh");

  // Control characters below 0x20 are never legal in a slot name.
  std::string tab_wire = "N1\n0\nRoc\tket\nAsh";
  reject(tab_wire);

  // Overlong names are refused by the UTF-16 cap rather than silently truncated.
  std::string long_name(65, 'a');
  reject("N1\n0\n" + long_name + "\nAsh");
  reject("N1\n0\nRocket\n" + long_name);
}

void test_utf8() {
  std::u16string units;
  assert(to_utf16("Ash", units) && units == u"Ash");
  assert(to_utf16("", units) && units.empty());
  assert(to_utf16("Misty \xE2\x9C\xA8", units));  // U+2728 sparkles
  assert(units.size() == 7 && units[6] == 0x2728);
  assert(from_utf16(reinterpret_cast<const uint16_t *>(units.data()), units.size()) == "Misty \xE2\x9C\xA8");

  // U+1F600 is a surrogate pair in UTF-16 and four bytes in UTF-8.
  assert(to_utf16("\xF0\x9F\x98\x80", units));
  assert(units.size() == 2);
  assert(from_utf16(reinterpret_cast<const uint16_t *>(units.data()), units.size()) == "\xF0\x9F\x98\x80");

  assert(!to_utf16("\xC0\xAF", units));        // overlong
  assert(!to_utf16("\xED\xA0\x80", units));    // encoded surrogate
  assert(!to_utf16("\xF5\x80\x80\x80", units));  // > U+10FFFF
  assert(!to_utf16("\xE2\x9C", units));        // truncated sequence

  Policy policy = parsed("N1\n0\n\xF0\x9F\x98\x80\nAsh");
  assert(effective(policy) == "\xF0\x9F\x98\x80");
}

void test_matching() {
  const std::u16string ash = u"Ash";
  const uint16_t exact[] = {u'A', u's', u'h'};
  const uint16_t case_diff[] = {u'a', u's', u'h'};
  const uint16_t longer[] = {u'A', u's', u'h', u'!'};
  assert(same_text(exact, 3, ash));
  assert(!same_text(case_diff, 3, ash));
  assert(!same_text(longer, 4, ash));
  assert(!same_text(exact, 2, ash));
  assert(!same_text(nullptr, 3, ash));
  assert(!same_text(exact, 3, std::u16string()));

  // A name containing a NUL is still matched exactly (length-based, not C-string based).
  const std::u16string nul_name(u"A\0h", 3);
  const uint16_t with_nul[] = {u'A', 0, u'h'};
  assert(same_text(with_nul, 3, nul_name));
}

void test_reapply_guard() {
  assert(reapply_allowed("", "", "Ash"));            // still our blank
  assert(reapply_allowed("Rocket", "Rocket", "Ash"));
  assert(reapply_allowed("Ash", "Rocket", "Ash"));   // game reset the label
  assert(!reapply_allowed("Pikachu", "Rocket", "Ash"));  // reused for unrelated copy
  assert(!reapply_allowed("Ash", "", ""));           // empty real name is not a reset signal
}

}  // namespace p

int main() {
  p::test_parse();
  p::test_utf8();
  p::test_matching();
  p::test_reapply_guard();
  std::printf("PASS trainer name display policy\n");
  return 0;
}
