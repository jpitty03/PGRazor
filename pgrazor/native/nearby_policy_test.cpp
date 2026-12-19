// Nearby rules: the slot-28 command, positions, expiry, detail groups and the bounded snapshot JSON.
#include "nearby_policy.h"
#include <cstdio>
#include <string>

using namespace pgr_nearby;
static int checks = 0, failures = 0;
#define CHECK(x) do { ++checks; if (!(x)) { ++failures; std::printf("FAIL line %d: %s\n", __LINE__, #x); } } while (0)

static bool parse(const std::string &s, Command &c) { return parse_command(s.data(), s.size(), c); }
static bool has(const std::string &s, const char *part) { return s.find(part) != std::string::npos; }

int main() {
  Command c;
  CHECK(parse("Y1|7|1", c) && c.session == 7 && c.on);
  CHECK(parse("Y1|9007199254740991|0", c) && c.session == 9007199254740991ULL && !c.on);
  CHECK(parse("Y2|7|1|123|18446744073709551615|0",c) && c.session==7 && c.request==123 && c.encounter==UINT64_MAX && c.action==0);
  CHECK(parse("Y2|7|1|124|42|1",c) && c.action==1);
  CHECK(parse("Y2|7|1|125|42|2",c) && c.action==2);
  for(const char *bad:{"Y2|7|0|1|42|0","Y2|7|1|0|42|0","Y2|7|1|1|0|0","Y2|7|1|1|42|3",
                       "Y2|7|1|1|18446744073709551616|0","Y2|7|1|1|42|1x"})
    CHECK(!parse(bad,c));
  for (const char *bad : {"", "Y1|", "Y1|7", "Y1|7|", "Y1|7|2", "Y1|0|1", "Y1|07|1", "Y2|7|1", "Y1|7|1|", "Y1|-7|1", "Y1|9007199254740992|1",
                          "Y1|99999999999999999999|1", "Y1|7|1x", "Y1| 7|1"}) {
    Command rejected;
    CHECK(!parse(bad, rejected) && !rejected.on && rejected.session == 0);
  }
  CHECK(!parse_command(nullptr, 6, c));

  CHECK(valid_position(0, 0) && valid_position(90, 180) && valid_position(-90, -180));
  CHECK(!valid_position(90.0001, 0) && !valid_position(0, 180.0001) && !valid_position(NAN, 0) && !valid_position(0, INFINITY));
  const int64_t wall = 1800000000000LL;
  CHECK(plausible_expiry(wall + 600000, wall) && plausible_expiry(wall - 59000, wall) && !plausible_expiry(wall - 61000, wall));
  CHECK(!plausible_expiry(wall + 3600000, wall) && !plausible_expiry(wall / 1000 + 600, wall) && !plausible_expiry(wall, 0));  // seconds, not ms: rejected
  CHECK(expiry_ms(1000, 500) == 1500 && expiry_ms(0, 500) == 0 && expiry_ms(1000, 0) == 0 && expiry_ms(1000, 3600000) == 0 && expiry_ms(1000, -5) == 0);

  // Detail groups: a bad IV drops the whole triplet; zero IVs are real.
  Row r; r.id = 18446744073709551615ULL; r.species = 25; r.lat = 37.5; r.lon = -122.4;
  set_details(r, 512, 0, 0, 0, false);
  CHECK(r.has_cp && r.cp == 512 && r.has_iv && r.attack == 0 && r.has_shiny && !r.shiny);
  Row partial = r; set_details(partial, 0, 15, 16, 15, true);
  CHECK(!partial.has_cp && !partial.has_iv && partial.attack == 0 && partial.has_shiny && partial.shiny);

  // JSON: exact ID string, explicit presence, (0,0) allowed.
  const std::string one = row_json(r);
  CHECK(has(one, "\"id\":\"18446744073709551615\"") && has(one, "\"iv\":[0,0,0]") && has(one, "\"cp\":512") && has(one, "\"shiny\":false"));
  CHECK(!has(one, "form") && !has(one, "expires"));
  Row plain; plain.id = 5; plain.species = 1; plain.has_form = true; plain.form = 0; plain.expires_ms = 1800000000000LL;
  const std::string p = row_json(plain);
  CHECK(has(p, "\"form\":0") && has(p, "\"lat\":0.0000000,\"lon\":0.0000000") && has(p, "\"expires\":1800000000000") && !has(p, "cp") && !has(p, "iv") && !has(p, "shiny"));

  // Snapshot states.
  std::vector<Row> rows{r, plain};
  std::string s = snapshot_json(3, 1, Status::Ready, true, "", rows);
  CHECK(has(s, "\"session\":3,\"seq\":1,\"status\":\"ready\",\"complete\":true") && has(s, "\"rows\":[{") && !has(s, "message"));
  CHECK(snapshot_json(3, 2, Status::Ready, true, "", {}) == "{\"session\":3,\"seq\":2,\"status\":\"empty\",\"complete\":true}");
  CHECK(snapshot_json(3, 3, Status::Ready, false, "x", {}) == "{\"session\":3,\"seq\":3,\"status\":\"unavailable\",\"complete\":false,\"message\":\"x\"}");
  CHECK(snapshot_json(3, 4, Status::Unavailable, true, "Map \"gone\"", {}) == "{\"session\":3,\"seq\":4,\"status\":\"unavailable\",\"complete\":false,\"message\":\"Map \\\"gone\\\"\"}");
  // An invalid row is left out and marks the snapshot incomplete.
  Row bad = r; bad.lat = 91;
  s = snapshot_json(3, 5, Status::Ready, true, "", {bad, plain});
  CHECK(has(s, "\"status\":\"ready\",\"complete\":false") && !has(s, "18446744073709551615") && has(s, "\"id\":\"5\""));
  // Byte cap and row cap truncate and mark incomplete.
  std::vector<Row> many(600, plain);
  s = snapshot_json(3, 6, Status::Ready, true, "", many);
  size_t count = 0; for (size_t at = s.find("\"id\":"); at != std::string::npos; at = s.find("\"id\":", at + 1)) ++count;
  CHECK(has(s, "\"complete\":false") && count == kMaxRows && s.size() <= kMaxJsonBytes);
  s = snapshot_json(3, 7, Status::Ready, true, "", many, 2000);
  CHECK(has(s, "\"complete\":false") && s.size() <= 2000 && has(s, "\"rows\":[{"));

  std::printf("nearby_policy: %d checks, %d failures\n", checks, failures);
  return failures ? 1 : 0;
}
