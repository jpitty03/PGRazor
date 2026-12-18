#pragma once
// Nearby Pokemon, pure rules shared by the native reader and its test: the command from transport string
// slot 28, position and expiry checks, and the bounded JSON snapshot the reader publishes as a "nearby"
// event. No il2cpp, no transport, no allocation beyond std::string.
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

namespace pgr_nearby {

constexpr uint64_t kIntervalMs = 1500;     // one snapshot per 1.5 s while the view is open
constexpr uint64_t kTimeBudgetMs = 40;     // per snapshot on the Unity thread; the rest is marked incomplete
constexpr size_t kMaxRows = 512;
constexpr size_t kMaxObjects = 5000;       // FindObjectsOfType array ceiling (as the Shiny Scanner)
constexpr size_t kMaxJsonBytes = 96 * 1024; // keeps the shared transport queue far from its byte budget
constexpr uint64_t kMaxSession = (1ULL << 53) - 1;

// "Y1|<session>|<on>". session is 1..2^53-1 (an exact Java long); on is 0 or 1.
struct Command { uint64_t session = 0; bool on = false; uint64_t request=0, encounter=0; int action=0; };

inline bool parse_uint(const char *&p, const char *end, uint64_t max, uint64_t &out) {
  if (p >= end || *p < '0' || *p > '9') return false;
  if (*p == '0' && p + 1 < end && p[1] >= '0' && p[1] <= '9') return false;  // no leading zeros
  uint64_t v = 0;
  while (p < end && *p >= '0' && *p <= '9') {
    const uint64_t d = uint64_t(*p - '0');
    if (d > max || v > (max - d) / 10) return false;  // d > max first: max - d must not wrap
    v = v * 10 + d; ++p;
  }
  out = v; return true;
}

inline bool parse_command(const char *s, size_t n, Command &out) {
  out = Command{};
  if(s&&n>=12&&n<=90&&std::memcmp(s,"Y2|",3)==0){
    const char *p=s+3,*end=s+n;uint64_t session=0,on=0,request=0,id=0,keep=0;
    auto separator=[&](){if(p>=end||*p!='|')return false;++p;return true;};
    if(!parse_uint(p,end,kMaxSession,session)||!session||!separator()||
       !parse_uint(p,end,1,on)||on!=1||!separator()||
       !parse_uint(p,end,kMaxSession,request)||!request||!separator()||
       !parse_uint(p,end,UINT64_MAX,id)||!id||!separator()||
       !parse_uint(p,end,2,keep)||p!=end)return false;
    out.session=session;out.on=true;out.request=request;out.encounter=id;out.action=int(keep);return true;
  }
  if (!s || n < 6 || n > 40 || std::memcmp(s, "Y1|", 3) != 0) return false;
  const char *p = s + 3, *end = s + n;
  uint64_t session = 0, on = 0;
  if (!parse_uint(p, end, kMaxSession, session) || session == 0 || p >= end || *p != '|') return false;
  ++p;
  if (!parse_uint(p, end, 1, on) || p != end) return false;
  out.session = session; out.on = on == 1; return true;
}

// Finite and inside the coordinate range. (0,0) is a real place, not a missing value.
inline bool valid_position(double lat, double lon) {
  return std::isfinite(lat) && std::isfinite(lon) && std::fabs(lat) <= 90.0 && std::fabs(lon) <= 180.0;
}

// When the spawn leaves the map, from the map proto: last modified + time till hidden. 0 = unknown.
inline int64_t expiry_ms(int64_t last_modified_ms, int32_t time_till_hidden_ms) {
  return last_modified_ms > 0 && time_till_hidden_ms > 0 && time_till_hidden_ms < 3600000
             ? last_modified_ms + time_till_hidden_ms : 0;
}

// A despawn time read from elsewhere (epoch ms) is believed only from a minute ago to an hour ahead.
inline bool plausible_expiry(int64_t expires_ms, int64_t wall_ms) {
  return wall_ms > 0 && expires_ms > wall_ms - 60000 && expires_ms < wall_ms + 3600000;
}

// One copied row. Every optional value has its own presence flag; zero is a valid IV/form/costume/gender.
struct Row {
  uint64_t id = 0;
  int32_t species = 0;
  bool has_form = false, has_costume = false, has_gender = false;
  int32_t form = 0, costume = 0, gender = 0;
  double lat = 0, lon = 0;
  int64_t expires_ms = 0;
  // From this account's own cached successful encounter response only.
  bool has_cp = false, has_iv = false, has_shiny = false;
  int32_t cp = 0, attack = 0, defense = 0, stamina = 0;
  bool shiny = false;
  float multiplier=0;
};

inline bool valid_iv(int32_t v) { return v >= 0 && v <= 15; }

// Encounter details are copied only as complete, valid groups.
inline void set_details(Row &r, int32_t cp, int32_t a, int32_t d, int32_t s, bool shiny) {
  r.has_cp = cp > 0 && cp <= 100000; r.cp = r.has_cp ? cp : 0;
  r.has_iv = valid_iv(a) && valid_iv(d) && valid_iv(s);
  r.attack = r.has_iv ? a : 0; r.defense = r.has_iv ? d : 0; r.stamina = r.has_iv ? s : 0;
  r.has_shiny = true; r.shiny = shiny;
}

inline bool row_ok(const Row &r) { return r.id != 0 && r.species >= 1 && r.species <= 2000 && valid_position(r.lat, r.lon); }

inline std::string quote(const std::string &s) {
  std::string out = "\"";
  for (unsigned char c : s) {
    if (c == '"' || c == '\\') { out += '\\'; out += char(c); }
    else if (c >= 32) out += char(c);
  }
  return out + '"';
}

inline std::string row_json(const Row &r) {
  char buf[96];
  // The encounter ID is an exact unsigned decimal string: JSON numbers above 2^53 lose precision.
  std::string s = "{\"id\":\"" + std::to_string(r.id) + "\",\"species\":" + std::to_string(r.species);
  std::snprintf(buf, sizeof(buf), ",\"lat\":%.7f,\"lon\":%.7f", r.lat, r.lon); s += buf;
  if (r.has_form) s += ",\"form\":" + std::to_string(r.form);
  if (r.has_costume) s += ",\"costume\":" + std::to_string(r.costume);
  if (r.has_gender) s += ",\"gender\":" + std::to_string(r.gender);
  if (r.expires_ms > 0) s += ",\"expires\":" + std::to_string(r.expires_ms);
  if (r.has_cp) s += ",\"cp\":" + std::to_string(r.cp);
  if (r.has_iv) s += ",\"iv\":[" + std::to_string(r.attack) + "," + std::to_string(r.defense) + "," + std::to_string(r.stamina) + "]";
  if (r.has_shiny) s += r.shiny ? ",\"shiny\":true" : ",\"shiny\":false";
  if(r.multiplier>0&&std::isfinite(r.multiplier)){
    char value[40];std::snprintf(value,sizeof(value),",\"multiplier\":%.8f",double(r.multiplier));s+=value;
  }
  return s + "}";
}

enum class Status { Ready, Empty, Unavailable };

// The "nearby" event body. Rows that would push it past max_bytes are left out and the snapshot is then
// marked incomplete (omitted rows have not necessarily left the map). Ready needs at least one row; with
// none written a complete snapshot is a valid empty one, an incomplete one is unavailable.
inline std::string snapshot_json(uint64_t session, uint64_t seq, Status status, bool complete, const std::string &message,
                                 const std::vector<Row> &rows, size_t max_bytes = kMaxJsonBytes) {
  std::string body;
  size_t written = 0;
  if (status == Status::Ready) {
    for (const Row &r : rows) {
      if (written >= kMaxRows) { complete = false; break; }
      if (!row_ok(r)) { complete = false; continue; }
      std::string one = row_json(r);
      if (body.size() + one.size() + 256 + message.size() > max_bytes) { complete = false; break; }
      if (written) body += ',';
      body += one; ++written;
    }
    if (!written) status = complete ? Status::Empty : Status::Unavailable;
  }
  if (status == Status::Unavailable) complete = false;
  const char *name = status == Status::Ready ? "ready" : status == Status::Empty ? "empty" : "unavailable";
  std::string out = "{\"session\":" + std::to_string(session) + ",\"seq\":" + std::to_string(seq) + ",\"status\":\"" + name +
                    "\",\"complete\":" + (complete ? "true" : "false");
  if (!message.empty()) out += ",\"message\":" + quote(message);
  if (status == Status::Ready) out += ",\"rows\":[" + body + "]";
  return out + "}";
}

}  // namespace pgr_nearby
