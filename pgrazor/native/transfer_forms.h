#pragma once
#include "transfer_forms_data.h"
#include <cstddef>
#include <iterator>

namespace pgr_transfer_forms {
enum class Classification { Ordinary, Costume, Unknown };

// A missing display field is different from a successfully read Unset (0).
// The caller already checked Costume and OriginalCostume, which take precedence.
template <typename Lookup>
Classification classify(int32_t species, int32_t form, bool readable, Lookup live) {
    if (!readable || form < 0 || species <= 0) return Classification::Unknown;
    if (!form) return Classification::Ordinary;
    if (static_cast<std::size_t>(form) < std::size(species_by_form)) {
        const int dex = species_by_form[form];
        if (dex == -species) return Classification::Costume;
        if (dex == species || (form == 776 && species == 32 && dex == 29))
            return Classification::Ordinary;
        if (dex) return Classification::Unknown;  // Inconsistent form/species pair.
    }
    const int result = live();
    if (result == 1) return Classification::Costume;
    if (result == 0) return Classification::Ordinary;
    return Classification::Unknown;
}
}  // namespace pgr_transfer_forms
