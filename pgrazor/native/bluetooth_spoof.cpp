#include "bluetooth_spoof.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "hook_engine.h"
#include <atomic>
#include <cstring>
#include <android/log.h>

namespace {
constexpr uint32_t kCoinBagActive = 45;
// Static and instance getters differ only in the first argument, so the hook forwards both.
using Getter = bool (*)(void *, void *);
Getter original_enabled = nullptr, original_advertising = nullptr;
std::atomic<bool> active{false};
bool attempted = false;
uint64_t last_read = 0;

bool hook_enabled(void *a, void *b) {
  return active.load(std::memory_order_relaxed) || original_enabled(a, b);
}
bool hook_advertising(void *a, void *b) {
  return active.load(std::memory_order_relaxed) || original_advertising(a, b);
}

const void *getter(const PgrMetaApi *api, const void *owner, const char *name) {
  for (uint32_t is_static = 1; is_static <= 1; is_static--) {
    PgrMetaMethodQuery q{};
    q.version = 1; q.size = sizeof(q); q.owner = owner; q.name = name;
    q.return_type = "System.Boolean"; q.return_match = PGR_MD_MATCH_EXACT; q.param_count = 0;
    q.is_static = is_static;
    PgrMetaMethodResult r{};
    if (api->validate_method(&q, &r) == 0 && r.method) return r.method;
  }
  return nullptr;
}

bool hook(const PgrMetaApi *api, const void *method, void *replacement, Getter *original) {
  void *code = nullptr;
  if (!method) return false;
  std::memcpy(&code, method, sizeof(void *));
  PgrMetaCodeQuery c{1, sizeof(c), code, 16, nullptr, 0, 0};
  return code && api->validate_code(&c) == 0 &&
         pgrazor_hook(code, replacement, reinterpret_cast<void **>(original)) == 0 && *original;
}

void install() {
  const auto *boot = static_cast<const PgrBootApi *>(pgrazor_runtime_bootstrap_api(1));
  const auto *api = static_cast<const PgrMetaApi *>(pgrazor_runtime_metadata_api(1));
  PgrBootBinding b{}; b.version = 1; b.size = sizeof(b);
  if (!boot || !api || boot->snapshot(&b) != 0) return;
  attempted = true;
  PgrMetaClassQuery cq{1, sizeof(cq), "Niantic.Holoholo.Pgp", "BluetoothUtil", nullptr, PGR_MD_MATCH_EXACT, 0};
  PgrMetaClassResult cls{};
  bool ok = api->resolve_class(&cq, &cls) == 0 && cls.klass;
  const void *enabled = ok ? getter(api, cls.klass, "get_IsBluetoothEnabled") : nullptr;
  const void *advertising = ok ? getter(api, cls.klass, "get_IsMultipleAdvertisementSupported") : nullptr;
  ok = enabled && advertising &&
       hook(api, enabled, reinterpret_cast<void *>(hook_enabled), &original_enabled) &&
       hook(api, advertising, reinterpret_cast<void *>(hook_advertising), &original_advertising);
  __android_log_print(ok ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, "PGRazor", "bluetooth-spoof: %s",
                      ok ? "installed" : "unsupported");
}
}  // namespace

void pgr_bluetooth_spoof_tick(uint64_t now_ms) {
  if (!attempted) install();
  if (now_ms - last_read < 250) return;
  last_read = now_ms;
  const auto *tr = static_cast<const PgrRuntimeTransportApi *>(pgrazor_runtime_transport_api(1));
  int on = 0;
  if (!tr || !tr->get_bool || tr->get_bool(kCoinBagActive, &on) != PGR_TRANSPORT_OK) on = 0;
  const bool next = on != 0;
  if (active.exchange(next, std::memory_order_relaxed) != next)
    __android_log_print(ANDROID_LOG_INFO, "PGRazor", "bluetooth-spoof: %s", next ? "on" : "off");
}
