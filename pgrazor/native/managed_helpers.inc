// Generic il2cpp helpers over the runtime bootstrap binding, shared by auto_raid.cpp and map_catch.cpp.
// Included inside each file's anonymous namespace (after `using namespace pgr_shared_meta;`), so each
// file has its own copy and its own `boot` and `md`, filled in by its own tick.
struct Failure {
    std::string where;
};

void require(bool ok, const char* where) {
    if (!ok) throw Failure{where};
}

template <class F>
F fn(const void* p) {
    require(p != nullptr, "missing runtime export");
    return reinterpret_cast<F>(const_cast<void*>(p));
}

PgrBootBinding boot{};
const PgrSharedMetadataOutput* md = nullptr;

int64_t test_clock_override_ms = 0;

int64_t clock_ms() {
    if (test_clock_override_ms > 0) return test_clock_override_ms;
    timespec t{};
    if (clock_gettime(CLOCK_BOOTTIME, &t) != 0) {
        clock_gettime(CLOCK_MONOTONIC, &t);
    }
    return static_cast<int64_t>(t.tv_sec) * 1000LL + static_cast<int64_t>(t.tv_nsec) / 1000000LL;
}

// RAII GC root wrapper — never retain raw managed pointers across ticks or safepoints.
struct Root {
    uintptr_t h = 0;
    Root() = default;
    explicit Root(void* v) {
        if (v) {
            h = fn<uintptr_t (*)(void*, int)>(boot.runtime.gchandle_new)(v, 0);
            require(h != 0, "GC root allocation failed");
        }
    }
    Root(const Root&) = delete;
    Root& operator=(const Root&) = delete;
    Root(Root&& r) noexcept : h(r.h) { r.h = 0; }
    Root& operator=(Root&& r) noexcept {
        if (this != &r) {
            reset();
            h = r.h;
            r.h = 0;
        }
        return *this;
    }
    ~Root() { reset(); }
    void reset() {
        if (h) {
            uintptr_t old = h;
            h = 0;
            if (boot.runtime.gchandle_free) {
                reinterpret_cast<void (*)(uintptr_t)>(boot.runtime.gchandle_free)(old);
            }
        }
    }
    void* get() const {
        return (h && boot.runtime.gchandle_get_target)
                   ? reinterpret_cast<void* (*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h)
                   : nullptr;
    }
    explicit operator bool() const { return get() != nullptr; }
};

const PgrRuntimeTransportApi* transport() {
    return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
}

std::string json_quote(const std::string& s) {
    std::string out = "\"";
    for (unsigned char c : s) {
        if (c == '"' || c == '\\') out += '\\';
        if (c >= 32) out += static_cast<char>(c);
    }
    out += '"';
    return out;
}

// --- Real IL2CPP Reflection Implementation ---
void* exp_sym(const char* name) {
    std::string full = std::string("il2cpp_") + name;
    void* p = boot.handle ? dlsym(boot.handle, full.c_str()) : nullptr;
    require(p != nullptr, name);
    return p;
}

void* obj_klass(void* o) {
    require(o != nullptr, "null managed object");
    return fn<void* (*)(void*)>(boot.runtime.object_get_class)(o);
}

std::string klass_name_of(void* k) {
    require(k != nullptr, "null class");
    const char* s = fn<const char* (*)(void*)>(exp_sym("class_get_name"))(k);
    return s ? std::string(s) : std::string();
}

std::string obj_class_name(void* o) {
    return klass_name_of(obj_klass(o));
}

void* resolve_class_optional(const char* ns, const char* name) {
    static std::map<std::string, void*> cache;
    const std::string key = std::string(ns ? ns : "") + "." + (name ? name : "");
    auto it = cache.find(key);
    if (it != cache.end()) return it->second;

    const auto* api = static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));
    require(api != nullptr, "metadata API unavailable");
    PgrMetaClassQuery q{};
    q.version = 1;
    q.size = sizeof(q);
    q.name_space = ns;
    q.name = name;
    q.canonical_match = PGR_MD_MATCH_EXACT;
    PgrMetaClassResult out{};
    if (api->resolve_class(&q, &out) != 0 || !out.klass) {
        return nullptr;
    }
    void* k = const_cast<void*>(out.klass);
    cache[key] = k;
    return k;
}

void* resolve_class(const char* ns, const char* name) {
    void* k = resolve_class_optional(ns, name);
    if(!k)throw Failure{std::string(ns)+"."+name+" class unavailable"};
    return k;
}

std::string type_name_of(const void* type) {
    require(type != nullptr, "null type");
    char* p = fn<char* (*)(const void*)>(boot.meta.type_get_name)(type);
    require(p != nullptr, "type_get_name failed");
    std::string s(p);
    fn<void (*)(void*)>(boot.meta.mem_free)(p);
    return s;
}

void* find_method_in_hierarchy(void* k, const char* name, int argc) {
    auto get_m = fn<void* (*)(void*, const char*, int)>(boot.meta.class_get_method_from_name);
    auto get_p = fn<void* (*)(void*)>(exp_sym("class_get_parent"));
    for (int depth = 0; k && depth < 16; ++depth, k = get_p(k)) {
        if (void* m = get_m(k, name, argc)) {
            if (fn<unsigned (*)(void*)>(boot.meta.method_get_param_count)(m) == static_cast<unsigned>(argc)) {
                return m;
            }
        }
    }
    return nullptr;
}

void* require_method(void* k, const char* name, int argc) {
    void* m = find_method_in_hierarchy(k, name, argc);
    if(!m)throw Failure{klass_name_of(k)+"."+name+" ("+std::to_string(argc)+" arguments) unavailable"};
    return m;
}

void* invoke_method(void* m, void* obj, void** args = nullptr) {
    require(m != nullptr, "null method");
    void* ex = nullptr;
    void* res = fn<void* (*)(void*, void*, void**, void**)>(boot.runtime.runtime_invoke)(m, obj, args, &ex);
    if(ex){
        Root exception(ex);
        const char* name=fn<const char*(*)(void*)>(boot.meta.method_get_name)(m);
        void* declaring=fn<void*(*)(void*)>(boot.meta.method_get_class)(m);
        char detail[512]{};
        auto format=reinterpret_cast<void(*)(void*,char*,int)>(dlsym(boot.handle,"il2cpp_format_exception"));
        if(format)format(exception.get(),detail,sizeof(detail));
        throw Failure{klass_name_of(declaring)+"."+(name?name:"?")+" threw: "+(detail[0]?detail:"managed exception")};
    }
    return res;
}

void* call_obj(void* obj, const char* name, int argc = 0, void** args = nullptr) {
    return invoke_method(require_method(obj_klass(obj), name, argc), obj, args);
}

template <class T>
T unbox_val(void* boxed) {
    require(boxed != nullptr, "null boxed value");
    void* klass=obj_klass(boxed);int alignment=0;
    require(fn<bool(*)(void*)>(boot.meta.class_is_valuetype)(klass) &&
            fn<int(*)(void*,int*)>(boot.meta.class_value_size)(klass,&alignment)==sizeof(T),"Boxed return type size mismatch");
    void* p = fn<void* (*)(void*)>(boot.runtime.object_unbox)(boxed);
    require(p != nullptr, "object_unbox failed");
    T v{};
    std::memcpy(&v, p, sizeof(T));
    return v;
}

std::string read_managed_string(void* str_obj) {
    if (!str_obj) return {};
    require(obj_klass(str_obj) == resolve_class("System", "String"), "expected System.String");
    int len = fn<int (*)(void*)>(exp_sym("string_length"))(str_obj);
    require(len >= 0 && len <= 1024, "string length out of bounds");
    const uint16_t* chars = fn<const uint16_t* (*)(void*)>(boot.runtime.string_chars)(str_obj);
    std::string out;
    out.reserve(static_cast<size_t>(len));
    for (int i = 0; i < len; ++i) {
        uint32_t c = chars[i];
        if (c >= 0xd800 && c < 0xdc00 && i + 1 < len && chars[i + 1] >= 0xdc00 && chars[i + 1] < 0xe000) {
            c = 0x10000 + ((c - 0xd800) << 10) + (chars[i + 1] - 0xdc00);
            ++i;
        } else if (c >= 0xd800 && c < 0xe000) {
            c = 0xfffd;
        }
        if (c < 0x80) {
            out += static_cast<char>(c);
        } else if (c < 0x800) {
            out += static_cast<char>(0xc0 | (c >> 6));
            out += static_cast<char>(0x80 | (c & 63));
        } else if (c < 0x10000) {
            out += static_cast<char>(0xe0 | (c >> 12));
            out += static_cast<char>(0x80 | ((c >> 6) & 63));
            out += static_cast<char>(0x80 | (c & 63));
        } else {
            out += static_cast<char>(0xf0 | (c >> 18));
            out += static_cast<char>(0x80 | ((c >> 12) & 63));
            out += static_cast<char>(0x80 | ((c >> 6) & 63));
            out += static_cast<char>(0x80 | (c & 63));
        }
    }
    return out;
}

[[maybe_unused]] void* find_field_by_type_and_offset(void* k, const char* expected_type, size_t expected_offset = 0) {
    const std::string owner_name=klass_name_of(k);
    auto get_fields = fn<void* (*)(void*, void**)>(exp_sym("class_get_fields"));
    auto get_flags  = fn<int (*)(void*)>(boot.meta.field_get_flags);
    auto get_type   = fn<void* (*)(void*)>(boot.meta.field_get_type);
    auto get_offset = fn<size_t (*)(void*)>(boot.meta.field_get_offset);
    auto get_parent = fn<void* (*)(void*)>(exp_sym("class_get_parent"));

    void* matched = nullptr;
    int match_count = 0;
    for (int depth = 0; k && depth < 12; ++depth, k = get_parent(k)) {
        void* iter = nullptr;
        while (void* f = get_fields(k, &iter)) {
            if (get_flags(f) & 0x10) continue; // skip static fields
            const std::string tname = type_name_of(get_type(f));
            if (tname != expected_type) continue;
            if (expected_offset != 0 && get_offset(f) != expected_offset) continue;
            matched = f;
            ++match_count;
        }
        if (match_count == 1) return matched;
    }
    if(match_count!=1||!matched)throw Failure{owner_name+" field type "+expected_type+" at offset "+std::to_string(expected_offset)+" unavailable or ambiguous"};
    return matched;
}

void* find_field_by_name_checked(void* k, const char* field_name, const char* expected_type = nullptr) {
    const std::string owner_name=klass_name_of(k);
    auto get_field  = fn<void* (*)(void*, const char*)>(boot.meta.class_get_field_from_name);
    auto get_flags  = fn<int (*)(void*)>(boot.meta.field_get_flags);
    auto get_type   = fn<void* (*)(void*)>(boot.meta.field_get_type);
    auto get_parent = fn<void* (*)(void*)>(exp_sym("class_get_parent"));

    for (int depth = 0; k && depth < 12; ++depth, k = get_parent(k)) {
        if (void* f = get_field(k, field_name)) {
            require((get_flags(f) & 0x10) == 0, field_name);
            if (expected_type) {
                const auto actual=type_name_of(get_type(f));
                if(actual!=expected_type)throw Failure{owner_name+"."+field_name+" type mismatch: expected "+expected_type+", got "+actual};
            }
            return f;
        }
    }
    throw Failure{owner_name+"."+field_name+" field unavailable"};
    return nullptr;
}

template <class T>
T read_field_val(void* obj, void* field_info) {
    require(obj != nullptr && field_info != nullptr, "null field read");
    T v{};
    fn<void (*)(void*, void*, void*)>(boot.runtime.field_get_value)(obj, field_info, &v);
    return v;
}

int read_enum_literal(void* enum_klass, const char* literal_name) {
    void* f = fn<void* (*)(void*, const char*)>(boot.meta.class_get_field_from_name)(enum_klass, literal_name);
    require(f != nullptr, literal_name);
    require((fn<int (*)(void*)>(boot.meta.field_get_flags)(f) & 0x8050) == 0x8050, literal_name);
    int v = 0;
    fn<void (*)(void*, void*)>(boot.runtime.field_static_get_value)(f, &v);
    return v;
}

bool unity_obj_alive(void* obj) {
    if (!obj) return false;
    Root rooted(obj);
    void* unity_class=resolve_class("UnityEngine","Object");
    if (!fn<bool(*)(void*,void*)>(boot.meta.class_is_assignable_from)(unity_class,obj_klass(rooted.get()))) return false;
    void* alive_m = (md && md->methods[5])
                        ? const_cast<void*>(md->methods[5])
                        : require_method(resolve_class("UnityEngine", "Object"), "op_Implicit", 1);
    void* args[] = {rooted.get()};
    return unbox_val<bool>(invoke_method(alive_m, nullptr, args));
}

Root type_object_of(void* klass) {
    void* t = fn<void* (*)(void*)>(boot.meta.class_get_type)(klass);
    require(t != nullptr, "class_get_type");
    return Root(fn<void* (*)(void*)>(exp_sym("type_get_object"))(t));
}

Root resolve_di_service(const char* ns, const char* name) {
    require(md != nullptr, "shared metadata unavailable");
    void* map_k   = const_cast<void*>(md->opt_handles[H_IL_MAP]);
    void* find_m  = const_cast<void*>(md->opt_handles[H_IL_FIND_M]);
    void* cont_m  = const_cast<void*>(md->opt_handles[H_IL_CONTAINER_M]);
    void* res_m   = const_cast<void*>(md->opt_handles[H_IL_RESOLVE_M]);
    require(map_k && find_m && cont_m && res_m, "DI container lookup handles missing");

    Root map_ctx(pgr_scene_map(map_k, find_m));
    if (!map_ctx || !unity_obj_alive(map_ctx.get())) return {};

    Root container(invoke_method(cont_m, map_ctx.get()));
    if (!container) return {};

    Root target_type = type_object_of(resolve_class(ns, name));
    void* res_args[] = {target_type.get()};
    return Root(invoke_method(res_m, container.get(), res_args));
}


void* map_method_return_type(void* m) {
    return fn<void* (*)(void*)>(exp_sym("method_get_return_type"))(m);
}

void* map_method_param_type(void* m, uint32_t idx) {
    return fn<void* (*)(void*, uint32_t)>(exp_sym("method_get_param"))(m, idx);
}

void* require_map_method(void* k,
                         const char* name,
                         int argc,
                         const char* ret_type,
                         const char* p0 = nullptr,
                         const char* p1 = nullptr) {
    const std::string owner=klass_name_of(k);
    auto methods=fn<void*(*)(void*,void**)>(exp_sym("class_get_methods"));
    auto method_name=fn<const char*(*)(void*)>(boot.meta.method_get_name);
    auto param_count=fn<uint32_t(*)(void*)>(exp_sym("method_get_param_count"));
    auto parent=fn<void*(*)(void*)>(exp_sym("class_get_parent"));
    for(int depth=0;k&&depth<12;++depth,k=parent(k)){
        void* iter=nullptr;void* found=nullptr;
        while(void* m=methods(k,&iter)){
            const char* n=method_name(m);
            if(!n||std::strcmp(n,name)||param_count(m)!=static_cast<uint32_t>(argc))continue;
            if(ret_type&&type_name_of(map_method_return_type(m))!=ret_type)continue;
            if(p0&&(argc<1||type_name_of(map_method_param_type(m,0))!=p0))continue;
            if(p1&&(argc<2||type_name_of(map_method_param_type(m,1))!=p1))continue;
            require(!found,"Ambiguous raid method signature");found=m;
        }
        if(found)return found;
    }
    throw Failure{owner+"."+name+" signature unavailable"};
}

std::string real_read_account_id() {
    Root player = resolve_di_service("Niantic.Holoholo", "IPlayerService");
    require(bool(player), "PlayerService unavailable");
    void* m = require_map_method(obj_klass(player.get()), "get_PlayerId", 0, "System.String");
    Root id_str(invoke_method(m, player.get(), nullptr));
    std::string id = read_managed_string(id_str.get());
    require(!id.empty(), "Player account ID unavailable");
    return id;
}


// Resolve a Holoholo.Rpc.Item enum literal, returning -1 when absent. Never throws (soft).
int32_t item_literal_opt(const char* name) {
    void* item_k = resolve_class_optional("Holoholo.Rpc", "Item");
    if (!item_k) return -1;
    void* f = fn<void* (*)(void*, const char*)>(boot.meta.class_get_field_from_name)(item_k, name);
    if (!f) return -1;
    if ((fn<int (*)(void*)>(boot.meta.field_get_flags)(f) & 0x8050) != 0x8050) return -1;
    int32_t v = 0;
    fn<void (*)(void*, void*)>(boot.runtime.field_static_get_value)(f, &v);
    return v;
}
