#include "automation_map_fixture.h"
#undef NDEBUG
#include <cassert>
#include <cstdio>

using namespace map_fixture;

int main(){
    // Normal rendering and the black overlay both leave the world mask alone.
    clear_ms=5000;
    assert(pgr_automation_map_ready(true,true));
    assert(!pgr_automation_map_ready(true,false));
    assert(!pgr_automation_map_ready(false,true));

    // The camera goes dark while the controls remain on the map.
    masked=true;
    assert(pgr_automation_map_ready(true,false));
    assert(!pgr_automation_map_ready(false,false));
    assert(!pgr_automation_map_ready(false,true));
    clear_ms=-1;
    assert(!pgr_automation_map_ready(true,false));
    assert(!pgr_automation_map_ready(true,true));
    clear_ms=0;
    assert(!pgr_automation_map_ready(true,false));
    assert(!pgr_automation_map_ready(true,true)); // stale camera signal behind a menu
    clear_ms=349;
    assert(!pgr_automation_map_ready(true,false));
    clear_ms=350;
    assert(pgr_automation_map_ready(true,false));

    // Once the mask is restored the camera is authoritative again.
    masked=false;
    assert(!pgr_automation_map_ready(true,false));
    assert(pgr_automation_map_ready(true,true));
    std::puts("Automation map readiness passed");
}
