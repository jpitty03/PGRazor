#include "shundo_map_policy.h"
#undef NDEBUG
#include <cassert>
#include <cstdio>

static bool masked;
static int64_t clear_ms;
bool pgr_battery_world_hidden(){return masked;}
int64_t pgr_menu_map_clear_ms(){return clear_ms;}

int main(){
    // Normal rendering and the black overlay both leave the world mask alone.
    clear_ms=5000;
    assert(shundo_map_ready(true,true));
    assert(!shundo_map_ready(true,false));
    assert(!shundo_map_ready(false,true));

    // The camera goes dark while the controls remain on the map.
    masked=true;
    assert(shundo_map_ready(true,false));
    assert(!shundo_map_ready(false,false));
    assert(!shundo_map_ready(false,true));
    clear_ms=-1;
    assert(!shundo_map_ready(true,false));
    clear_ms=0;
    assert(!shundo_map_ready(true,false));
    assert(!shundo_map_ready(true,true)); // stale camera signal behind a menu
    clear_ms=349;
    assert(!shundo_map_ready(true,false));
    clear_ms=350;
    assert(shundo_map_ready(true,false));

    // Once the mask is restored the camera is authoritative again.
    masked=false;
    assert(!shundo_map_ready(true,false));
    assert(shundo_map_ready(true,true));
    std::puts("Shiny Sniper map visibility passed");
}
