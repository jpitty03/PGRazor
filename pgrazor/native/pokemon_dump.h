#pragma once
#include <stdint.h>
#ifdef __cplusplus
#include <cctype>
#include <cstdio>
#include <optional>
#include <string>
#include <vector>

// Escapes quotes, backslashes, and control bytes (<0x20) as \u00xx to match PokemonDump.jsonString.
inline std::string pgr_pokemon_dump_json_string(const std::string &s) {
  std::string out = "\"";
  for (unsigned char c : s) {
    if (c == '"' || c == '\\') { out += '\\'; out += char(c); }
    else if (c < 32) { char buf[8]; std::snprintf(buf, sizeof(buf), "\\u%04x", c); out += buf; }
    else out += char(c);
  }
  return out + "\"";
}

// Converts HoloPokemonMove literals ("V0224MovePoisonJabFast" -> "POISON_JAB_FAST") or preserves
// UPPER_SNAKE names ("PSYSTRIKE"); skips "MoveUnset" and obfuscated placeholders ("VnBm001").
inline std::string pgr_format_pokemon_move_name(const char *raw) {
  if (!raw || !*raw) return {};
  std::string s(raw);
  if (s == "MoveUnset") return {};
  if (s.size() > 6 && s[0] == 'V' && std::isdigit(static_cast<unsigned char>(s[1]))) {
    size_t i = 1;
    while (i < s.size() && std::isdigit(static_cast<unsigned char>(s[i]))) ++i;
    if (s.compare(i, 4, "Move") == 0 && i + 4 < s.size()) {
      const std::string body = s.substr(i + 4);
      std::string out;
      out.reserve(body.size() + 6);
      for (size_t j = 0; j < body.size(); ++j) {
        const unsigned char c = static_cast<unsigned char>(body[j]);
        if (!std::isalnum(c)) return {};
        if (j > 0 && std::isupper(c)) {
          const unsigned char prev = static_cast<unsigned char>(body[j - 1]);
          const bool next_lower = j + 1 < body.size() && std::islower(static_cast<unsigned char>(body[j + 1]));
          if (std::islower(prev) || std::isdigit(prev) || (std::isupper(prev) && next_lower)) {
            out += '_';
          }
        }
        out += static_cast<char>(std::toupper(c));
      }
      return out;
    }
  }
  bool has_alpha = false;
  for (unsigned char c : s) {
    if (std::isupper(c)) has_alpha = true;
    else if (!std::isdigit(c) && c != '_') return {};
  }
  return has_alpha ? s : std::string{};
}

// Converts a game enum literal ("RaichuAlola", "Fall2018", "Xxl") to UPPER_SNAKE ("RAICHU_ALOLA",
// "FALL_2018", "XXL"). The game keeps only the C# names, so a few digit names can differ from the
// proto spelling ("Porygon2Normal" -> "PORYGON_2_NORMAL"). Unset literals and non-names give "".
inline std::string pgr_format_pokemon_enum_name(const char *raw) {
  if (!raw) return {};
  std::string s(raw);
  if (s.size() >= 5 && s.compare(s.size() - 5, 5, "Unset") == 0) return {};
  std::string out;
  for (size_t j = 0; j < s.size(); ++j) {
    const unsigned char c = static_cast<unsigned char>(s[j]);
    if (c == '_') { if (!out.empty() && out.back() != '_') out += '_'; continue; }
    if (!std::isalnum(c)) return {};
    if (!out.empty() && out.back() != '_') {
      const unsigned char prev = static_cast<unsigned char>(s[j - 1]);
      const bool next_lower = j + 1 < s.size() && std::islower(static_cast<unsigned char>(s[j + 1]));
      if ((std::isupper(c) && (std::islower(prev) || std::isdigit(prev) || (std::isupper(prev) && next_lower)))
          || (std::isdigit(c) && std::isalpha(prev))) {
        out += '_';
      }
    }
    out += static_cast<char>(std::toupper(c));
  }
  while (!out.empty() && out.back() == '_') out.pop_back();
  return out;
}

// A form name, or "" for Unset and the default "<SPECIES>_NORMAL" forms.
inline std::string pgr_pokemon_dump_form_name(const char *raw) {
  std::string s = pgr_format_pokemon_enum_name(raw);
  if (s == "NORMAL" || (s.size() > 7 && s.compare(s.size() - 7, 7, "_NORMAL") == 0)) return {};
  return s;
}

// MALE, FEMALE or GENDERLESS (the game's literal is "Less"), or "" for Unset.
inline std::string pgr_pokemon_dump_gender_name(const char *raw) {
  std::string s = pgr_format_pokemon_enum_name(raw);
  return s == "LESS" ? "GENDERLESS" : s;
}

// DYNAMAX for the game's BreadMode literal and GIGANTAMAX for BreadDoughMode; "" for None/Unset. Other
// literals keep their own name, so a new max mode stays visible instead of being guessed.
inline std::string pgr_pokemon_dump_max_name(const char *raw) {
  std::string s = pgr_format_pokemon_enum_name(raw);
  if (s == "NONE") return {};
  if (s == "BREAD_MODE") return "DYNAMAX";
  if (s == "BREAD_DOUGH_MODE") return "GIGANTAMAX";
  return s;
}

// The fields added to each row after "nickname". A field the game build lacks stays std::nullopt and its
// key is left out of the row, so Java can report it. Present text fields use "" for JSON null; a zero
// tradedAt is JSON null (never traded). Present lists are written even when empty; tag ids are text so
// the 64-bit values stay exact in JavaScript.
struct PgrPokemonDumpDetails {
  std::optional<uint64_t> id;
  std::optional<bool> shiny, lucky, purified;
  std::optional<std::string> form, costume, gender, size;
  std::optional<int64_t> caught_at, traded_at;
  std::optional<bool> favorite, deployed;
  std::optional<std::string> max, background;
  std::optional<std::vector<uint64_t>> tags;
  std::optional<std::vector<std::string>> origin_events;
  std::optional<bool> in_contest, strong;
  std::optional<int> candy_count, candy_xl_count;
};

inline std::string pgr_pokemon_dump_details_json(const PgrPokemonDumpDetails &d) {
  std::string out;
  auto key = [&](const char *k) { out += ",\""; out += k; out += "\":"; };
  auto flag = [&](const char *k, const std::optional<bool> &v) { if (v) { key(k); out += *v ? "true" : "false"; } };
  auto text = [&](const char *k, const std::optional<std::string> &v) {
    if (v) { key(k); out += v->empty() ? std::string("null") : pgr_pokemon_dump_json_string(*v); }
  };
  if (d.id) { key("id"); out += '"' + std::to_string(*d.id) + '"'; }
  flag("shiny", d.shiny);
  flag("lucky", d.lucky);
  flag("purified", d.purified);
  text("form", d.form);
  text("costume", d.costume);
  text("gender", d.gender);
  text("size", d.size);
  if (d.caught_at) { key("caughtAt"); out += std::to_string(*d.caught_at); }
  if (d.traded_at) { key("tradedAt"); out += *d.traded_at ? std::to_string(*d.traded_at) : std::string("null"); }
  flag("favorite", d.favorite);
  flag("deployed", d.deployed);
  text("max", d.max);
  text("background", d.background);
  if (d.tags) {
    key("tags"); out += '[';
    for (size_t i = 0; i < d.tags->size(); ++i) { if (i) out += ','; out += '"' + std::to_string((*d.tags)[i]) + '"'; }
    out += ']';
  }
  if (d.origin_events) {
    key("originEvents"); out += '[';
    for (size_t i = 0; i < d.origin_events->size(); ++i) { if (i) out += ','; out += pgr_pokemon_dump_json_string((*d.origin_events)[i]); }
    out += ']';
  }
  flag("inContest", d.in_contest);
  flag("strong", d.strong);
  if (d.candy_count) { key("candyCount"); out += std::to_string(*d.candy_count); }
  if (d.candy_xl_count) { key("candyXlCount"); out += std::to_string(*d.candy_xl_count); }
  return out;
}

// One entry of the player's tag list. color is "" (JSON null) when the game gives Unset.
struct PgrPokemonDumpTag {
  uint64_t id = 0;
  std::string name, color;
};

// The tag list as written to pokemon-tags.json: [{"id":"...","name":"...","color":"BLUE"}].
inline std::string pgr_pokemon_dump_tags_json(const std::vector<PgrPokemonDumpTag> &tags) {
  std::string out = "[";
  for (size_t i = 0; i < tags.size(); ++i) {
    if (i) out += ',';
    out += "{\"id\":\"" + std::to_string(tags[i].id) + "\",\"name\":" + pgr_pokemon_dump_json_string(tags[i].name)
        + ",\"color\":" + (tags[i].color.empty() ? std::string("null") : pgr_pokemon_dump_json_string(tags[i].color)) + "}";
  }
  return out + "]";
}

// Splits serialized JSON row strings into bounded "part"/"done" envelopes so large bags stay
// well below the transport queue byte budget without losing rows. done_extra (e.g. ,"tags":[...]) goes
// into the "done" envelope only; it gets an envelope of its own when it does not fit next to the last rows.
inline std::vector<std::string> pgr_build_pokemon_dump_chunks(
    uint64_t token, bool named, const std::vector<std::string> &rows, size_t max_bytes,
    const std::string &done_extra) {
  std::vector<std::vector<size_t>> groups;
  size_t cur_bytes = 0;
  constexpr size_t kEnvelopeMargin = 128;
  for (size_t i = 0; i < rows.size(); ++i) {
    const size_t add = rows[i].size() + 1;
    if (groups.empty() || (!groups.back().empty() && kEnvelopeMargin + cur_bytes + add > max_bytes)) {
      groups.emplace_back();
      cur_bytes = 0;
    }
    groups.back().push_back(i);
    cur_bytes += add;
  }
  if (groups.empty()) groups.emplace_back();
  else if (!done_extra.empty() && kEnvelopeMargin + cur_bytes + done_extra.size() > max_bytes) groups.emplace_back();
  std::vector<std::string> out;
  out.reserve(groups.size());
  const size_t count = groups.size();
  for (size_t idx = 0; idx < count; ++idx) {
    std::string chunk = "{\"token\":" + std::to_string(token)
        + ",\"phase\":\"" + (idx + 1 == count ? "done" : "part") + "\""
        + ",\"index\":" + std::to_string(idx)
        + ",\"count\":" + std::to_string(count)
        + ",\"named\":" + (named ? "true" : "false")
        + (idx + 1 == count ? done_extra : std::string())
        + ",\"pokemon\":[";
    for (size_t k = 0; k < groups[idx].size(); ++k) {
      if (k > 0) chunk += ',';
      chunk += rows[groups[idx][k]];
    }
    chunk += "]}";
    out.push_back(std::move(chunk));
  }
  return out;
}
#endif
struct PgrSharedMetadataOutput;
void pgr_pokemon_dump_tick(uint64_t,const PgrSharedMetadataOutput*);
