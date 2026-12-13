#include "batch_purify_policy.h"
#include <cstdio>
#include <cstring>

using namespace pgr_purify;

static int failures=0;
#define CHECK(x) do{if(!(x)){std::printf("FAIL %s:%d %s\n",__FILE__,__LINE__,#x);failures++;}}while(0)

static bool batch(const char *s,BatchConfig &c){return parse_batch(s,std::strlen(s),c);}

static bool parse_auto(const char *s,AutoConfig &c){return pgr_purify::parse_auto(s,std::strlen(s),c);}

int main() {
    BatchConfig c;
    CHECK(batch("P1|5|2|0|1|1|1|10|2000000000|0|",c)&&c.mode==2&&c.min_dust==2000000000&&c.tag.empty());
    CHECK(batch("P1|5|1|1|0|0|0|100000|0|7|Shadow",c)&&c.remove_tag&&c.tag=="Shadow"&&!c.skip_pvp);
    CHECK(!batch("P1|5|1|1|0|0|0|10|0|0|",c));            // removeTag needs a tag
    CHECK(!batch("P1|5|1|0|0|0|0|100001|0|0|",c));       // maxPurify bound
    CHECK(!batch("P1|5|1|0|0|0|0|0|0|0|",c));
    CHECK(!batch("P1|5|1|0|0|0|0|10|2000000001|0|",c));  // reserve bound
    CHECK(!batch("P1|0|2|0|0|0|0|10|0|0|",c));           // run needs a token
    CHECK(!batch("P1|5|3|0|0|0|0|10|0|0|",c));
    AutoConfig a;
    CHECK(parse_auto("AP1|1|1|0|5|2000000000",a)&&a.allowed&&!a.skip_pvp&&a.min_candy==2000000000);
    CHECK(!parse_auto("AP1|1|1|0|5|2000000001",a));
    CHECK(!parse_auto("AP1|1|1|0|5",a));

    Facts f;f.id=1;f.family=25;f.shadow=true;f.dust_cost=3000;f.candy_cost=3;f.attack=1;f.defense=1;f.stamina=1;
    CHECK(reject_reason(f,true,true,true)==nullptr);
    Facts g=f;g.favorite=true;CHECK(reject_reason(g,true,true,true));
    g=f;g.buddy=true;CHECK(reject_reason(g,false,false,false));
    g=f;g.deployed=true;CHECK(reject_reason(g,false,false,false));
    g=f;g.attack=15;g.defense=15;g.stamina=15;CHECK(reject_reason(g,true,false,false));
    CHECK(reject_reason(g,false,false,false)==nullptr);
    g=f;g.dust_cost=-1;CHECK(reject_reason(g,false,false,false));

    Budget b;
    CHECK(b.reserve(f,10000,10,1000,0));
    CHECK(b.reserve(f,10000,10,1000,0));
    CHECK(b.reserve(f,10000,10,1000,0));            // 9000 spent, 1000 left == reserve
    CHECK(!b.reserve(f,10000,10,1000,0));
    Budget d;
    CHECK(d.reserve(f,10000,3,0,0)&&!d.reserve(f,10000,3,0,0));  // candy exhausted
    if(failures==0)std::puts("batch_purify_policy_test ok");
    return failures?1:0;
}
