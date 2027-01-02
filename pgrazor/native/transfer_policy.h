#pragma once
#include <cstdint>
#include <cstring>

// Same order as the Always keep checkboxes in SettingsPanel.
constexpr int32_t PGR_TRANSFER_KEEP_HATCHED = 1 << 14;
constexpr int32_t PGR_TRANSFER_KEEP_GBL = 1 << 15;
constexpr int32_t PGR_TRANSFER_KEEP_MELTAN = 1 << 16;
// Nothing was removed: the mask is still "all protect bits up to the highest one" and simply grew
// when the Meltan bit was added. (PGR_TRANSFER_KEEP_MELTAN << 1) - 1 = 131071 covers bits 0..16,
// whereas the old (PGR_TRANSFER_KEEP_GBL << 1) - 1 = 65535 covered bits 0..15 and would now wrongly
// mask the new Meltan bit out everywhere the mask is applied/validated.
constexpr int32_t PGR_TRANSFER_PROTECT_MASK = (PGR_TRANSFER_KEEP_MELTAN << 1) - 1;
// Meltan (dex 808) is a mythical the game reports as rare, but Keep legendary / mythical /
// Ultra Beasts no longer covers it: only this protect bit keeps it. Melmetal (809) is unaffected.
constexpr int32_t PGR_TRANSFER_MELTAN_SPECIES = 808;

struct PgrTransferInput {
    uint32_t version, size;
    int32_t attack, defense, stamina, species;
    // keep_iv: 0 keeps the original 90% cutoff (callers that predate the setting); otherwise
    // PGR_TRANSFER_KEEP_IV_SET | percent (0..100) keeps every Pokemon at or above that IV percent.
    // Bits 16..21 carry the keep-level setting (0 off, 1..50), which pgr_level_keep checks after decide.
    // Bits 22..28 carry the shiny minimum IV percent (0..100): the shiny rule keeps only shinies
    // whose percent, rounded as storage shows it (iv_percent.h), is at or above it.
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
// keep-level of 0..50 as well, or "K3|<percent>|<level>|<shiny percent>" with a shiny minimum IV of 0..100 too.
// Anything else returns 0, which the policy reads as the original 90% cutoff with every shiny kept.
inline uint32_t pgr_transfer_keep_iv_parse(const char *s, uint32_t n) {
    if (!s || n < 4 || n > 13 || s[0] != 'K' || s[2] != '|') return 0;
    if (s[1] == '1') {
        const int percent = pgr_transfer_number(s, 3, n, 100);
        return percent < 0 ? 0 : PGR_TRANSFER_KEEP_IV_SET | uint32_t(percent);
    }
    if (s[1] != '2' && s[1] != '3') return 0;
    uint32_t bar = 3;
    while (bar < n && s[bar] != '|') ++bar;
    const int percent = pgr_transfer_number(s, 3, bar, 100);
    uint32_t end = n;
    int shiny = 0;
    if (s[1] == '3') {
        end = bar + 1;
        while (end < n && s[end] != '|') ++end;
        shiny = end < n ? pgr_transfer_number(s, end + 1, n, 100) : -1;
    }
    const int level = bar < n ? pgr_transfer_number(s, bar + 1, end, 50) : -1;
    if (percent < 0 || level < 0 || shiny < 0) return 0;
    return PGR_TRANSFER_KEEP_IV_SET | uint32_t(percent) | (uint32_t(level) << 16) | (uint32_t(shiny) << 22);
}
// The percent a keep_iv value stands for, or -1 when it is malformed.
inline int pgr_transfer_keep_iv_percent(uint32_t keep_iv) {
    if (keep_iv == 0) return int(PGR_TRANSFER_KEEP_IV_DEFAULT);
    if ((keep_iv & ~0x1fff01ffu) || !(keep_iv & PGR_TRANSFER_KEEP_IV_SET) || (keep_iv & 0xffu) > 100 ||
        ((keep_iv >> 16) & 0x3fu) > 50 || ((keep_iv >> 22) & 0x7fu) > 100) return -1;
    return int(keep_iv & 0xffu);
}
// The keep-level a keep_iv value carries: 1..50 keeps every Pokemon at or above that level; 0 is off.
inline int pgr_transfer_keep_level(uint32_t keep_iv) {
    return pgr_transfer_keep_iv_percent(keep_iv) < 0 ? 0 : int((keep_iv >> 16) & 0x3fu);
}
// The IV percent a shiny needs for the shiny rule to keep it; 0 keeps every shiny.
inline int pgr_transfer_shiny_min_iv(uint32_t keep_iv) {
    return pgr_transfer_keep_iv_percent(keep_iv) < 0 ? 0 : int((keep_iv >> 22) & 0x7fu);
}
