#include "bulk_transfer.h"
#include "hook_engine.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "shared_metadata.h"
#include <algorithm>
#include <atomic>
#include <cstring>
#include <dlfcn.h>
#include <string>
#include <time.h>
#include <unistd.h>
#include <vector>

namespace {
using namespace pgr_bulk_transfer;

struct Failure { const char *where; };
void require(bool ok, const char *where) { if (!ok) throw Failure{where}; }
template<class F> F fn(const void *p) { require(p, "missing runtime export"); return reinterpret_cast<F>(const_cast<void*>(p)); }

PgrBootBinding boot{};
bool initialized = false, busy = false, faulted = false, hooked = false;
std::atomic<bool> enabled{false};
uint64_t owner = 0;

// Field offsets, set once before the hook is installed and read-only afterwards.
struct Offsets { size_t fort = 0, station = 0, display = 0, favorite = 0, lucky = 0, shiny = 0, temp = 0, locked = 0, locked_temp = 0; } off;
using Check = bool (*)(void *self, void *game_master, const void *method);
using MegaCheck = bool (*)(void *mega_data, void *settings, const void *method);
std::atomic<Check> original{nullptr}, original_rare{nullptr};
std::atomic<MegaCheck> original_mega{nullptr};
// Return addresses of the calls made by storage multi-select (its "special" check and TransferAllSelected).
// Only those calls are answered "no"; every other caller (gym screens, trading, the transfer warning)
// keeps the game's answer. Written once before the hooks go in, read-only afterwards.
std::vector<uintptr_t> rare_sites, mega_sites;
bool from(const std::vector<uintptr_t> &sites, const void *ret) { return std::binary_search(sites.begin(), sites.end(), reinterpret_cast<uintptr_t>(ret)); }
std::atomic<uint32_t> lifted{0};
uint32_t reported = 0;
uint64_t next_report = 0;
uint64_t clock_ms() { timespec t{}; clock_gettime(CLOCK_BOOTTIME, &t); return uint64_t(t.tv_sec) * 1000 + t.tv_nsec / 1000000; }

template<class T> T at(const void *o, size_t at_off) { T v{}; std::memcpy(&v, static_cast<const char*>(o) + at_off, sizeof(v)); return v; }
bool has_text(const void *o, size_t at_off) { const void *s = at<const void*>(o, at_off); return s && at<int32_t>(s, 0x10) > 0; }  // System.String length
bool favorite(const void *pokemon) { return !pokemon || at<uint8_t>(pokemon, off.favorite) != 0; }

// Runs on the Unity thread for every Pokemon the storage multi-select asks about.
bool hook_is_selection_disabled(void *self, void *game_master, const void *method) {
  const Check orig = original.load(std::memory_order_acquire);
  if (!orig) return true;
  const bool disabled = orig(self, game_master, method);
  if (!enabled.load(std::memory_order_acquire)) return disabled;
  Facts f;
  f.disabled = disabled;
  f.favorite = favorite(self);
  if (f.favorite || !disabled) return selection_disabled(f);
  f.deployed = has_text(self, off.fort) || has_text(self, off.station);
  f.lucky = at<uint8_t>(self, off.lucky) != 0;
  const void *display = at<const void*>(self, off.display);
  if (display) {
    f.shiny = at<uint8_t>(display, off.shiny) != 0;
    f.mega = at<int32_t>(display, off.temp) != 0 || (at<uint8_t>(display, off.locked) != 0 && at<int32_t>(display, off.locked_temp) != 0);
  }
  if (selection_disabled(f)) return true;
  lifted.fetch_add(1, std::memory_order_relaxed);
  return false;
}

// PokemonProto.IsLegendaryOrMythicOrUltraBeast: "no" for storage multi-select only.
__attribute__((noinline)) bool hook_is_rare(void *self, void *game_master, const void *method) {
  const void *ret = __builtin_return_address(0);
  if (enabled.load(std::memory_order_acquire) && from(rare_sites, ret) && !favorite(self)) {
    lifted.fetch_add(1, std::memory_order_relaxed);
    return false;
  }
  const Check orig = original_rare.load(std::memory_order_acquire);
  return orig ? orig(self, game_master, method) : false;
}
// PokemonMegaLevelsExt.HasMegaLevel: "no" for storage multi-select only.
__attribute__((noinline)) bool hook_has_mega_level(void *mega_data, void *settings, const void *method) {
  const void *ret = __builtin_return_address(0);
  if (enabled.load(std::memory_order_acquire) && from(mega_sites, ret)) { lifted.fetch_add(1, std::memory_order_relaxed); return false; }
  const MegaCheck orig = original_mega.load(std::memory_order_acquire);
  return orig ? orig(mega_data, settings, method) : false;
}

const PgrRuntimeTransportApi *transport() { return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1)); }
void event(const std::string &message) {
  auto tr = transport();
  if (!tr) return;
  PgrRuntimeTransportString s[] = {{"bulk-transfer", 13}, {message.c_str(), uint32_t(message.size())}};
  tr->emit(19, nullptr, 0, s, 2);
}
bool configured() {
  auto tr = transport();
  PgrRuntimeTransportSample a{};
  char s[16]{};
  uint32_t n = 0;
  if (!tr || tr->sample(&a) || !a.snapshot_fresh || a.fault || tr->get_string(31, s, sizeof(s) - 1, &n) || n >= sizeof(s)) return false;
  s[n] = 0;
  return parse(s);
}

void *cls(const char *ns, const char *name) {
  const auto *api = static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));
  require(api && api->resolve_class, "metadata API");
  PgrMetaClassQuery q{}; q.version = 1; q.size = sizeof(q); q.name_space = ns; q.name = name; q.canonical_match = PGR_MD_MATCH_EXACT;
  PgrMetaClassResult out{};
  require(api->resolve_class(&q, &out) == 0 && out.klass, name);
  return const_cast<void*>(out.klass);
}
std::string typename_of(void *type) {
  char *p = fn<char*(*)(void*)>(boot.meta.type_get_name)(type);
  require(p, "type name");
  std::string s = p;
  fn<void(*)(void*)>(boot.meta.mem_free)(p);
  return s;
}
size_t offset_of(void *k, const char *name, const char *type) {
  void *f = fn<void*(*)(void*, const char*)>(boot.meta.class_get_field_from_name)(k, name);
  require(f, name);
  require(typename_of(fn<void*(*)(void*)>(boot.meta.field_get_type)(f)) == type, name);
  require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f) & 0x10), name);  // not static
  void *get_offset = dlsym(boot.handle, "il2cpp_field_get_offset");
  require(get_offset, "field offsets");
  const size_t o = fn<size_t(*)(void*)>(get_offset)(f);
  require(o >= 0x10 && o < 0x1000, name);
  return o;
}

void *code_of(void *method, const char *name) {
  require(method, name);
  void *code = nullptr;
  std::memcpy(&code, method, sizeof(void*));  // MethodInfo.methodPointer
  require(code, name);
  const auto *api = static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));
  require(api && api->validate_code, "metadata API");
  PgrMetaCodeQuery cq{1, sizeof(cq), code, 16, nullptr, 0, 0};
  require(api->validate_code(&cq) == 0, name);
  return code;
}
// Every direct call (BL) to target made by the methods of the given classes. A class's methods are laid out
// together, so each method is scanned up to the next method of its class (at most 8 KiB).
std::vector<uintptr_t> call_sites(const std::vector<void*> &classes, uintptr_t target) {
  void *get_methods = dlsym(boot.handle, "il2cpp_class_get_methods");
  require(get_methods, "method lists");
  std::vector<uintptr_t> starts;
  for (void *k : classes) {
    void *iter = nullptr;
    while (void *m = fn<void*(*)(void*, void**)>(get_methods)(k, &iter)) {
      void *code = nullptr;
      std::memcpy(&code, m, sizeof(void*));
      if (code) starts.push_back(reinterpret_cast<uintptr_t>(code));
    }
  }
  std::sort(starts.begin(), starts.end());
  starts.erase(std::unique(starts.begin(), starts.end()), starts.end());
  std::vector<uintptr_t> sites;
  for (size_t i = 0; i < starts.size(); ++i) {
    const uintptr_t begin = starts[i];
    const uintptr_t end = std::min<uintptr_t>(i + 1 < starts.size() ? starts[i + 1] : begin + 0x2000, begin + 0x2000);
    for (uintptr_t a = begin; a + 4 <= end; a += 4) {
      uint32_t w = 0;
      std::memcpy(&w, reinterpret_cast<const void*>(a), 4);
      if ((w & 0xFC000000u) != 0x94000000u) continue;  // BL imm26
      int64_t imm = int64_t(w & 0x03FFFFFFu);
      if (imm & 0x02000000) imm -= 0x04000000;
      if (a + uintptr_t(imm * 4) == target) sites.push_back(a + 4);
    }
  }
  std::sort(sites.begin(), sites.end());
  return sites;
}

void install() {
  void *pokemon = cls("Holoholo.Rpc", "PokemonProto");
  void *display = cls("Holoholo.Rpc", "PokemonDisplayProto");
  Offsets o;
  o.fort = offset_of(pokemon, "deployedFortId_", "System.String");
  o.station = offset_of(pokemon, "deployedStationId_", "System.String");
  o.display = offset_of(pokemon, "pokemonDisplay_", "Holoholo.Rpc.PokemonDisplayProto");
  o.favorite = offset_of(pokemon, "favorite_", "System.Boolean");
  o.lucky = offset_of(pokemon, "isLucky_", "System.Boolean");
  o.shiny = offset_of(display, "Shiny", "System.Boolean");
  o.temp = offset_of(display, "CurrentTempEvolution", "Holoholo.Rpc.HoloTemporaryEvolutionId");
  o.locked = offset_of(display, "TempEvolutionIsLocked", "System.Boolean");
  o.locked_temp = offset_of(display, "LockedTempEvolution", "Holoholo.Rpc.HoloTemporaryEvolutionId");
  off = o;
  auto method = [](void *k, const char *name, int argc) { return fn<void*(*)(void*, const char*, int)>(boot.meta.class_get_method_from_name)(k, name, argc); };
  void *disabled_code = code_of(method(pokemon, "IsSelectionDisabled", 1), "IsSelectionDisabled");
  void *rare_code = code_of(method(pokemon, "IsLegendaryOrMythicOrUltraBeast", 1), "IsLegendaryOrMythicOrUltraBeast");
  void *mega_code = code_of(method(cls("Niantic.Holoholo.Services", "PokemonMegaLevelsExt"), "HasMegaLevel", 2), "HasMegaLevel");
  const std::vector<void*> storage = {cls("Niantic.Holoholo.UI", "PokemonInventoryMultiSelect"), cls("Niantic.Holoholo.UI", "PokemonInventoryListLine")};
  rare_sites = call_sites(storage, reinterpret_cast<uintptr_t>(rare_code));
  mega_sites = call_sites(storage, reinterpret_cast<uintptr_t>(mega_code));
  require(!rare_sites.empty(), "legendary check calls in storage");
  void *orig = nullptr;
  require(pgrazor_hook(disabled_code, reinterpret_cast<void*>(hook_is_selection_disabled), &orig) == 0 && orig, "IsSelectionDisabled hook");
  original.store(reinterpret_cast<Check>(orig), std::memory_order_release);
  hooked = true;
  orig = nullptr;
  if (pgrazor_hook(rare_code, reinterpret_cast<void*>(hook_is_rare), &orig) == 0 && orig) original_rare.store(reinterpret_cast<Check>(orig), std::memory_order_release);
  else event("Legendary check hook failed");
  orig = nullptr;
  if (!mega_sites.empty() && pgrazor_hook(mega_code, reinterpret_cast<void*>(hook_has_mega_level), &orig) == 0 && orig) original_mega.store(reinterpret_cast<MegaCheck>(orig), std::memory_order_release);
  else event("Mega level hook not installed");
  event("Hooks in; storage calls: " + std::to_string(rare_sites.size()) + " legendary, " + std::to_string(mega_sites.size()) + " Mega level");
}
}  // namespace

void pgr_bulk_transfer_tick(uint64_t tid, const PgrSharedMetadataOutput *) {
  if (busy || faulted || !tid || tid != uint64_t(gettid()) || (owner && owner != tid)) return;
  struct Guard { Guard() { busy = true; } ~Guard() { busy = false; } } guard;
  const bool on = configured();
  if (!on) {
    if (enabled.exchange(false, std::memory_order_acq_rel)) event("Off");
    return;
  }
  if (enabled.load(std::memory_order_acquire)) {
    // Diagnostics: how many multi-select checks were lifted, at most every 2 s.
    const uint32_t n = lifted.load(std::memory_order_relaxed);
    const uint64_t now = clock_ms();
    if (n != reported && now >= next_report) { reported = n; next_report = now + 2000; event("Allowed " + std::to_string(n) + " checks"); }
    return;
  }
  try {
    if (!initialized) {
      const auto *api = static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));
      boot.version = 1; boot.size = sizeof(boot);
      if (!api || api->snapshot(&boot) != 0) return;
      owner = tid;
      initialized = true;
    }
    require(fn<void*(*)()>(boot.runtime.thread_current)() != nullptr, "owner thread not attached");
    if (!hooked) install();
    enabled.store(true, std::memory_order_release);
    event("On");
  } catch (const Failure &f) {
    faulted = true;
    enabled.store(false, std::memory_order_release);
    event(std::string("Unavailable: ") + f.where);
  } catch (...) {
    faulted = true;
    enabled.store(false, std::memory_order_release);
    event("Unavailable after an unexpected error");
  }
}

void pgr_bulk_transfer_stop(uint64_t) {
  enabled.store(false, std::memory_order_release);
}
