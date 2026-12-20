#pragma once
#include <cstddef>
#include <cstring>

// Slot 20 uses B3|res|fps|quality|dark|world. Graphics and stats must
// interpret the same bits; hiding 3D is not the always-on display.
struct PgrBatteryConfig {
    bool res=false,fps=false,quality=false,dark=false,world=false;
};
inline PgrBatteryConfig pgr_parse_battery_config(const char *s,std::size_t n){
    PgrBatteryConfig c;
    if(!s||n!=12||std::memcmp(s,"B3|",3))return c;
    for(int i=3;i<12;i+=2)
        if((s[i]!='0'&&s[i]!='1')||(i<11&&s[i+1]!='|'))return c;
    c.res=s[3]=='1';c.fps=s[5]=='1';c.quality=s[7]=='1';c.dark=s[9]=='1';c.world=s[11]=='1';
    return c;
}
