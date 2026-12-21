// Keep costume for costume forms: event Pokemon such as the anniversary or balloon Pikachu are separate
// forms (their Costume value is none), and the Game Master marks those forms FormProto.IsCostume. This
// reads that flag from GameMasterData's per-proto table (Type -> key -> message), the same data the game
// itself loads, and caches the answer per species for forms outside the bundled table.
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"

#include <android/log.h>
#include <dlfcn.h>
#include <time.h>

#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <unordered_map>

namespace {
struct Failure { const char *where; };
void require(bool ok, const char *where) { if (!ok) throw Failure{where}; }
template <class F> F fn(const void *p) { require(p, "missing runtime export"); return reinterpret_cast<F>(const_cast<void *>(p)); }

PgrBootBinding boot{};
std::mutex g_mutex;
int g_state = 0;  // 0 not bound, 1 bound, -1 unavailable for this process
std::unordered_map<int32_t, uint64_t> g_retry_ms;  // A missing species must not block other species.
void *g_table_field = nullptr, *g_type_object = nullptr, *g_species_class = nullptr, *g_int_class = nullptr;
void *g_forms = nullptr, *g_form_of = nullptr, *g_is_costume = nullptr, *g_array = nullptr, *g_count = nullptr;  // fields (proto getters are stripped)
uintptr_t g_type_root = 0;
std::unordered_map<int32_t, std::unordered_map<int32_t, bool>> g_species;  // species -> form -> costume

uint64_t now_ms() { timespec t{}; clock_gettime(CLOCK_BOOTTIME, &t); return uint64_t(t.tv_sec) * 1000 + t.tv_nsec / 1000000; }
void *exp(const char *name) { std::string n = "il2cpp_"; n += name; void *p = dlsym(boot.handle, n.c_str()); require(p, name); return p; }
void *klass(void *o) { require(o, "null object"); return fn<void *(*)(void *)>(boot.runtime.object_get_class)(o); }
void *cls(const char *ns, const char *name) {
  const auto *api = static_cast<const PgrMetaApi *>(pgrazor_runtime_metadata_api(1));
  require(api, "metadata API");
  PgrMetaClassQuery q{}; q.version = 1; q.size = sizeof(q); q.name_space = ns; q.name = name; q.canonical_match = PGR_MD_MATCH_EXACT;
  PgrMetaClassResult out{}; require(api->resolve_class(&q, &out) == 0, name); return const_cast<void *>(out.klass);
}
std::string typename_of(void *type) {
  char *p = fn<char *(*)(void *)>(boot.meta.type_get_name)(type); require(p, "type name");
  std::string s = p; fn<void (*)(void *)>(boot.meta.mem_free)(p); return s;
}
void *method(void *k, const char *name, int count) {
  auto find = fn<void *(*)(void *, const char *, int)>(boot.meta.class_get_method_from_name);
  auto parent = fn<void *(*)(void *)>(exp("class_get_parent"));
  for (void *c = k; c; c = parent(c)) if (void *m = find(c, name, count)) return m;
  throw Failure{name};
}
void *invoke(void *m, void *o, void **args = nullptr) {
  void *ex = nullptr;
  void *v = fn<void *(*)(void *, void *, void **, void **)>(boot.runtime.runtime_invoke)(m, o, args, &ex);
  require(!ex, "managed exception");
  return v;
}
template <class T> T unbox(void *o) {
  require(o, "null result"); T v{};
  void *p = fn<void *(*)(void *)>(boot.runtime.object_unbox)(o); require(p, "boxed value");
  std::memcpy(&v, p, sizeof(v)); return v;
}
template <class T> T field_value(void *o, void *field) { T v{}; fn<void (*)(void *, void *, void *)>(boot.runtime.field_get_value)(o, field, &v); return v; }
void *field_named(void *k, const char *name) {
  void *f = fn<void *(*)(void *, const char *)>(boot.meta.class_get_field_from_name)(k, name);
  require(f && !(fn<int (*)(void *)>(boot.meta.field_get_flags)(f) & 0x10), name); return f;
}

// GameMasterData's table of loaded protos by type: DefaultDictionary<Type, Dictionary<object, IMessage>>.
void bind(void *gm) {
  auto api = static_cast<const PgrBootApi *>(pgrazor_runtime_bootstrap_api(1));
  boot.version = 1; boot.size = sizeof(boot);
  require(api && api->snapshot(&boot) == 0, "runtime unavailable");
  auto fields = fn<void *(*)(void *, void **)>(exp("class_get_fields"));
  auto parent = fn<void *(*)(void *)>(exp("class_get_parent"));
  for (void *k = klass(gm); k && !g_table_field; k = parent(k)) {
    void *iter = nullptr;
    while (void *f = fields(k, &iter)) {
      if (fn<int (*)(void *)>(boot.meta.field_get_flags)(f) & 0x10) continue;
      const std::string type = typename_of(fn<void *(*)(void *)>(boot.meta.field_get_type)(f));
      if (type.rfind("Niantic.Holoholo.Collections.DefaultDictionary<System.Type,", 0) == 0 ||
          type.rfind("Niantic.Holoholo.Collections.DefaultDictionary`2<System.Type,", 0) == 0) { g_table_field = f; break; }
    }
  }
  require(g_table_field, "proto table");
  void *settings = cls("Holoholo.Rpc", "FormSettingsProto"), *form = cls("Holoholo.Rpc", "FormProto");
  void *type = fn<void *(*)(void *)>(exp("type_get_object"))(fn<void *(*)(void *)>(boot.meta.class_get_type)(settings));
  require(type, "form settings type");
  g_type_root = fn<uintptr_t (*)(void *, int)>(boot.runtime.gchandle_new)(type, 0); require(g_type_root, "GC root");
  g_species_class = cls("Holoholo.Rpc", "HoloPokemonId"); g_int_class = cls("System", "Int32");
  g_forms = field_named(settings, "Forms"); g_form_of = field_named(form, "Form"); g_is_costume = field_named(form, "IsCostume");
}

// Loads one species' forms; false when the Game Master has no form settings for it (yet).
bool load(void *gm, int32_t species) {
  void *table = field_value<void *>(gm, g_table_field); require(table, "proto table empty");
  void *type = fn<void *(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(g_type_root);
  void *inner = nullptr; void *a[] = {type, &inner};
  if (!unbox<bool>(invoke(method(klass(table), "TryGetValue", 2), table, a)) || !inner) return false;
  void *try_get = method(klass(inner), "TryGetValue", 2);
  void *message = nullptr;
  for (void *key_class : {g_species_class, g_int_class}) {  // the key is the boxed species id
    void *key = fn<void *(*)(void *, void *)>(boot.runtime.value_box)(key_class, &species);
    void *b[] = {key, &message};
    if (unbox<bool>(invoke(try_get, inner, b)) && message) break;
    message = nullptr;
  }
  if (!message) return false;
  void *forms = field_value<void *>(message, g_forms); require(forms, "forms");
  if (!g_array) { g_array = field_named(klass(forms), "array"); g_count = field_named(klass(forms), "count"); }
  const int32_t n = field_value<int32_t>(forms, g_count);
  auto *items = static_cast<char *>(field_value<void *>(forms, g_array));
  require(n >= 0 && n <= 512 && (n == 0 || items), "forms list");
  const uint64_t capacity = n ? *reinterpret_cast<uint64_t *>(items + 0x18) : 0;  // Il2CppArray max_length
  require(uint64_t(n) <= capacity || n == 0, "forms bounds");
  std::unordered_map<int32_t, bool> known;
  for (int32_t i = 0; i < n; ++i) {
    void *entry = *reinterpret_cast<void **>(items + 0x20 + size_t(i) * sizeof(void *)); if (!entry) continue;
    known[field_value<int32_t>(entry, g_form_of)] = field_value<uint8_t>(entry, g_is_costume) == 1;
  }
  if (known.empty()) return false;
  int costumes = 0;
  for (const auto &f : known) costumes += f.second ? 1 : 0;
  __android_log_print(ANDROID_LOG_INFO, "PGRazor", "[form-costume] species %d: %d forms, %d costume", species, n, costumes);
  g_species[species].swap(known);
  return true;
}
}  // namespace

// 1: the Game Master marks this species' form a costume; 0: it does not; -1: unknown (not bound or not
// loaded yet). Call on the game thread with a live GameMasterData.
extern "C" int pgr_form_is_costume(void *gm, int32_t species, int32_t form) {
  if (!gm || species <= 0 || form <= 0) return -1;
  std::lock_guard<std::mutex> lock(g_mutex);
  if (g_state < 0) return -1;
  auto known = g_species.find(species);
  if (known != g_species.end()) {
    auto f = known->second.find(form);
    if (f != known->second.end()) return f->second ? 1 : 0;
  }
  const uint64_t now = now_ms();
  auto &retry = g_retry_ms[species];
  if (now < retry) return -1;
  retry = now + 30000;  // Retry absent entries on later catches, never revisit an earlier catch.
  try {
    if (g_state == 0) {
      bind(gm); g_state = 1;
      __android_log_print(ANDROID_LOG_INFO, "PGRazor", "[form-costume] ready");
    }
    if (!load(gm, species)) return -1;
    auto &forms = g_species[species];
    auto f = forms.find(form);
    return f == forms.end() ? -1 : (f->second ? 1 : 0);
  } catch (const Failure &failure) {
    if (g_state == 0) g_state = -1;
    __android_log_print(ANDROID_LOG_WARN, "PGRazor", "[form-costume] unavailable (%s)", failure.where);
    return -1;
  }
}
