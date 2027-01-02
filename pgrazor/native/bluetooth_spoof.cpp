#include "bluetooth_spoof.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "hook_engine.h"
#include <atomic>
#include <cstring>
#include <string>
#include <dlfcn.h>
#include <android/log.h>

namespace {
constexpr uint32_t kCoinBagActive = 45;
// BluetoothUtil's getters are inlined: callers pass the Java method name ("isEnabled", ...) to one
// private static bool(string) helper whose name is obfuscated, so that helper is what gets hooked.
using Query = bool (*)(void *, const void *);
Query original_query = nullptr;
int (*string_length)(void *) = nullptr;
const uint16_t *(*string_chars)(void *) = nullptr;
std::atomic<bool> active{false};
bool attempted = false;
uint64_t last_read = 0;

bool named(void *text, const char *ascii) {
  if (!text) return false;
  const int n = string_length(text);
  const uint16_t *c = string_chars(text);
  if (!c || n != static_cast<int>(std::strlen(ascii))) return false;
  for (int i = 0; i < n; i++) if (c[i] != static_cast<uint8_t>(ascii[i])) return false;
  return true;
}

bool hook_query(void *name, const void *method) {
  if (active.load(std::memory_order_relaxed) &&
      (named(name, "isEnabled") || named(name, "isMultipleAdvertisementSupported")))
    return true;
  return original_query(name, method);
}

std::string type_name(const PgrBootBinding &b, const void *type) {
  char *p = type ? reinterpret_cast<char *(*)(const void *)>(b.meta.type_get_name)(type) : nullptr;
  if (!p) return {};
  std::string s = p;
  reinterpret_cast<void (*)(void *)>(b.meta.mem_free)(p);
  return s;
}

// The one static bool(string) method on BluetoothUtil that is not a property getter.
const char *find_query(const PgrBootBinding &b, const void *klass) {
  auto methods = reinterpret_cast<void *(*)(const void *, void **)>(dlsym(b.handle, "il2cpp_class_get_methods"));
  auto name_of = reinterpret_cast<const char *(*)(void *)>(dlsym(b.handle, "il2cpp_method_get_name"));
  auto count = reinterpret_cast<unsigned (*)(void *)>(dlsym(b.handle, "il2cpp_method_get_param_count"));
  auto param = reinterpret_cast<const void *(*)(void *, unsigned)>(dlsym(b.handle, "il2cpp_method_get_param"));
  auto result = reinterpret_cast<const void *(*)(void *)>(dlsym(b.handle, "il2cpp_method_get_return_type"));
  if (!methods || !name_of || !count || !param || !result || !b.meta.type_get_name || !b.meta.mem_free) return nullptr;
  const char *found = nullptr;
  void *iter = nullptr;
  while (void *m = methods(klass, &iter)) {
    const char *n = name_of(m);
    if (!n || std::strncmp(n, "get_", 4) == 0 || count(m) != 1) continue;
    if (type_name(b, param(m, 0)) != "System.String" || type_name(b, result(m)) != "System.Boolean") continue;
    if (found) return nullptr;  // ambiguous
    found = n;
  }
  return found;
}

void install() {
  const auto *boot = static_cast<const PgrBootApi *>(pgrazor_runtime_bootstrap_api(1));
  const auto *api = static_cast<const PgrMetaApi *>(pgrazor_runtime_metadata_api(1));
  PgrBootBinding b{}; b.version = 1; b.size = sizeof(b);
  if (!boot || !api || boot->snapshot(&b) != 0 || !b.handle) return;
  attempted = true;
  string_length = reinterpret_cast<decltype(string_length)>(dlsym(b.handle, "il2cpp_string_length"));
  string_chars = reinterpret_cast<decltype(string_chars)>(dlsym(b.handle, "il2cpp_string_chars"));
  PgrMetaClassQuery cq{1, sizeof(cq), "Niantic.Holoholo.Pgp", "BluetoothUtil", nullptr, PGR_MD_MATCH_EXACT, 0};
  PgrMetaClassResult cls{};
  const char *name = string_length && string_chars && api->resolve_class(&cq, &cls) == 0 && cls.klass
                         ? find_query(b, cls.klass) : nullptr;
  PgrMetaMethodQuery q{};
  q.version = 1; q.size = sizeof(q); q.owner = cls.klass; q.name = name;
  q.return_type = "System.Boolean"; q.return_match = PGR_MD_MATCH_EXACT; q.param_count = 1;
  q.param_types[0] = "System.String"; q.param_match[0] = PGR_MD_MATCH_EXACT; q.is_static = 1;
  PgrMetaMethodResult r{};
  void *code = nullptr;
  bool ok = name && api->validate_method(&q, &r) == 0 && r.method;
  if (ok) std::memcpy(&code, r.method, sizeof(void *));
  PgrMetaCodeQuery c{1, sizeof(c), code, 16, nullptr, 0, 0};
  ok = ok && code && api->validate_code(&c) == 0 &&
       pgrazor_hook(code, reinterpret_cast<void *>(hook_query), reinterpret_cast<void **>(&original_query)) == 0 &&
       original_query;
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
