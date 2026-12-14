#pragma once
#include <atomic>
#include <cstdio>
#include <cstring>

// Published only after reading the game's named WildBall enum literal. This is
// the inventory ball, not WildBallPremier (supplied by special encounters).
inline std::atomic<int> pgr_safari_inventory_item{0};
inline bool pgr_is_inventory_safari_ball(int item) {
    return item > 0 && item == pgr_safari_inventory_item.load();
}

struct PgrCatchChanceOptions {
    bool valid=false, show=false, autoball=false, safari=false, autothrow=false, onmap=false, preview=false;
    bool nonshiny_block=false;  // C6: a tapped map Pokemon opens only when its encounter says it is shiny
    int area_m=0;               // C7: Area catch radius in metres (0 off): a ground tap catches every Pokemon in it
    int spin_m=0;               // C8: Radius spin in metres (0 off): opening a PokéStop spins the stops around it
    bool rewards=false;         // C9: Show rewards: the game's reward bubbles over spun stops
    long long cooldown_ms=0;
    int target=75, berry=0;
};
inline PgrCatchChanceOptions pgr_parse_catch_chance(const char *s) {
    PgrCatchChanceOptions c;
    if (!s) return c;
    int show=0, automatic=0, target=0, berry=0, safari=0, throwing=0, onmap=0, preview=0, block=0, area=0, spin=0, rewards=0, end=0;
    long long cooldown=0;
    if (std::strncmp(s,"C9|",3)==0) {
        // C9 adds Show rewards.
        if (std::sscanf(s+3,"%d|%d|%d|%d|%d|%d|%lld|%d|%d|%d|%d|%d|%d%n",&show,&automatic,&target,&berry,&safari,&throwing,&cooldown,&onmap,&preview,&block,&area,&spin,&rewards,&end)!=13 || s[3+end]) return c;
        if(throwing<0||throwing>1||cooldown<0||cooldown>7200000||onmap<0||onmap>1||preview<0||preview>1||block<0||block>1||area<0||area>100||spin<0||spin>200||rewards<0||rewards>1)return c;
    } else if (std::strncmp(s,"C8|",3)==0) {
        // C8 adds the Radius spin radius.
        if (std::sscanf(s+3,"%d|%d|%d|%d|%d|%d|%lld|%d|%d|%d|%d|%d%n",&show,&automatic,&target,&berry,&safari,&throwing,&cooldown,&onmap,&preview,&block,&area,&spin,&end)!=12 || s[3+end]) return c;
        if(throwing<0||throwing>1||cooldown<0||cooldown>7200000||onmap<0||onmap>1||preview<0||preview>1||block<0||block>1||area<0||area>100||spin<0||spin>200)return c;
    } else if (std::strncmp(s,"C7|",3)==0) {
        // C7 adds the Area catch radius.
        if (std::sscanf(s+3,"%d|%d|%d|%d|%d|%d|%lld|%d|%d|%d|%d%n",&show,&automatic,&target,&berry,&safari,&throwing,&cooldown,&onmap,&preview,&block,&area,&end)!=11 || s[3+end]) return c;
        if(throwing<0||throwing>1||cooldown<0||cooldown>7200000||onmap<0||onmap>1||preview<0||preview>1||block<0||block>1||area<0||area>100)return c;
    } else if (std::strncmp(s,"C6|",3)==0) {
        // C6 adds Block non-shiny.
        if (std::sscanf(s+3,"%d|%d|%d|%d|%d|%d|%lld|%d|%d|%d%n",&show,&automatic,&target,&berry,&safari,&throwing,&cooldown,&onmap,&preview,&block,&end)!=10 || s[3+end]) return c;
        if(throwing<0||throwing>1||cooldown<0||cooldown>7200000||onmap<0||onmap>1||preview<0||preview>1||block<0||block>1)return c;
    } else if (std::strncmp(s,"C5|",3)==0) {
        // C5 adds the Catch preview flag: the caught/broke-free/fled result is observed and
        // reported on its own, whether or not Quick catch speeds the ball animation up.
        if (std::sscanf(s+3,"%d|%d|%d|%d|%d|%d|%lld|%d|%d%n",&show,&automatic,&target,&berry,&safari,&throwing,&cooldown,&onmap,&preview,&end)!=9 || s[3+end]) return c;
        if(throwing<0||throwing>1||cooldown<0||cooldown>7200000||onmap<0||onmap>1||preview<0||preview>1)return c;
    } else if (std::strncmp(s,"C4|",3)==0) {
        // C4 adds the subordinate Auto Throw "catch on the map tap" flag. It is meaningful
        // only while throwing==1; the controller still requires autothrow before acting.
        if (std::sscanf(s+3,"%d|%d|%d|%d|%d|%d|%lld|%d%n",&show,&automatic,&target,&berry,&safari,&throwing,&cooldown,&onmap,&end)!=8 || s[3+end]) return c;
        if(throwing<0||throwing>1||cooldown<0||cooldown>7200000||onmap<0||onmap>1)return c;
    } else if (std::strncmp(s,"C3|",3)==0) {
        if (std::sscanf(s+3,"%d|%d|%d|%d|%d|%d|%lld%n",&show,&automatic,&target,&berry,&safari,&throwing,&cooldown,&end)!=7 || s[3+end]) return c;
        if(throwing<0||throwing>1||cooldown<0||cooldown>7200000)return c;
    } else if (std::strncmp(s,"C2|",3)==0) {
        if (std::sscanf(s+3,"%d|%d|%d|%d|%d%n",&show,&automatic,&target,&berry,&safari,&end)!=5 || s[3+end]) return c;
    } else if (std::strncmp(s,"C1|",3)==0) {
        int fields=std::sscanf(s+3,"%d|%d|%d|%d%n",&show,&automatic,&target,&berry,&end);
        if (fields==3) {
            berry=0;
            if(std::sscanf(s+3,"%d|%d|%d%n",&show,&automatic,&target,&end)!=3) return c;
        } else if(fields!=4) return c;
        if(s[3+end]) return c;
    } else return c;
    if(show<0||show>1||automatic<0||automatic>1||safari<0||safari>1||target<1||target>99) return c;
    c.autothrow=throwing==1;c.cooldown_ms=cooldown;c.onmap=onmap==1;c.preview=preview==1;c.nonshiny_block=block==1;c.area_m=area;c.spin_m=spin;c.rewards=rewards==1;
    c.valid=true;c.show=show==1;c.autoball=automatic==1;c.safari=safari==1;c.target=target;
    c.berry=berry>=701&&berry<=799?berry:0;
    return c;
}

// A separate preference augments Auto Ball; it never enables Auto Ball itself.
inline bool pgr_manual_safari_pick(bool automatic, bool preference, bool mighty,
                                  bool allowed, int stock, int resolved_item) {
    return automatic && preference && mighty && allowed && stock>0 && resolved_item>0;
}
