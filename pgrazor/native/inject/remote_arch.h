// PGRazor remote-call CPU layer.
//
// remote.c holds the arch-neutral ptrace lifecycle; every place that touches CPU registers,
// the call ABI or the in-flight syscall number goes through this header. Two backends exist:
// arm64 (phones) and x86_64 (the MuMu emulator, where ART and the JVM run as native x86_64
// even though the game's own code is ARM under the native bridge). Only one is compiled, chosen
// by the toolchain target, so the injector binary matches the CPU it runs on.
#ifndef PGRazor_REMOTE_ARCH_H
#define PGRazor_REMOTE_ARCH_H

#include <elf.h>
#include <stdint.h>
#include <string.h>
#include <sys/ptrace.h>
#include <sys/types.h>
#include <sys/uio.h>

/* NT_PRSTATUS carries the integer register set on both arches; the fp/vector note differs. */
#ifndef NT_PRFPREG
#define NT_PRFPREG 2
#endif
#ifndef NT_X86_XSTATE
#define NT_X86_XSTATE 0x202
#endif

#if defined(__aarch64__)

#include <asm/ptrace.h> /* struct user_pt_regs, struct user_fpsimd_state */

typedef struct user_pt_regs arch_gpr_t;
#define ARCH_ELF_MACHINE EM_AARCH64
#define ARCH_MAX_ARGS 8
#define ARCH_NAME "arm64"

static inline uint64_t arch_pc(const arch_gpr_t *r) { return r->pc; }
static inline uint64_t arch_sp(const arch_gpr_t *r) { return r->sp; }
static inline uint64_t arch_ret(const arch_gpr_t *r) { return r->regs[0]; }
/* The syscall return value a syscall-exit stop reports (ERESTART range check lives in remote.c). */
static inline int64_t arch_syscall_ret(const arch_gpr_t *r) { return (int64_t)r->regs[0]; }

/* Lay out the borrowed call: integer args, a zero return address, the entry pc and the scratch
 * stack. On arm64 the return address is the link register, so no target memory is written
 * (*ret_slot stays 0); the function traps to pc=0 when it returns. */
static inline void arch_prep_call(arch_gpr_t *r, uint64_t fn, const uint64_t *args, size_t count,
                                  uint64_t stack_top, uint64_t *ret_slot, uint64_t *ret_value) {
    for (size_t i = 0; i < 8; i++) r->regs[i] = i < count ? args[i] : 0;
    r->regs[30] = 0;                       /* lr = 0: the return branches to address 0 */
    r->pc = fn;
    r->sp = (stack_top - 256) & ~UINT64_C(15);
    *ret_slot = 0;
    *ret_value = 0;
}

/* The in-flight syscall number of a thread stopped in a syscall; arm64 exposes a dedicated
 * regset. Returns 0 and sets *number, or -1 when unavailable. */
static inline int arch_inflight_syscall(pid_t pid, int *number) {
#ifndef NT_ARM_SYSTEM_CALL
#define NT_ARM_SYSTEM_CALL 0x404
#endif
    struct iovec data = {number, sizeof(*number)};
    if (ptrace(PTRACE_GETREGSET, pid, (void *)NT_ARM_SYSTEM_CALL, &data)) return -1;
    return data.iov_len == sizeof(*number) ? 0 : -1;
}

/* Cancel any pending syscall restart on the stopped thread (arm64: write -1 to the syscall
 * regset). On x86_64 the same effect comes from orig_rax, written with the integer registers,
 * so this is a no-op there. */
static inline int arch_cancel_syscall_restart(pid_t pid) {
    long none = -1;                        /* a 4-byte iovec would read stack garbage: regset is long */
    struct iovec data = {&none, sizeof(none)};
    return ptrace(PTRACE_SETREGSET, pid, (void *)NT_ARM_SYSTEM_CALL, &data) ? -1 : 0;
}

#elif defined(__x86_64__)

#include <sys/user.h> /* struct user_regs_struct */

typedef struct user_regs_struct arch_gpr_t;
#define ARCH_ELF_MACHINE EM_X86_64
#define ARCH_MAX_ARGS 6                    /* SysV passes the first 6 integer args in registers */
#define ARCH_NAME "x86_64"

static inline uint64_t arch_pc(const arch_gpr_t *r) { return r->rip; }
static inline uint64_t arch_sp(const arch_gpr_t *r) { return r->rsp; }
static inline uint64_t arch_ret(const arch_gpr_t *r) { return r->rax; }
static inline int64_t arch_syscall_ret(const arch_gpr_t *r) { return (int64_t)r->rax; }

/* Lay out the borrowed call: SysV arg registers, a zero return address pushed on the scratch
 * stack, rip at the entry and orig_rax=-1 so the kernel never treats the resume as a syscall
 * restart. ret_slot and ret_value tell remote.c to poke the fake return address onto the stack.
 * SysV wants (rsp+8) 16-aligned at entry, so the slot sits one word below a 16-aligned top. */
static inline void arch_prep_call(arch_gpr_t *r, uint64_t fn, const uint64_t *args, size_t count,
                                  uint64_t stack_top, uint64_t *ret_slot, uint64_t *ret_value) {
    if (count > 0) r->rdi = args[0];
    if (count > 1) r->rsi = args[1];
    if (count > 2) r->rdx = args[2];
    if (count > 3) r->rcx = args[3];
    if (count > 4) r->r8 = args[4];
    if (count > 5) r->r9 = args[5];
    r->rax = 0;                            /* al = 0 vector args, for any variadic callee */
    r->orig_rax = (unsigned long long)-1;  /* not a syscall: no restart on resume */
    r->rip = fn;
    uint64_t slot = (stack_top & ~UINT64_C(15)) - 8;
    r->rsp = slot;
    *ret_slot = slot;                      /* write 0 here so the call returns to address 0 */
    *ret_value = 0;
}

static inline int arch_inflight_syscall(pid_t pid, int *number) {
    arch_gpr_t regs;
    struct iovec data = {&regs, sizeof(regs)};
    if (ptrace(PTRACE_GETREGSET, pid, (void *)NT_PRSTATUS, &data)) return -1;
    *number = (int)(long long)regs.orig_rax; /* -1 when the thread is not in a syscall */
    return 0;
}

static inline int arch_cancel_syscall_restart(pid_t pid) { (void)pid; return 0; }

#else
#error "pgrazor injector: unsupported target architecture (need arm64 or x86_64)"
#endif

#endif /* PGRazor_REMOTE_ARCH_H */
