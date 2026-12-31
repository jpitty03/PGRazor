// PGRazor remote-call machinery: ptrace attach/seize, register save/restore, remote memory
// access and synchronous remote function calls on the traced (main) thread.
//
// The full register state is preserved across every remote call: integer registers and the
// fp/vector state (arm64 FPSIMD plus SVE/SSVE/ZA when the CPU exposes it, hwcaps-checked;
// x86_64 the XSAVE area). Before the first call the traced thread is walked to a quiescent
// syscall boundary when the kernel supports PTRACE_GET_SYSCALL_INFO, so registers are never
// snapshotted mid-signal. The arm64 and x86_64 register differences live in remote_arch.h.
#ifndef PGRazor_REMOTE_H
#define PGRazor_REMOTE_H

#include <linux/elf.h>  /* NT_PRSTATUS and the fp/vector note numbers */
#include "remote_arch.h" /* arch_gpr_t and the CPU-specific register layer */

#if defined(__aarch64__)
/* The arm64 fp register set is named NT_ARM_PRFPREG in some references; the kernel uapi
 * calls the same regset NT_ARM_VFP (0x400). Map it so fp save/restore works on device. */
#ifndef NT_ARM_PRFPREG
#define NT_ARM_PRFPREG NT_ARM_VFP
#endif
/* Vector regset numbers (linux/elf.h); older NDK headers lack the SSVE/ZA entries. */
#ifndef NT_ARM_SSVE
#define NT_ARM_SSVE 0x40b
#endif
#ifndef NT_ARM_ZA
#define NT_ARM_ZA 0x40c
#endif
#endif
#include <stddef.h>
#include <stdint.h>
#include <sys/types.h>

typedef struct {
    pid_t pid;
    uint64_t start_ticks;
    int attached;
    int seized;
    int stopped;
    int exited;
    int saved;
    int registers_dirty;
    int incomplete_call;
    int call_timeout_ms;        /* per-call deadline; 0 uses the built-in default */
    int delivery_signal;
    int controlled_returns;
    int restored;
    int detached;
    int vector_state;           /* bitmask: 1=FP/SIMD, 2=SVE, 4=SSVE, 8=ZA was saved */
    int boundary;               /* how the pre-call stop was reached (see PGRazorTrace below) */
    arch_gpr_t original;
    unsigned char *fp;          /* fp/vector image (arm64 NT_ARM_PRFPREG, x86_64 XSAVE/NT_PRFPREG) */
    size_t fp_bytes;
    int fp_note;                /* the regset note fp was read with, for an exact restore */
    unsigned char *sve;         /* NT_ARM_SVE image, NULL when the CPU/kernel lacks it */
    size_t sve_bytes;
    unsigned char *ssve;        /* NT_ARM_SSVE image (scalable SVE, requires SME2) */
    size_t ssve_bytes;
    unsigned char *za;          /* NT_ARM_ZA image (streaming SVE accumulator, requires SME) */
    size_t za_bytes;
    uint64_t stack;             /* scratch mmap in the target */
    int process_fd;             /* pidfd for /proc/<pid>, -1 when unavailable */
    const char *stage;
    int error;
    int fault_signal, fault_code;
    uint64_t fault_pc, fault_address;
} PgrazorTrace;

/* Values for PgrazorTrace::boundary: how the pre-call stop was established. */
enum {
    PGRazor_BOUNDARY_UNKNOWN  = 0, /* no syscall-info support; save point taken as-is */
    PGRazor_BOUNDARY_QUIESCENT = 1, /* walked to a sleeping syscall boundary */
    PGRazor_BOUNDARY_STEP      = 2, /* single-stepped onto an instruction boundary */
    PGRazor_BOUNDARY_SKIPPED   = 3  /* boundary walk abandoned; save point taken as-is */
};

uint64_t pgrazor_start_ticks(pid_t);
int pgrazor_process_check(pid_t, uint64_t, char *state);
pid_t pgrazor_find_package_pid(const char *package);
int pgrazor_remote_symbol(pid_t, const char *lib, const char *sym, uint64_t *address);
int pgrazor_remote_read(pid_t, uint64_t, void *, size_t);
int pgrazor_remote_write(pid_t, uint64_t, const void *, size_t);
int pgrazor_trace_open(PgrazorTrace *, pid_t, uint64_t, int seize);
int pgrazor_trace_call(PgrazorTrace *, uint64_t function, const uint64_t *args, size_t count,
                       uint64_t *output);
int pgrazor_trace_close(PgrazorTrace *);

#endif /* PGRazor_REMOTE_H */
