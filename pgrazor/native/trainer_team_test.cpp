#include "trainer_team.h"
#include <cassert>
#include <cstdio>

int main(){
 using namespace trainer_team;
 for(auto bad:{"","1|0|0","TM1|0|READ","TM1|1|UNSET","TM1|1|RED|BLUE","TM1|1|","TM1|-1|BLUE","TM1|1234567890123456789|READ"})
  assert(!parse(bad).token);
 for(Team t:{Team::Red,Team::Blue,Team::Yellow}){
  Check c;
  auto read=parse("TM1|10|READ"), pick=parse(std::string("TM1|10|")+label(t));
  assert(pick.choice==t&&!c.join(pick,u"a",Team::Unset));
  assert(!c.observe(read,u"a",Team::Unknown)&&!c.observe(read,u"",Team::Unset));
  assert(c.observe(read,u"a",Team::Unset));
  assert(!c.join(pick,u"b",Team::Unset)&&!c.join(pick,u"a",Team::Red));
  assert(!c.join(parse("TM1|11|BLUE"),u"a",Team::Unset));
  assert(c.join(pick,u"a",Team::Unset));
  assert(!c.observe(read,u"a",Team::Unset)&&!c.join(pick,u"a",Team::Unset));
  assert(!c.confirmed(u"a",t)); // A local value alone cannot prove the request succeeded.
  c.accepted=true;
  assert(!c.confirmed(u"b",t)&&!c.confirmed(u"a",Team::Unset)&&c.confirmed(u"a",t));
  assert(c.observe(parse("TM1|11|READ"),u"b",t));
  assert(!c.join(parse("TM1|11|BLUE"),u"b",Team::Unset));
 }
 puts("PASS trainer team: existing team preserved, identity, unknown, stale, single submission and confirmation");
}
