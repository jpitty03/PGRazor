#include "batch_showcase_policy.h"
#include <algorithm>
#include <cstdio>
#include <cstring>

using namespace pgr_showcase;

static int failures=0;
#define CHECK(x) do{if(!(x)){std::printf("FAIL %s:%d %s\n",__FILE__,__LINE__,#x);failures++;}}while(0)

static bool sc(const char *s,Config &c){return parse(s,std::strlen(s),c);}

int main() {
    Config c;
    CHECK(sc("SC1|7|2|5|50|3|1|1|2000|4|20260101|Pacific/Auckland",c)&&c.mode==2&&c.max_daily==50&&c.zone=="Pacific/Auckland"&&c.hop_seq==4);
    CHECK(sc("SC1|0|0|1|10|0|0|0|100|0|20260101|",c)&&c.zone.empty());
    CHECK(!sc("SC1|7|1|6|10|0|0|0|2000|0|20260101|",c));    // more than 5 showcases
    CHECK(!sc("SC1|7|1|5|51|0|0|0|2000|0|20260101|",c));    // daily cap above 50
    CHECK(!sc("SC1|7|1|5|10|51|0|0|2000|0|20260101|",c));
    CHECK(!sc("SC1|0|1|5|10|0|0|0|2000|0|20260101|",c));    // a run needs a token
    CHECK(!sc("SC1|7|3|5|10|0|0|0|2000|0|20260101|",c));
    CHECK(!sc("SC1|7|1|5|10|0|0|0|99|0|20260101|",c));      // radius bound
    CHECK(!sc("SC1|7|1|5|10|0|0|0|2000|0|20260230|",c));     // invalid date
    CHECK(!sc("SC1|9223372036854775808|1|5|10|0|0|0|2000|0|20260101|",c)); // overflow
    CHECK(!sc("SC1|7|1|5|10|0|0|0|2000|0|20260101|../x1",c));
    CHECK(!sc("P1|7|1|5|10|0|0|0|2000|0|20260101|",c));
    sc("SC1|7|2|5|10|8|3|0|2000|0|20260101|",c);
    CHECK(slots_left(c,1)&&!slots_left(c,2));
    CHECK(attempts_left(c,1)&&!attempts_left(c,2));
    CHECK(classify(1)==Outcome::Entered&&classify(3)==Outcome::Approach&&classify(4)==Outcome::SkipStop);
    CHECK(classify(5)==Outcome::StopRun&&classify(6)==Outcome::SkipPokemon&&classify(7)==Outcome::SkipPokemon);
    CHECK(classify(0)==Outcome::Unknown&&classify(2)==Outcome::Unknown);
    Facts f;f.id=1;CHECK(reject_reason(f)==nullptr);
    f.favorite=true;CHECK(reject_reason(f));f.favorite=false;f.buddy=true;CHECK(reject_reason(f));f.buddy=false;
    f.deployed=true;CHECK(reject_reason(f));f.deployed=false;f.is_egg=true;CHECK(reject_reason(f));f.is_egg=false;
    f.entered=true;CHECK(reject_reason(f));f.entered=false;f.restricted=true;CHECK(reject_reason(f));
    Config near;near.scope=1;near.radius_m=1000;
    CHECK(in_scope(near,-36.85,174.76,-36.851,174.76)&&!in_scope(near,-36.85,174.76,-36.9,174.76));
    if(failures)return 1;
    std::puts("batch_showcase_policy_test ok");
    return 0;
}
