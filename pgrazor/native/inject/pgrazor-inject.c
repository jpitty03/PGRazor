// PGRazor standalone injector.
//
// Usage: pgrazor-inject --pid <pid> --start <ticks> --library <bootstrap.so> --payload <payload.zip>
//                       [--entry <symbol>] [--trace seize|attach] [--route fd|path] [--engine-wait <ms>]
//                       [--dex <mod.dex>] [--data <game data dir>] [--package <game package>]
//
// --package is optional: when given, engine_wait may relocate to the game's current main process
// if the injected pid exits or restarts while the engine is still loading.
//
// --library is the bootstrap .so the injector remote-dlopens; --payload is the payload.zip whose
// bytes the bootstrap hands to RootedEntry.startExternal. They are distinct files: OFF_PATH holds
// the library (dlopen/open), OFF_PAYLOAD holds the payload path the config points at.
//
// Runs as root. Waits for the Unity engine (libil2cpp.so in the target maps), attaches to the
// game's main thread, remote-dlopens the PGRazor bootstrap library and calls its entry point
// once with a config struct. The payload stays loaded: this is the injection, not a probe.
// Prints one JSON line describing the outcome; exit code 0 on success. The app chooses trace
// mode and delivery route so it can learn which combination a device prefers.
#define _GNU_SOURCE
#include "pgrazor-inject.h"
#include "remote.h"

#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <android/dlext.h> /* struct android_dlextinfo + ANDROID_DLEXT_* (bionic) */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#define SCRATCH_BYTES 262144
#define OFF_PATH    0        /* payload library path string */
#define OFF_DEX     512      /* mod dex path string */
#define OFF_DATA    1024     /* game data dir string */
#define OFF_PAYLOAD 1536     /* payload.zip path string (handed to RootedEntry, not dlopen'd) */
#define OFF_ENTRY   4096     /* entry symbol string */
#define OFF_CONFIG  8192     /* PgrazorInjectConfig */
#define OFF_EXTINFO 8448     /* android_dlextinfo (after the config struct) */
#define OFF_REPORT  12288    /* PgrazorInjectReport */
/* The borrowed call runs on a 64 KiB stack growing DOWN from stack+65536, so the whole
   [STACK_BASE, SCRATCH_BYTES) range must be mapped: leaving only 4 KiB here put the top of
   the stack past the mapping and every non-leaf callee faulted on its first register push. */
#define STACK_BASE  (SCRATCH_BYTES - 65536)

/* Engine-wait outcomes. These used to collapse into one opaque
 * "engine_wait: ARGUMENTS (errno 3)" line; each reason now has its own name, errno and detail. */
#define ENGINE_READY      0  /* libil2cpp.so is mapped in the target */
#define ENGINE_GONE       1  /* the target process exited and could not be relocated */
#define ENGINE_RESTARTED  2  /* start ticks changed (the game restarted) and could not be relocated */
#define ENGINE_TIMEOUT    3  /* window elapsed; the process is alive but the engine never mapped */

/* Waits for the game's Unity engine (libil2cpp.so in the target maps). When the target's
 * identity breaks -- it exits or restarts, both common while a modded client boots -- and
 * `package` is given, the injector follows the game's current main process (exact argv[0]
 * match, never a ":suffix" child) and keeps waiting instead of failing. Without a package
 * name, a divergence that survives two consecutive polls (500 ms) aborts: one flaky /proc
 * read must not kill the injection, but a genuinely gone or restarted process must.
 * On relocation the pid/ticks out-params are updated so every later stage (identity check, trace,
 * remote calls) runs against the process the engine actually lives in. Appends a
 * human-readable reason to detail. */
static int engine_wait(pid_t *pidp, uint64_t *ticks_p, int timeout_ms,
                       const char *package, char *detail, size_t detail_size) {
    pid_t pid = *pidp;
    uint64_t ticks = *ticks_p;
    size_t used = 0;
    int diverge_streak = 0;
    int restarted = 0;      /* latest divergence was a ticks change, not an exit */
    int saw_process = 0;    /* the expected process was alive with matching ticks at some poll */
    int relocated = 0;

    detail[0] = 0;
    for (int elapsed = 0; elapsed <= timeout_ms; elapsed += 250) {
        uint64_t actual = pgrazor_start_ticks(pid); /* 0 when the process cannot be read */
        int diverged;
        if (pid <= 1 || !actual) {
            diverged = 1;
            restarted = 0;
        } else if (actual != ticks) {
            diverged = 1;
            restarted = 1;
        } else {
            diverged = 0;
            saw_process = 1;
        }
        if (diverged && package) {
            pid_t fresh = pgrazor_find_package_pid(package);
            uint64_t fresh_ticks = fresh ? pgrazor_start_ticks(fresh) : 0;
            if (fresh && fresh != pid && fresh_ticks) {
                if (used + 48 < detail_size)
                    used += (size_t)snprintf(detail + used, detail_size - used,
                                             "relocated pid %d->%d", (int)pid, (int)fresh);
                pid = fresh;
                ticks = fresh_ticks;
                diverged = 0;
                saw_process = 1;
                relocated = 1;
            }
        }
        if (diverged) {
            diverge_streak++;
            if (!package && diverge_streak >= 2) {
                *pidp = pid; *ticks_p = ticks;
                if (used + 64 < detail_size)
                    snprintf(detail + used, detail_size - used, "process %d %s before the engine appeared",
                             (int)pid, restarted ? "restarted" : "exited");
                return restarted ? ENGINE_RESTARTED : ENGINE_GONE;
            }
            usleep(250 * 1000);
            continue;
        }
        diverge_streak = 0;
        {
            char path[64];
            snprintf(path, sizeof(path), "/proc/%d/maps", (int)pid);
            FILE *input = fopen(path, "re");
            if (input) {
                char *line = NULL; size_t capacity = 0; int found = 0;
                while (getline(&line, &capacity, input) >= 0)
                    if (strstr(line, "libil2cpp.so")) { found = 1; break; }
                free(line); fclose(input);
                if (found) {
                    *pidp = pid; *ticks_p = ticks;
                    return ENGINE_READY;
                }
            }
        }
        usleep(250 * 1000);
    }
    *pidp = pid; *ticks_p = ticks;
    if (!saw_process) {
        if (used + 96 < detail_size)
            snprintf(detail + used, detail_size - used, "no game process appeared within %d ms",
                     timeout_ms);
        return ENGINE_GONE;
    }
    if (used + 96 < detail_size)
        snprintf(detail + used, detail_size - used, "libil2cpp.so not mapped within %d ms%s",
                 timeout_ms, relocated ? " (after relocation)" : "");
    return ENGINE_TIMEOUT;
}

int main(int argc, char **argv) {
    pid_t pid = 0; uint64_t ticks = 0, engine_ms = 60000;
    const char *library = NULL, *entry = "pgrazor_inject_bootstrap";
    const char *payload = NULL, *dex = NULL, *data_dir = "/data/data/com.nianticlabs.pokemongo";
    const char *package = NULL; /* game package: lets engine_wait follow a restarting game */
    int seize = 1, route_fd = 1;
    for (int i = 1; i < argc; i++) {
        if (!strcmp(argv[i], "--pid") && i + 1 < argc) pid = (pid_t)atoi(argv[++i]);
        else if (!strcmp(argv[i], "--start") && i + 1 < argc) ticks = strtoull(argv[++i], NULL, 10);
        else if (!strcmp(argv[i], "--library") && i + 1 < argc) library = argv[++i];
        else if (!strcmp(argv[i], "--payload") && i + 1 < argc) payload = argv[++i];
        else if (!strcmp(argv[i], "--entry") && i + 1 < argc) entry = argv[++i];
        else if (!strcmp(argv[i], "--dex") && i + 1 < argc) dex = argv[++i];
        else if (!strcmp(argv[i], "--data") && i + 1 < argc) data_dir = argv[++i];
        else if (!strcmp(argv[i], "--trace") && i + 1 < argc) seize = strcmp(argv[++i], "attach");
        else if (!strcmp(argv[i], "--route") && i + 1 < argc) route_fd = !strcmp(argv[++i], "fd");
        else if (!strcmp(argv[i], "--engine-wait") && i + 1 < argc) engine_ms = (uint64_t)atoi(argv[++i]);
        else if (!strcmp(argv[i], "--package") && i + 1 < argc) package = argv[++i];
        else { fprintf(stderr, "bad argument %s\n", argv[i]); return 2; }
    }
    if (!pid || !ticks || !library || !payload) { fprintf(stderr, "usage error\n"); return 2; }

    uint64_t sym_getpid = 0, sym_open = 0, sym_close = 0, sym_mmap = 0, sym_munmap = 0, sym_errno = 0;
    uint64_t sym_dlopen = 0, sym_dlopen_ext = 0, sym_dlsym = 0;
    int failed_errno = 0;
    const char *failure = "ARGUMENTS", *failed_stage = "arguments", *call_stage = "-";
    PgrazorTrace trace;
    memset(&trace, 0, sizeof(trace));
    uint64_t allocation = 0, result = 0, handle = 0, error_pointer = 0;
    int original_errno = 0, errno_saved = 0, passed = 0;
    PgrazorInjectReport report;
    memset(&report, 0, sizeof(report));

    {
        char engine_detail[192];
        int engine_result = engine_wait(&pid, &ticks, (int)engine_ms, package,
                                        engine_detail, sizeof(engine_detail));
        if (engine_result) {
            static const char *const engine_failures[] = {
                "", "PROCESS_GONE", "PROCESS_RESTARTED", "ENGINE_TIMEOUT"};
            failed_stage = "engine_wait";
            failure = engine_failures[engine_result];
            failed_errno = engine_result == ENGINE_TIMEOUT ? ETIMEDOUT : ESRCH;
            snprintf(report.detail, sizeof(report.detail), "%s", engine_detail);
            goto finish;
        }
    }
    {
        /* Resolve in a loop so a failure can name the exact library!symbol pair. */
        /* alt: newer bionic (Android 13+) dropped __errno_location from libc.so's dynsym and
           exports __errno with identical semantics; try it before giving up. */
        struct { const char *lib, *sym, *alt; uint64_t *out; } syms[] = {
            {"libc.so", "getpid", NULL, &sym_getpid},
            {"libc.so", "open64", NULL, &sym_open},
            {"libc.so", "close", NULL, &sym_close},
            {"libc.so", "mmap", NULL, &sym_mmap},
            {"libc.so", "munmap", NULL, &sym_munmap},
            {"libc.so", "__errno_location", "__errno", &sym_errno},
            {"libdl.so", "dlopen", NULL, &sym_dlopen},
            {"libdl.so", "android_dlopen_ext", NULL, &sym_dlopen_ext},
            {"libdl.so", "dlsym", NULL, &sym_dlsym},
        };
        size_t symFailed = sizeof(syms);
        for (size_t s = 0; s < sizeof(syms) / sizeof(syms[0]); s++) {
            if (!pgrazor_remote_symbol(pid, syms[s].lib, syms[s].sym, syms[s].out)) continue;
            if (syms[s].alt && !pgrazor_remote_symbol(pid, syms[s].lib, syms[s].alt, syms[s].out)) continue;
            symFailed = s;
            break;
        }
        if (symFailed < sizeof(syms) / sizeof(syms[0])) {
            failed_stage = "resolve_symbols";
            failed_errno = errno ? errno : ENOENT;
            snprintf(report.detail, sizeof(report.detail), "symbol %s!%s", syms[symFailed].lib, syms[symFailed].sym);
            goto finish;
        }
    }
    if (pgrazor_trace_open(&trace, pid, ticks, seize)) {
        failed_stage = trace.stage[0] ? trace.stage : "trace_open";
        failed_errno = errno;
        goto finish;
    }

    uint64_t args[6] = {0};
/* Param named stage_name (not "stage"): the preprocessor would also
 * rewrite the member token in trace.stage. */
#define CALL(stage_name, fn, argvs, count, out) do { call_stage = stage_name; trace.stage = stage_name; \
        if (pgrazor_trace_call(&trace, fn, argvs, count, out)) { \
            failed_stage = trace.stage; failed_errno = errno ? errno : EIO; goto cleanup; } } while (0)

    CALL("verify_identity", sym_getpid, args, 0, &result);
    if (result != (uint64_t)pid) { failed_stage = "identity_mismatch"; failed_errno = EPERM; goto cleanup; }
    CALL("save_errno", sym_errno, args, 0, &error_pointer);
    if (!error_pointer || pgrazor_remote_read(pid, error_pointer, &original_errno, sizeof(original_errno))) {
        failed_stage = "save_errno"; failed_errno = errno ? errno : EIO; goto cleanup;
    }
    errno_saved = 1;
    args[0] = 0; args[1] = SCRATCH_BYTES; args[2] = PROT_READ | PROT_WRITE;
    args[3] = MAP_PRIVATE | MAP_ANONYMOUS; args[4] = UINT64_MAX; args[5] = 0;
    CALL("allocate_scratch", sym_mmap, args, 6, &allocation);
    if (!allocation || allocation == UINT64_MAX) { failed_stage = "remote_mmap_failed"; goto cleanup; }
    trace.stack = allocation + STACK_BASE;

    if (pgrazor_remote_write(pid, allocation + OFF_PATH, library, strlen(library) + 1)
        || pgrazor_remote_write(pid, allocation + OFF_ENTRY, entry, strlen(entry) + 1)
        || pgrazor_remote_write(pid, allocation + OFF_DATA, data_dir, strlen(data_dir) + 1)
        || pgrazor_remote_write(pid, allocation + OFF_PAYLOAD, payload, strlen(payload) + 1)
        || (dex && pgrazor_remote_write(pid, allocation + OFF_DEX, dex, strlen(dex) + 1))) {
        failed_stage = "write_strings"; failed_errno = EIO; goto cleanup;
    }
    PgrazorInjectConfig config;
    memset(&config, 0, sizeof(config));
    config.magic = PGRazor_INJECT_MAGIC;
    config.abi = PGRazor_INJECT_ABI;
    config.pid = (uint32_t)pid;
    config.page_size = (uint32_t)sysconf(_SC_PAGESIZE);
    config.payload_path = (const char *)(uintptr_t)(allocation + OFF_PAYLOAD);
    config.dex_path = dex ? (const char *)(uintptr_t)(allocation + OFF_DEX) : NULL;
    config.data_dir = (const char *)(uintptr_t)(allocation + OFF_DATA);
    if (pgrazor_remote_write(pid, allocation + OFF_CONFIG, &config, sizeof(config))) {
        failed_stage = "write_config"; failed_errno = EIO; goto cleanup;
    }

    if (route_fd) {
        args[0] = allocation + OFF_PATH; args[1] = O_RDONLY | O_CLOEXEC;
        CALL("open_library_fd", sym_open, args, 2, &result);
        if ((int32_t)result < 0) { failed_stage = "library_fd_denied"; failed_errno = EACCES; goto cleanup; }
        android_dlextinfo ext; /* anonymous struct typedef'd in <android/dlext.h> */
        memset(&ext, 0, sizeof(ext));
        ext.flags = ANDROID_DLEXT_USE_LIBRARY_FD;
        ext.library_fd = (int)result;
        if (pgrazor_remote_write(pid, allocation + OFF_EXTINFO, &ext, sizeof(ext))) {
            failed_stage = "write_extinfo"; failed_errno = EIO; goto cleanup;
        }
        args[0] = allocation + OFF_PATH; args[1] = RTLD_NOW | RTLD_GLOBAL;
        args[2] = allocation + OFF_EXTINFO;
        CALL("android_dlopen_ext", sym_dlopen_ext, args, 3, &handle);
    } else {
        args[0] = allocation + OFF_PATH; args[1] = RTLD_NOW | RTLD_GLOBAL;
        CALL("dlopen", sym_dlopen, args, 2, &handle);
    }
    if (!handle) { failed_stage = "library_load_rejected"; goto cleanup; }

    args[0] = handle; args[1] = allocation + OFF_ENTRY;
    CALL("resolve_entry", sym_dlsym, args, 2, &result);
    if (!result) { failed_stage = "entry_not_found"; goto cleanup; }

    args[0] = allocation + OFF_CONFIG; args[1] = allocation + OFF_REPORT;
    CALL("bootstrap", result, args, 2, &result);
    if (result) { failed_stage = "bootstrap_rejected"; goto cleanup; }
    if (pgrazor_remote_read(pid, allocation + OFF_REPORT, &report, sizeof(report))) {
        failed_stage = "read_report"; failed_errno = EIO; goto cleanup;
    }
    if (report.magic != PGRazor_INJECT_MAGIC || report.abi != PGRazor_INJECT_ABI
        || report.pid != (uint32_t)pid || report.status) {
        failed_stage = "report_invalid"; goto cleanup;
    }
    passed = 1; failure = "NONE"; failed_stage = "complete";

cleanup:
    if (trace.attached && trace.stopped && !trace.incomplete_call) {
        /* The payload stays loaded on purpose -- no dlclose. Release the scratch mapping and
           restore the target's errno, then let the thread resume. */
        if (errno_saved && pgrazor_remote_write(pid, error_pointer, &original_errno, sizeof(original_errno)))
            failed_errno = failed_errno ? failed_errno : EIO;
        if (allocation && allocation != UINT64_MAX) {
            uint64_t release_args[2] = {allocation, SCRATCH_BYTES};
            uint64_t discarded = 0;
            trace.stage = "release_scratch";
#if defined(__x86_64__)
            /* x86_64 returns by popping the pushed return address off the stack, so a munmap
               that runs on the scratch stack unmaps the very word its own `ret` reads: the
               fault lands on the slot (SEGV_MAPERR at the top of the region) instead of the
               benign pc=0 the game's handler ignores, and the game treats it as a real crash
               (seen on MuMu Player). Borrow the target's own stack for this last call: the
               unmapped region no longer holds the frame, and the one word written below sp is
               red-zone scratch, which survives no call anyway. arm64 returns through lr and
               never reads the stack on the way out, so it keeps the scratch stack. */
            uint64_t release_stack = trace.stack;
            trace.stack = 0;
            if (!pgrazor_trace_call(&trace, sym_munmap, release_args, 2, &discarded))
                trace.incomplete_call = 0; /* best effort: a failed munmap is not fatal */
            trace.stack = release_stack;
#else
            if (!pgrazor_trace_call(&trace, sym_munmap, release_args, 2, &discarded))
                trace.incomplete_call = 0; /* best effort: a failed munmap is not fatal */
#endif
            trace.incomplete_call = 0;
        }
    }
    if (pgrazor_trace_close(&trace))
        failed_errno = failed_errno ? failed_errno : EIO;
#undef CALL
finish:
    {
        char detail[192];
        snprintf(detail, sizeof(detail), "%s", report.detail);
        for (char *walk = detail; *walk; walk++) if (*walk == '"' || *walk == '\\') *walk = ' ';
        printf("{\"event\":\"pgrazor_inject\",\"passed\":%s,\"failure\":\"%s\",\"stage\":\"%s\","
               "\"errno\":%d,\"trace\":\"%s\",\"route\":\"%s\",\"pid\":%d,\"jvmFound\":%u,"
               "\"restored\":%s,\"detached\":%s,\"call\":\"%s\","
               "\"faultSignal\":%d,\"faultCode\":%d,\"faultPc\":\"0x%llx\",\"faultAddr\":\"0x%llx\","
               "\"detail\":\"%s\",\"alloc\":\"0x%llx\","
               "\"boundary\":\"%s\",\"vectorState\":%d,\"vectorRestore\":%s}\n",
               passed ? "true" : "false", failure, failed_stage, failed_errno,
               seize ? "PTRACE_SEIZE" : "PTRACE_ATTACH", route_fd ? "fd" : "path", (int)pid,
               report.jvm_found, trace.restored ? "true" : "false", trace.detached ? "true" : "false",
               call_stage, trace.fault_signal, trace.fault_code,
               (unsigned long long)trace.fault_pc, (unsigned long long)trace.fault_address,
               detail, (unsigned long long)allocation,
               trace.boundary == PGRazor_BOUNDARY_QUIESCENT ? "quiescent-syscall"
                   : trace.boundary == PGRazor_BOUNDARY_STEP ? "single-step"
                   : trace.boundary == PGRazor_BOUNDARY_SKIPPED ? "skipped"
                   : trace.boundary ? "unknown" : "none",
               trace.vector_state,
               trace.vector_state == (1 | 2 | 4 | 8) ? "full"
                   : trace.vector_state == (1 | 2) ? "fpsimd+sve"
                   : trace.vector_state == 1 ? "fpsimd" : "partial");
    }
    return passed ? 0 : 1;
}
