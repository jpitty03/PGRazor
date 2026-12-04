#include "pokemon_dump.h"
#include <cassert>
#include <cstdio>
#include <string>
#include <vector>

namespace {

// Formats game enum literals the way the export writes them.
void enum_names() {
  assert(pgr_format_pokemon_enum_name(nullptr).empty());
  assert(pgr_format_pokemon_enum_name("").empty());
  assert(pgr_format_pokemon_enum_name("Unset").empty());
  assert(pgr_format_pokemon_enum_name("PokemonSizeUnset").empty());
  assert(pgr_format_pokemon_enum_name("Bad-Name").empty());
  assert(pgr_format_pokemon_enum_name("RaichuAlola") == "RAICHU_ALOLA");
  assert(pgr_format_pokemon_enum_name("UnownA") == "UNOWN_A");
  assert(pgr_format_pokemon_enum_name("Fall2018") == "FALL_2018");
  assert(pgr_format_pokemon_enum_name("May2019Noevolve") == "MAY_2019_NOEVOLVE");
  assert(pgr_format_pokemon_enum_name("PikachuSummer2023A") == "PIKACHU_SUMMER_2023_A");
  assert(pgr_format_pokemon_enum_name("_1Noevolve") == "1_NOEVOLVE");
  assert(pgr_format_pokemon_enum_name("Xxs") == "XXS");
  assert(pgr_format_pokemon_enum_name("Xs") == "XS");
  assert(pgr_format_pokemon_enum_name("M") == "M");
  assert(pgr_format_pokemon_enum_name("Xl") == "XL");
  assert(pgr_format_pokemon_enum_name("Xxl") == "XXL");

  assert(pgr_pokemon_dump_form_name("Unset").empty());
  assert(pgr_pokemon_dump_form_name("RaichuNormal").empty());
  assert(pgr_pokemon_dump_form_name("Porygon2Normal").empty());
  assert(pgr_pokemon_dump_form_name("RaichuAlola") == "RAICHU_ALOLA");

  assert(pgr_pokemon_dump_gender_name("Unset").empty());
  assert(pgr_pokemon_dump_gender_name("Male") == "MALE");
  assert(pgr_pokemon_dump_gender_name("Female") == "FEMALE");
  assert(pgr_pokemon_dump_gender_name("Less") == "GENDERLESS");
}

// The detail keys, their order, null values, escaping and left-out (unavailable) fields.
void details() {
  PgrPokemonDumpDetails full;
  full.id = 4939236159174654793ULL;
  full.shiny = true; full.lucky = false; full.purified = false;
  full.form = "RAICHU_ALOLA"; full.costume = ""; full.gender = "FEMALE"; full.size = "XXL";
  full.caught_at = 1794051371366LL; full.traded_at = 0;
  full.favorite = true; full.deployed = false;
  assert(pgr_pokemon_dump_details_json(full)
         == ",\"id\":\"4939236159174654793\",\"shiny\":true,\"lucky\":false,\"purified\":false,"
            "\"form\":\"RAICHU_ALOLA\",\"costume\":null,\"gender\":\"FEMALE\",\"size\":\"XXL\","
            "\"caughtAt\":1794051371366,\"tradedAt\":null,\"favorite\":true,\"deployed\":false");

  PgrPokemonDumpDetails max_id;
  max_id.id = 18446744073709551615ULL;
  max_id.traded_at = 1700000000000LL;
  assert(pgr_pokemon_dump_details_json(max_id) == ",\"id\":\"18446744073709551615\",\"tradedAt\":1700000000000");

  PgrPokemonDumpDetails escaped;
  escaped.form = "A\"B\\C\n";
  assert(pgr_pokemon_dump_details_json(escaped) == ",\"form\":\"A\\\"B\\\\C\\u000a\"");

  assert(pgr_pokemon_dump_details_json(PgrPokemonDumpDetails{}).empty());
}

// A realistic worst-case row: every field set, a long form and a 512-character nickname of 3-byte UTF-8.
std::string long_row(int i) {
  std::string nickname;
  for (int k = 0; k < 512; ++k) nickname += "\xe3\x81\x82";
  PgrPokemonDumpDetails d;
  d.id = 18446744073709551615ULL - uint64_t(i);
  d.shiny = true; d.lucky = true; d.purified = true;
  d.form = "PIKACHU_ANNIVERSARY_2026_SINGAPORE_01"; d.costume = "GOTOUR_2023_BANDANA_NOEVOLVE";
  d.gender = "GENDERLESS"; d.size = "XXL";
  d.caught_at = 1794051371366LL; d.traded_at = 1794051371366LL;
  d.favorite = true; d.deployed = true;
  return "{\"dex\":1025,\"shadow\":false,\"cp\":10000,\"levelHalf\":101,\"atk\":15,\"def\":15,\"hp\":15,"
         "\"fast\":\"DRAGON_BREATH_FAST\",\"charged\":[\"BREAKING_SWIPE\",\"DRACO_METEOR\"],\"nickname\":"
         + pgr_pokemon_dump_json_string(nickname) + pgr_pokemon_dump_details_json(d) + "}";
}

void chunks() {
  auto empty = pgr_build_pokemon_dump_chunks(7, true, {}, 512);
  assert(empty.size() == 1);
  assert(empty[0] == "{\"token\":7,\"phase\":\"done\",\"index\":0,\"count\":1,\"named\":true,\"pokemon\":[]}");

  std::vector<std::string> rows(5, "{\"dex\":1}");
  auto multi = pgr_build_pokemon_dump_chunks(9, false, rows, 160);
  assert(multi.size() == 2);
  assert(multi[0].find("\"phase\":\"part\",\"index\":0,\"count\":2,\"named\":false") != std::string::npos);
  assert(multi[1].find("\"phase\":\"done\",\"index\":1,\"count\":2,\"named\":false") != std::string::npos);

  // 3500 worst-case rows at the production chunk size: every chunk stays under the limit, no row is lost.
  constexpr size_t kChunkBytes = 192 * 1024;  // pokemon_dump.cpp kChunkBytes
  std::vector<std::string> big;
  for (int i = 0; i < 3500; ++i) big.push_back(long_row(i));
  assert(big[0].size() > 1900 && big[0].size() < 2100);
  auto parts = pgr_build_pokemon_dump_chunks(11, true, big, kChunkBytes);
  assert(parts.size() > 30);
  size_t found = 0;
  for (size_t i = 0; i < parts.size(); ++i) {
    assert(parts[i].size() <= kChunkBytes);
    const std::string head = "\"index\":" + std::to_string(i) + ",\"count\":" + std::to_string(parts.size());
    assert(parts[i].find(head) != std::string::npos);
    for (size_t at = parts[i].find("{\"dex\":"); at != std::string::npos; at = parts[i].find("{\"dex\":", at + 1)) ++found;
  }
  assert(found == big.size());
  assert(parts.back().find("\"phase\":\"done\"") != std::string::npos);
}

}  // namespace

int main() {
  assert(pgr_format_pokemon_move_name(nullptr).empty());
  assert(pgr_format_pokemon_move_name("").empty());
  assert(pgr_format_pokemon_move_name("MoveUnset").empty());
  assert(pgr_format_pokemon_move_name("VnBm001").empty());
  assert(pgr_format_pokemon_move_name("123").empty());
  assert(pgr_format_pokemon_move_name("V0224MovePoisonJabFast") == "POISON_JAB_FAST");
  assert(pgr_format_pokemon_move_name("V0031MoveEarthquake") == "EARTHQUAKE");
  assert(pgr_format_pokemon_move_name("V0100MoveXScissor") == "X_SCISSOR");
  assert(pgr_format_pokemon_move_name("V0342MoveVCreate") == "V_CREATE");
  assert(pgr_format_pokemon_move_name("V0235MoveConfusionFast") == "CONFUSION_FAST");
  assert(pgr_format_pokemon_move_name("PSYSTRIKE") == "PSYSTRIKE");
  assert(pgr_format_pokemon_move_name("CONFUSION_FAST") == "CONFUSION_FAST");

  enum_names();
  details();
  chunks();

  assert(pgr_pokemon_dump_json_string("a\"b\\c\x01\t\n") == "\"a\\\"b\\\\c\\u0001\\u0009\\u000a\"");
  assert(pgr_pokemon_dump_json_string("Flab\xc3\xa9") == "\"Flab\xc3\xa9\"");

  std::puts("pokemon_dump_test: PASS");
  return 0;
}
