#include "vgp_controller.h"
#include "pulse_perf.h"

#include "vgp_policy.h"
#include "vgp_actions.h"
#include "vgp_incense.h"
#include "vgp_candidates.h"
#include "vgp_results.h"
#include "vgp_discovery.h"
#include "bag_priority.h"
extern "C" int pgr_vd_ball_counts(void*,uint64_t,uint64_t,int32_t*) __attribute__((weak));
#include "vgp_maintenance.h"
#include "vgp_marker.h"
#include "items.h"
#include "runtime_transport.h"
#include "smart_catch.h"
extern bool pgr_map_walk_area(uint64_t,double,double,int,int,const int*) __attribute__((weak));
extern bool pgr_map_tap_queued() __attribute__((weak));
extern void pgr_map_walk_area_take_counts(int*,int*) __attribute__((weak));
#include "smart_catch_binding.h"

#include <atomic>
#include <cstring>
#include <mutex>
#include <string>
#include <cstdio>
#include <android/log.h>
#include <cmath>
#include <vector>

// Live map catch and encounter records (auto_raid.cpp); weak so harnesses without them still link.
extern "C" void pgr_catch_record(void *response, void *target, const char *kind) __attribute__((weak));
extern "C" void pgr_encounter_record_map(void *target, void *pokemon) __attribute__((weak));
#include <map>
#include <algorithm>
#include <time.h>
#include <unistd.h>

// Feature 33 implementation. The controller OWNS the orchestration and REUSES the already-installed sibling
// tables through the config. It installs no hook. The shared auto-transfer classifier/executor stays in JS;
// the controller only hands off OWNED record handles via Out120 and consumes transfer_feedback().

extern "C" int pgr_scan_order(void*) __attribute__((weak));
extern "C" void pgr_scan_result(void*,bool,int) __attribute__((weak));
namespace {

// ---- decoupled view of the feature-34 aux table (owned by the aux worker) --------------------------
// The aux header is published by the aux worker; the controller only receives the table pointer as a
// void* in its config and reinterpret-casts it to this fixed-ABI view (table32 / Spin32 / Transfer32 per
// the aux consolidation contract). Distinct names avoid any ODR/symbol collision with vgp_aux.h.
struct AuxSpinOut {
  uint32_t version, size;
  uint64_t rpc_handle;         // @8  OWNED rpc service root
  uint64_t reflection_handle;  // @16 OWNED closed reflection root (kept until the pending completes)
  void    *closed_method;      // @24 inflated SendRpc MethodInfo* (validated non-null by aux)
};
static_assert(sizeof(AuxSpinOut) == 32, "aux Spin32 ABI");
struct AuxTransferOut {
  uint32_t version, size;
  uint64_t caught_id;       // @8  full 64-bit caught id
  uint64_t pokemon_handle;  // @16 OWNED resolved PK root
  uint64_t gm_handle;       // @24 OWNED GameMaster/full-id helper root
};
static_assert(sizeof(AuxTransferOut) == 32, "aux Transfer32 ABI");
struct AuxApi {
  uint32_t version, size;
  int (*install)(const void *config);
  int (*spin)(void *item_bag, uint64_t owner, uint64_t lease_ms, AuxSpinOut *out);
  int (*transfer)(void *response, void *pokemon_bag, uint64_t owner, uint64_t lease_ms, AuxTransferOut *out);
};
static_assert(sizeof(AuxApi) == 32, "aux table32 ABI");

// ---- il2cpp primitive signatures ------------------------------------------------------------------
using New = uintptr_t (*)(void *, int);
using Get = void *(*)(uintptr_t);
using FreeH = void (*)(uintptr_t);
using Class = void *(*)(void *);
using Invoke = void *(*)(void *, void *, void **, void **);
using Unbox = void *(*)(void *);

PgrVgpControllerConfig cfg{};
std::mutex installMutex;
std::atomic<bool> installed{false};

// Sibling tables (validated at install).
const PgrVgpPolicyApi      *POL = nullptr;
// A request that times out latches VGP off (POL->block). A stalled game connection times every request
// out at once, so the latch lifts by itself this long after the timeout instead of needing a toggle.
constexpr uint64_t kTimeoutResumeMs = 60000;
uint64_t timeoutAt = 0;
const PgrVgpActionsApi      *ACT = nullptr;
const PgrVgpCandidateApi    *CND = nullptr;
const PgrVgpResultsApi      *RES = nullptr;
const PgrVgpDiscoveryApi    *DSC = nullptr;
const PgrVgpMaintenanceApi  *MNT = nullptr;
const PgrVgpMarkerApi       *MRK = nullptr;
const pgrazor_items_api_v1  *ITM = nullptr;
const AuxApi                *AUX = nullptr;

// ---- controller state -----------------------------------------------------------------------------
std::mutex gate;        // small pure mutex: generation bump + actions.stop; arm-actions pre-invoke window
std::mutex manualMutex; // brief guard for the manual-exclusion root (never held across a managed invoke)
std::atomic<uint64_t> ownerTid{0};
std::atomic<uint64_t> generationCounter{0};
std::atomic<bool> busy{false};
std::atomic<bool> stopped{false};
std::atomic<uint32_t> rootCount{0};

uint64_t manualTarget = 0;
uint64_t manualAt = 0;

struct Pending {
  bool active = false;
  uint32_t phase = 0;  // PGR_VGC_PH_ENCOUNTER / CATCH / SPIN (== PGR_VR phase)
  uint64_t target = 0, bag = 0, promise = 0, reflection = 0;
  uint64_t deadline = 0;
  uint32_t key_len = 0;
  char key[PGR_VC_KEY_CAPACITY]{};
  bool smart=false,berry_done=false;
  uint32_t attempts=0;
  uint64_t item_bag=0,next_throw=0;
  std::string smart_config;
  uint64_t poll_at=0;  // a smart lane's next result poll (100 ms apart; Ludicrous polls every tick)
};
// The catch lanes: encounter -> (smart wait/berry) -> catch. Every speed but Ludicrous uses the first one
// only; Ludicrous fills up to pgr_smart_catch_lanes() of them, each with its own Pokemon. `cur` is the lane
// being worked on: every per-catch step below reads and writes *cur.
constexpr uint32_t kCatchLanes = 8;
Pending catchLanes[kCatchLanes];
Pending *cur = &catchLanes[0];
uint32_t laneCursor = 0;  // the lane polled first on the next tick (round robin)
bool anyCatchActive() { for (const Pending &l : catchLanes) if (l.active) return true; return false; }
// The spin lane runs beside the catch lane: a stop is spun while a catch (or its auto-transfer) is still
// going. Each lane holds at most one request. The catch side keeps the policy's scan timer (catch speed,
// retry and refusal delays, exactly as before); the spin lane has its own timer, so a spin never moves the
// catch timer and a catch delay never holds back spinning.
Pending spinPend;
uint64_t spinNextAt = 0;   // the spin lane's delay after its last result/refusal (CLOCK_BOOTTIME ms)
uint64_t spinScanAt = 0;   // pacing of the extra spin-only scans between policy-timed scans
bool policyBlocked = false;  // mirrors POL->block()/clear_block()/reset(): spin-only scans honour a pause too
// A spin marks its stop seen for 5 minutes when it is issued. A failed or rejected spin (often the edge of
// the range while walking past) is tried again soon instead: 8 s, then 30 s; a third failure keeps the
// 5 minutes, so a stop that always fails is not hammered. Remembers the last few failing stops only.
struct SpinFail { std::string key; uint32_t count = 0; };
SpinFail spinFails[8];
uint32_t spinFailNext = 0;
uint64_t spinRetryMs(const Pending &p) {
  if (!p.key_len) return 0;
  const std::string key(p.key, p.key_len < PGR_VC_KEY_CAPACITY ? p.key_len : PGR_VC_KEY_CAPACITY);
  SpinFail *f = nullptr;
  for (auto &e : spinFails) if (e.count && e.key == key) { f = &e; break; }
  if (!f) { f = &spinFails[spinFailNext++ % 8]; f->key = key; f->count = 0; }
  const uint32_t n = ++f->count;
  return n == 1 ? 8000 : n == 2 ? 30000 : 0;
}
void spinRetry(uint64_t owner, const Pending &p) {
  const uint64_t ms = spinRetryMs(p);
  if (ms) POL->touch(owner, p.key, p.key_len, ms);
}
// Successful spins by stop key, with the cooldown target the server gave (kept 5 minutes, the seen window).
// The game can replace a stop's map object while the player walks; the replacement is not cooling down and
// stays blue on the map, while the seen mark keeps it from being spun again. Such a stop gets the same
// cooldown applied, so the map shows it spun.
struct SpinDone { std::string key; int64_t until = 0; uint64_t at = 0; };
std::vector<SpinDone> spinDone;
void spinDoneAdd(const Pending &p, int64_t until, uint64_t now) {
  if (!p.key_len || until <= 0) return;
  std::string key(p.key, p.key_len < PGR_VC_KEY_CAPACITY ? p.key_len : PGR_VC_KEY_CAPACITY);
  for (auto &d : spinDone) if (d.key == key) { d.until = until; d.at = now; return; }
  if (spinDone.size() >= 32) spinDone.erase(spinDone.begin());
  spinDone.push_back(SpinDone{std::move(key), until, now});
}
int64_t spinDoneUntil(const char *key, uint32_t len, uint64_t now) {
  for (size_t i = 0; i < spinDone.size();) {
    if (now - spinDone[i].at > 300000) { spinDone.erase(spinDone.begin() + i); continue; }
    if (spinDone[i].key.size() == len && !memcmp(spinDone[i].key.data(), key, len)) return spinDone[i].until;
    i++;
  }
  return 0;
}
void spinFailsClear() { for (auto &e : spinFails) { e.key.clear(); e.count = 0; } spinFailNext = 0; }
bool tickPaused = false;     // pauseError()/a timeout ran this tick: no further lane work or scan
int32_t smartEscapeStatus=-1;
// Stable FIFO discovery order, without retaining managed objects between scans.
std::map<std::string,uint64_t> smartArrival;
uint64_t smartArrivalSerial=0;
// Aggregate counters only: no encounter IDs or coordinates, at most one line/30s.
struct DiscoveryTrace {
  uint64_t next=0, scans=0, loaded=0, rejected=0, stale=0, recent=0, issued=0, species=0;
  uint64_t hiddenScans=0;
  uint64_t reasons[6]{};
} discoveryTrace;
void discoveryEvent(uint64_t now) {
  auto &d=discoveryTrace;
  if(now<d.next)return;
  const auto *t=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
  char detail[512];int n=snprintf(detail,sizeof(detail),
    "scans=%llu hiddenScans=%llu enumerated=%llu rejected=%llu stale=%llu recent=%llu issued=%llu notListed=%llu invalid=%llu manual=%llu hidden=%llu range=%llu",
    (unsigned long long)d.scans,(unsigned long long)d.hiddenScans,(unsigned long long)d.loaded,
    (unsigned long long)d.rejected,(unsigned long long)d.stale,(unsigned long long)d.recent,(unsigned long long)d.issued,(unsigned long long)d.species,
    (unsigned long long)d.reasons[1],(unsigned long long)d.reasons[2],(unsigned long long)d.reasons[3],(unsigned long long)d.reasons[4]);
  const char name[]="vgp-discovery";
  PgrRuntimeTransportString text[]={{name,sizeof(name)-1},{detail,uint32_t(n)}};
  if(t)t->emit(19,nullptr,0,text,2);
  d={};d.next=now+30000;
}
// ---- spin trace -----------------------------------------------------------------------------------
// Diagnostics for stops walked past without a spin: counters at most every 30 s ("vgp-spin"), and one
// "vgp-spin-missed" line for a stop the game had in range that was left without the game ever showing it
// cooling down. Distances and counts only: no coordinates or ids.
double metersBetween(double lat1, double lon1, double lat2, double lon2);
bool usableLocation(double lat, double lon);
struct SpinTrace {
  uint64_t next = 0, scans = 0, searches = 0, kept = 0, inspected = 0, far = 0, dead = 0, seen = 0, issued = 0, held = 0, recooled = 0;
  // Why a spun stop can stay blue: the cooldown on the spun object (ok / not applied, last code), the
  // response's cooldown saved for a replacement (ok / not, last code), and at a recently tried stop: no
  // saved cooldown for its key, or applying it failed (last code).
  uint64_t origOk = 0, origNot = 0, saved = 0, saveNot = 0, noSaved = 0, recoolNot = 0;
  int origRc = 0, saveRc = 0, recoolRc = 0;
  uint64_t why[6]{};
  double issuedMax = 0;
} spinTrace;
void traceEmit(const char *name, uint32_t nameLen, const char *detail, int n) {
  const auto *t=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
  if (!t || n <= 0) return;
  PgrRuntimeTransportString text[]={{name,nameLen},{detail,uint32_t(n)}};
  t->emit(19,nullptr,0,text,2);
}
void spinTraceEvent(uint64_t now) {
  auto &d = spinTrace;
  if (now < d.next) return;
  if (d.scans) {
    char detail[768];
    int n = snprintf(detail, sizeof(detail),
      "scans=%llu searches=%llu kept=%llu inspected=%llu far=%llu dead=%llu inactive=%llu notInRange=%llu closed=%llu cooling=%llu other=%llu seen=%llu issued=%llu issuedMaxM=%.0f heldByCleanup=%llu recooled=%llu"
      " cooled=%llu notCooled=%llu/%d saved=%llu notSaved=%llu/%d noSaved=%llu recoolFailed=%llu/%d",
      (unsigned long long)d.scans, (unsigned long long)d.searches, (unsigned long long)d.kept, (unsigned long long)d.inspected,
      (unsigned long long)d.far, (unsigned long long)d.dead, (unsigned long long)d.why[1], (unsigned long long)d.why[2],
      (unsigned long long)d.why[3], (unsigned long long)d.why[4], (unsigned long long)d.why[5], (unsigned long long)d.seen,
      (unsigned long long)d.issued, d.issuedMax, (unsigned long long)d.held, (unsigned long long)d.recooled,
      (unsigned long long)d.origOk, (unsigned long long)d.origNot, d.origRc, (unsigned long long)d.saved,
      (unsigned long long)d.saveNot, d.saveRc, (unsigned long long)d.noSaved, (unsigned long long)d.recoolNot, d.recoolRc);
    const char name[] = "vgp-spin";
    traceEmit(name, sizeof(name) - 1, detail, n < (int)sizeof(detail) ? n : (int)sizeof(detail) - 1);
  }
  d = SpinTrace{}; d.next = now + 30000;
}

std::string smartConfig(){
  const auto *t=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
  char text[4096];uint32_t size=0;
  if(!t||t->get_string(7,text,sizeof(text),&size)!=0||size>=sizeof(text))return {};
  return std::string(text,size);
}
bool areaBurst(){
  pgr_bag_priority::Config config;
  return pgr_bag_priority::config(config)&&config.area_m>0;
}
int smartSpeed(const std::string &s){
  PgrSmartSettings options{};pgr_smart_parse_settings(s.data(),s.size(),&options);
  return options.enabled?(areaBurst()?5:options.speed):0;
}
bool smartEnabled(const std::string &s){PgrSmartSettings options{};pgr_smart_parse_settings(s.data(),s.size(),&options);return options.enabled!=0;}
void smartEvent(int ball,int berry,unsigned attempt,int grade=-1){
  const auto *t=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
  char detail[128];int n=grade<0?snprintf(detail,sizeof(detail),"ball=%d berry=%d attempt=%u",ball,berry,attempt):snprintf(detail,sizeof(detail),"ball=%d berry=%d grade=%d attempt=%u",ball,berry,grade,attempt);
  const char name[]="smart-catch-request";
  PgrRuntimeTransportString text[]={{name,sizeof(name)-1},{detail,uint32_t(n)}};
  if(t)t->emit(19,nullptr,0,text,2);
}

struct Transfer {
  bool active = false;
  bool handed = false;       // phase 5: with the shared JS executor
  uint64_t response = 0, bag = 0;  // internal roots (dropped after handoff)
  uint64_t epoch = 0;
  uint64_t token = 0;
  uint64_t deadline = 0;     // inventory-wait (now+10000) then handoff (now+20000)
  uint32_t feedback = PGR_VGC_FB_PENDING;
  bool feedback_set = false;
} xfer;

uint64_t tokenCounter = 0;
uint64_t markerAt = 0;
std::atomic<uint32_t> lastStatus{PGR_VGC_ST_OFF}, publishedPhase{PGR_VGC_PH_NONE};
std::atomic<int32_t> lastError{0};
uint64_t tickStarted = 0; // owner-only, fixed for each outer tick
uint64_t eventSerial = 0;

// ---- primitives -----------------------------------------------------------------------------------
uint64_t nowMs() {
  timespec t{};
  if (clock_gettime(CLOCK_BOOTTIME, &t) || t.tv_sec < 0) return 0;
  return uint64_t(t.tv_sec) * 1000 + t.tv_nsec / 1000000;
}
uint64_t rootNew(void *obj) {
  if (!obj) return 0;
  uint64_t h = reinterpret_cast<New>(cfg.gc_new)(obj, 0);
  if (h) rootCount.fetch_add(1);
  return h;
}
void rootFree(uint64_t &slot) {
  if (slot) {
    reinterpret_cast<FreeH>(cfg.gc_free)(slot);
    slot = 0;
    rootCount.fetch_sub(1);
  }
}
void *rootGet(uint64_t h) { return h ? reinterpret_cast<Get>(cfg.gc_get)(h) : nullptr; }
// Raw gc handle for the handoff exports -- NOT counted in rootCount (ownership leaves the controller).
uint64_t exportNew(void *obj) { return obj ? reinterpret_cast<New>(cfg.gc_new)(obj, 0) : 0; }
void exportFree(uint64_t h) { if (h) reinterpret_cast<FreeH>(cfg.gc_free)(h); }

bool exactClass(void *obj, void *klass) {
  return obj && reinterpret_cast<Class>(cfg.object_class)(obj) == klass;
}
// Static alive(obj) -> boxed Boolean; exact bool class, read first byte.
bool alive(void *obj) {
  if (!obj) return false;
  void *args[] = {obj}, *exc = nullptr;
  void *boxed = reinterpret_cast<Invoke>(cfg.runtime_invoke)(cfg.m_alive, nullptr, args, &exc);
  if (exc || !exactClass(boxed, cfg.class_bool)) return false;
  void *v = reinterpret_cast<Unbox>(cfg.object_unbox)(boxed);
  return v && *static_cast<uint8_t *>(v) == 1;
}
uint64_t clampLease(uint64_t ms) { return ms > PGR_VGC_MAX_LEASE_MS ? PGR_VGC_MAX_LEASE_MS : ms; }
uint64_t remaining(uint64_t ms) {
  const uint64_t now = nowMs(), bounded = clampLease(ms);
  return now && now >= tickStarted && now - tickStarted < bounded ? bounded - (now - tickStarted) : 0;
}
bool manualMatches(uint64_t target) {
  std::lock_guard<std::mutex> g(manualMutex);
  return manualTarget && rootGet(manualTarget) == rootGet(target);
}


// ---- out helpers ----------------------------------------------------------------------------------
void initOut(PgrVgpControllerOut *o) {
  memset(o, 0, sizeof(*o));
  o->version = PGR_VGC_OUT_VERSION;
  o->size = sizeof(*o);
}
uint32_t currentPhase() {
  if (xfer.active) return xfer.handed ? PGR_VGC_PH_HANDED_OFF : PGR_VGC_PH_INVENTORY_WAIT;
  for (const Pending &l : catchLanes) if (l.active) return l.phase;
  if (spinPend.active) return PGR_VGC_PH_SPIN;
  return PGR_VGC_PH_NONE;
}
void finalize(PgrVgpControllerOut *o) {
  if (o->flags) o->event_serial = ++eventSerial;
  o->phase = currentPhase();
  publishedPhase.store(o->phase);
  lastStatus = o->status;
  lastError = o->error;
}

// ---- root lifecycle -------------------------------------------------------------------------------
void dropLane(Pending &p, PgrVgpControllerOut *o) {
  if (!p.active) return;
  rootFree(p.promise);
  rootFree(p.target);
  rootFree(p.bag);
  rootFree(p.reflection);
  rootFree(p.item_bag);
  p = Pending{};
  // vgpDrop() hides the marker; with the other lane still busy the next marker pass moves it there instead.
  if (o && !anyCatchActive() && !spinPend.active) o->flags |= PGR_VGC_EV_MARKER_HIDE;
}
void dropPending(PgrVgpControllerOut *o) { dropLane((*cur), o); }
void dropAllCatch(PgrVgpControllerOut *o) { for (Pending &l : catchLanes) dropLane(l, o); cur = &catchLanes[0]; }
uint32_t activeCatchLanes() { uint32_t n = 0; for (const Pending &l : catchLanes) n += l.active ? 1 : 0; return n; }
// A free lane for a new catch, within the first `lanes` (the speed's lane count); nullptr when all are busy.
Pending *freeCatchLane(uint32_t lanes) {
  for (uint32_t i = 0; i < lanes && i < kCatchLanes; i++) if (!catchLanes[i].active) return &catchLanes[i];
  return nullptr;
}
void dropSpin(PgrVgpControllerOut *o) { dropLane(spinPend, o); }
void clearTransfer(PgrVgpControllerOut *o, bool cancel) {
  if (!xfer.active) return;
  rootFree(xfer.response);
  rootFree(xfer.bag);
  if (cancel && xfer.handed && o) {
    o->flags |= PGR_VGC_EV_TRANSFER_CANCEL;
    o->transfer_token = xfer.token;
  }
  xfer = Transfer{};
}
// ---- stop sweep cache ------------------------------------------------------------------------------
// Looking for a stop to spin used to cost a full scene search plus three managed calls per loaded stop
// (several hundred in a city) on every scan. Stops do not move and the loaded set only changes as the
// player travels, so with a locator from the host the controller keeps the last search's array for a
// while, reads each stop's position when it takes that array, and until the next search only inspects the
// stops within reach. Every search reads the positions again, so nothing learned about an object outlives
// its array. Without a locator (host fixtures) every scan searches and inspects everything, as before.
//
// The skip trusts the tick's lat/lon to be where the game has the player (the catch range check already
// does). It is not applied when that location is missing or not near any loaded stop, and it checks
// itself: every scan still inspects a rotating slice of the "far" stops, so the whole array is covered
// every few scans. If the game says one of them is spinnable, the location is not the player's, and
// nothing is skipped by distance again until VGP is turned off and on.
typedef int (*SpinLocator)(void *stop, double *lat, double *lon);  // 1 = position read, 0 = not readable
std::atomic<SpinLocator> spinLocator{nullptr};
std::atomic<bool> spinForget{false};  // the host saw the map scene change: drop the kept array (owner thread does it)
constexpr double kSpinReachM = 150.0;        // well past any spin radius; the game's own range check decides
constexpr double kSweepMoveM = 60.0;         // travelled since the search: search again
constexpr double kSweepSaneM = 1000.0;       // no loaded stop this close: the location is not the player's
constexpr uint64_t kSweepKeepMs = 15000, kSweepSettlingMs = 3000;
constexpr uint32_t kSweepVerifyPerScan = 48;  // far stops inspected anyway on each scan
bool spinDistrust = false;                    // the game had a stop in range that our distance called far
uint32_t spinVerifyCursor = 0;
struct SpinSweep {
  uint64_t arr = 0;       // OWNED root: the stop array of the last search
  uint64_t at = 0;        // when that search ran
  double lat = 0, lon = 0;  // where the player was
  bool settling = false;  // the loaded set just changed (travel, first search): search again soon
  bool located = false;   // every element's position has been tried
  uint32_t count = 0, lastCount = 0;
  std::vector<double> plat, plon;
  std::vector<uint8_t> known;
} spinSweep;
// Metres between two points; NaN when either is not a finite coordinate (so no comparison passes).
double metersBetween(double lat1, double lon1, double lat2, double lon2) {
  if (!std::isfinite(lat1) || !std::isfinite(lon1) || !std::isfinite(lat2) || !std::isfinite(lon2)) return std::nan("");
  const double rad = 0.017453292519943295, dlat = (lat2 - lat1) * rad, dlon = (lon2 - lon1) * rad;
  const double a = std::sin(dlat / 2) * std::sin(dlat / 2) +
                   std::cos(lat1 * rad) * std::cos(lat2 * rad) * std::sin(dlon / 2) * std::sin(dlon / 2);
  return 12742000.0 * std::asin(std::sqrt(a < 1.0 ? a : 1.0));
}
bool usableLocation(double lat, double lon) {
  return std::isfinite(lat) && std::isfinite(lon) && std::fabs(lat) <= 90.0 && std::fabs(lon) <= 180.0 && (lat != 0.0 || lon != 0.0);
}
void spinSweepDrop() {
  const uint32_t last = spinSweep.arr ? spinSweep.count : spinSweep.lastCount;
  rootFree(spinSweep.arr);
  spinSweep = SpinSweep{};
  spinSweep.lastCount = last;
}
bool spinSweepFresh(uint64_t now, double lat, double lon) {
  const SpinSweep &s = spinSweep;
  if (!s.arr || !rootGet(s.arr) || now < s.at) return false;
  if (now - s.at >= (s.settling ? kSweepSettlingMs : kSweepKeepMs)) return false;
  return metersBetween(lat, lon, s.lat, s.lon) < kSweepMoveM;  // false for an unusable location
}
// Takes a new search result: the controller keeps its own root on it and starts with no positions.
void spinSweepAdopt(void *array, uint32_t count, uint64_t now, double lat, double lon, bool travelled, uint32_t before) {
  rootFree(spinSweep.arr);
  SpinSweep next;
  next.arr = rootNew(array);
  if (!next.arr) { spinSweep = SpinSweep{}; return; }
  next.at = now; next.lat = lat; next.lon = lon;
  next.settling = travelled || before != count;
  next.count = count; next.lastCount = count;
  next.plat.assign(count, 0); next.plon.assign(count, 0); next.known.assign(count, 0);
  spinSweep = std::move(next);
}
// True when some located stop is within kSweepSaneM of the player: the location matches the loaded map.
bool spinSweepPlausible(double lat, double lon) {
  if (!usableLocation(lat, lon)) return false;
  for (uint32_t i = 0; i < spinSweep.count; i++)
    if (spinSweep.known[i] && metersBetween(lat, lon, spinSweep.plat[i], spinSweep.plon[i]) <= kSweepSaneM) return true;
  return false;
}

void freeAllRoots(PgrVgpControllerOut *o) {
  smartArrival.clear();
  spinSweepDrop();
  dropAllCatch(o);
  dropSpin(o);
  spinNextAt = spinScanAt = 0;
  spinFailsClear();
  spinDone.clear();
  policyBlocked = false;  // every freeAllRoots() is paired with POL->reset()
  clearTransfer(o, true);
  {
    std::lock_guard<std::mutex> g(manualMutex);
    rootFree(manualTarget);
  }
}
void setStatus(PgrVgpControllerOut *o, uint32_t s) { o->status = s; }
void blockPolicy(uint64_t owner) { POL->block(owner); policyBlocked = true; }
void clearPolicyBlock(uint64_t owner) { POL->clear_block(owner); policyBlocked = false; }
int pauseError(PgrVgpControllerOut *o, int32_t code) {
  blockPolicy(ownerTid.load());
  spinSweepDrop();
  dropAllCatch(o);
  dropSpin(o);
  clearTransfer(o, true);
  setStatus(o, PGR_VGC_ST_ERROR);
  o->error = code;
  tickPaused = true;
  return PGR_VGC_OK;
}
// vgpRetry: suppress a non-spin pending target for the retry window (the seen policy).
void retrySeen(uint64_t owner, uint64_t ms) {
  if (cur->phase != PGR_VGC_PH_SPIN && cur->key_len)
    POL->touch(owner, cur->key, cur->key_len, ms);
}

// ---- actions gate ---------------------------------------------------------------------------------
// Arm the actions sibling under the gate iff not stopped and the tick's generation is still live, then
// unlock BEFORE the managed action so no lock is ever held across a managed invoke.
bool armActions(const PgrVgpControllerTick *in, uint64_t lease) {
  std::lock_guard<std::mutex> g(gate);
  const uint64_t fresh = remaining(lease);
  if (!fresh || stopped.load() || !(in->flags & PGR_VGC_TF_MANUAL_READY) || in->generation != generationCounter.load()) return false;
  return ACT->update(in->mask, fresh, in->epoch, in->owner) == PGR_VA_OK;
}
// Translate an action return into orchestration. 1 issued -> store promise. 0 not-issued -> quarantine +
// arm + WAIT_READY. negative -> block + ERROR (no retry: an issued-but-uncertain action must not re-fire).
enum IssueResult { ISSUE_OK, ISSUE_REFUSED, ISSUE_ERROR };
IssueResult classifyIssue(int rc) {
  if (rc == PGR_VA_ISSUED) return ISSUE_OK;
  if (rc == PGR_VA_OK) return ISSUE_REFUSED;  // 0: proven NOT issued
  return ISSUE_ERROR;
}
void onRefused(PgrVgpControllerOut *o, uint64_t owner, uint64_t now, Pending &p = (*cur)) {
  if (p.key_len) POL->touch(owner, p.key, p.key_len, 5000);  // 5 s admission quarantine
  dropLane(p, o);
  if (&p == &spinPend) spinNextAt = now + 2500;
  else POL->arm(owner, 2500);
  setStatus(o, PGR_VGC_ST_WAIT_READY);
}

// ---- marker ---------------------------------------------------------------------------------------
void tickMarker(const PgrVgpControllerTick *in, PgrVgpControllerOut *o, uint64_t now) {
  Pending *busyLane = &spinPend;
  for (Pending &l : catchLanes) if (l.active) { busyLane = &l; break; }
  Pending &shown = *busyLane;
  if (!shown.active || now - markerAt < 100) return;
  markerAt = now;
  if (remaining(in->lease_ms) == 0 || stopped.load()) {
    o->flags |= PGR_VGC_EV_MARKER_HIDE;
    return;
  }
  PgrVgpMarkerResult r{};
  int rc = MRK->project(rootGet(shown.target), remaining(in->lease_ms), in->owner, &r);
  if (rc < 0) {  // a marker error never blocks the tick
    o->flags |= PGR_VGC_EV_MARKER_HIDE;
    return;
  }
  o->flags |= PGR_VGC_EV_MARKER_UPDATE;
  if (&shown == &spinPend) o->flags |= PGR_VGC_EV_MARKER_SPIN;  // the phase may still name the transfer
  o->marker_x = r.x;
  o->marker_y = r.y;
  o->marker_visible = (rc == 1) ? r.visible : 0;
}

// ---- transfer ------------------------------------------------------------------------------------
// Returns true if the transfer machine consumed this tick (skip the scan / pending logic).
bool tickTransfer(const PgrVgpControllerTick *in, PgrVgpControllerOut *o, uint64_t now) {
  if (!xfer.active) return false;
  const bool transferEnabled = in->flags & PGR_VGC_TF_TRANSFER_ENABLED;
  // Clear conditions (apply to any transfer record; a handed-off record also cancels the JS record).
  if (stopped.load() || !transferEnabled || xfer.epoch != in->epoch || in->allowed_ms == 0 ||
      in->lease_ms == 0) {
    clearTransfer(o, true);
    return false;
  }
  if (xfer.handed) {
    // A confirmed terminal result wins over a deadline reached on this same tick.
    if (xfer.feedback_set && xfer.feedback >= PGR_VGC_FB_SUCCESS) {
      setStatus(o, xfer.feedback == PGR_VGC_FB_SUCCESS ? PGR_VGC_ST_TRANSFERRED
                   : xfer.feedback == PGR_VGC_FB_KEPT ? PGR_VGC_ST_KEPT : PGR_VGC_ST_TRANSFER_ERROR);
      clearTransfer(o, true);
      return true;
    }
    if (now >= xfer.deadline) {
      setStatus(o, PGR_VGC_ST_TRANSFER_ERROR);
      clearTransfer(o, true);
      return true;
    }
    if (xfer.feedback_set) {
      if (xfer.feedback == PGR_VGC_FB_PENDING) {
        xfer.feedback_set = false;
        setStatus(o, PGR_VGC_ST_CHECK_TRANSFER);
        return true;
      }
      if (xfer.feedback == PGR_VGC_FB_REQUESTED) {
        setStatus(o, PGR_VGC_ST_TRANSFERRING);
        xfer.feedback_set = false;  // consumed; wait for a terminal state
        return true;
      }
    }
    setStatus(o, xfer.feedback == PGR_VGC_FB_REQUESTED ? PGR_VGC_ST_TRANSFERRING : PGR_VGC_ST_CHECK_TRANSFER);
    return true;
  }
  if (now >= xfer.deadline) {  // 10 s inventory-update wait elapsed
    setStatus(o, PGR_VGC_ST_TRANSFER_INV_TIMEOUT);
    clearTransfer(o, false);
    return true;
  }
  uint64_t lease = remaining(in->allowed_ms < in->lease_ms ? in->allowed_ms : in->lease_ms);
  if (!lease) { clearTransfer(o, true); return true; }
  if (in->generation != generationCounter.load()) { setStatus(o, PGR_VGC_ST_CHECK_TRANSFER); return true; }
  AuxTransferOut t{};
  int rc = AUX->transfer(rootGet(xfer.response), rootGet(xfer.bag), in->owner, lease, &t);
  if (rc == 0) {  // inventory not ready yet
    setStatus(o, PGR_VGC_ST_CHECK_TRANSFER);
    return true;
  }
  if (rc == 2) {  // missing caught id or identity mismatch
    setStatus(o, PGR_VGC_ST_KEPT);
    clearTransfer(o, false);
    return true;
  }
  if (rc < 0) {
    pauseError(o, rc);
    clearTransfer(o, false);
    return true;
  }
  if (!remaining(in->allowed_ms) || !remaining(in->lease_ms) || stopped.load() || in->generation != generationCounter.load()) {
    exportFree(t.pokemon_handle); exportFree(t.gm_handle);
    // A mask restriction only defers this caught-record handoff until a fresh tick. A revoked
    // transfer setting changes epoch; the next tick applies that cancellation before any handoff.
    if (!remaining(in->allowed_ms) || !remaining(in->lease_ms) || stopped.load()) clearTransfer(o, true);
    setStatus(o, PGR_VGC_ST_CHECK_TRANSFER);
    return true;
  }
  // rc == 1: resolved. Export four OWNED handles (response + bag reconstructed independently, PK + GM
  // from aux). ALL FOUR or none -- a partial root failure frees every handle and pauses.
  uint64_t resp = exportNew(rootGet(xfer.response));
  uint64_t bag = exportNew(rootGet(xfer.bag));
  if (!resp || !bag || !t.pokemon_handle || !t.gm_handle) {
    exportFree(resp);
    exportFree(bag);
    exportFree(t.pokemon_handle);
    exportFree(t.gm_handle);
    pauseError(o, -20);  // GC export allocation failure
    clearTransfer(o, false);
    return true;
  }
  o->flags |= PGR_VGC_EV_TRANSFER_READY;
  o->transfer_token = xfer.token;
  o->caught_id = t.caught_id;
  o->response_handle = resp;
  o->bag_handle = bag;
  o->pokemon_handle = t.pokemon_handle;
  o->gm_handle = t.gm_handle;
  // Drop the internal roots; phase 5 keeps only token / epoch / a fresh 20 s deadline.
  rootFree(xfer.response);
  rootFree(xfer.bag);
  xfer.handed = true;
  xfer.feedback_set = false;
  xfer.deadline = now + 20000;
  setStatus(o, PGR_VGC_ST_CHECK_TRANSFER);
  return true;
}

// ---- pending result ------------------------------------------------------------------------------
bool smartMayAct(const PgrVgpControllerTick *in,bool stale){
  if(stale||in->generation!=generationCounter.load()||stopped.load()||!(in->mask&1)||!remaining(in->lease_ms)||
     !(in->flags&PGR_VGC_TF_MANUAL_READY)||
     smartConfig()!=cur->smart_config||!alive(rootGet(cur->target)))return false;
  std::lock_guard<std::mutex> lock(manualMutex);
  return !manualTarget;
}
void smartWait(uint64_t now){
  rootFree(cur->promise);rootFree(cur->reflection);
  cur->phase=PGR_VGC_PH_SMART_WAIT;cur->berry_done=false;
  const int speed=smartSpeed(cur->smart_config);
  cur->next_throw=now+pgr_smart_throw_base_ms(speed)+(now%pgr_smart_throw_jitter_ms(speed));cur->deadline=now+20000;
}
// Only the Unity thread updates these. Keep consumption across route and POI transitions.
static int budgetId=0,budgetCaught=0,budgetThrows=0;
void tickSmartWait(const PgrVgpControllerTick *in,PgrVgpControllerOut *o,uint64_t now,bool stale){
  if(!smartMayAct(in,stale)){retrySeen(in->owner,30000);dropPending(o);setStatus(o,PGR_VGC_ST_WAIT_READY);return;}
  if(now<cur->next_throw){setStatus(o,PGR_VGC_ST_SMART_WAIT);return;}
  // Outside Area Catch, one ball (or berry) out at a time. A catch sent while another is still unanswered
  // flees far more often (2026-12-14: about half fled), while back-to-back throws 0.2-1 s apart don't.
  int inFlight=0;
  for(const Pending &l:catchLanes)if(&l!=cur&&l.active){
    if(l.phase==PGR_VGC_PH_SMART_BERRY){setStatus(o,PGR_VGC_ST_SMART_WAIT);return;}
    if(l.phase==PGR_VGC_PH_CATCH)++inFlight;
  }
  if(inFlight&&!areaBurst()){setStatus(o,PGR_VGC_ST_SMART_WAIT);return;}
  PgrSmartSettings budget{};
  pgr_smart_parse_settings(cur->smart_config.data(),cur->smart_config.size(),&budget);
  if(budget.budget_id){
    if(budget.budget_id!=budgetId){budgetId=budget.budget_id;budgetCaught=budgetThrows=0;}
    if((budget.catch_limit&&budgetCaught>=budget.catch_limit)||(budget.throw_limit&&budgetThrows>=budget.throw_limit)){
      retrySeen(in->owner,30000);dropPending(o);setStatus(o,PGR_VGC_ST_WATCHING);return;
    }
  }
  if(inFlight&&budget.catch_limit&&budgetCaught+inFlight>=budget.catch_limit){
    setStatus(o,PGR_VGC_ST_SMART_WAIT);return;
  }
  PgrSmartDecision decision{};
  int planned=pgr_smart_plan(rootGet(cur->target),rootGet(cur->item_bag),in->owner,&decision);
  if(planned<0){pauseError(o,planned);return;}
  if(planned==PGR_SMART_NO_BALLS){retrySeen(in->owner,30000);dropPending(o);setStatus(o,PGR_VGC_ST_SMART_OUT_BALLS);return;}
  // Not on the catch-only list, or not shiny while only shinies are caught: leave it on the map and
  // don't encounter it again this hour.
  if(planned==PGR_SMART_SKIP_SPECIES){retrySeen(in->owner,3600000);dropPending(o);setStatus(o,PGR_VGC_ST_WATCHING);return;}
  if(!decision.enabled||!smartMayAct(in,stale)||!armActions(in,in->lease_ms)){onRefused(o,in->owner,now);return;}
  if(inFlight){
    // Count outstanding throws conservatively until the inventory catches up.
    int32_t stock[3]{};
    if((!cur->berry_done&&decision.berry)||decision.ball<1||decision.ball>3||!pgr_vd_ball_counts||
       !pgr_vd_ball_counts(rootGet(cur->item_bag),in->owner,remaining(in->lease_ms),stock)||
       stock[decision.ball-1]<=budget.reserve[decision.ball]+inFlight){
      setStatus(o,PGR_VGC_ST_SMART_WAIT);return;
    }
  }
  // A spawn kind without a spawn point id cannot take an encounter berry; it is thrown at without one.
  if(!cur->berry_done&&decision.berry){
    const PgrVgpIncense *kind=pgr_vgp_kind_where([&](void *k){return exactClass(rootGet(cur->target),k);});
    if(kind&&!kind->m_spawn)cur->berry_done=true;
  }
  if(!cur->berry_done&&decision.berry){
    uint64_t promise=0,reflection=0;
    pgr_smart_set_admission_guard([](void *ctx){return smartMayAct(static_cast<const PgrVgpControllerTick*>(ctx),false);},const_cast<PgrVgpControllerTick*>(in));
    int rc=pgr_smart_berry(rootGet(cur->target),rootGet(cur->item_bag),decision.berry,in->owner,remaining(in->lease_ms),&promise,&reflection);
    pgr_smart_set_admission_guard(nullptr,nullptr);
    if(rc<0){pauseError(o,rc);return;}
    if(rc!=PGR_SMART_ISSUED){onRefused(o,in->owner,now);return;}
    cur->promise=promise;cur->reflection=reflection;rootCount.fetch_add((promise?1:0)+(reflection?1:0));
    smartEvent(0,decision.berry,cur->attempts+1);
    cur->phase=PGR_VGC_PH_SMART_BERRY;cur->deadline=nowMs()+20000;setStatus(o,PGR_VGC_ST_SMART_BERRY);return;
  }
  const auto *selected=static_cast<const PgrVgpSmartActionsApi*>(pgrazor_vgp_actions_api(2));
  if(!selected){pauseError(o,-40);return;}
  PgrVgpActionsTarget req{PGR_VA_TARGET_VERSION,sizeof(req),in->epoch,in->owner,rootGet(cur->target)};
  uintptr_t promise=0;
  int rc=selected->capture_selected(&req,decision.ball,decision.grade,decision.curve?1:0,&promise);
  if(rc<0){pauseError(o,rc);return;}
  if(rc!=PGR_VA_ISSUED){onRefused(o,in->owner,now);return;}
  cur->promise=promise;rootCount.fetch_add(1);++cur->attempts;
  if(budget.budget_id)++budgetThrows;
  smartEvent(decision.ball,0,cur->attempts,decision.grade);
  cur->phase=PGR_VGC_PH_CATCH;cur->deadline=nowMs()+20000;
  o->flags|=PGR_VGC_EV_CATCH_ISSUED;setStatus(o,PGR_VGC_ST_CATCHING);
}
void tickPending(const PgrVgpControllerTick *in, PgrVgpControllerOut *o, uint64_t now, bool stale) {
  const uint64_t owner = in->owner;
  const bool allowed = in->mask && remaining(in->lease_ms) > 0;
  const bool actionsBlocked = stale;  // a stale generation blocks a NEW action, not the completion itself

  if(cur->phase==PGR_VGC_PH_SMART_WAIT){tickSmartWait(in,o,now,stale);return;}
  const bool berryPhase=cur->phase==PGR_VGC_PH_SMART_BERRY;
  PgrVgpResultsResult pr{};
  int rc = RES->poll(rootGet(cur->promise), berryPhase?PGR_VGC_PH_ENCOUNTER:cur->phase, owner, &pr);
  if (rc < 0) { pauseError(o, rc); return; }
  if (rc == PGR_VR_PENDING) {
    if (now > cur->deadline) {
      dropAllCatch(o);
      blockPolicy(owner);
      timeoutAt = now;
      setStatus(o, PGR_VGC_ST_TIMEOUT);
      tickPaused = true;
    }
    return;
  }
  if (rc == PGR_VR_REJECTED) {
    retrySeen(owner, 30000);
    dropPending(o);
    POL->arm(owner, 3000);
    setStatus(o, PGR_VGC_ST_REJECTED);
    return;
  }
  // DONE: adopt the resolved value root.
  uint64_t value = pr.value_handle;
  if (value) rootCount.fetch_add(1);  // adopted as a counted root until freed/handed off

  if(berryPhase){
    int result=pgr_smart_berry_success(rootGet(value),owner);
    rootFree(value);
    // The server refused the berry (the encounter moved on, or the game won't take one here): throw
    // without it. Only a failed read pauses Autopilot; a refusal used to pause catching and spinning
    // until Autopilot was switched off and on again.
    if(result==PGR_SMART_NOT_SUCCESS){
      smartEvent(0,-1,cur->attempts+1);  // berry=-1: refused, throwing without one
      rootFree(cur->promise);rootFree(cur->reflection);cur->berry_done=true;cur->phase=PGR_VGC_PH_SMART_WAIT;
      setStatus(o,PGR_VGC_ST_SMART_WAIT);return;
    }
    if(result!=PGR_SMART_ISSUED){pauseError(o,result<0?result:-41);return;}
    o->flags|=PGR_VGC_EV_SMART_BERRY;
    rootFree(cur->promise);rootFree(cur->reflection);cur->berry_done=true;cur->phase=PGR_VGC_PH_SMART_WAIT;
    // Wait for the following tick and recheck all permissions and stock before the throw.
    setStatus(o,PGR_VGC_ST_SMART_WAIT);return;
  }

  if (cur->phase == PGR_VGC_PH_ENCOUNTER) {
    void *targetObj = rootGet(cur->target);
    bool manualHit;
    {
      std::lock_guard<std::mutex> g(manualMutex);
      manualHit = manualTarget && rootGet(manualTarget) == targetObj;
    }
    if (!allowed || !(in->flags & PGR_VGC_TF_MANUAL_READY) || !(in->mask & 1) || !alive(targetObj) || manualHit) {
      retrySeen(owner, 5000);
      dropPending(o);
      if (value) rootFree(value);
      return;
    }
    if(cur->smart){
      int accepted=pgr_smart_encounter_success(rootGet(cur->target),rootGet(value),owner);
      if(value)rootFree(value);
      if(accepted<0){pauseError(o,accepted);return;}
      if(!accepted){retrySeen(owner,60000);dropPending(o);setStatus(o,PGR_VGC_ST_REJECTED);return;}
      if(pgr_encounter_record_map)pgr_encounter_record_map(rootGet(cur->target),nullptr);
      if(!smartMayAct(in,stale)){onRefused(o,owner,now);return;}
      smartWait(now);setStatus(o,PGR_VGC_ST_SMART_WAIT);return;
    }
    if (pgr_encounter_record_map) pgr_encounter_record_map(rootGet(cur->target), nullptr);
    uint64_t svcRoot = reinterpret_cast<uint64_t>(ITM->service_acquire());  // OWNED gc handle
    if (!svcRoot) {
      retrySeen(owner, 5000);
      dropPending(o);
      if (value) rootFree(value);
      setStatus(o, PGR_VGC_ST_WAIT_INV);
      return;
    }
    rootCount.fetch_add(1);
    int32_t balls = 0;
    int br = MNT->balls(rootGet(svcRoot), owner, remaining(in->lease_ms), &balls);
    if (br < 0) { rootFree(svcRoot); if (value) rootFree(value); pauseError(o, br); return; }
    if (br == 0) {
      rootFree(svcRoot);
      retrySeen(owner, 5000);
      dropPending(o);
      if (value) rootFree(value);
      setStatus(o, PGR_VGC_ST_WAIT_READY);
      return;
    }
    if (balls < 1) {
      rootFree(svcRoot);
      retrySeen(owner, 5000);
      dropPending(o);
      if (value) rootFree(value);
      setStatus(o, PGR_VGC_ST_OUT_BALLS);
      return;
    }
    if (actionsBlocked || manualMatches(cur->target) || !remaining(in->lease_ms)) {
      rootFree(svcRoot);
      dropPending(o);
      if (value) rootFree(value);
      setStatus(o, PGR_VGC_ST_NATIVE_UNAVAILABLE);
      return;
    }
    // Transition encounter -> catch and issue the straight ball throw.
    rootFree(cur->promise);
    cur->phase = PGR_VGC_PH_CATCH;
    cur->deadline = now + 20000;
    PgrVgpActionsTarget req{PGR_VA_TARGET_VERSION, sizeof(req), in->epoch, owner, rootGet(cur->target)};
    uintptr_t handle = 0;
    int ir = armActions(in, in->lease_ms) ? ACT->capture(&req, &handle) : PGR_VA_OK;
    rootFree(svcRoot);
    if (value) rootFree(value);
    IssueResult res = classifyIssue(ir);
    if (res == ISSUE_OK) {
      cur->promise = handle;
      rootCount.fetch_add(1);
      o->flags |= PGR_VGC_EV_CATCH_ISSUED;
      setStatus(o, PGR_VGC_ST_CATCHING);
    } else if (res == ISSUE_REFUSED) {
      onRefused(o, owner, now);
    } else {
      pauseError(o, ir);  // stops the spin lane too
    }
    return;
  }

  // catch or spin result.
  const bool isCatch = cur->phase == PGR_VGC_PH_CATCH;
  if(isCatch&&cur->smart&&pr.status_known&&pr.status==smartEscapeStatus&&cur->attempts<4&&smartMayAct(in,stale)){
    if(value)rootFree(value);
    smartWait(now);setStatus(o,PGR_VGC_ST_SMART_WAIT);return;
  }
  int32_t catchStatus = (isCatch && pr.status_known) ? pr.status : 0;
  if(isCatch&&pgr_scan_result)pgr_scan_result(rootGet(cur->target),pr.success!=0,catchStatus);
  if (isCatch) {
    uint64_t delay = 30000;
    POL->catch_delay(pr.status_known ? pr.status : 0, &delay);
    if(cur->smart&&cur->attempts>=4&&pr.status_known&&pr.status==smartEscapeStatus)delay=3600000;
    retrySeen(owner, delay);
  }
  const bool success = pr.success != 0;
  if (!isCatch && success) {
    int cr = MNT->cooldown(rootGet(cur->target), rootGet(value), owner, PGR_VGC_MAX_LEASE_MS);
    if (cr < 0) { if (value) rootFree(value); pauseError(o, cr); return; }
  }
  // The game leaves a spawn caught from the map standing for a while (lure and incense ones until they
  // expire), as map tap-to-catch found; remove a caught one the same way, wild spawns included.
  if (isCatch && success) {
    void *target = rootGet(cur->target);
    if (pgr_catch_record && value) pgr_catch_record(rootGet(value), target, nullptr);
    const PgrVgpIncense *kind = pgr_vgp_kind_where([&](void *k) { return exactClass(target, k); });
    void *destroy = kind ? kind->m_destroy
                         : exactClass(target, cfg.class_wild) ? g_pgr_vgp_wild_destroy.load(std::memory_order_acquire) : nullptr;
    if (destroy && alive(target)) {
      void *exc = nullptr;
      reinterpret_cast<Invoke>(cfg.runtime_invoke)(destroy, target, nullptr, &exc);
      __android_log_print(exc ? ANDROID_LOG_WARN : ANDROID_LOG_INFO, "PGRazorVgp", "Caught %s spawn %s from the map",
                          kind ? "non-wild" : "wild", exc ? "could not be removed" : "removed");
    }
  }
  const bool transferEnabled = in->flags & PGR_VGC_TF_TRANSFER_ENABLED;
  bool queued = false;
  if (success && isCatch && transferEnabled && value) {
    // Retain the response + pokemon bag for the inventory wait; a fresh token / the current epoch.
    xfer = Transfer{};
    xfer.active = true;
    xfer.response = value;        // adopt the resolved RESP root (already counted)
    xfer.bag = cur->bag;          // move the pokemon-bag root out of the pending record
    cur->bag = 0;
    xfer.epoch = in->epoch;
    xfer.token = ++tokenCounter;
    xfer.deadline = now + 10000;
    queued = true;
    value = 0;
  }
  // A VGP+ catch rescans after its chosen speed's delay; spins and plain VGP keep 2.5 s.
  if(isCatch&&success&&cur->smart_config.rfind("12;",0)==0)++budgetCaught;
  const uint64_t rescan = isCatch && cur->smart ? pgr_smart_rescan_ms(smartSpeed(cur->smart_config)) : 2500;
  dropPending(o);
  POL->arm(owner, rescan);
  o->flags |= PGR_VGC_EV_ITEM_CLEANUP;  // reset the item poll; the adapter arms vgpCleanupUntil if enabled
  if (isCatch) {
    o->flags |= PGR_VGC_EV_CATCH_RESULT;
    o->status_known = pr.status_known;
    o->catch_status = catchStatus;
    o->success = success;
    if (!success) { uint64_t d = 30000; POL->catch_delay(pr.status_known ? pr.status : 0, &d); o->retry_ms = d; }
    setStatus(o, success ? (queued ? PGR_VGC_ST_CHECK_TRANSFER : PGR_VGC_ST_CAUGHT) : PGR_VGC_ST_NOT_CAUGHT);
  } else {
    o->flags |= PGR_VGC_EV_SPIN_RESULT;
    o->success = success;
    setStatus(o, success ? PGR_VGC_ST_SPUN : PGR_VGC_ST_SPIN_FAIL);
  }
  if (value) rootFree(value);
}

// ---- spin lane -----------------------------------------------------------------------------------
// The spin lane's request, polled beside the catch lane. Same outcomes as a spin always had: a timeout
// pauses new requests for both lanes (a catch in progress and a transfer not yet handed off are dropped too:
// their next step would be a new request), a success records the stop's cooldown, and every final outcome resets the item
// poll.
void tickSpinPending(const PgrVgpControllerTick *in, PgrVgpControllerOut *o, uint64_t now) {
  const uint64_t owner = in->owner;
  PgrVgpResultsResult pr{};
  int rc = RES->poll(rootGet(spinPend.promise), PGR_VGC_PH_SPIN, owner, &pr);
  if (rc < 0) { pauseError(o, rc); return; }
  if (rc == PGR_VR_PENDING) {
    if (now > spinPend.deadline) {
      dropSpin(o);
      dropAllCatch(o);
      if (!xfer.handed) clearTransfer(o, false);  // nor is a transfer not yet handed to the host started
      blockPolicy(owner);
      timeoutAt = now;
      setStatus(o, PGR_VGC_ST_TIMEOUT);
      tickPaused = true;
    }
    return;
  }
  if (rc == PGR_VR_REJECTED) {
    spinRetry(owner, spinPend);
    dropSpin(o);
    spinNextAt = now + 3000;
    setStatus(o, PGR_VGC_ST_REJECTED);
    return;
  }
  uint64_t value = pr.value_handle;
  if (value) rootCount.fetch_add(1);
  const bool success = pr.success != 0;
  if (success) {
    int cr = MNT->cooldown(rootGet(spinPend.target), rootGet(value), owner, PGR_VGC_MAX_LEASE_MS);
    if (cr < 0) { rootFree(value); pauseError(o, cr); return; }
    if (cr == PGR_VM_OK) spinTrace.origOk++; else { spinTrace.origNot++; spinTrace.origRc = cr; }
    int64_t until = 0;
    const int sr = MNT->spin_until ? MNT->spin_until(rootGet(value), owner, PGR_VGC_MAX_LEASE_MS, &until) : -99;
    if (sr == PGR_VM_OK && spinPend.key_len) { spinDoneAdd(spinPend, until, now); spinTrace.saved++; }
    else { spinTrace.saveNot++; spinTrace.saveRc = sr == PGR_VM_OK ? -98 : sr; }
  } else {
    spinRetry(owner, spinPend);
  }
  dropSpin(o);
  spinNextAt = now + (success ? 1000 : 2500);  // the next stop 1 s after a spin; a failed one backs off
  o->flags |= PGR_VGC_EV_ITEM_CLEANUP | PGR_VGC_EV_SPIN_RESULT;
  o->success = success;
  setStatus(o, success ? PGR_VGC_ST_SPUN : PGR_VGC_ST_SPIN_FAIL);
  rootFree(value);
}

// ---- scan ----------------------------------------------------------------------------------------
// Issue at most one new action per free lane. Frees svc + the discovery handles on every exit.
// catchFree / spinFree: that lane has no request in flight (the catch lane is also held by a transfer).
// Returns true when the scan reached the lane choice with only the spin lane in it (the catch side's status
// line is then left as it was unless a spin starts).
bool tickScan(const PgrVgpControllerTick *in, PgrVgpControllerOut *o, uint64_t now, bool stale, bool catchFree, bool spinFree) {
  const uint64_t owner = in->owner;
  const bool allowed = in->mask && remaining(in->lease_ms) > 0;

  // The kept stop array is only held while spinning can happen.
  if (!(in->mask & 2) || !allowed || stale) { spinSweepDrop(); spinDistrust = false; }
  if (in->mask == 0) { clearPolicyBlock(owner); timeoutAt = 0; setStatus(o, PGR_VGC_ST_OFF); return false; }
  if (timeoutAt && now - timeoutAt >= kTimeoutResumeMs) { clearPolicyBlock(owner); timeoutAt = 0; }
  if (!allowed) { setStatus(o, PGR_VGC_ST_WAIT_READY); return false; }
  if (stale) { setStatus(o, PGR_VGC_ST_NATIVE_UNAVAILABLE); return false; }
  if (!(in->flags & PGR_VGC_TF_MANUAL_READY)) { setStatus(o, PGR_VGC_ST_INIT_SUPPORT); return false; }
  int catchSetupError=0;
  if((in->mask&1)&&smartEnabled(smartConfig())){
    // Menus may hide the map while its loaded spawns remain valid. A manual
    // encounter still owns its target until the player returns to the map.
    {std::lock_guard<std::mutex> lock(manualMutex);
     if(manualTarget){setStatus(o,PGR_VGC_ST_WAIT_READY);return false;}}
    catchSetupError=pgr_smart_ensure_bound(owner);
    if(catchSetupError&&!(in->mask&2)){
      setStatus(o,PGR_VGC_ST_NATIVE_UNAVAILABLE);o->error=catchSetupError;return false;
    }
  }
  const int due = POL->due(owner);
  if (due < 0) { pauseError(o, due); return false; }
  // The policy timer paces the catch lane. The spin lane scans with a catch scan or on its own timer between
  // those, never while the policy is blocked.
  const bool full = due == PGR_VP_YES;
  // With catching switched off the catch lane only reports that, and not over a spin in flight.
  const bool catchLane = full && catchFree && ((in->mask & 1) || spinFree);
  // A due policy timer belongs to the catch lane: while that lane is busy the spin lane keeps its own pacing.
  const bool spinDue = spinFree && now >= spinNextAt && (in->mask & 2) &&
                       (catchLane || (!policyBlocked && now >= spinScanAt));
  // The item cleanup after a spin holds the spin lane only: catching does not wait for it.
  const bool cleaning = (in->flags & PGR_VGC_TF_ITEM_ENABLED) && in->cleanup_ms > 0;
  const bool spinLane = spinDue && !cleaning;
  if (spinDue && cleaning) spinTrace.held++;
  if (!catchLane && !spinLane) {  // nothing due: keep the last status
    if (spinDue) setStatus(o, PGR_VGC_ST_CLEAN_INV);
    return false;
  }
  if (cleaning && !spinLane && !(in->mask & 1)) {  // spinning only, and held by the cleanup
    setStatus(o, PGR_VGC_ST_CLEAN_INV);
    return false;
  }
  // Discovery walks Unity's scene and allocates a managed array. When idle,
  // scan at most once per second; pending RPC polling/cancellation still uses
  // its separate 100 ms path above tickScan. Completion/retry delays can still
  // replace this deadline with their existing, longer backoff.
  const std::string laneConfig = smartConfig();
  const uint32_t lanes = smartEnabled(laneConfig) ? pgr_smart_catch_lanes(smartSpeed(laneConfig)) : 1;
  // Ludicrous looks again every 250 ms while a lane is free, so new spawns are taken as they load.
  const uint64_t cadence = lanes > 1 ? 250 : smartEnabled(laneConfig) ? 1000 : 2500;
  if (spinLane) spinScanAt = now + 1000;  // spin-only scans: at most once a second
  if (catchLane) {  // a spin-only scan leaves the catch timer alone
    const int armed = POL->arm(owner, cadence);
    if (armed < 0) { pauseError(o, armed); return false; }
  }
  PGR_SCOPE("vgp_scan");
  pgr_perf::Lap scanLap;

  uint64_t svcRoot = reinterpret_cast<uint64_t>(ITM->service_acquire());  // OWNED gc handle
  if (!svcRoot) { setStatus(o, PGR_VGC_ST_WAIT_INV); return false; }
  rootCount.fetch_add(1);

  PGR_LAP(scanLap, "vgp_pre");
  PgrVgpDiscoverySnapshot snap{};
  int sr = DSC->snapshot(rootGet(svcRoot), owner, remaining(in->lease_ms), &snap);
  PGR_LAP(scanLap, "vgp_snapshot");
  if (sr < 0) { rootFree(svcRoot); pauseError(o, sr); return false; }
  if (sr == 0) { rootFree(svcRoot); setStatus(o, PGR_VGC_ST_WAIT_INV); return false; }

  uint64_t pokeBag = snap.pokemon_bag_handle;  // OWNED
  uint64_t itemBag = snap.item_bag_handle;     // OWNED
  rootCount.fetch_add(2);
  const int32_t balls = snap.balls, stored = snap.stored, capacity = snap.capacity;
  const int32_t totalItems = snap.total_items, maxItems = snap.max_items;
  pgr_bag_priority::Config bagPriority;
  if(pgr_bag_priority::config(bagPriority)&&(bagPriority.enabled||bagPriority.actions>=0)){
    int32_t stock[3]{};
    if(pgr_vd_ball_counts&&pgr_vd_ball_counts(rootGet(itemBag),owner,remaining(in->lease_ms),stock))
      pgr_bag_priority::update(totalItems,maxItems,stock);
    else pgr_bag_priority::update(-1,0,nullptr);
  }else pgr_bag_priority::update(-1,0,nullptr);

  uint64_t arrHandle = 0;  // the enumeration array handle currently held (freed by cleanup on every exit)
  auto cleanup = [&]() {
    rootFree(arrHandle);
    rootFree(pokeBag);
    rootFree(itemBag);
    rootFree(svcRoot);
  };

  uint32_t catchBlock = !catchLane       ? 0
                        : !(in->mask & 1)  ? PGR_VGC_ST_CATCH_DISABLED
                        : balls < 1&&!smartEnabled(smartConfig()) ? PGR_VGC_ST_OUT_BALLS
                        : stored >= capacity ? PGR_VGC_ST_STORAGE_FULL
                                             : 0;
  bool canCatch = catchLane && !catchSetupError && catchBlock == 0;
  bool mapBatch=false;
  // One automatic map tap owns the group. Do not race it with individual catches.
  // Keep the filtered worker for rules the map tap controller cannot apply.
  int areaDc=0,areaDt=0;
  if(catchLane&&pgr_map_walk_area_take_counts)pgr_map_walk_area_take_counts(&areaDc,&areaDt);
  if(catchLane&&!catchBlock&&bagPriority.area_m>0&&pgr_map_walk_area){
    PgrSmartSettings rules{};
    pgr_smart_parse_settings(laneConfig.data(),laneConfig.size(),&rules);
    if(rules.budget_id){
      if(rules.budget_id!=budgetId){budgetId=rules.budget_id;budgetCaught=budgetThrows=0;}
      else{budgetCaught+=areaDc;budgetThrows+=areaDt;}
    }
    if(rules.enabled&&!rules.catch_count&&!rules.shiny_only&&!rules.background_only){
      int cap=capacity-stored;
      if(rules.budget_id&&rules.catch_limit)cap=std::min(cap,std::max(0,rules.catch_limit-budgetCaught));
      if(rules.budget_id&&rules.throw_limit)cap=std::min(cap,std::max(0,rules.throw_limit-budgetThrows));
      canCatch=false;
      if(cap>0&&!anyCatchActive()&&!xfer.active&&remaining(in->lease_ms))
        mapBatch=pgr_map_walk_area(owner,in->lat,in->lon,bagPriority.area_m,cap,rules.reserve);
    }
  }
  const bool canSpin = !mapBatch && spinLane && (in->mask & 2) && totalItems < maxItems && pgr_bag_priority::spin_allowed();
  if (!canCatch && !canSpin) {
    const uint32_t why = catchBlock ? catchBlock : spinLane && (in->mask & 2) ? PGR_VGC_ST_ITEM_FULL : 0;
    if(mapBatch)setStatus(o,PGR_VGC_ST_CATCHING);
    else if (why) setStatus(o, why);
    cleanup();
    return false;
  }

  uint32_t seenSize = 0;
  const int swept = POL->sweep(owner, &seenSize);
  if (swept < 0) { cleanup(); pauseError(o, swept); return false; }
  if (swept == PGR_VP_YES) {
    setStatus(o, PGR_VGC_ST_FULL_RECENT);
    cleanup();
    return false;
  }
  uint32_t ord = 0;
  const int ordered = POL->order(owner, &ord);
  if (ordered < 0) { cleanup(); pauseError(o, ordered); return false; }
  const uint32_t actions[2] = {ord == 0 ? PGR_VGC_PH_CATCH : PGR_VGC_PH_SPIN,
                               ord == 0 ? PGR_VGC_PH_SPIN : PGR_VGC_PH_CATCH};
  uint32_t recent = 0, outRange = 0;
  bool issuedCatch = false, issuedSpin = false, refused = false;  // each lane takes at most one request per scan

  for (uint32_t a = 0; a < 2; a++) {
    const bool isCatch = actions[a] == PGR_VGC_PH_CATCH;
    if (isCatch ? !canCatch : !canSpin) continue;
    const bool smart=isCatch&&smartEnabled(smartConfig());
    const bool hidden=!(in->flags&PGR_VGC_TF_MAP_VISIBLE);
    const uint32_t kind = isCatch ? (smart&&hidden?PGR_VD_KIND_CATCH_LOADED:PGR_VD_KIND_CATCH) : PGR_VD_KIND_SPIN;
    if(smart){discoveryEvent(now);++discoveryTrace.scans;if(hidden)++discoveryTrace.hiddenScans;}

    PGR_LAP(scanLap, "vgp_between");
    PgrVgpDiscoveryEnumeration en{};
    const SpinLocator locate = isCatch ? nullptr : spinLocator.load(std::memory_order_acquire);
    if (!isCatch) { spinTraceEvent(now); spinTrace.scans++; }
    bool sweep = false;  // this pass walks the kept stop array
    if (!isCatch && spinForget.exchange(false)) spinSweepDrop();
    if (locate && spinSweepFresh(now, in->lat, in->lon)) {
      arrHandle = rootNew(rootGet(spinSweep.arr));  // OWNED (a second root on the kept array)
      if (!arrHandle) { cleanup(); pauseError(o, -20); return false; }
      en.count = spinSweep.count;
      sweep = true;
      spinTrace.kept++;
    } else {
      if (!isCatch) spinTrace.searches++;
      int er = DSC->enumerate(kind, owner, remaining(in->lease_ms), &en);
      // Some clients lack the inactive-object finder used by the AOD. Keep
      // active map spawns available without requiring a tap to show the map.
      if(kind==PGR_VD_KIND_CATCH_LOADED&&er==PGR_VD_ERR_METADATA&&!en.array_handle&&bagPriority.area_m>0){
        en={};
        er=DSC->enumerate(PGR_VD_KIND_CATCH,owner,remaining(in->lease_ms),&en);
      }
      if(smart&&er>0)discoveryTrace.loaded+=en.count;
      if (er < 0) { cleanup(); pauseError(o, er); return false; }
      if (er == 0) continue;
      arrHandle = en.array_handle;  // OWNED
      rootCount.fetch_add(1);
      if (!isCatch) {
        // Whatever was kept is older than this search.
        const bool had = spinSweep.arr != 0 || spinSweep.lastCount != 0;
        const bool travelled = !had || !(metersBetween(in->lat, in->lon, spinSweep.lat, spinSweep.lon) < kSweepMoveM);
        const uint32_t before = spinSweep.arr ? spinSweep.count : spinSweep.lastCount;
        spinSweepDrop();
        if (locate && usableLocation(in->lat, in->lon)) {
          spinSweepAdopt(rootGet(arrHandle), en.count, now, in->lat, in->lon, travelled, before);
          sweep = spinSweep.arr != 0;
        }
      }
    }

    PGR_LAP(scanLap, "vgp_enumerate");
    std::vector<uint32_t> indices;
    PgrSmartSettings catchList{};
    if(smart){const std::string text=smartConfig();pgr_smart_parse_settings(text.data(),text.size(),&catchList);}
    if(isCatch&&smartEnabled(smartConfig())){
      std::vector<std::pair<uint64_t,uint32_t>> ordered;
      std::map<std::string,uint64_t> current;
      // Bound bookkeeping and work per scan. Later candidates enter as earlier ones finish.
      for(uint32_t i=0;i<en.count&&i<2048;++i){
        uintptr_t h=0;int rc=DSC->at(rootGet(arrHandle),i,owner,remaining(in->lease_ms),&h);
        if(rc<0){cleanup();pauseError(o,rc);return false;}
        if(!h)continue;rootCount.fetch_add(1);uint64_t candidate=h;
        PgrVgpCandidateRequest q{};q.version=PGR_VC_REQUEST_VERSION;q.size=sizeof(q);
        q.action=PGR_VC_ACTION_SMART_CATCH;q.owner_tid=owner;q.lease_ms=remaining(in->lease_ms);
        q.reserved=bagPriority.area_m;
        q.lat=in->lat;q.lon=in->lon;q.target=rootGet(candidate);
        int scanOrder=pgr_scan_order?pgr_scan_order(q.target):0;
        if(scanOrder<0){rootFree(candidate);continue;}
        PgrVgpCandidateResult r{};rc=CND->inspect(&q,&r);rootFree(candidate);
        if(r.fort_handle){uint64_t f=r.fort_handle;rootCount.fetch_add(1);rootFree(f);}
        if(rc<0){cleanup();pauseError(o,rc);return false;}
        if(rc!=PGR_VC_ELIGIBLE||r.key_len>=PGR_VC_KEY_CAPACITY){++discoveryTrace.rejected;if(r.reason<6)++discoveryTrace.reasons[r.reason];continue;}
        std::string key(r.key,r.key_len);auto prior=smartArrival.find(key);
        uint64_t arrival=prior==smartArrival.end()?++smartArrivalSerial:prior->second;
        if(!current.emplace(key,arrival).second)continue;
        // A spawn caught or tried recently is skipped by the issue pass anyway; leaving it out here saves
        // that pass a second lookup and inspection of every such spawn (most of them in a dense area).
        // It keeps its arrival order for when it becomes eligible again.
        const int was=POL->seen(owner,r.key,r.key_len);
        if(was<0){cleanup();pauseError(o,was);return false;}
        if(was==PGR_VP_YES){++discoveryTrace.recent;recent++;continue;}
        ordered.emplace_back(scanOrder>0?0:arrival,i);
        // Start an encounter before a dense map exhausts the scan lease.
        // The recent-target check advances the next scan through the area.
        if(bagPriority.area_m>0&&ordered.size()>=8&&!catchList.catch_count)break;
      }
      smartArrival.swap(current);std::sort(ordered.begin(),ordered.end());
      for(const auto &entry:ordered)indices.push_back(entry.second);
    }else{for(uint32_t i=0;i<en.count;++i)indices.push_back(i);}
    PGR_LAP(scanLap, "vgp_order");
    struct PassLap{pgr_perf::Lap &lap;bool isCatch;~PassLap(){if(isCatch)PGR_LAP(lap,"vgp_pass_catch");else PGR_LAP(lap,"vgp_pass_spin");}} passLap{scanLap,isCatch};
    // A new stop array: read every stop's position first (one pass, no inspection), then decide whether
    // the player's location fits the loaded map before anything is skipped by distance.
    if (sweep && !spinSweep.located) {
      for (uint32_t i = 0; i < spinSweep.count; i++) {
        uintptr_t h = 0;
        int ar = DSC->at(rootGet(arrHandle), i, owner, remaining(in->lease_ms), &h);
        if (ar < 0) { cleanup(); pauseError(o, ar); return false; }
        if (ar == 0 || !h) continue;
        rootCount.fetch_add(1);
        uint64_t stop = h;
        double slat = 0, slon = 0;
        if (locate(rootGet(stop), &slat, &slon) == 1 && usableLocation(slat, slon)) {
          spinSweep.plat[i] = slat; spinSweep.plon[i] = slon; spinSweep.known[i] = 1;
        }
        rootFree(stop);
      }
      spinSweep.located = true;
    }
    const bool skipFar = sweep && spinSweep.located && indices.size() <= spinSweep.count &&
                         !spinDistrust && spinSweepPlausible(in->lat, in->lon);
    const uint32_t verifyFrom = skipFar && spinSweep.count ? spinVerifyCursor % spinSweep.count : 0;
    if (skipFar && spinSweep.count) spinVerifyCursor = (verifyFrom + kSweepVerifyPerScan) % spinSweep.count;
    for (uint32_t i : indices) {
      // A stop already known to be out of reach costs nothing: no element read, no managed call
      // (except for this scan's slice, which is inspected to check the distances against the game).
      const bool far = skipFar && spinSweep.known[i] &&
                       metersBetween(in->lat, in->lon, spinSweep.plat[i], spinSweep.plon[i]) > kSpinReachM;
      if (far && (i + spinSweep.count - verifyFrom) % spinSweep.count >= kSweepVerifyPerScan) { spinTrace.far++; continue; }
      const bool placed = !isCatch && sweep && spinSweep.located && i < spinSweep.count && spinSweep.known[i];
      uintptr_t candH = 0;
      int ar = DSC->at(rootGet(arrHandle), i, owner, remaining(in->lease_ms), &candH);
      if (ar < 0) { cleanup(); pauseError(o, ar); return false; }  // at() leaves *out_handle 0 on failure
      if (ar == 0 || !candH) continue;
      rootCount.fetch_add(1);
      uint64_t cand = candH;
      if(isCatch&&pgr_scan_order&&pgr_scan_order(rootGet(cand))<0){rootFree(cand);continue;}
      if(isCatch&&smartEnabled(smartConfig())){
        int fresh=pgr_smart_spawn_fresh(rootGet(cand),owner);
        if(fresh<0){rootFree(cand);cleanup();pauseError(o,fresh);return false;}
        if(!fresh){++discoveryTrace.stale;rootFree(cand);continue;}
        // Catch-only list: skip other species shown on the map without encountering them.
        if(catchList.catch_count){
          int species=pgr_smart_map_species(rootGet(cand),owner);
          if(species<0){rootFree(cand);cleanup();pauseError(o,species);return false;}
          if(species>0&&!pgr_smart_catch_wanted(&catchList,species)){++discoveryTrace.species;rootFree(cand);continue;}
        }
      }

      void *manualObj = nullptr;
      if (isCatch) {
        std::lock_guard<std::mutex> g(manualMutex);
        manualObj = manualTarget ? rootGet(manualTarget) : nullptr;
      }
      PgrVgpCandidateRequest creq{};
      creq.version = PGR_VC_REQUEST_VERSION;
      creq.size = sizeof(creq);
      creq.action = isCatch ? (smartEnabled(smartConfig())?PGR_VC_ACTION_SMART_CATCH:PGR_VC_ACTION_CATCH) : PGR_VC_ACTION_SPIN;
      if(isCatch)creq.reserved=bagPriority.area_m;
      creq.owner_tid = owner;
      creq.lease_ms = remaining(in->lease_ms);
      creq.lat = in->lat;
      creq.lon = in->lon;
      creq.target = rootGet(cand);
      creq.manual = manualObj;
      PgrVgpCandidateResult cres{};
      int ir = CND->inspect(&creq, &cres);
      if (ir < 0) { rootFree(cand); cleanup(); pauseError(o, ir); return false; }
      uint64_t fort = cres.fort_handle;  // OWNED on an eligible spin
      if (fort) rootCount.fetch_add(1);
      if (far && ir == PGR_VC_ELIGIBLE) spinDistrust = true;  // in the game's range: our location is wrong
      if (!isCatch) {
        spinTrace.inspected++;
        if (ir != PGR_VC_ELIGIBLE) {
          if (cres.reason == PGR_VC_REASON_INVALID) spinTrace.dead++;
          else { const uint32_t w = cres.reserved >= 1 && cres.reserved <= 4 ? cres.reserved : 5; spinTrace.why[w]++; }
        }
      }
      if (ir != PGR_VC_ELIGIBLE) {
        if (isCatch && cres.reason == PGR_VC_REASON_OUT_OF_RANGE) outRange++;
        if (fort) rootFree(fort);
        rootFree(cand);
        continue;
      }
      const int seen = POL->seen(owner, cres.key, cres.key_len);
      if (seen < 0) { if (fort) rootFree(fort); rootFree(cand); cleanup(); pauseError(o, seen); return false; }
      if (seen == PGR_VP_YES) {
        if (!isCatch) {
          spinTrace.seen++;
          const int64_t until = MNT->cooldown_at ? spinDoneUntil(cres.key, cres.key_len, now) : 0;
          const int rr = until ? MNT->cooldown_at(rootGet(cand), until, owner, PGR_VGC_MAX_LEASE_MS) : 0;
          if (until && rr == PGR_VM_OK) spinTrace.recooled++;
          else {
            if (!until) spinTrace.noSaved++; else { spinTrace.recoolNot++; spinTrace.recoolRc = rr; }
          }
        }
        if(smart)++discoveryTrace.recent;
        if (isCatch) recent++;
        if (fort) rootFree(fort);
        rootFree(cand);
        continue;
      }
      const int touched = POL->touch(owner, cres.key, cres.key_len, isCatch ? 30000 : 300000);
      if (touched < 0) { if (fort) rootFree(fort); rootFree(cand); cleanup(); pauseError(o, touched); return false; }
      if (touched == PGR_VP_FULL) {
        if (fort) rootFree(fort);
        rootFree(cand);
        continue;
      }
      // Reserve the pending record (exception-safe: the candidate root becomes the pending target).
      if(smart)++discoveryTrace.issued;
      Pending *slot = isCatch ? freeCatchLane(lanes) : &spinPend;
      if (!slot) { if (fort) rootFree(fort); rootFree(cand); break; }  // every catch lane is busy
      if (isCatch) cur = slot;
      Pending &lane = *slot;  // this action's lane
      lane = Pending{};
      lane.active = true;
      lane.phase = isCatch ? PGR_VGC_PH_ENCOUNTER : PGR_VGC_PH_SPIN;
      lane.target = cand;          // adopt (already counted)
      if(isCatch){
        lane.smart_config=smartConfig();lane.smart=smartEnabled(lane.smart_config);
        if(lane.smart){lane.item_bag=rootNew(rootGet(itemBag));if(!lane.item_bag){if(fort)rootFree(fort);dropLane(lane, o);cleanup();pauseError(o,-20);return false;}}
      }
      lane.bag = rootNew(rootGet(pokeBag));
      if (!lane.bag) { if (fort) rootFree(fort); dropLane(lane, o); cleanup(); pauseError(o, -20); return false; }
      lane.deadline = now + 20000;
      lane.key_len = cres.key_len;
      memcpy(lane.key, cres.key, cres.key_len < PGR_VC_KEY_CAPACITY ? cres.key_len : PGR_VC_KEY_CAPACITY);

      uintptr_t handle = 0;
      int issue;
      if (isCatch) {
        if (manualMatches(lane.target)) { onRefused(o, owner, now, lane); refused = true; break; }
        PgrVgpActionsTarget req{PGR_VA_TARGET_VERSION, sizeof(req), in->epoch, owner, rootGet(lane.target)};
        issue = armActions(in, in->lease_ms) ? ACT->encounter(&req, &handle) : PGR_VA_OK;
      } else {
        AuxSpinOut sp{};
        int spr = AUX->spin(rootGet(itemBag), owner, remaining(in->lease_ms), &sp);
        if (spr < 0) { if (fort) rootFree(fort); dropLane(lane, o); cleanup(); pauseError(o, spr); return false; }
        if (spr == 0) {  // aux not ready / gated: treat as a not-issued admission refusal
          if (fort) rootFree(fort);
          onRefused(o, owner, now, lane);
          refused = true;
          break;
        }
        lane.reflection = sp.reflection_handle;  // kept until the pending completes
        if (sp.reflection_handle) rootCount.fetch_add(1);
        uint64_t rpcRoot = sp.rpc_handle;
        if (rpcRoot) rootCount.fetch_add(1);
        PgrVgpActionsSpin req{};
        req.version = PGR_VA_SPIN_VERSION;
        req.size = sizeof(req);
        req.epoch = in->epoch;
        req.tid = owner;
        req.rpc_id = cfg.rpc_id;
        req.lat = in->lat;
        req.lon = in->lon;
        req.target = rootGet(lane.target);
        req.fort = rootGet(fort);
        req.rpc = rootGet(rpcRoot);
        req.closed_method = sp.closed_method;
        issue = armActions(in, in->lease_ms) ? ACT->spin(&req, &handle) : PGR_VA_OK;
        rootFree(rpcRoot);  // actions roots the rpc internally
      }
      if (fort) rootFree(fort);

      IssueResult res = classifyIssue(issue);
      if (res == ISSUE_OK) {
        lane.promise = handle;
        rootCount.fetch_add(1);
        if (isCatch) issuedCatch = true; else {
          issuedSpin = true; o->flags |= PGR_VGC_EV_SPIN_ISSUED;
          spinTrace.issued++;
          if (placed) { const double d = metersBetween(in->lat, in->lon, spinSweep.plat[i], spinSweep.plon[i]); if (d > spinTrace.issuedMax) spinTrace.issuedMax = d; }
        }
      } else if (res == ISSUE_REFUSED) {
        onRefused(o, owner, now, lane);
        refused = true;
      } else {
        pauseError(o, issue);  // stops both lanes (and a transfer)
        cleanup();
        return false;
      }
      // Ludicrous: keep filling free catch lanes from this scan's candidates.
      if (isCatch && res == ISSUE_OK && lanes > 1 && freeCatchLane(lanes)) continue;
      break;  // this lane is served: go on to the other one
    }
    rootFree(arrHandle);
  }
  // The catch owns the status line when both lanes start in one scan (the host adds the spin note); a
  // refusal keeps its "waiting" status unless the other lane started.
  if (issuedCatch||mapBatch) setStatus(o, PGR_VGC_ST_CATCHING);
  else if (issuedSpin) setStatus(o, PGR_VGC_ST_SPINNING);
  else if (!refused)  // nothing issued this scan
    setStatus(o, catchBlock ? catchBlock
                 : recent    ? PGR_VGC_ST_RECENT
                 : outRange   ? PGR_VGC_ST_OUT_RANGE
                              : PGR_VGC_ST_WATCHING);
  cleanup();
  return !catchLane;
}

// ---- table functions -----------------------------------------------------------------------------
template <typename T> const T *checkTable(void *p, uint32_t ver, uint32_t sz) {
  auto *t = static_cast<const T *>(p);
  if (!t || t->version != ver || t->size != sz) return nullptr;
  return t;
}
bool allFns(const void *const *fns, size_t n) {
  for (size_t i = 0; i < n; i++) if (!fns[i]) return false;
  return true;
}

int install(const PgrVgpControllerConfig *c) {
  if (!c) return PGR_VGC_ERR_NULL_ARG;
  if (c->version != PGR_VGC_CONFIG_VERSION) return PGR_VGC_ERR_BAD_VERSION;
  if (c->size != sizeof(*c)) return PGR_VGC_ERR_BAD_SIZE;
  // Every table pointer + shared primitive must be non-null.
  void *const *ptrs = reinterpret_cast<void *const *>(reinterpret_cast<const char *>(c) + 8);
  for (int i = 0; i < 19; i++) if (!ptrs[i]) return PGR_VGC_ERR_MISSING_PTR;

  auto pol = checkTable<PgrVgpPolicyApi>(c->policy_table, PGR_VP_API_VERSION, sizeof(PgrVgpPolicyApi));
  auto act = checkTable<PgrVgpActionsApi>(c->actions_table, PGR_VA_API_VERSION, sizeof(PgrVgpActionsApi));
  auto cnd = checkTable<PgrVgpCandidateApi>(c->candidates_table, PGR_VC_API_VERSION, sizeof(PgrVgpCandidateApi));
  auto res = checkTable<PgrVgpResultsApi>(c->results_table, PGR_VR_API_VERSION, sizeof(PgrVgpResultsApi));
  auto dsc = checkTable<PgrVgpDiscoveryApi>(c->discovery_table, PGR_VD_API_VERSION, sizeof(PgrVgpDiscoveryApi));
  auto mnt = checkTable<PgrVgpMaintenanceApi>(c->maintenance_table, PGR_VM_API_VERSION, sizeof(PgrVgpMaintenanceApi));
  auto mrk = checkTable<PgrVgpMarkerApi>(c->marker_table, 1, sizeof(PgrVgpMarkerApi));
  auto itm = checkTable<pgrazor_items_api_v1>(c->items_table, PGRAZOR_ITEMS_API_VERSION, sizeof(pgrazor_items_api_v1));
  auto aux = checkTable<AuxApi>(c->aux_table, 1, sizeof(AuxApi));
  if (!pol || !act || !cnd || !res || !dsc || !mnt || !mrk || !itm || !aux) return PGR_VGC_ERR_BAD_TABLE;
  if (!allFns(reinterpret_cast<const void *const *>(&pol->install), 13) ||
      !allFns(reinterpret_cast<const void *const *>(&act->install), 7) ||
      !allFns(reinterpret_cast<const void *const *>(&cnd->install), 2) ||
      !allFns(reinterpret_cast<const void *const *>(&res->install), 3) ||
      !allFns(reinterpret_cast<const void *const *>(&dsc->install), 4) ||
      !allFns(reinterpret_cast<const void *const *>(&mnt->install), 3) ||
      !allFns(reinterpret_cast<const void *const *>(&mrk->install), 2) ||
      !allFns(reinterpret_cast<const void *const *>(&itm->install), 8) ||
      !allFns(reinterpret_cast<const void *const *>(&aux->install), 3))
    return PGR_VGC_ERR_BAD_TABLE;

  std::lock_guard<std::mutex> g(installMutex);
  if (installed.load()) return memcmp(c, &cfg, sizeof(cfg)) == 0 ? PGR_VGC_OK : PGR_VGC_ERR_RECONFIG;
  cfg = *c;
  POL = pol; ACT = act; CND = cnd; RES = res; DSC = dsc; MNT = mnt; MRK = mrk; ITM = itm; AUX = aux;
  installed.store(true, std::memory_order_release);
  return PGR_VGC_OK;
}

int tick(const PgrVgpControllerTick *in, PgrVgpControllerOut *out) {
  if (!out) return PGR_VGC_ERR_NULL_ARG;
  initOut(out);
  out->status = lastStatus.load();
  out->phase = publishedPhase.load();
  if (!installed.load(std::memory_order_acquire)) return PGR_VGC_ERR_NOT_INSTALLED;
  if (!in || in->version != PGR_VGC_TICK_VERSION) return PGR_VGC_ERR_BAD_VERSION;
  if (in->size != sizeof(*in)) return PGR_VGC_ERR_BAD_SIZE;

  const uint64_t tid = static_cast<uint64_t>(gettid());
  if (in->owner == 0 || in->owner != tid) return PGR_VGC_ERR_OFF_OWNER;
  uint64_t expected = 0;
  ownerTid.compare_exchange_strong(expected, in->owner);
  if (ownerTid.load() != in->owner) return PGR_VGC_ERR_OFF_OWNER;

  bool idle = false;
  if (!busy.compare_exchange_strong(idle, true)) return PGR_VGC_OK;  // reentrant tick: no-op
  struct BusyExit { ~BusyExit() { busy.store(false); } } exit;

  const uint64_t now = nowMs();
  if (!now) return PGR_VGC_ERR_CLOCK_FAILURE;
  tickStarted = now;

  if (stopped.load()) {
    freeAllRoots(out);
    POL->reset(in->owner);
    setStatus(out, PGR_VGC_ST_OFF);
    finalize(out);
    return PGR_VGC_OK;
  }

  const bool stale = in->generation != generationCounter.load();
  const int policyRc = POL->update(in->epoch, in->owner);
  if (policyRc < 0) { pauseError(out, policyRc); finalize(out); return PGR_VGC_OK; }

  // Age-out the manual exclusion while the map is visible.
  {
    std::lock_guard<std::mutex> g(manualMutex);
    if (manualTarget && (in->flags & PGR_VGC_TF_MAP_VISIBLE) && now - manualAt > 2000) rootFree(manualTarget);
  }

  tickMarker(in, out, now);
  tickPaused = false;
  // Catching and spinning run in tandem: the catch lane (with its auto-transfer) and the spin lane each
  // hold their own request, and the scan fills whichever lane is free. The status line follows the catch
  // lane while it is busy; spin outcomes still raise their own events (the host adds a spin note).
  const bool xferBusy = tickTransfer(in, out, now);
  if (tickPaused) { finalize(out); return PGR_VGC_OK; }
  const uint32_t acted = PGR_VGC_EV_CATCH_ISSUED | PGR_VGC_EV_SPIN_ISSUED | PGR_VGC_EV_CATCH_RESULT |
                         PGR_VGC_EV_SPIN_RESULT | PGR_VGC_EV_TRANSFER_READY | PGR_VGC_EV_SMART_BERRY;
  // The catch lanes, polled round robin from laneCursor. A lane whose ball is out waits while the single
  // transfer slot is taken (a caught result would need it); its other steps go on. At most one step that
  // raises an event runs per tick, since the host reads one result per tick. With one lane (every speed but
  // Ludicrous) this is the old order: no new catch starts while a transfer is held, so nothing waits here.
  bool catchPolled = false;
  if (!(out->flags & acted)) {
    for (uint32_t k = 0; k < kCatchLanes; k++) {
      const uint32_t idx = (laneCursor + k) % kCatchLanes;
      Pending &l = catchLanes[idx];
      if (!l.active) continue;
      catchPolled = true;
      if ((xferBusy || xfer.active) && l.phase == PGR_VGC_PH_CATCH) {
        if (l.deadline < now + 20000) l.deadline = now + 20000;  // waiting for the slot is not a timeout
        continue;
      }
      if (l.smart && now < l.poll_at) continue;
      if (l.smart) l.poll_at = now + (pgr_smart_catch_lanes(smartSpeed(l.smart_config)) > 1 ? 0 : 100);
      cur = &l;
      tickPending(in, out, now, stale);
      if (tickPaused) { finalize(out); return PGR_VGC_OK; }
      if (out->flags & acted) { laneCursor = (idx + 1) % kCatchLanes; break; }
    }
  } else {
    catchPolled = anyCatchActive();
  }
  const bool catchOwnsStatus = xferBusy || catchPolled;
  // One resolved result per tick (they share out.success): a spin that resolved alongside a catch result
  // is read on the next tick.
  const bool spinPolled = spinPend.active;
  // Nor on a transfer handoff tick: a pause there would cancel a transfer the host is about to submit.
  if (spinPolled && !(out->flags & (PGR_VGC_EV_CATCH_RESULT | PGR_VGC_EV_TRANSFER_READY))) {
    const uint32_t status = out->status; const int32_t error = out->error;
    tickSpinPending(in, out, now);
    if (tickPaused) { finalize(out); return PGR_VGC_OK; }
    if (catchOwnsStatus) { out->status = status; out->error = error; }
  }
  // Ludicrous fills a free lane while others (or a transfer) are busy; one lane waits until it is free.
  const std::string scanConfig = smartConfig();
  const uint32_t lanes = smartEnabled(scanConfig) ? pgr_smart_catch_lanes(smartSpeed(scanConfig)) : 1;
  const bool catchFree = lanes > 1 ? freeCatchLane(lanes) != nullptr : !catchOwnsStatus;
  const bool spinFree = !spinPolled;
  // Let an explicit map or area tap take ownership after pending requests drain.
  // Otherwise a walking Route can continually refill the worker and starve the tap.
  const bool tapQueued=pgr_map_tap_queued && pgr_map_tap_queued();
  if (!tapQueued && !(out->flags & acted) && (catchFree || spinFree)) {
    // The catch side keeps the status line while it is busy, and through a scan that could only spin
    // unless that scan starts a spin ("Pokemon caught" is not replaced by "Watching...").
    const uint32_t status = out->status; const int32_t error = out->error;
    const uint32_t before = activeCatchLanes();
    const bool spinOnly = tickScan(in, out, now, stale, catchFree, spinFree);
    const bool newCatch = activeCatchLanes() > before;
    const bool keep = (catchOwnsStatus && !newCatch) || (spinOnly && !(out->flags & PGR_VGC_EV_SPIN_ISSUED));
    if (!tickPaused && keep && out->status != PGR_VGC_ST_OFF) { out->status = status; out->error = error; }
  }
  finalize(out);
  return PGR_VGC_OK;
}

int observe(void *gui, void *target, uint64_t owner) {
  if (!installed.load(std::memory_order_acquire)) return PGR_VGC_ERR_NOT_INSTALLED;
  if (owner == 0 || owner != static_cast<uint64_t>(gettid())) return PGR_VGC_ERR_OFF_OWNER;
  uint64_t unset = 0; ownerTid.compare_exchange_strong(unset, owner);
  if (ownerTid.load() != owner) return PGR_VGC_ERR_OFF_OWNER;
  if (stopped.load()) return PGR_VGC_OK;
  if (!exactClass(gui, cfg.class_nameplate)) return PGR_VGC_OK;  // not the nameplate: ignore
  const bool wild = target && (exactClass(target, cfg.class_wild) ||
                               pgr_vgp_kind_where([&](void *k) { return exactClass(target, k); }));
  uint64_t fresh = wild ? rootNew(target) : 0;
  // Preserve the previous rooted exclusion on allocation failure. The adapter disables VGP.
  if (wild && !fresh) return PGR_VGC_ERR_MISSING_PTR;
  std::lock_guard<std::mutex> g(manualMutex);
  rootFree(manualTarget);  // root-replacement already taken before freeing the old root
  manualTarget = fresh;
  manualAt = nowMs();
  return PGR_VGC_OK;
}

int transfer_feedback(uint64_t token, uint32_t state, uint64_t owner) {
  if (!installed.load(std::memory_order_acquire)) return PGR_VGC_ERR_NOT_INSTALLED;
  if (owner == 0 || owner != static_cast<uint64_t>(gettid()) || owner != ownerTid.load()) return PGR_VGC_ERR_OFF_OWNER;
  if (state > PGR_VGC_FB_KEPT) return PGR_VGC_ERR_BAD_VERSION;
  if (!xfer.active || !xfer.handed || xfer.token != token) return PGR_VGC_OK;  // stale: ignored
  xfer.feedback = state;
  xfer.feedback_set = true;
  return PGR_VGC_OK;
}

int revoke(void) {
  if (!installed.load(std::memory_order_acquire)) return PGR_VGC_ERR_NOT_INSTALLED;
  std::lock_guard<std::mutex> g(gate);
  generationCounter.fetch_add(1);
  ACT->stop(ownerTid.load());
  return PGR_VGC_OK;
}

int stop(uint64_t owner) {
  if (!installed.load(std::memory_order_acquire)) return PGR_VGC_ERR_NOT_INSTALLED;
  stopped.store(true);
  {
    std::lock_guard<std::mutex> g(gate);
    generationCounter.fetch_add(1);
    ACT->stop(ownerTid.load());
  }
  // Root cleanup happens only on the latched owner thread; a foreign stop defers it to the owner's tick().
  if (owner != 0 && owner == static_cast<uint64_t>(gettid()) && ownerTid.load() == owner) {
    bool idle = false;
    if (busy.compare_exchange_strong(idle, true)) {
      struct BusyExit { ~BusyExit() { busy.store(false); } } exit;
      PgrVgpControllerOut scratch{};
      initOut(&scratch);
      freeAllRoots(&scratch);
      POL->reset(owner);
      publishedPhase.store(PGR_VGC_PH_NONE);
    }
  }
  return PGR_VGC_OK;
}

int sample(PgrVgpControllerSample *out) {
  if (!out) return PGR_VGC_ERR_NULL_ARG;
  out->version = PGR_VGC_SAMPLE_VERSION;
  out->size = sizeof(*out);
  out->roots = rootCount.load();
  out->phase = publishedPhase.load();
  out->status = lastStatus.load();
  out->error = lastError.load();
  out->generation = generationCounter.load();
  return PGR_VGC_OK;
}

uint64_t generation(void) { return generationCounter.load(); }

const PgrVgpControllerApi api = {PGR_VGC_API_VERSION, sizeof(PgrVgpControllerApi),
                                 install, tick, observe, transfer_feedback,
                                 revoke, stop, sample, generation};

}  // namespace

// Optional: how to read a stop's position (see the stop sweep cache). nullptr turns the cache off.
extern "C" void pgr_vgp_controller_spin_locator(int (*locator)(void *stop, double *lat, double *lon)) {
  spinLocator.store(locator, std::memory_order_release);
}

// The map scene was reloaded: the kept stop array belongs to the old one.
extern "C" void pgr_vgp_controller_spin_forget(void) { spinForget.store(true, std::memory_order_release); }

extern "C" const void *pgrazor_vgp_controller_api(uint32_t version) {
  return version == PGR_VGC_API_VERSION ? &api : nullptr;
}
extern "C" void pgr_vgp_smart_escape_status(int32_t status){smartEscapeStatus=status;}

extern "C" bool pgr_vgp_scanning(void *target){
 for(const Pending &lane:catchLanes)if(lane.active&&lane.target&&rootGet(lane.target)==target)return true;
 return false;
}
