// PGRazor remote-call machinery.
//
// Preserves the tracee's complete register state (integer + FPSIMD, plus SVE/SSVE/ZA when the
// CPU exposes it), walks the main thread to a quiescent syscall boundary before the first
// remote call when the kernel supports syscall info, and verifies process identity through a
// pidfd to rule out pid reuse. No stack copying (calls always run on a scratch mmap owned by
// the injector), and the symbol resolver parses the target's DYN symbols through the section
// headers of the on-disk copy of each mapped library.
#define _GNU_SOURCE
#include "remote.h"
#include <sys/ptrace.h> /* ptrace() declarations (bionic) */
#include <dirent.h>     /* opendir/readdir: /proc scan for the game's main process */

#include <asm/hwcap.h>
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/auxv.h>
#include <sys/syscall.h>
#include <sys/uio.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

static uint64_t now_ms(void) {
    struct timespec sample;
    if (clock_gettime(CLOCK_MONOTONIC, &sample)) return 0;
    return (uint64_t)sample.tv_sec * 1000 + (uint64_t)sample.tv_nsec / 1000000;
}

/* ---------------------------------------------------------------- process identity */

static uint64_t process_stat(pid_t pid, char *state) {
    if (state) *state = 0;
    char path[64], buffer[4096];
    snprintf(path, sizeof(path), "/proc/%d/stat", pid);
    FILE *input = fopen(path, "re");
    if (!input) return 0;
    char *line = fgets(buffer, sizeof(buffer), input);
    fclose(input);
    if (!line) return 0;
    char *end = strrchr(line, ')');
    if (!end || end[1] != ' ') return 0;
    if (state) *state = end[2];
    char *save = NULL;
    /* fields 3.. are space separated after the state char; field 22 is the start time */
    char *walk = end + 2;
    int field = 3;
    for (char *token = strtok_r(walk, " ", &save); token; token = strtok_r(NULL, " ", &save), field++) {
        if (field != 22) continue;
        char *tail = NULL;
        errno = 0;
        uint64_t ticks = strtoull(token, &tail, 10);
        return !errno && tail && !*tail ? ticks : 0;
    }
    return 0;
}

uint64_t pgrazor_start_ticks(pid_t pid) { return process_stat(pid, NULL); }

/* Finds the process whose argv[0] is exactly `package`: the game's main process, not a
 * ":suffix" child (crashpad, Play Integrity, webview) that never maps the game engine.
 * Scans /proc directly so it works even when pidof is unavailable or reports children first.
 * Returns 0 when no such process exists. */
pid_t pgrazor_find_package_pid(const char *package) {
    if (!package || !*package) return 0;
    DIR *proc = opendir("/proc");
    if (!proc) return 0;
    pid_t found = 0;
    struct dirent *entry;
    while ((entry = readdir(proc)) != NULL) {
        if (entry->d_name[0] < '0' || entry->d_name[0] > '9') continue;
        pid_t candidate = (pid_t)atoi(entry->d_name);
        if (candidate <= 1 || candidate == getpid()) continue;
        char path[64], cmdline[512];
        snprintf(path, sizeof(path), "/proc/%s/cmdline", entry->d_name);
        FILE *input = fopen(path, "re");
        if (!input) continue;
        size_t read = fread(cmdline, 1, sizeof(cmdline) - 1, input);
        fclose(input);
        if (!read) continue;
        /* argv[0] ends at the first NUL; child processes carry "package:suffix" there. */
        char *nul = memchr(cmdline, '\0', read);
        size_t name_len = nul ? (size_t)(nul - cmdline) : read;
        if (name_len == strlen(package) && !memcmp(cmdline, package, name_len)) {
            found = candidate;
            break;
        }
    }
    closedir(proc);
    return found;
}

int pgrazor_process_check(pid_t pid, uint64_t ticks, char *state) {
    char observed = 0;
    uint64_t actual = process_stat(pid, &observed);
    if (state) *state = observed;
    if (pid <= 1 || !ticks || actual != ticks || !observed || observed == 'Z' || observed == 'X' || observed == 'x') {
        errno = ESRCH; return -1;
    }
    /* A pidfd pins the exact process: pidfd_send_signal(fd, 0) fails with ESRCH if the pid
     * has been recycled, which /proc polling plus start-time ticks alone cannot rule out. */
    char path[64];
    snprintf(path, sizeof(path), "/proc/%d", pid);
    int fd = open(path, O_RDONLY | O_DIRECTORY | O_CLOEXEC);
    if (fd >= 0) {
        int alive = syscall(__NR_pidfd_send_signal, fd, 0, NULL, 0);
        close(fd);
        if (alive) { errno = ESRCH; return -1; }
    }
    return 0;
}

/* ---------------------------------------------------------------- remote memory */

int pgrazor_remote_read(pid_t pid, uint64_t address, void *buffer, size_t size) {
    unsigned char *out = buffer;
    for (size_t done = 0; done < size; done += sizeof(long)) {
        errno = 0;
        long word = ptrace(PTRACE_PEEKDATA, pid, (void *)(uintptr_t)(address + done), NULL);
        if (word == -1 && errno) return -1;
        size_t chunk = size - done < sizeof(long) ? size - done : sizeof(long);
        memcpy(out + done, &word, chunk);
    }
    return 0;
}

int pgrazor_remote_write(pid_t pid, uint64_t address, const void *buffer, size_t size) {
    const unsigned char *in = buffer;
    for (size_t done = 0; done < size; done += sizeof(long)) {
        long word = 0;
        size_t chunk = size - done < sizeof(long) ? size - done : sizeof(long);
        memcpy(&word, in + done, chunk);
        if (ptrace(PTRACE_POKEDATA, pid, (void *)(uintptr_t)(address + done), (void *)word) == -1) return -1;
    }
    return 0;
}

/* ---------------------------------------------------------------- remote symbol resolution
 *
 * The injector runs as root on the same device, so the exact ELF files the target mapped are
 * readable from disk. We locate the library mapping in /proc/<pid>/maps, parse the local copy's
 * SHT_DYNSYM section and return the runtime address (mapping bias + st_value). */

typedef struct { uint64_t start, end, offset; char perms[5]; char path[256]; } Mapping;

/* All mappings of the named library in address order, with permissions and file offset. The
 * target can map extra read-only copies of the same file (anti-tamper integrity checks), so
 * callers must not assume the first mapping is the executable one. */
static int read_mappings(pid_t pid, const char *library, Mapping *out, size_t max) {
    char path[64];
    snprintf(path, sizeof(path), "/proc/%d/maps", pid);
    FILE *input = fopen(path, "re");
    if (!input) return -1;
    const char *slash = strrchr(library, '/');
    const char *name = slash ? slash + 1 : library;
    char *line = NULL; size_t capacity = 0; size_t found = 0;
    while (getline(&line, &capacity, input) >= 0) {
        unsigned long long start, end, offset; char perms[8];
        memset(perms, 0, sizeof(perms));
        if (sscanf(line, "%llx-%llx %7s %llx", &start, &end, perms, &offset) != 4) continue;
        char *file = strchr(line, '/');
        if (!file) continue;
        char *newline = strpbrk(file, "\r\n");
        if (newline) *newline = 0;
        const char *base = strrchr(file, '/');
        base = base ? base + 1 : file;
        if (strcmp(base, name) || found >= max) continue;
        Mapping *map = &out[found++];
        map->start = start; map->end = end; map->offset = offset;
        memcpy(map->perms, perms, 4);
        snprintf(map->path, sizeof(map->path), "%s", file);
    }
    free(line); fclose(input);
    return (int)found;
}

static int resolve_local(pid_t pid, const char *library, const char *symbol, uint64_t *address) {
    Mapping maps[64];
    int count = read_mappings(pid, library, maps, sizeof(maps) / sizeof(maps[0]));
    if (count < 1) { errno = ENOENT; return -1; }
    int fd = open(maps[0].path, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return -1;
    Elf64_Ehdr header;
    if (read(fd, &header, sizeof(header)) != sizeof(header) || memcmp(header.e_ident, ELFMAG, SELFMAG)
        || header.e_ident[EI_CLASS] != ELFCLASS64 || header.e_machine != EM_AARCH64) { close(fd); errno = ENOEXEC; return -1; }
    Elf64_Shdr *sections = NULL;
    if (header.e_shoff && header.e_shnum) {
        sections = calloc(header.e_shnum, sizeof(*sections));
        if (!sections || pread(fd, sections, header.e_shnum * sizeof(*sections), header.e_shoff)
            != (ssize_t)(header.e_shnum * sizeof(*sections))) { free(sections); close(fd); errno = EIO; return -1; }
    }
    Elf64_Shdr *symtab = NULL, *strtab = NULL;
    for (int i = 0; i < header.e_shnum; i++) {
        if (sections[i].sh_type == SHT_DYNSYM && !symtab) {
            symtab = &sections[i];
            if (symtab->sh_link < header.e_shnum) strtab = &sections[symtab->sh_link];
        }
    }
    if (!symtab || !strtab || !symtab->sh_size) { free(sections); close(fd); errno = ENOENT; return -1; }
    if (!symtab->sh_entsize) { free(sections); close(fd); errno = ENOENT; return -1; }
    size_t sym_count = symtab->sh_size / symtab->sh_entsize;
    Elf64_Sym *symbols = calloc(sym_count ? sym_count : 1, sizeof(*symbols));
    char *strings = calloc(strtab->sh_size ? strtab->sh_size : 1, 1);
    if (!symbols || !strings
        || pread(fd, symbols, symtab->sh_entsize * (symtab->sh_size / symtab->sh_entsize), symtab->sh_offset) <= 0
        || pread(fd, strings, strtab->sh_size, strtab->sh_offset) <= 0) {
        free(symbols); free(strings); free(sections); close(fd); errno = EIO; return -1;
    }
    uint64_t value = 0;
    int found = -1;
    for (size_t i = 0; i < sym_count; i++) {
        if (ELF64_ST_TYPE(symbols[i].st_info) != STT_FUNC || !symbols[i].st_value) continue;
        if (strcmp(strings + symbols[i].st_name, symbol)) continue;
        value = symbols[i].st_value;
        found = 0; break;
    }
    free(symbols); free(strings); free(sections); close(fd);
    if (found) { errno = ENOENT; return -1; }
    /* Anchor the bias at a mapping that contains the ELF header (offset 0), then require the
     * resolved address to fall inside an executable mapping of the same file. Anti-tamper
     * read-only decoy copies share the library file but can never host callable code. */
    for (int i = 0; i < count; i++) {
        if (maps[i].offset) continue;
        uint64_t candidate = maps[i].start + value;
        for (int j = 0; j < count; j++) {
            if (maps[j].perms[2] != 'x') continue;
            if (candidate >= maps[j].start && candidate < maps[j].end) { *address = candidate; return 0; }
        }
    }
    errno = ENOEXEC;
    return -1;
}

int pgrazor_remote_symbol(pid_t pid, const char *library, const char *symbol, uint64_t *address) {
    /* dlopen/android_dlopen_ext live in libdl.so, everything else in libc.so on bionic. */
    static const char *candidates[2];
    candidates[0] = library;
    candidates[1] = strcmp(library, "dlopen") && strcmp(library, "dlsym")
                 && strcmp(library, "dlclose") && strcmp(library, "android_dlopen_ext")
                 && strcmp(library, "dlerror") ? "libdl.so" : NULL;
    for (int i = 0; i < 2 && candidates[i]; i++) {
        if (!resolve_local(pid, candidates[i], symbol, address)) return 0;
    }
    errno = ENOENT;
    return -1;
}

/* ---------------------------------------------------------------- trace lifecycle */

/* Blocks until the tracee stops or exits. Returns a raw status, -2 on exit, -1 on error. */
static int wait_stop(PgrazorTrace *trace) {
    int status;
    pid_t done;
    do { done = waitpid(trace->pid, &status, __WALL); } while (done < 0 && errno == EINTR);
    if (done < 0) return -1;
    if (WIFEXITED(status) || WIFSIGNALED(status)) { trace->exited = 1; trace->detached = 1; return -2; }
    return status;
}

/* Same, but gives up after timeout_ms: -3 on timeout. Used by the syscall-boundary walk,
 * which must not hang when the thread never reaches a sleeping syscall. */
static int wait_stop_ms(PgrazorTrace *trace, int timeout_ms) {
    uint64_t deadline = now_ms() + (uint64_t)timeout_ms;
    do {
        int status;
        pid_t done = waitpid(trace->pid, &status, __WALL | WNOHANG);
        if (done == trace->pid) {
            if (WIFEXITED(status) || WIFSIGNALED(status)) { trace->exited = 1; trace->detached = 1; return -2; }
            if (WIFSTOPPED(status)) return status;
        } else if (done < 0 && errno != EINTR) {
            return -1;
        }
        if (now_ms() >= deadline) { errno = ETIMEDOUT; return -3; }
        struct timespec nap = {0, 2 * 1000 * 1000};
        nanosleep(&nap, NULL);
    } while (1);
}

/* Syscalls a main thread is expected to sleep in: a quiescent stop means the thread has no
 * pending user-space work and its register state is a safe save point. */
static int quiescent_syscall(uint64_t number) {
    return number == __NR_epoll_pwait || number == __NR_ppoll || number == __NR_pselect6
        || number == __NR_nanosleep || number == __NR_clock_nanosleep
#ifdef __NR_epoll_pwait2
        || number == __NR_epoll_pwait2
#endif
        ;
}

/* Best-effort read of the regset that carries the in-flight syscall number; a thread blocked
 * in epoll_pwait/nanosleep et al. reports it. */
static int read_syscall_number(pid_t pid, int *number) {
    struct iovec data = {number, sizeof(*number)};
    if (ptrace(PTRACE_GETREGSET, pid, (void *)NT_ARM_SYSTEM_CALL, &data)) return -1;
    return data.iov_len == sizeof(*number) ? 0 : -1;
}

static int read_registers(pid_t pid, struct user_pt_regs *regs) {
    struct iovec data = {regs, sizeof(*regs)};
    return ptrace(PTRACE_GETREGSET, pid, (void *)NT_PRSTATUS, &data) ? -1 : 0;
}

/* Optional vector regsets (SVE / SSVE / ZA) are captured only when the running CPU exposes
 * the matching feature; older kernels fail the read with EIO/EINVAL and are skipped. The
 * captured state is recorded in vector_state so trace_close() restores exactly what was
 * saved, and the injector's report can state what was protected. */
static int save_vector(PgrazorTrace *trace, int note, unsigned char **output, size_t *bytes) {
    int kind = note == NT_ARM_SVE ? 0 : note == NT_ARM_SSVE ? 1 : 2;
    unsigned long available = getauxval(note == NT_ARM_SVE ? AT_HWCAP : AT_HWCAP2);
    unsigned long required = note == NT_ARM_SVE ? HWCAP_SVE : HWCAP2_SME;
    if (!(available & required)) return 0;
    trace->stage = note == NT_ARM_SVE ? "SAVE_SVE" : note == NT_ARM_SSVE ? "SAVE_SSVE" : "SAVE_ZA";
    struct user_sve_header header;
    memset(&header, 0, sizeof(header));
    struct iovec data = {&header, sizeof(header)};
    if (ptrace(PTRACE_GETREGSET, trace->pid, (void *)(intptr_t)note, &data)) {
        if (errno == EINVAL || errno == ENODEV || errno == EIO) return 0;
        return -1;
    }
    /* A regset shorter than its own header (the kernel's "inactive" SSVE report on CPUs with
     * SVE but no SME) carries no vector payload and must not be restored. */
    if (kind == 1 && (data.iov_len != sizeof(header)
                      || (header.size != 8 && header.size != sizeof(header))
                      || (header.flags & ~SVE_PT_VL_INHERIT) || header.__reserved
                      || !__sve_vl_valid(header.vl) || !__sve_vl_valid(header.max_vl)
                      || header.vl > header.max_vl
                      || header.max_size != SVE_PT_SIZE(__sve_vq_from_vl(header.max_vl), SVE_PT_REGS_SVE)
                      || !trace->sve || trace->sve_bytes < sizeof(header))) {
        return 0;
    }
    if (data.iov_len != sizeof(header) || header.size < sizeof(header) || header.size > 1048576
        || (kind == 1 && header.size == sizeof(header))) { errno = ENOTSUP; return -1; }
    unsigned char *buffer = calloc(1, header.size);
    if (!buffer) return -1;
    data.iov_base = buffer; data.iov_len = header.size;
    if (ptrace(PTRACE_GETREGSET, trace->pid, (void *)(intptr_t)note, &data)) {
        int error = errno; free(buffer); errno = error; return -1;
    }
    if (data.iov_len != header.size) { free(buffer); errno = ENOTSUP; return -1; }
    *output = buffer; *bytes = header.size;
    return 0;
}

/* Walk the stopped main thread to a quiescent syscall boundary before its registers are
 * saved, so the save point is never captured mid-signal. Returns 0 on a quiescent (or
 * single-stepped) boundary, 1 when the walk was skipped (save point kept as-is, not fatal),
 * -1 on a real error. Requires PTRACE_O_TRACESYSGOOD on the tracer. */
static int syscall_boundary(PgrazorTrace *trace) {
    trace->stage = "BOUNDARY";
    struct ptrace_syscall_info info;
    int have_syscall_info = !ptrace(PTRACE_GET_SYSCALL_INFO, trace->pid, sizeof(info), &info);
    if (!have_syscall_info) {
        int unsupported = errno;
        if (unsupported != EIO && unsupported != EINVAL && unsupported != ENOSYS) return -1;
        /* Kernels without syscall info: single-step once and accept a plain step trap; an
         * instruction boundary is a good-enough save point, anything else keeps the current
         * save point as-is. */
        if (ptrace(PTRACE_SINGLESTEP, trace->pid, NULL, NULL)) return -1;
        trace->stopped = 0;
        int status = wait_stop(trace);
        if (status == -2) return -1;
        if (status < 0) return 1;
        trace->stopped = 1;
        siginfo_t information;
        memset(&information, 0, sizeof(information));
        ptrace(PTRACE_GETSIGINFO, trace->pid, NULL, &information);
        if (WSTOPSIG(status) == SIGTRAP && information.si_code == TRAP_TRACE
            && !((unsigned)status >> 16)) {
            trace->boundary = PGRazor_BOUNDARY_STEP;
            return 0;
        }
        trace->boundary = PGRazor_BOUNDARY_SKIPPED;
        return 1;
    }
    int current_syscall = -1;
    if (read_syscall_number(trace->pid, &current_syscall)) return -1;
    int awaiting = current_syscall >= 0 && quiescent_syscall((uint64_t)current_syscall) ? current_syscall : -1;
    uint64_t deadline = now_ms() + 1500;
    for (unsigned step = 0; step < 128; step++) {
        uint64_t left = now_ms() >= deadline ? 0 : deadline - now_ms();
        if (!left) break;
        trace->stopped = 0;
        if (ptrace(PTRACE_SYSCALL, trace->pid, NULL, NULL)) return -1;
        int status = wait_stop_ms(trace, left > INT_MAX ? INT_MAX : (int)left);
        if (status == -2) return -1;
        if (status < 0) { trace->boundary = PGRazor_BOUNDARY_SKIPPED; return 1; }
        trace->stopped = 1;
        /* With TRACESYSGOOD, syscall-stops arrive as SIGTRAP|0x80; anything else is a real
         * signal that belongs to the game - leave it pending and keep the save point. */
        if (WSTOPSIG(status) != (SIGTRAP | 0x80)) {
            trace->boundary = PGRazor_BOUNDARY_SKIPPED;
            return 1;
        }
        memset(&info, 0, sizeof(info));
        if (ptrace(PTRACE_GET_SYSCALL_INFO, trace->pid, sizeof(info), &info) < 0) {
            trace->boundary = PGRazor_BOUNDARY_SKIPPED;
            return 1;
        }
        struct user_pt_regs initial;
        if (read_registers(trace->pid, &initial)) return -1;
        if (info.op == PTRACE_SYSCALL_INFO_ENTRY) {
            awaiting = quiescent_syscall(info.entry.nr) ? (int)info.entry.nr : -1;
        } else if (info.op == PTRACE_SYSCALL_INFO_EXIT) {
            /* -ERESTARTSYS..-ERESTART_RESTARTBLOCK means the syscall will be restarted, so
             * the thread is not yet quiescent at this boundary. */
            if (awaiting >= 0 && !((int64_t)initial.regs[0] <= -512 && (int64_t)initial.regs[0] >= -516)) {
                trace->boundary = PGRazor_BOUNDARY_QUIESCENT;
                return 0;
            }
            awaiting = -1;
        }
    }
    /* Budget exhausted or timeout: keep the current save point rather than fail. */
    trace->boundary = PGRazor_BOUNDARY_SKIPPED;
    return 1;
}

int pgrazor_trace_open(PgrazorTrace *trace, pid_t pid, uint64_t ticks, int seize) {
    memset(trace, 0, sizeof(*trace));
    trace->pid = pid; trace->start_ticks = ticks; trace->seized = seize; trace->process_fd = -1;
    char observed = 0;
    if (pgrazor_process_check(pid, ticks, &observed)) return -1;
    if (observed == 'T' || observed == 't') { /* a stopped target would never stop again */ errno = EBUSY; return -1; }
    /* The pidfd pins the exact process for the whole trace: the pid can be recycled the moment
       it is dropped, and the fd cannot. */
    {
        char path[64];
        snprintf(path, sizeof(path), "/proc/%d", pid);
        trace->process_fd = open(path, O_RDONLY | O_DIRECTORY | O_CLOEXEC);
        if (trace->process_fd < 0) { errno = ENOENT; return -1; }
    }
    trace->stage = seize ? "SEIZE" : "ATTACH";
    if (seize) {
        /* TRACESYSGOOD from the start: syscall stops then arrive as SIGTRAP|0x80 and stay
           distinguishable from real SIGTRAPs for the whole trace. */
        if (ptrace(PTRACE_SEIZE, pid, NULL, (void *)(uintptr_t)PTRACE_O_TRACESYSGOOD)) return -1;
        trace->attached = 1;
        if (ptrace(PTRACE_INTERRUPT, pid, NULL, NULL)) return -1;
    } else {
        if (ptrace(PTRACE_ATTACH, pid, NULL, NULL)) return -1;
        trace->attached = 1;
    }
    int status = wait_stop(trace);
    if (status == -2) return -1;
    if (status < 0) return -1;
    if (seize) {
        /* The interrupt must land as a group-stop; anything else is a signal that raced in. */
        if ((unsigned)status >> 16 != PTRACE_EVENT_STOP) { errno = EINTR; return -1; }
    } else {
        /* The attach SIGSTOP is one of possibly many signal-delivery stops the thread had in
           flight: re-deliver everything until the tracee really sits in the SIGSTOP. */
        for (unsigned attempt = 0; WSTOPSIG(status) != SIGSTOP; attempt++) {
            if (attempt >= 16) { errno = EINTR; return -1; }
            if (ptrace(PTRACE_CONT, pid, NULL, (void *)(intptr_t)WSTOPSIG(status))) return -1;
            trace->stopped = 0;
            status = wait_stop(trace);
            if (status == -2) return -1;
            if (status < 0) return -1;
        }
        /* TRACESYSGOOD only once the tracee is in the SIGSTOP (SETOPTIONS needs a stop). */
        if (ptrace(PTRACE_SETOPTIONS, pid, NULL, (void *)(uintptr_t)PTRACE_O_TRACESYSGOOD)) return -1;
    }
    trace->stopped = 1;
    if (syscall_boundary(trace) < 0) return -1; /* fatal; 1 = skipped, save point taken as-is */
    trace->stage = "SAVE_REGS";
    struct user_pt_regs initial;
    if (read_registers(pid, &initial)) return -1;
    trace->original = initial;
    struct user_fpsimd_state fp;
    struct iovec vector = {&fp, sizeof(fp)};
    if (!ptrace(PTRACE_GETREGSET, pid, (void *)NT_ARM_PRFPREG, &vector)) {
        trace->fp = malloc(sizeof(fp));
        if (!trace->fp) return -1;
        memcpy(trace->fp, &fp, sizeof(fp));
        trace->fp_bytes = sizeof(fp);
    }
    if (save_vector(trace, NT_ARM_SVE, &trace->sve, &trace->sve_bytes)
        || save_vector(trace, NT_ARM_SSVE, &trace->ssve, &trace->ssve_bytes)
        || save_vector(trace, NT_ARM_ZA, &trace->za, &trace->za_bytes)) return -1;
    if (trace->fp) trace->vector_state |= 1;
    if (trace->sve) trace->vector_state |= 2;
    if (trace->ssve) trace->vector_state |= 4;
    if (trace->za) trace->vector_state |= 8;
    trace->saved = 1;
    return 0;
}

/* Synchronous call on the stopped main thread: run the function with lr=0, let it execute at
 * full speed, and collect the return from the SIGSEGV it takes when it branches to address 0. */
int pgrazor_trace_call(PgrazorTrace *trace, uint64_t function, const uint64_t *args, size_t count,
                       uint64_t *output) {
    if (!trace->saved || !trace->stopped || trace->incomplete_call || !function || count > 8 || !output) {
        errno = EINVAL; return -1;
    }
    struct user_pt_regs registers = trace->original;
    for (size_t i = 0; i < 8; i++) registers.regs[i] = i < count ? args[i] : 0;
    registers.regs[30] = 0;
    registers.pc = function;
    registers.sp = trace->stack ? (trace->stack + 65536 - 256) & ~UINT64_C(15)
                                : (trace->original.sp - 256) & ~UINT64_C(15);
    long no_syscall = -1; /* NT_ARM_SYSTEM_CALL is a long regset; a 4-byte iovec reads stack garbage */
    struct iovec syscall = {&no_syscall, sizeof(no_syscall)};
    struct iovec data = {&registers, sizeof(registers)};
    if (ptrace(PTRACE_SETREGSET, trace->pid, (void *)NT_ARM_SYSTEM_CALL, &syscall)) return -1;
    if (ptrace(PTRACE_SETREGSET, trace->pid, (void *)NT_PRSTATUS, &data)) return -1;
    trace->registers_dirty = 1;
    trace->incomplete_call = 1;
    trace->stage = "REMOTE_CALL";
    if (ptrace(PTRACE_CONT, trace->pid, NULL, NULL)) return -1;
    trace->stopped = 0;
    int status = wait_stop(trace);
    if (status == -2) return -1; /* the process exited; nothing left to restore */
    if (status < 0) return -1;
    trace->stopped = 1; /* the tracee stopped again: either our controlled SEGV or a real fault */
    /* The tracee is stopped, so the original register set can always be put back - even when
       the call did not return cleanly. Leaving it stopped on our synthetic registers (LR=0,
       x0-x7 zeroed) would make the target crash the moment the borrowed function returns. */
    int call_failed = 0;
    struct user_pt_regs after;
    int read_ok = !read_registers(trace->pid, &after);
    siginfo_t information;
    memset(&information, 0, sizeof(information));
    int has_siginfo = !ptrace(PTRACE_GETSIGINFO, trace->pid, NULL, &information);
    /* Success = the function ran and returned through lr=0: SIGSEGV fetching address 0. */
    int clean_return = read_ok && after.pc == 0 && information.si_addr == 0
        && (information.si_code == SEGV_MAPERR || information.si_code == SEGV_ACCERR);
    if (WSTOPSIG(status) != SIGSEGV || !has_siginfo || !clean_return) {
        trace->fault_signal = WSTOPSIG(status);
        trace->fault_code = has_siginfo ? information.si_code : 0;
        trace->fault_pc = read_ok ? after.pc : 0;
        trace->fault_address = (uint64_t)(uintptr_t)information.si_addr;
        trace->delivery_signal = WSTOPSIG(status);
        trace->error = EFAULT; errno = EFAULT;
        call_failed = 1;
    }
    /* The tracee stopped again either way: clear incomplete_call so close() restores the
       original registers even when the call failed, instead of detaching on synthetic ones. */
    trace->incomplete_call = 0;
    if (call_failed) return -1;
    trace->controlled_returns++;
    *output = after.regs[0];
    return 0;
}

int pgrazor_trace_close(PgrazorTrace *trace) {
    if (trace->attached && trace->stopped && trace->registers_dirty && !trace->incomplete_call) {
        struct user_pt_regs check;
        struct iovec gpr = {&trace->original, sizeof(trace->original)};
        int failed = 0;
        /* Restore in the inverse of the save order: vector state first, then the integer
           registers, which the kernel validates last (the write to NT_PRSTATUS unblocks).
           Only regsets that were actually captured are written back. */
        if (trace->za) {
            struct iovec vector = {trace->za, trace->za_bytes};
            if (ptrace(PTRACE_SETREGSET, trace->pid, (void *)(intptr_t)NT_ARM_ZA, &vector)) failed = 1;
        }
        if (trace->ssve) {
            struct iovec vector = {trace->ssve, trace->ssve_bytes};
            if (ptrace(PTRACE_SETREGSET, trace->pid, (void *)(intptr_t)NT_ARM_SSVE, &vector)) failed = 1;
        }
        if (trace->sve) {
            struct iovec vector = {trace->sve, trace->sve_bytes};
            if (ptrace(PTRACE_SETREGSET, trace->pid, (void *)(intptr_t)NT_ARM_SVE, &vector)) failed = 1;
        }
        if (ptrace(PTRACE_SETREGSET, trace->pid, (void *)NT_PRSTATUS, &gpr)) failed = 1;
        if (trace->fp) {
            struct iovec vector = {trace->fp, trace->fp_bytes};
            if (ptrace(PTRACE_SETREGSET, trace->pid, (void *)NT_ARM_PRFPREG, &vector)) failed = 1;
        }
        long no_syscall = -1;
        struct iovec syscall = {&no_syscall, sizeof(no_syscall)};
        if (ptrace(PTRACE_SETREGSET, trace->pid, (void *)NT_ARM_SYSTEM_CALL, &syscall)) failed = 1;
        if (!failed && !read_registers(trace->pid, &check)
            && memcmp(&check, &trace->original, sizeof(check))) failed = 1;
        trace->restored = !failed;
    } else if (!trace->registers_dirty) {
        trace->restored = 1;
    }
    /* If a trace was left running (never reached: trace_call always blocks until a stop),
       stop it before restoring, so the writes land on a stopped thread. */
    if (trace->attached && !trace->exited && !trace->stopped && !trace->incomplete_call) {
        int interrupted = trace->seized
            ? (int)ptrace(PTRACE_INTERRUPT, trace->pid, NULL, NULL)
            : (int)syscall(__NR_tgkill, trace->pid, trace->pid, SIGSTOP);
        if (!interrupted) {
            int status = wait_stop(trace);
            if (status >= 0) trace->stopped = 1;
        }
    }
    if (trace->attached && !trace->exited) {
        trace->stage = "DETACH";
        /* Discard any pending signal - notably the controlled SEGV of the last remote call:
           registers were just restored, so the target must resume untouched. Re-delivering it
           would jump the game into address 0 and kill it after a successful injection. */
        if (ptrace(PTRACE_DETACH, trace->pid, NULL, (void *)0)) {
            /* the target may already be gone; a vanished pid at detach time is not a failure */
            if (errno != ESRCH) return -1;
        }
    }
    trace->detached = 1;
    if (trace->fp) { free(trace->fp); trace->fp = NULL; }
    if (trace->sve) { free(trace->sve); trace->sve = NULL; }
    if (trace->ssve) { free(trace->ssve); trace->ssve = NULL; }
    if (trace->za) { free(trace->za); trace->za = NULL; }
    if (trace->process_fd >= 0) { close(trace->process_fd); trace->process_fd = -1; }
    return 0;
}
