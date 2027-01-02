// PGRazor standalone injector: shared contract between the injector binary (runs as root,
// outside the game) and the bootstrap payload (dlopen'd into the game process).
//
// The injector ptrace-attaches to the game, remote-dlopens the bootstrap library and calls
// pgrazor_inject_bootstrap exactly once. The bootstrap spawns its own thread and returns; the
// thread boots the PGRazor Java side through the JVM that is already running in the game.
//
// This replaces the Zygisk loader path. The Zygisk module stays available for users who prefer
// boot-time injection; both paths end in the same RootedEntry bootstrap.
#ifndef PGRazor_INJECT_H
#define PGRazor_INJECT_H

#include <stddef.h>
#include <stdint.h>

#define PGRazor_INJECT_MAGIC 0x524a5047u /* 'RGJP' */
#define PGRazor_INJECT_ABI 1u

typedef struct {
    uint32_t magic;
    uint32_t abi;
    uint32_t pid;             /* target pid, echoed by the payload */
    uint32_t page_size;       /* target page size, echoed by the payload */
    const char *dex_path;     /* staged mod dex, readable by the game uid */
    const char *payload_path; /* staged native payload (.so), readable by the game uid */
    const char *data_dir;     /* the game's own data directory */
    uint32_t flags;           /* 0 for now */
} PgrazorInjectConfig;

typedef struct {
    uint32_t magic;
    uint32_t abi;
    uint32_t pid;
    uint32_t page_size;
    uint32_t status;          /* 0 = bootstrap thread spawned, 1 = rejected config */
    uint32_t jvm_found;       /* set by the thread; the injector does not wait for it */
    uint32_t reserved[8];
    char detail[192];
} PgrazorInjectReport;

#endif /* PGRazor_INJECT_H */
