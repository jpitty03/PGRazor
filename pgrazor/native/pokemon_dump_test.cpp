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

  // BreadModeEnum.Types.Modifier literals.
  assert(pgr_pokemon_dump_max_name("None").empty());
  assert(pgr_pokemon_dump_max_name("Unset").empty());
  assert(pgr_pokemon_dump_max_name("BreadMode") == "DYNAMAX");
  assert(pgr_pokemon_dump_max_name("BreadDoughMode") == "GIGANTAMAX");
  assert(pgr_pokemon_dump_max_name("BreadDoughMode2") == "BREAD_DOUGH_MODE_2");
  assert(pgr_pokemon_dump_max_name("BreadSpecialMode") == "BREAD_SPECIAL_MODE");

  // Holoholo.Rpc.LocationCard and PokemonTagColor literals.
  assert(pgr_format_pokemon_enum_name("Lc2023OsakaGofest001") == "LC_2023_OSAKA_GOFEST_001");
  assert(pgr_format_pokemon_enum_name("Lc2023LasvegasGotour001") == "LC_2023_LASVEGAS_GOTOUR_001");
  assert(pgr_format_pokemon_enum_name("Blue") == "BLUE");
}

// The detail keys, their order, null values, escaping and left-out (unavailable) fields.
void details() {
  PgrPokemonDumpDetails full;
  full.id = 4939236159174654793ULL;
  full.shiny = true; full.lucky = false; full.purified = false;
  full.form = "RAICHU_ALOLA"; full.costume = ""; full.gender = "FEMALE"; full.size = "XXL";
  full.caught_at = 1794051371366LL; full.traded_at = 0;
  full.favorite = true; full.deployed = false;
  full.max = "GIGANTAMAX"; full.background = "LC_2023_OSAKA_GOFEST_001";
  full.tags = std::vector<uint64_t>{2762375616219112132ULL, 18446744073709551615ULL};
  full.origin_events = std::vector<std::string>{"gofest2026_tag", "community_day_magmar_event_name"};
  full.in_contest = false; full.strong = true;
  full.candy_count = 12345; full.candy_xl_count = 0;
  assert(pgr_pokemon_dump_details_json(full)
         == ",\"id\":\"4939236159174654793\",\"shiny\":true,\"lucky\":false,\"purified\":false,"
            "\"form\":\"RAICHU_ALOLA\",\"costume\":null,\"gender\":\"FEMALE\",\"size\":\"XXL\","
            "\"caughtAt\":1794051371366,\"tradedAt\":null,\"favorite\":true,\"deployed\":false,"
            "\"max\":\"GIGANTAMAX\",\"background\":\"LC_2023_OSAKA_GOFEST_001\","
            "\"tags\":[\"2762375616219112132\",\"18446744073709551615\"],"
            "\"originEvents\":[\"gofest2026_tag\",\"community_day_magmar_event_name\"],"
            "\"inContest\":false,\"strong\":true,\"candyCount\":12345,\"candyXlCount\":0");

  PgrPokemonDumpDetails xl_only;
  xl_only.candy_xl_count = 296;
  assert(pgr_pokemon_dump_details_json(xl_only) == ",\"candyXlCount\":296");

  // Present but empty: null text and empty lists.
  PgrPokemonDumpDetails empty_values;
  empty_values.max = ""; empty_values.background = "";
  empty_values.tags = std::vector<uint64_t>{}; empty_values.origin_events = std::vector<std::string>{};
  empty_values.in_contest = true; empty_values.strong = false;
  assert(pgr_pokemon_dump_details_json(empty_values)
         == ",\"max\":null,\"background\":null,\"tags\":[],\"originEvents\":[],\"inContest\":true,\"strong\":false");

  PgrPokemonDumpDetails max_id;
  max_id.id = 18446744073709551615ULL;
  max_id.traded_at = 1700000000000LL;
  assert(pgr_pokemon_dump_details_json(max_id) == ",\"id\":\"18446744073709551615\",\"tradedAt\":1700000000000");

  PgrPokemonDumpDetails escaped;
  escaped.form = "A\"B\\C\n";
  escaped.origin_events = std::vector<std::string>{"a\"b", "c\\d\x01"};
  assert(pgr_pokemon_dump_details_json(escaped)
         == ",\"form\":\"A\\\"B\\\\C\\u000a\",\"originEvents\":[\"a\\\"b\",\"c\\\\d\\u0001\"]");

  assert(pgr_pokemon_dump_details_json(PgrPokemonDumpDetails{}).empty());
}

// The pokemon-tags.json list: 64-bit ids as text, escaped names, Unset color as null.
void tag_list() {
  assert(pgr_pokemon_dump_tags_json({}) == "[]");
  std::vector<PgrPokemonDumpTag> tags(2);
  tags[0].id = 18446744073709551615ULL; tags[0].name = "Raid \"A\""; tags[0].color = "BLUE";
  tags[1].id = 2762375616219112132ULL; tags[1].name = "Trade\\PvP"; tags[1].color = "";
  assert(pgr_pokemon_dump_tags_json(tags)
         == "[{\"id\":\"18446744073709551615\",\"name\":\"Raid \\\"A\\\"\",\"color\":\"BLUE\"},"
            "{\"id\":\"2762375616219112132\",\"name\":\"Trade\\\\PvP\",\"color\":null}]");
}

// A worst-case row: every field set, a long form, a 512-character nickname of 3-byte UTF-8, 20 tags and
// 4 long origin events.
std::string long_row(int i) {
  std::string nickname;
  for (int k = 0; k < 512; ++k) nickname += "\xe3\x81\x82";
  std::vector<uint64_t> tags;
  for (int k = 0; k < 20; ++k) tags.push_back(18446744073709551615ULL - uint64_t(k));
  std::vector<std::string> events(4, "community_day_2026_classic_magmar_magby_event_name_extended");
  PgrPokemonDumpDetails d;
  d.id = 18446744073709551615ULL - uint64_t(i);
  d.shiny = true; d.lucky = true; d.purified = true;
  d.form = "PIKACHU_ANNIVERSARY_2026_SINGAPORE_01"; d.costume = "GOTOUR_2023_BANDANA_NOEVOLVE";
  d.gender = "GENDERLESS"; d.size = "XXL";
  d.caught_at = 1794051371366LL; d.traded_at = 1794051371366LL;
  d.favorite = true; d.deployed = true;
  d.max = "GIGANTAMAX"; d.background = "LC_2026_SPECIAL_BACKGROUND_GOFEST_GLOBAL_001";
  d.tags = tags; d.origin_events = events; d.in_contest = true; d.strong = true;
  d.candy_count = 9999999; d.candy_xl_count = 9999999;
  return "{\"dex\":1025,\"shadow\":false,\"cp\":10000,\"levelHalf\":101,\"atk\":15,\"def\":15,\"hp\":15,"
         "\"fast\":\"DRAGON_BREATH_FAST\",\"charged\":[\"BREAKING_SWIPE\",\"DRACO_METEOR\"],\"nickname\":"
         + pgr_pokemon_dump_json_string(nickname) + pgr_pokemon_dump_details_json(d) + "}";
}

void chunks() {
  auto empty = pgr_build_pokemon_dump_chunks(7, true, {}, 512, "");
  assert(empty.size() == 1);
  assert(empty[0] == "{\"token\":7,\"phase\":\"done\",\"index\":0,\"count\":1,\"named\":true,\"pokemon\":[]}");

  // The tag part goes into the done envelope only.
  const std::string tags = ",\"tags\":[{\"id\":\"1\",\"name\":\"A\",\"color\":null}]";
  auto tagged = pgr_build_pokemon_dump_chunks(7, true, {}, 512, tags);
  assert(tagged.size() == 1);
  assert(tagged[0] == "{\"token\":7,\"phase\":\"done\",\"index\":0,\"count\":1,\"named\":true" + tags + ",\"pokemon\":[]}");

  std::vector<std::string> rows(5, "{\"dex\":1}");
  auto multi = pgr_build_pokemon_dump_chunks(9, false, rows, 160, "");
  assert(multi.size() == 2);
  assert(multi[0].find("\"phase\":\"part\",\"index\":0,\"count\":2,\"named\":false") != std::string::npos);
  assert(multi[1].find("\"phase\":\"done\",\"index\":1,\"count\":2,\"named\":false") != std::string::npos);
  auto multi_tags = pgr_build_pokemon_dump_chunks(9, false, rows, 160, ",\"tagsError\":\"tag cache not ready\"");
  assert(multi_tags[0].find("tagsError") == std::string::npos);
  assert(multi_tags.back().find(",\"tagsError\":\"tag cache not ready\",\"pokemon\":[") != std::string::npos);
  for (const auto &c : multi_tags) assert(c.size() <= 160);

  // A tag part that does not fit next to the last rows gets a done envelope of its own.
  const std::string wide(100, 'x');
  auto own = pgr_build_pokemon_dump_chunks(9, false, rows, 260, ",\"tagsError\":\"" + wide + "\"");
  assert(own.back().find("\"pokemon\":[]}") != std::string::npos && own.back().find(wide) != std::string::npos);
  for (size_t i = 0; i + 1 < own.size(); ++i) assert(own[i].find(wide) == std::string::npos);
  for (const auto &c : own) assert(c.size() <= 260);

  // 3500 worst-case rows plus a large tag list at the production chunk size: every chunk stays under the
  // limit, no row is lost.
  constexpr size_t kChunkBytes = 192 * 1024;  // pokemon_dump.cpp kChunkBytes
  std::vector<std::string> big;
  for (int i = 0; i < 3500; ++i) big.push_back(long_row(i));
  assert(big[0].size() > 2700 && big[0].size() < 3000);
  std::vector<PgrPokemonDumpTag> many_tags(1000);
  for (size_t k = 0; k < many_tags.size(); ++k) { many_tags[k].id = 18446744073709551615ULL - k; many_tags[k].name = std::string(30, 'T'); many_tags[k].color = "PURPLE"; }
  const std::string tag_part = ",\"tags\":" + pgr_pokemon_dump_tags_json(many_tags);
  assert(tag_part.size() > 80000 && tag_part.size() < kChunkBytes / 2);  // pokemon_dump.cpp tags_part limit
  auto parts = pgr_build_pokemon_dump_chunks(11, true, big, kChunkBytes, tag_part);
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
  assert(parts.back().find(tag_part + ",\"pokemon\":[") != std::string::npos);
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
  tag_list();
  chunks();

  assert(pgr_pokemon_dump_json_string("a\"b\\c\x01\t\n") == "\"a\\\"b\\\\c\\u0001\\u0009\\u000a\"");
  assert(pgr_pokemon_dump_json_string("Flab\xc3\xa9") == "\"Flab\xc3\xa9\"");

  std::puts("pokemon_dump_test: PASS");
  return 0;
}
