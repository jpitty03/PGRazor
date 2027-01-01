// PGRazor injection bootstrap payload.
//
// Small shared library the injector remote-dlopens into the running game. Its exported entry
// validates the config and spawns one detached thread, then returns while the injector is
// still in control. The thread boots the PGRazor Java side through the JVM that already
// exists in the game: it finds the application class loader, loads the staged mod dex with a
// DexClassLoader and calls dev.pgrazor.RootedEntry.startExternal(...) with the staged dex and
// native payload bytes -- the exact same bootstrap the Zygisk loader performs, minus the
// before-ActivityThread timing. Everything downstream (native runtime, panel, overlays) is
// unchanged.
#include "pgrazor-inject.h"

#include <jni.h>
#include <pthread.h>
#include <dlfcn.h>
#include <elf.h>
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>
#include <stdarg.h>
#include <signal.h>
#include <time.h>
#include <ucontext.h>

#if defined(__x86_64__)
#  ifndef REG_RIP
#    define REG_RIP 16
#    define REG_RSP 15
#  endif
#endif

static PgrazorInjectConfig g_config;
static PgrazorInjectReport g_report;
/* The config's path strings live in the injector's scratch mmap, which it munmaps the moment
   the remote bootstrap call returns -- long before this detached thread reads them. Reading the
   freed strings later showed up as "staged files unreadable" (fopen() on freed memory fails),
   and later as a crash in vsnprintf once the game's allocator reused the region. Copy them
   into our own .bss synchronously in the entry point, while the scratch is still mapped. */
static char g_dex_path[512];
static char g_payload_path[512];
static char g_data_dir[512];

static void blog(const char *fmt, ...);

static uint8_t *read_file(const char *path, size_t *size) {
    blog("read_file: open(\"%s\")\n", path ? path : "(null)");
    FILE *input = fopen(path, "rb");
    if (!input) {
        blog("read_file: fopen failed errno=%d (%s)\n", errno, strerror(errno));
        return NULL;
    }
    fseek(input, 0, SEEK_END);
    long length = ftell(input);
    fseek(input, 0, SEEK_SET);
    if (length <= 0 || length > (64L * 1024 * 1024)) {
        blog("read_file: bad size %ld\n", length);
        fclose(input);
        return NULL;
    }
    uint8_t *bytes = malloc((size_t)length);
    if (!bytes || fread(bytes, 1, (size_t)length, input) != (size_t)length) {
        blog("read_file: alloc/read failed errno=%d (%s)\n", errno, strerror(errno));
        free(bytes); fclose(input); return NULL;
    }
    fclose(input);
    *size = (size_t)length;
    blog("read_file: ok %ld bytes\n", length);
    return bytes;
}

static jbyteArray to_byte_array(JNIEnv *env, const uint8_t *bytes, size_t size) {
    jbyteArray array = (*env)->NewByteArray(env, (jsize)size);
    if (array) (*env)->SetByteArrayRegion(env, array, 0, (jsize)size, (const jbyte *)bytes);
    return array;
}

static void note(JNIEnv *env, const char *message) {
    jclass cls = (*env)->FindClass(env, "android/util/Log");
    if (!cls) return;
    jmethodID method = (*env)->GetStaticMethodID(env, cls, "i",
        "(Ljava/lang/String;Ljava/lang/String;)I");
    if (!method) return;
    (*env)->CallStaticIntMethod(env, cls, method, (*env)->NewStringUTF(env, "PGRazor-Inject"),
                                (*env)->NewStringUTF(env, message));
}

/* Diagnostic trail, gated behind the same "debug" marker file the Java side uses for
   entry.log/trace.log: a normal injection writes no log at all, so nothing in a
   world-readable folder advertises what we are doing. The marker lives under the game's
   data dir, which only the game and root can read. */
static int g_log_enabled = -1;
static int logging_enabled(void) {
    if (g_log_enabled < 0) {
        char marker[600];
        const char *base = g_data_dir[0] ? g_data_dir : "/data/data/com.nianticlabs.pokemongo";
        snprintf(marker, sizeof(marker), "%s/code_cache/pgrazor-root/debug", base);
        g_log_enabled = access(marker, F_OK) == 0 ? 1 : 0;
    }
    return g_log_enabled;
}

/* Best-effort: failures are ignored. Logs land in the game's own cache, not in
   /data/local/tmp, so a stray log file is never world-writable or tamperable. */
static void blog(const char *fmt, ...) {
    if (!logging_enabled()) return;
    char line[512];
    va_list ap;
    va_start(ap, fmt);
    int len = vsnprintf(line, sizeof(line), fmt, ap);
    va_end(ap);
    if (len <= 0) return;
    char path[600];
    const char *base = g_data_dir[0] ? g_data_dir : "/data/data/com.nianticlabs.pokemongo";
    snprintf(path, sizeof(path), "%s/cache/pgrazor-bootstrap.log", base);
    int fd = open(path, O_WRONLY | O_CREAT | O_APPEND, 0600);
    if (fd >= 0) {
        ssize_t written = write(fd, line, (size_t)len);
        (void)written;
        close(fd);
    }
}

/* Linker-free symbol resolution. Finds `lib_fragment` in our own address space via
   /proc/self/maps, then walks its PT_DYNAMIC tables (.gnu.hash with a linear-scan
   fallback) to return the absolute address of `symname`. Works even when the calling
   linker namespace would refuse to dlopen the library. */
static void *elf_lookup_mapped(const char *lib_fragment, const char *symname) {
    FILE *maps = fopen("/proc/self/maps", "re");
    char line[512];
    /* Collect every mapping whose path matches. On MuMu the same system library can be
       mapped twice: the native x86_64 image (executable) and the ARM translation copy
       under /system/lib64/<abi>/nb/ (read-only data -- the translator executes it via
       fault-driven interpretation, so calling into it while a ptracer swallows the
       SIGSEGV stops fails). Prefer the file that owns an r-xp mapping; base = its
       lowest mapping (the ELF header at file offset 0). */
    struct { uintptr_t start; int exec; char path[240]; } entries[64];
    size_t n = 0;
    while (maps && fgets(line, sizeof(line), maps)) {
        if (!strstr(line, lib_fragment)) continue;
        char *path = strchr(line, '/');
        if (!path || n >= 64) continue;
        uintptr_t start = (uintptr_t)strtoull(line, NULL, 16);
        /* perms is the second field; an 'x' there marks an executable segment */
        char *first_space = strchr(line, ' ');
        int exec = (first_space && strchr(first_space, 'x')) ? 1 : 0;
        entries[n].start = start;
        entries[n].exec = exec;
        snprintf(entries[n].path, sizeof(entries[n].path), "%s", path);
        n++;
    }
    if (maps) fclose(maps);
    if (!n) { blog("elf_lookup: %s not mapped\n", lib_fragment); return NULL; }
    uintptr_t base = 0;
    for (size_t i = 0; i < n && !base; i++) {
        if (!entries[i].exec) continue;
        for (size_t j = 0; j < n; j++)
            if (strcmp(entries[j].path, entries[i].path) == 0 &&
                (!base || entries[j].start < base))
                base = entries[j].start;
    }
    if (!base) {
        for (size_t i = 0; i < n; i++)
            if (!base || entries[i].start < base) base = entries[i].start;
    }
    blog("elf_lookup: %s base=%lx (%zu mappings)\n", lib_fragment, (unsigned long)base, n);

    const Elf64_Ehdr *eh = (const Elf64_Ehdr *)base;
    if (eh->e_ident[EI_MAG0] != ELFMAG0 || eh->e_ident[EI_MAG1] != ELFMAG1 ||
        eh->e_ident[EI_MAG2] != ELFMAG2 || eh->e_ident[EI_MAG3] != ELFMAG3) {
        blog("elf_lookup: bad magic at %lx\n", (unsigned long)base);
        return NULL;
    }
    const Elf64_Phdr *ph = (const Elf64_Phdr *)(base + eh->e_phoff);
    const Elf64_Dyn *dyn = NULL;
    for (int i = 0; i < eh->e_phnum; i++)
        if (ph[i].p_type == PT_DYNAMIC) {
            dyn = (const Elf64_Dyn *)(base + ph[i].p_vaddr);
            break;
        }
    if (!dyn) { blog("elf_lookup: no PT_DYNAMIC\n"); return NULL; }

    const char *strtab = NULL;
    const Elf64_Sym *symtab = NULL;
    /* d_un.d_ptr holds link-time vaddrs, not runtime addresses: for a PIE they are offsets
       from the load base. Add the base -- using them raw made strtab point near NULL. */
    for (const Elf64_Dyn *d = dyn; d->d_tag != DT_NULL; d++) {
        switch (d->d_tag) {
            case DT_STRTAB: strtab = (const char *)(base + d->d_un.d_ptr); break;
            case DT_SYMTAB: symtab = (const Elf64_Sym *)(base + d->d_un.d_ptr); break;
        }
    }
    if (!strtab || !symtab) { blog("elf_lookup: no strtab/symtab\n"); return NULL; }

    /* Bounds of the PT_LOAD segments holding symtab and strtab, so the scan can never
       read outside mapped memory. libjavacore ships DT_GNU_HASH only (no DT_HASH), and
       the GNU hash function is not worth reimplementing: a bounded linear scan of a few
       thousand small symbols is instant and hash-style agnostic. */
    uintptr_t sym_lo = 0, sym_hi = 0, str_lo = 0, str_hi = 0;
    for (int i = 0; i < eh->e_phnum; i++) {
        if (ph[i].p_type != PT_LOAD) continue;
        uintptr_t lo = base + ph[i].p_vaddr, hi = lo + ph[i].p_memsz;
        const char *s = (const char *)symtab;
        if (s >= (const char *)lo && s < (const char *)hi) { sym_lo = lo; sym_hi = hi; }
        s = strtab;
        if (s >= (const char *)lo && s < (const char *)hi) { str_lo = lo; str_hi = hi; }
    }
    if (!sym_lo || !str_lo) { blog("elf_lookup: tables outside PT_LOAD\n"); return NULL; }

    blog("elf_lookup: symtab=%p strtab=%p symseg=%lx-%lx strseg=%lx-%lx\n",
         (const void *)symtab, (const void *)strtab,
         (unsigned long)sym_lo, (unsigned long)sym_hi,
         (unsigned long)str_lo, (unsigned long)str_hi);
    uint32_t scanned = 0;
    for (const Elf64_Sym *sym = symtab;
         (const char *)sym + sizeof(*sym) <= (const char *)sym_hi && scanned < 32768;
         sym++, scanned++) {
        uint32_t name_off = sym->st_name;
        /* st_name is relative to DT_STRTAB, not to the start of the segment that
           contains it. Bounding against the segment keeps the read inside mapped
           memory without corrupting the offset. */
        if (!name_off || name_off >= (uint32_t)(str_hi - str_lo)) continue;
        const char *nm = strtab + name_off;
        if (!strcmp(nm, symname)) {
            blog("elf_lookup: %s idx=%u -> %lx\n", symname, scanned,
                 (unsigned long)(base + sym->st_value));
            return (void *)(base + sym->st_value);
        }
    }
    blog("elf_lookup: %s not found after %u syms\n", symname, scanned);
    return NULL;
}

/* Resolve the process's JavaVM. JNI_GetCreatedJavaVMs lives in libandroid_runtime.so on
   modern Android (verified against the device image -- libjavacore.so does NOT export
   it), so the candidate list leads with that. For each candidate: try the linker first,
   and when the borrowed call's namespace refuses (clns rejects APEX and some system
   paths), fall back to parsing the already-mapped ELF image in memory -- no linker
   involved. Returns NULL when no JVM is found. */
static JavaVM *resolve_java_vm(void) {
    typedef int (*get_vms_t)(JavaVM **, jsize, jsize *);
    static const char *const k_jni_libs[] = {
        "libandroid_runtime.so", /* JNI_GetCreatedJavaVMs, ART runtime JNI glue */
        "libjavacore.so",        /* exported it on some older releases */
        "libopenjdk.so",
    };
    get_vms_t get_vms = NULL;
    for (size_t li = 0; li < sizeof(k_jni_libs) / sizeof(k_jni_libs[0]) && !get_vms; li++) {
        const char *soname = k_jni_libs[li];
        void *handle = dlopen(soname, RTLD_NOW | RTLD_LOCAL);
        blog("dlopen %s -> %p err=%s\n", soname, handle, handle ? "-" : dlerror());
        if (handle) get_vms = (get_vms_t)(uintptr_t)dlsym(handle, "JNI_GetCreatedJavaVMs");
        if (!get_vms) {
            void *sym = elf_lookup_mapped(soname, "JNI_GetCreatedJavaVMs");
            blog("elf_lookup %s JNI_GetCreatedJavaVMs -> %p\n", soname, sym);
            if (sym) get_vms = (get_vms_t)(uintptr_t)sym;
        }
    }
    /* The device's libart implementation stores *vm_count unconditionally (verified in
       disassembly: str w8,[x2] with no null check) -- passing NULL segfaults the game.
       Always hand it a real jsize. */
    JavaVM *vm = NULL;
    jsize vm_count = 0;
    int vms_rc = get_vms ? get_vms(&vm, 1, &vm_count) : -1;
    blog("get_vms rc=%d vm=%p count=%d\n", vms_rc, (void *)(uintptr_t)vm, vm_count);
    if (!get_vms || vms_rc != JNI_OK || !vm) return NULL;
    return vm;
}

/* Turn a pending Java exception into log lines: exception class, toString() and the top
   stack frames. ExceptionDescribe only writes to logcat, so this is how Java-side failures
   end up in bootstrap.log where we can actually read them. */
static void dump_exception(JNIEnv *env, const char *tag) {
    if (!(*env)->ExceptionCheck(env)) return;
    jthrowable ex = (*env)->ExceptionOccurred(env);
    (*env)->ExceptionClear(env);
    if (!ex) return;

    /* Unwrap reflective wrappers (InvocationTargetException / ExceptionInInitializerError)
       so bootstrap.log shows the REAL failure, not the wrapper. Up to 4 levels deep. */
    jclass ite_cls = (*env)->FindClass(env, "java/lang/reflect/InvocationTargetException");
    jclass tie_cls = (*env)->FindClass(env, "java/lang/Throwable");
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    jmethodID get_target = ite_cls ? (*env)->GetMethodID(env, ite_cls, "getTargetException",
                              "()Ljava/lang/Throwable;") : NULL;
    jmethodID get_cause = tie_cls ? (*env)->GetMethodID(env, tie_cls, "getCause",
                              "()Ljava/lang/Throwable;") : NULL;
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    for (int depth = 0; depth < 4; depth++) {
        jthrowable next = NULL;
        if (ite_cls && get_target &&
            (*env)->IsInstanceOf(env, ex, ite_cls)) {
            next = (jthrowable)(*env)->CallObjectMethod(env, ex, get_target);
        } else if (get_cause) {
            next = (jthrowable)(*env)->CallObjectMethod(env, ex, get_cause);
        }
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        if (!next) break;
        ex = next;
    }

    jclass class_cls = (*env)->FindClass(env, "java/lang/Class");
    jclass throw_cls = (*env)->FindClass(env, "java/lang/Throwable");
    jclass ste_cls = (*env)->FindClass(env, "java/lang/StackTraceElement");
    jmethodID get_name = class_cls ? (*env)->GetMethodID(env, class_cls, "getName",
                          "()Ljava/lang/String;") : NULL;
    jmethodID to_string = throw_cls ? (*env)->GetMethodID(env, throw_cls, "toString",
                              "()Ljava/lang/String;") : NULL;
    jmethodID get_stack = throw_cls ? (*env)->GetMethodID(env, throw_cls, "getStackTrace",
                              "()[Ljava/lang/StackTraceElement;") : NULL;
    jmethodID ste_to_string = ste_cls ? (*env)->GetMethodID(env, ste_cls, "toString",
                                "()Ljava/lang/String;") : NULL;
    const char *name_s = NULL, *msg_s = NULL;
    jstring js_name = NULL, js_msg = NULL;
    if (get_name) {
        jobject exc_class = (*env)->GetObjectClass(env, ex);
        js_name = exc_class ? (jstring)(*env)->CallObjectMethod(env, exc_class, get_name) : NULL;
        if (js_name) name_s = (*env)->GetStringUTFChars(env, js_name, NULL);
    }
    if (to_string) {
        js_msg = (jstring)(*env)->CallObjectMethod(env, ex, to_string);
        if (js_msg) msg_s = (*env)->GetStringUTFChars(env, js_msg, NULL);
    }
    blog("EXC[%s] %s: %s\n", tag, name_s ? name_s : "?", msg_s ? msg_s : "?");
    jobjectArray stack = get_stack ? (jobjectArray)(*env)->CallObjectMethod(env, ex, get_stack)
                                   : NULL;
    if (stack && ste_to_string) {
        jsize n = (*env)->GetArrayLength(env, stack);
        if (n > 12) n = 12;
        for (jsize i = 0; i < n; i++) {
            jobject f = (*env)->GetObjectArrayElement(env, stack, i);
            jstring fs = f ? (jstring)(*env)->CallObjectMethod(env, f, ste_to_string) : NULL;
            const char *fs_s = fs ? (*env)->GetStringUTFChars(env, fs, NULL) : NULL;
            blog("  #%d %s\n", i, fs_s ? fs_s : "?");
            if (fs_s) (*env)->ReleaseStringUTFChars(env, fs, fs_s);
        }
    }
    if (name_s) (*env)->ReleaseStringUTFChars(env, js_name, name_s);
    if (msg_s) (*env)->ReleaseStringUTFChars(env, js_msg, msg_s);
}

/* app.getClassLoader() with the exception plumbing in one place. */
static jobject loader_of_app(JNIEnv *env, const char *tag, jobject app) {
    if (!app) return NULL;
    jclass cls = (*env)->GetObjectClass(env, app);
    jmethodID m = cls ? (*env)->GetMethodID(env, cls, "getClassLoader",
                       "()Ljava/lang/ClassLoader;") : NULL;
    jobject loader = m ? (*env)->CallObjectMethod(env, app, m) : NULL;
    if ((*env)->ExceptionCheck(env)) dump_exception(env, tag);
    blog("%s: app=%p loader=%p\n", tag, (void *)app, (void *)loader);
    return loader;
}

static void pgrazor_install_crash_handlers(void);
static void pgrazor_crash_handler(int sig, siginfo_t *si, void *uc);

static void bootstrap_thread(void *unused) {
    (void)unused;
    /* The thread inherits the creator's signal mask -- and the creator here is the
       game's main thread borrowed by the injector, whose mask the game controls. If
       SIGSEGV is blocked there, our own fault would sit pending instead of reaching
       the catcher (and the process would die from something else entirely). Unblock
       the synchronous signals so the handler definitely runs on this thread. */
    sigset_t sync;
    sigemptyset(&sync);
    sigaddset(&sync, SIGSEGV);
    sigaddset(&sync, SIGBUS);
    sigaddset(&sync, SIGILL);
    sigaddset(&sync, SIGFPE);
    pthread_sigmask(SIG_UNBLOCK, &sync, NULL);

    pgrazor_install_crash_handlers();
    blog("thread start: dex_path=\"%s\" payload_path=\"%s\" data_dir=\"%s\"\n",
         g_dex_path, g_payload_path, g_data_dir);
    JNIEnv *env = NULL;
    JavaVM *vm = resolve_java_vm();
    if (!vm) {
        g_report.jvm_found = 0;
        snprintf(g_report.detail, sizeof(g_report.detail), "no JVM in process");
        return;
    }
    g_report.jvm_found = 1;
    /* The game (or a translation layer like MuMu's) can reinstall its own SIGSEGV
       handler after ours; if that happens the catcher below never runs. Re-check
       and reinstall right before the JNI calls, where faults were seen to land. */
    {
        struct sigaction cur;
        memset(&cur, 0, sizeof(cur));
        sigaction(SIGSEGV, NULL, &cur);
        if (cur.sa_sigaction != pgrazor_crash_handler) {
            blog("pre-attach: handler overwritten; reinstalling\n");
            pgrazor_install_crash_handlers();
        }
    }
    blog("vm resolved; attaching...\n");
    if ((*vm)->AttachCurrentThread(vm, (JNIEnv **)&env, NULL) != JNI_OK || !env) {
        blog("AttachCurrentThread failed\n");
        g_report.jvm_found = 2;
        snprintf(g_report.detail, sizeof(g_report.detail), "AttachCurrentThread failed");
        return;
    }
    blog("attached env=%p\n", env);
    /* Walk the ActivityThread chain one step at a time, clearing any pending Java exception
       after each call so a failure in an earlier step cannot mask the later ones. */
    jclass thread_cls = (*env)->FindClass(env, "android/app/ActivityThread");
    blog("thread_cls=%p\n", thread_cls);
    /* Guard with ?: not && -- the built-in && yields int, not the jmethodID. */
    jmethodID current = thread_cls ? (*env)->GetStaticMethodID(env, thread_cls, "currentActivityThread",
                        "()Landroid/app/ActivityThread;") : NULL;
    blog("current_mid=%p\n", current);
    jobject thread = current ? (*env)->CallStaticObjectMethod(env, thread_cls, current) : NULL;
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        (*env)->ExceptionClear(env);
    }
    blog("thread=%p\n", thread);
    jclass app_thread_cls = thread ? (*env)->GetObjectClass(env, thread) : NULL;
    jmethodID initial = app_thread_cls ? (*env)->GetMethodID(env, app_thread_cls, "getInitialApplication",
                              "()Landroid/app/Application;") : NULL;
    blog("initial_mid=%p\n", initial);
    jobject application = initial ? (*env)->CallObjectMethod(env, thread, initial) : NULL;
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        (*env)->ExceptionClear(env);
    }
    blog("application=%p\n", application);
    /* Three fallbacks for the game's class loader -- startExternal publishes it to the
       GameDelegate immediately and RootedRuntime needs it to resolve game classes, so a
       null here means the HUD silently never starts on the standalone path. */
    jobject game_loader = loader_of_app(env, "stage1", application);
    if (!game_loader && thread_cls) {
        /* Stage 2: ActivityThread.currentApplication() */
        jmethodID cur_app = (*env)->GetStaticMethodID(env, thread_cls, "currentApplication",
                              "()Landroid/app/Application;");
        blog("cur_app_mid=%p\n", cur_app);
        jobject app = cur_app ? (*env)->CallStaticObjectMethod(env, thread_cls, cur_app) : NULL;
        if ((*env)->ExceptionCheck(env)) dump_exception(env, "currentApplication");
        blog("currentApplication=%p\n", (void *)app);
        game_loader = loader_of_app(env, "stage2", app);
    }
    if (!game_loader && thread && thread_cls) {
        /* Stage 3: mAllApplications[0].getClassLoader() -- descriptor differs across
           releases, so try ArrayList then List. */
        static const char *const k_list_desc[] = {"Ljava/util/ArrayList;", "Ljava/util/List;"};
        jfieldID all_apps = NULL;
        for (size_t fi = 0; fi < 2 && !all_apps; fi++)
            all_apps = (*env)->GetFieldID(env, thread_cls, "mAllApplications", k_list_desc[fi]);
        blog("mAllApplications field=%p\n", all_apps);
        jobject list = all_apps ? (*env)->GetObjectField(env, thread, all_apps) : NULL;
        if ((*env)->ExceptionCheck(env)) dump_exception(env, "mAllApplications");
        blog("mAllApplications=%p\n", (void *)list);
        if (list) {
            jclass list_cls = (*env)->GetObjectClass(env, list);
            jmethodID size_m = list_cls ? (*env)->GetMethodID(env, list_cls, "size", "()I") : NULL;
            jmethodID get_m = list_cls ? (*env)->GetMethodID(env, list_cls, "get",
                             "(I)Ljava/lang/Object;") : NULL;
            jint n = (size_m && get_m) ? (*env)->CallIntMethod(env, list, size_m) : 0;
            blog("apps size=%d\n", (int)n);
            if (n > 0) {
                jobject app = (*env)->CallObjectMethod(env, list, get_m, 0);
                if ((*env)->ExceptionCheck(env)) dump_exception(env, "apps.get(0)");
                game_loader = loader_of_app(env, "stage3", app);
            }
        }
    }

    blog("game_loader=%p\n", game_loader);
    size_t dex_size = 0, payload_size = 0;
    uint8_t *dex = g_dex_path[0] ? read_file(g_dex_path, &dex_size) : NULL;
    uint8_t *payload = read_file(g_payload_path, &payload_size);
    blog("staged files: dex=%p(%u) payload=%p(%u)\n", dex, (unsigned)dex_size, payload, (unsigned)payload_size);
    if (!dex || !payload) {
        snprintf(g_report.detail, sizeof(g_report.detail), "staged files unreadable");
        return;
    }
    jbyteArray dex_array = to_byte_array(env, dex, dex_size);
    jbyteArray payload_array = to_byte_array(env, payload, payload_size);
    free(dex); free(payload);

    /* MuMu and other translated emulators: the injected loader's linker namespace must permit
       the game's architectures too, or System.load of the ARM64 gameplay core fails with
       "is for EM_AARCH64 (183) instead of EM_X86_64 (62)". Reuse the game's native library
       directory as this loader's library search path so its namespace matches the game's. */
    jstring game_lib_dirs = NULL;
    if (!application && thread_cls) {
        /* Stage 1 found no Application yet; re-resolve it for the library-dir lookup. */
        jmethodID cur_app2 = (*env)->GetStaticMethodID(env, thread_cls, "currentApplication",
                                   "()Landroid/app/Application;");
        application = cur_app2 ? (*env)->CallStaticObjectMethod(env, thread_cls, cur_app2) : NULL;
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionDescribe(env); (*env)->ExceptionClear(env); }
    }
    if (application) {
        jclass app_cls = (*env)->GetObjectClass(env, application);
        jmethodID info_mid = app_cls ? (*env)->GetMethodID(env, app_cls, "getApplicationInfo",
                             "()Landroid/content/pm/ApplicationInfo;") : NULL;
        jobject app_info = info_mid ? (*env)->CallObjectMethod(env, application, info_mid) : NULL;
        if (app_info) {
            jclass info_cls = (*env)->GetObjectClass(env, app_info);
            jfieldID libfld = info_cls ? (*env)->GetFieldID(env, info_cls, "nativeLibraryDir",
                                   "Ljava/lang/String;") : NULL;
            if (libfld) game_lib_dirs = (jstring)(*env)->GetObjectField(env, app_info, libfld);
        }
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionDescribe(env); (*env)->ExceptionClear(env); }
        if (app_info) (*env)->DeleteLocalRef(env, app_info);
        if (app_cls) (*env)->DeleteLocalRef(env, app_cls);
    }
    {
        const char *libs = game_lib_dirs ? (*env)->GetStringUTFChars(env, game_lib_dirs, NULL) : NULL;
        blog("game nativeLibraryDir for loader namespace: %s\n", libs ? libs : "(null)");
        /* Publish it for RootedEntry: the module's own class loader must be created with this
         * directory as its namespace, or MuMu's linker rejects the ARM64 gameplay core even
         * though the DexClassLoader above carries it. */
        if (libs) {
            jclass sys_cls = (*env)->FindClass(env, "java/lang/System");
            jmethodID sp_mid = sys_cls ? (*env)->GetStaticMethodID(env, sys_cls, "setProperty",
                                  "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;") : NULL;
            if (sp_mid) (*env)->CallStaticObjectMethod(env, sys_cls, sp_mid,
                                  (*env)->NewStringUTF(env, "pgrazor.gameNativeLibDir"),
                                  (*env)->NewStringUTF(env, libs));
            if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionDescribe(env); (*env)->ExceptionClear(env); }
            if (sys_cls) (*env)->DeleteLocalRef(env, sys_cls);
        }
        if (libs) (*env)->ReleaseStringUTFChars(env, game_lib_dirs, libs);
    }
    jclass class_loader_cls = (*env)->FindClass(env, "dalvik/system/DexClassLoader");
    jmethodID ctor = class_loader_cls ? (*env)->GetMethodID(env, class_loader_cls, "<init>",
        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/ClassLoader;)V") : NULL;
    /* NewObjectV takes a va_list on Android; NewObject is the variadic one. */
    jobject dex_loader = ctor ? (*env)->NewObject(env, class_loader_cls, ctor,
        (*env)->NewStringUTF(env, g_dex_path), NULL, game_lib_dirs, game_loader) : NULL;
    if ((*env)->ExceptionCheck(env)) dump_exception(env, "DexClassLoader ctor");
    blog("dex_loader=%p err=%s\n", dex_loader, dex_loader ? "-" : "ctor/newobject failed");
    if (!dex_loader) {
        snprintf(g_report.detail, sizeof(g_report.detail), "DexClassLoader rejected the dex");
        return;
    }
    jclass class_cls = (*env)->FindClass(env, "java/lang/Class");
    jmethodID for_name = class_cls ? (*env)->GetStaticMethodID(env, class_cls, "forName",
        "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;") : NULL;
    jclass entry = for_name ? (*env)->CallStaticObjectMethod(env, class_cls, for_name,
        (*env)->NewStringUTF(env, "dev.pgrazor.RootedEntry"), JNI_TRUE, dex_loader) : NULL;
    if ((*env)->ExceptionCheck(env)) dump_exception(env, "Class.forName RootedEntry");
    blog("entry=%p\n", entry);
    if (!entry) {
        snprintf(g_report.detail, sizeof(g_report.detail), "RootedEntry not found in staged dex");
        return;
    }
    jstring data_dir = (*env)->NewStringUTF(env, g_data_dir);
    jmethodID external = (*env)->GetStaticMethodID(env, entry, "startExternal",
        "([B[BLjava/lang/String;Ljava/lang/ClassLoader;)V");
    /* Clear the pending NoSuchMethodError GetStaticMethodID leaves when the method is
     * absent, so the failure report below stays clean. */
    if (!external && (*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    if (!external) {
        /* Our staged dex always carries startExternal; a dex without it is an older module
         * build that predates the ptrace path and is not supported here. */
        snprintf(g_report.detail, sizeof(g_report.detail),
                 "RootedEntry.startExternal missing; staged dex predates ptrace support");
        return;
    }
    blog("invoking RootedEntry.startExternal game_loader=%p\n", (void *)game_loader);
    (*env)->CallStaticVoidMethod(env, entry, external, dex_array, payload_array, data_dir,
                                 game_loader);
    if ((*env)->ExceptionCheck(env)) {
        dump_exception(env, "startExternal");
        snprintf(g_report.detail, sizeof(g_report.detail), "startExternal threw (see log)");
    } else {
        blog("startExternal returned cleanly\n");
    }
    blog("bootstrap invocation returned\n");
    note(env, "bootstrap complete");
    snprintf(g_report.detail, sizeof(g_report.detail), "java bootstrap invoked");
}

/* Diagnostic crash catcher. The bootstrap thread is the only place a fault can be
   observed with the exact fault address, pc and sp -- the game's own crash handler
   tends to die with it. Logs one line (gated behind the same debug marker as the
   rest of the bootstrap log) and then chains to whatever handler the game had
   installed, so non-bootstrap faults keep behaving exactly as before. */
static struct sigaction g_prev_segv;
static struct sigaction g_prev_bus;

static void pgrazor_crash_log(const char *line, size_t len) {
    if (!logging_enabled() || len <= 0) return;
    char path[600];
    const char *base = g_data_dir[0] ? g_data_dir : "/data/data/com.nianticlabs.pokemongo";
    snprintf(path, sizeof(path), "%s/cache/pgrazor-bootstrap.log", base);
    int fd = open(path, O_WRONLY | O_CREAT | O_APPEND, 0600);
    if (fd >= 0) {
        ssize_t written = write(fd, line, len);
        (void)written;
        close(fd);
    }
}

static void pgrazor_crash_handler(int sig, siginfo_t *si, void *uc) {
    /* Raw marker first: if anything below this crashes (bad ucontext access, vsnprintf
       on a dead stack, ...), we still have proof the handler ran at all. */
    {
        char raw[80];
        int n = snprintf(raw, sizeof(raw), "CRASH-ENTER sig=%d code=%d addr=%p\n",
                         sig, si ? si->si_code : -1, si ? si->si_addr : NULL);
        if (n > 0) pgrazor_crash_log(raw, (size_t)n);
    }
    ucontext_t *ctx = (ucontext_t *)uc;
    uintptr_t pc = 0, sp = 0;
#if defined(__x86_64__)
    pc = (uintptr_t)ctx->uc_mcontext.gregs[REG_RIP];
    sp = (uintptr_t)ctx->uc_mcontext.gregs[REG_RSP];
#elif defined(__aarch64__)
    pc = (uintptr_t)ctx->uc_mcontext.pc;
    sp = (uintptr_t)ctx->uc_mcontext.sp;
#endif
    char line[512];
    int len = snprintf(line, sizeof(line), "CRASH sig=%d fault_addr=%p pc=%p sp=%p\n",
                       sig, si ? si->si_addr : NULL, (void *)pc, (void *)sp);
    pgrazor_crash_log(line, (size_t)len);

    struct sigaction *prev = (sig == SIGSEGV) ? &g_prev_segv : &g_prev_bus;
    if (prev->sa_flags & SA_SIGINFO) {
        if (prev->sa_sigaction) prev->sa_sigaction(sig, si, uc);
        return;
    }
    if (prev->sa_handler == SIG_DFL) {
        signal(sig, SIG_DFL);
        raise(sig);
        return;
    }
    if (prev->sa_handler != SIG_IGN) prev->sa_handler(sig);
}

static int g_crash_handlers_installed = 0;

static void pgrazor_install_crash_handlers(void) {
    /* An alternate stack so a stack-overflow fault still has somewhere to run the
       handler -- otherwise the catcher dies exactly where the crash was. The altstack
       is per-thread, so every thread that calls this gets one; the sigaction itself is
       process-wide and installs only once, so the chain target can never end up being
       our own handler recursing through itself. */
    static char crash_stack[16384];
    stack_t ss;
    ss.ss_sp = crash_stack;
    ss.ss_size = sizeof(crash_stack);
    ss.ss_flags = 0;
    sigaltstack(&ss, NULL);
    if (g_crash_handlers_installed) {
        return;
    }
    g_crash_handlers_installed = 1;
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = pgrazor_crash_handler;
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
    sigaction(SIGSEGV, &sa, &g_prev_segv);
    sigaction(SIGBUS, &sa, &g_prev_bus);
}

static void *bootstrap_thread_main(void *unused) {
    bootstrap_thread(unused);
    return NULL;
}

int pgrazor_inject_bootstrap(const PgrazorInjectConfig *config, PgrazorInjectReport *report) {
    if (!config || !report || config->magic != PGRazor_INJECT_MAGIC || config->abi != PGRazor_INJECT_ABI
        || !config->payload_path || !config->data_dir) {
        if (report) {
            report->magic = PGRazor_INJECT_MAGIC;
            report->abi = PGRazor_INJECT_ABI;
            report->status = 1;
            snprintf(report->detail, sizeof(report->detail), "config rejected");
        }
        return 1;
    }
    g_config = *config;
    snprintf(g_dex_path, sizeof(g_dex_path), "%s", config->dex_path ? config->dex_path : "");
    snprintf(g_payload_path, sizeof(g_payload_path), "%s", config->payload_path ? config->payload_path : "");
    snprintf(g_data_dir, sizeof(g_data_dir), "%s", config->data_dir ? config->data_dir : "");
    memset(&g_report, 0, sizeof(g_report));
    g_report.magic = PGRazor_INJECT_MAGIC;
    g_report.abi = PGRazor_INJECT_ABI;
    g_report.pid = config->pid;
    g_report.page_size = config->page_size;
    g_report.status = 0;
    /* Install the crash catcher from the borrowed call itself, i.e. on the game's main
       thread: sigaction is process-wide, but sigaltstack is per-thread, so doing it here
       also gives the main thread an alternate stack for any fault it takes right after
       the call hands control back. */
    pgrazor_install_crash_handlers();
    pthread_t thread;
    pthread_attr_t attributes;
    pthread_attr_init(&attributes);
    pthread_attr_setdetachstate(&attributes, PTHREAD_CREATE_DETACHED);
    /* 4 MiB, not 1: the ART attach path can run class init and JIT work, and on
       x86_64 emulators a 1 MiB stack overflows inside AttachCurrentThread. */
    pthread_attr_setstacksize(&attributes, 4 * 1024 * 1024);
    if (pthread_create(&thread, &attributes, bootstrap_thread_main, NULL)) {
        g_report.status = 1;
        snprintf(g_report.detail, sizeof(g_report.detail), "thread spawn failed");
        pthread_attr_destroy(&attributes);
        *report = g_report;
        return 1;
    }
    pthread_attr_destroy(&attributes);
    *report = g_report; /* magic/abi/pid visible immediately; the thread fills the rest */
    return 0;
}
