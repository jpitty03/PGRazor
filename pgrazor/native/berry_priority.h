#pragma once
#include <charconv>
#include <cstdint>
#include <string_view>

// Ordered catch berries shared by Autopilot and Shiny Sniper. The caller
// decides what an empty list means. Silver Pinap is 708, not 707.
namespace berry_priority {
inline bool valid(int id) {
    return id == 701 || id == 703 || id == 705 || id == 706 || id == 708;
}

inline bool parse(std::string_view text, int32_t (&ids)[3], uint32_t &count) {
    count = 0;
    if (text.empty()) return true;
    while (true) {
        const auto comma = text.find(',');
        const auto token = text.substr(0, comma);
        if (count == 3 || token.size() != 3) return false;
        int id = 0;
        const auto end = token.data() + token.size();
        const auto number = std::from_chars(token.data(), end, id);
        if (number.ec != std::errc{} || number.ptr != end || !valid(id)) return false;
        for (uint32_t i = 0; i < count; ++i) if (ids[i] == id) return false;
        ids[count++] = id;
        if (comma == std::string_view::npos) return true;
        text.remove_prefix(comma + 1);
    }
}
}
