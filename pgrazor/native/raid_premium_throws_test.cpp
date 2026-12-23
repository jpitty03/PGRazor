#include <cassert>
#include <cstdio>
#include "throws.cpp"

int pgrazor_hook(void*,void*,void**){return -1;}
int pgrazor_unhook(void*){return -1;}
int pgrazor_instrument(void*,dobby_instrument_callback_t){return -1;}

static int ball, state;
static bool raid;
bool pgr_manual_raid_premium(void*,void* b,void* s,int item){
    return raid && (item==5||item==6) && (b==&ball||s==&state);
}
static void* klass(void* object){return object;}
static bool assignable(void* cls,void* actual){return cls==actual;}
static void bread(void*,void*,void* out){*static_cast<uint8_t*>(out)=0;}

int main(){
    g_config.object_get_class=reinterpret_cast<void*>(klass);
    g_config.class_is_assignable=reinterpret_cast<void*>(assignable);
    g_config.field_get_value=reinterpret_cast<void*>(bread);
    g_installed=true;
    for(int item:{5,6}){
        PgrThrowValue original{item,0.95f,0,0,0,0xa5};
        raid=true;
        assert(api_update(0,0,1,2500,gettid())==0);
        auto value=apply(&ball,original,ROUTE_SUBMIT,&ball);
        assert(value.radius>=0.1f&&value.radius<=0.25f&&value.bullseye&&!value.spinning);
        assert(apply(&state,original,ROUTE_HIT,&state).radius==value.radius);
        raid=false;
        assert(apply(&ball,original,ROUTE_SUBMIT,&ball).radius==original.radius);
        raid=true;
        assert(api_update(0,0,0,0,gettid())==0);
        assert(apply(&ball,original,ROUTE_SUBMIT,&ball).radius==original.radius);
    }
    std::puts("PASS premium raid hand throws, paired hit, encounter exit and disabled policy");
}
