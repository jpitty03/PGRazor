#pragma once
#include <cstdint>
#include <cstring>

// Same order as the Always keep checkboxes in SettingsPanel.
constexpr int32_t PGR_TRANSFER_KEEP_HATCHED = 1 << 14;
constexpr int32_t PGR_TRANSFER_PROTECT_MASK = (PGR_TRANSFER_KEEP_HATCHED << 1) - 1;

struct PgrTransferInput {
    uint32_t version, size;
    int32_t attack, defense, stamina, species;
    // keep_iv: 0 keeps the original 90% cutoff (callers that predate the setting); otherwise
    // PGR_TRANSFER_KEEP_IV_SET | percent (0..100) keeps every Pokemon at or above that IV percent.
    // Bits 16..21 carry the keep-level setting (0 off, 1..50), which pgr_level_keep checks after decide.
    uint32_t protect, known, flags, keep_all, keep_count, keep_iv;
    const int32_t *keep_ids;
};
struct PgrTransferApi {
    uint32_t version, size;
    int (*decide)(const PgrTransferInput *);
};
const void *pgrazor_transfer_policy_api(uint32_t version);

enum : uint32_t { PGR_TRANSFER_KEEP_IV_SET = 0x100u, PGR_TRANSFER_KEEP_IV_DEFAULT = 90u };

// A decimal number in s[from, to) without leading zeros, at most max; -1 otherwise.
inline int pgr_transfer_number(const char *s, uint32_t from, uint32_t to, int max) {
    if (to <= from || to - from > 3 || (to - from > 1 && s[from] == '0')) return -1;
    int value = 0;
    for (uint32_t i = from; i < to; ++i) {
        if (s[i] < '0' || s[i] > '9') return -1;
        value = value * 10 + (s[i] - '0');
    }
    return value <= max ? value : -1;
}
// Transport string slot 25 -> keep_iv: "K1|<percent>" (percent 0..100), or "K2|<percent>|<level>" with a
// keep-level of 0..50 as well. Anything else returns 0, which the policy reads as the original 90% cutoff.
inline uint32_t pgr_transfer_keep_iv_parse(const char *s, uint32_t n) {
    if (!s || n < 4 || n > 9 || s[0] != 'K' || s[2] != '|') return 0;
    if (s[1] == '1') {
        const int percent = pgr_transfer_number(s, 3, n, 100);
        return percent < 0 ? 0 : PGR_TRANSFER_KEEP_IV_SET | uint32_t(percent);
    }
    if (s[1] != '2') return 0;
    uint32_t bar = 3;
    while (bar < n && s[bar] != '|') ++bar;
    const int percent = pgr_transfer_number(s, 3, bar, 100);
    const int level = bar < n ? pgr_transfer_number(s, bar + 1, n, 50) : -1;
    if (percent < 0 || level < 0) return 0;
    return PGR_TRANSFER_KEEP_IV_SET | uint32_t(percent) | (uint32_t(level) << 16);
}
// The percent a keep_iv value stands for, or -1 when it is malformed.
inline int pgr_transfer_keep_iv_percent(uint32_t keep_iv) {
    if (keep_iv == 0) return int(PGR_TRANSFER_KEEP_IV_DEFAULT);
    if ((keep_iv & ~0x3f01ffu) || !(keep_iv & PGR_TRANSFER_KEEP_IV_SET) || (keep_iv & 0xffu) > 100 ||
        ((keep_iv >> 16) & 0x3fu) > 50) return -1;
    return int(keep_iv & 0xffu);
}
// The keep-level a keep_iv value carries: 1..50 keeps every Pokemon at or above that level; 0 is off.
inline int pgr_transfer_keep_level(uint32_t keep_iv) {
    return pgr_transfer_keep_iv_percent(keep_iv) < 0 ? 0 : int((keep_iv >> 16) & 0x3fu);
}
