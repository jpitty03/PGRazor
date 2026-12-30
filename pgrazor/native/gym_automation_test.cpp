#include "gym_automation.h"
#include <cassert>
#include <cstring>
#include <cstdio>
#include <limits>
using namespace pgr_gym;
int main(){
 Settings s;const char *p="1;1;1;1;50;10";assert(parse(p,strlen(p),s)&&s.deploy&&s.feed&&s.fallback);
 for(auto bad:{"","1;1;1;1;50;10;","2;1;1;1;50;10","1;2;1;1;50;10","1;1;1;1;-1;10","1;1;1;1;1001;10"})assert(!parse(bad,strlen(bad),s)&&!s.deploy);
 const char *v2="2;0;0;0;50;50;1";assert(parse(v2,strlen(v2),s)&&s.spin&&!s.deploy&&!s.feed);
 for(auto bad:{"2;0;0;0;50;50;2","1;0;0;0;50;50;1","2;0;0;0;50;50;1;0"})assert(!parse(bad,strlen(bad),s)&&!s.spin);
 assert(parse(p,strlen(p),s)&&!s.spin);assert(berry(51,100,s)==703);assert(berry(50,11,s)==701);assert(!berry(50,10,s));
 {Settings t;auto read=[&](const std::string &text){return parse(text.data(),text.size(),t);};
  assert(read("2;1;1;0;50;50;0")&&t.tag=="Gym"&&!t.remote);
  assert(read("3;1;1;0;50;60;1;1;#trash")&&t.deploy&&t.feed&&!t.fallback&&t.nanab==50&&t.razz==60&&t.spin&&t.remote&&t.tag=="#trash");
  assert(read("3;0;0;0;50;50;0;0;a;b \xc3\xa9")&&t.tag=="a;b \xc3\xa9"&&!t.remote);
  assert(read("3;1;1;1;1000;1000;1;1;"+std::string(64,'x'))&&t.tag.size()==64);
  for(const std::string bad:{std::string("3;1;1;0;50;50;0;1"),std::string("3;1;1;0;50;50;0;1;"),std::string("3;1;1;0;50;50;0;2;Gym"),std::string("3;1;1;0;50;50;0;10;Gym"),
      std::string("3;1;1;0;50;50;0;;Gym"),std::string("3;1;1;0;50;50;1;Gym"),std::string("3;1;1;0;50;1001;0;1;Gym"),std::string("3;1;1;0;50;50;2;1;Gym"),std::string("3;1;1;0;50;50;0;1;a|b"),
      std::string("3;1;1;0;50;50;0;1;a\nb"),std::string("3;1;1;0;50;50;0;1;\xc3"),"3;1;1;0;50;50;0;1;"+std::string(65,'x'),std::string("3;"),std::string("3;;;;;;;;x")})assert(!read(bad)&&!t.deploy&&!t.remote);}
 Settings d;d.deploy=true;assert(deploy_first(d,1,true)&&deploy_first(d,6,true));
 for(int slots:{-1,0,7})assert(!deploy_first(d,slots,true));assert(!deploy_first(d,3,false));d.deploy=false;assert(!deploy_first(d,3,true));
 std::vector<Defender> c={{1,1,10,true,false,false},{2,2,20,true,true,false},{3,3,5,false,true,false},{4,4,1,true,false,true}};
 assert(choose(c,{},true)==2);assert(!choose(c,{2},false));assert(choose(c,{2},true)==1);assert(!choose(c,{1,2},true));
 // Tagged favorites use normal CP ordering. Untagged favorites never join the fallback pool.
 Defender favorite{5,5,8,true,true,false,true},untagged{6,6,1,true,false,false,true};
 c.push_back(favorite);c.push_back(untagged);
 assert(choose(c,{},false)==5&&choose(c,{},true)==5);
 assert(choose(c,{5},false)==2&&choose(c,{2,5},true)==1);
 assert(!choose({untagged},{},true)&&!choose({favorite},{5},true));
 favorite.cp=30;assert(choose({favorite,c[1]},{},true)==2);
 favorite.eligible=false;assert(!choose({favorite},{},true));
 // The last inventory read must reject a favorite whose defender tag was just removed.
 favorite.eligible=true;favorite.tagged=false;assert(!favorite.can_place(true));
 assert(distance(0,0,0,0)==0&&distance(0,0,0,.001)>40&&distance(91,0,0,0)>40);
 for(double meters:{0.,40.,40.01,60.,79.99,80.})assert(within_interaction_range(meters));
 for(double meters:{-1.,80.01,100.,std::numeric_limits<double>::infinity(),std::numeric_limits<double>::quiet_NaN()})assert(!within_interaction_range(meters));
 assert(within_interaction_range(distance(0,0,0,.00054))); // ~60m, previously rejected.
 assert(!within_interaction_range(distance(0,0,0,.00081))); // ~90m, still outside.
 History spins;assert(spins.spin_attempt("a",100));assert(!spins.spin_attempt("a",299999));
 assert(spins.spin_attempt("b",101));spins.spin_until("a",400000);spins.spin_until("a",200000);
 assert(!spins.spin_allowed("a",399999));assert(spins.spin_allowed("a",400000));
 History spin_caps;for(int i=0;i<512;i++)assert(spin_caps.spin_attempt(std::to_string(i),100));assert(!spin_caps.spin_attempt("overflow",101));
 History h;assert(h.deploy_attempt("gym",100));assert(!h.deploy_attempt("gym",600099));assert(h.deploy_attempt("gym",600100));
 for(int i=0;i<10;i++)assert(h.feed_attempt(42,100+i*400));assert(!h.feed_attempt(42,10000));
 assert(h.feed_attempt(42,1803700));h.refuse(42,1803701);assert(!h.feed_allowed(42,1804000));
 History caps;for(int i=1;i<=10;i++)assert(caps.feed_attempt(i,100));assert(!caps.feed_attempt(11,101));
 for(int i=0;i<512;i++)assert(caps.deploy_attempt(std::to_string(i),100));assert(!caps.deploy_attempt("overflow",101));
 puts("PASS gym policy: deploy before feeding, strict config, tagged favorites, fallback exclusions, species collisions, reserves, distance, TTLs and bounded attempt budgets");
}
