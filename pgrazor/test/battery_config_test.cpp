#include "../native/battery_config.h"
#include <cassert>

int main(){
    // Actual Control.batteryConfig() output for Minimal/Detailed AOD.
    const auto aod=pgr_parse_battery_config("B3|1|1|1|1|0",12);
    assert(aod.dark&&aod.res&&aod.fps&&aod.quality&&!aod.world);
    const auto hidden=pgr_parse_battery_config("B3|1|1|1|0|1",12);
    assert(!hidden.dark&&hidden.world);
    assert(!pgr_parse_battery_config("B3|0|0|0|0|0",12).dark);
    assert(!pgr_parse_battery_config("B2|1|1|1|0|1",12).dark);
    assert(!pgr_parse_battery_config("B3|1|1|x|1|0",12).dark);
    assert(!pgr_parse_battery_config("B3|1|1|1:1|0",12).dark);
    assert(!pgr_parse_battery_config("B3|1|1|1|1|0",11).dark);
    assert(!pgr_parse_battery_config(nullptr,12).dark);
}
