#pragma once
#include "smart_catch_config.h"

namespace pgr_research {
struct Throw {int ball=1,grade=3;bool curve=true;};
// Autopilot's standard ball, throw rating and curveball for research encounters. Its other rules (ball by catch
// chance, Ultra Ball rules, species lists) do not apply here. An unreadable or invalid string gives the defaults.
inline Throw throw_settings(const PgrRuntimeTransportApi *transport){
 std::string text;if(!pgr_smart_config_text(transport,text))return {};
 PgrSmartSettings s{};pgr_smart_parse_settings(text.data(),text.size(),&s);
 return {s.ball,s.grade,s.curve==1};
}
}
