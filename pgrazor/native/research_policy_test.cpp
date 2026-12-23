#include "research_policy.h"

#include <cassert>
#include <cstdio>
#include <map>
#include <string>

using namespace pgr_research;
namespace {
bool parses(const std::string &s,Config &c){return parse(s.data(),s.size(),c);}
Quest quest(int progress,int target,const char *templ="CHALLENGE_CATCH_EASY",bool bonus=false){
 Quest q;q.context=2;q.status=1;q.progress=progress;q.target=target;q.bonus=bonus;q.id=std::string(templ)+":1";q.templ=templ;return q;
}
}
int main(){
 Config c;
 assert(parses("R3|0|0|0|0|0|",c)&&c.valid&&!c.remove&&!c.claim&&c.templates.empty());
 assert(parses("R3|1|1|1|3|1|B_TWO,A_ONE",c)&&c.remove&&c.claim&&c.catch_encounters&&c.templates.size()==2&&c.templates.count("A_ONE"));
 assert(parses("R3|0|0|1|0|0|",c)&&c.catch_encounters&&!c.claim);
 assert(parses("R3|0|0|0|7|0|",c)&&(c.story&kStoryOther)&&!parses("R3|0|0|0|8|0|",c));
 assert(parses("R3|0|0|0|0|7|",c)&&(c.tasks&kTaskThrow)&&(c.tasks&kTaskBerry)&&!(c.tasks&kTaskEvolve));
 for(const char *bad:{"","R3|","R2|1|1|1|","R3|2|0|0|0|0|","R3|1|1|1|0|0|A,","R3|1|1|1|0|0|,A","R3|1|1|1|0|0|A,,B","R3|1|1|1|0|0|A,A","R3|1|1|1|0|0|lower","R3|1|1|1|0|0|A B","R3|1|1|1|0|0","R3|1|1|2|0|0|","R3|1|1|1|0|16|","R3|1|1|1|0|08|","R3|1|1|1|0|10","R3|1|1|1|0|1x|","R3|1|1|1|0|"})
  assert(!parses(bad,c)&&!c.valid);
 assert(!parses("R3|1|1|0|0|0|"+std::string(kMaxTemplateBytes+1,'A'),c));
 std::string many="R3|1|1|0|0|0|";for(size_t i=0;i<=kMaxTemplates;++i)many+=(i?",T":"T")+std::to_string(i);
 assert(!parses(many,c));

 for(int i=0;i<=15;i++)assert(parses("R3|1|0|0|7|"+std::to_string(i)+"|TASK",c)&&c.tasks==i&&c.templates.count("TASK"));
 assert(any_evolution("QuestEvolvePokemon",0,0,1)&&any_evolution("QuestEvolvePokemon",0,2,3));
 for(int conditions:{-1,1,3})assert(!any_evolution("QuestEvolvePokemon",conditions,0,1));
 for(auto type:{"QuestEvolveIntoPokemon","QuestMegaEvolvePokemon","QuestCatchPokemon",""})assert(!any_evolution(type,0,0,1));
 assert(!any_evolution("QuestEvolvePokemon",0,1,1)&&!any_evolution("QuestEvolvePokemon",0,-1,1));
 EvolutionGate gate;EvolutionGoals both{{"field",0},{"story/sub",1}};
 gate.refresh(both);assert(gate.needed()&&!gate.reserve({})&&!gate.reserve({{"field",1}}));
 assert(gate.reserve(both)&&!gate.needed());
 gate.refresh(both);assert(!gate.reserve(both)); // repeated scan or lost response
 both.erase("field");gate.refresh(both);assert(!gate.needed()); // one action credited both
 ++both["story/sub"];gate.refresh(both);assert(gate.reserve(both));
 gate.refresh({});assert(!gate.needed());gate.refresh(both);assert(gate.needed());
 const int challenge=2,active=1;
 assert(parses("R3|1|1|0|0|0|CHALLENGE_CATCH_EASY",c));
 assert(decide(quest(5,5),c,challenge,active)==CLAIM);                 // met goal claims, never removes
 assert(decide(quest(2,5),c,challenge,active)==REMOVE);                // selected unfinished task
 assert(decide(quest(2,5,"OTHER_TASK"),c,challenge,active)==NONE);     // unselected task kept
 assert(decide(quest(2,5,"CHALLENGE_CATCH_EASY",true),c,challenge,active)==NONE);  // gym bonus kept
 Quest special=quest(2,5);special.context=1;assert(decide(special,c,challenge,active)==NONE);
 Quest done=quest(5,5);done.status=2;assert(decide(done,c,challenge,active)==NONE);  // already claimed
 Quest no_goal=quest(0,0,"OTHER_TASK");assert(decide(no_goal,c,challenge,active)==NONE);
 assert(parses("R3|0|1|0|0|0|",c));
 assert(decide(quest(5,5),c,challenge,active)==CLAIM&&decide(quest(2,5),c,challenge,active)==NONE);
 assert(parses("R3|1|0|0|0|0|CHALLENGE_CATCH_EASY",c));
 assert(decide(quest(5,5),c,challenge,active)==NONE&&decide(quest(2,5),c,challenge,active)==REMOVE);
 assert(decide(quest(5,5,"CHALLENGE_CATCH_EASY",true),Config{},challenge,active)==NONE);  // invalid config
 assert(remove_retry_ms(1)==30000&&remove_retry_ms(2)==120000&&remove_retry_ms(3)==0&&remove_retry_ms(0)==0);
 {std::set<std::string> handled{"gone","listed","pending"};std::map<std::string,int> failed{{"gone",1},{"listed",2}};
  const std::set<std::string> listed{"listed"};
  forget_unlisted(handled,listed,"pending");forget_unlisted(failed,listed,"pending");
  assert(handled==(std::set<std::string>{"listed","pending"})&&failed.size()==1&&failed.count("listed"));}  // a re-granted id is acted on again
 {const int completed=2;assert(parses("R3|0|0|0|1|0|",c)&&c.story==kStorySpecial&&c.tasks==0);
  Story page;page.id="STORY:1";page.kind=kStorySpecial;page.status=active;
  page.parts={{"a",completed,3,3},{"b",active,2,5},{"c",active,5,5}};
  assert(decide_story(page,c,active,completed)==2);                      // the met part, not the claimed or unmet one
  page.parts[2].status=completed;assert(decide_story(page,c,active,completed)==kStoryNone);  // a part is still open
  page.parts[1].status=completed;assert(decide_story(page,c,active,completed)==kStoryPage);  // every part claimed
  page.branching=true;assert(decide_story(page,c,active,completed)==kStoryNone);             // a reward choice stays manual
  page.branching=false;page.kind=kStoryTimed;assert(decide_story(page,c,active,completed)==kStoryNone);  // Timed not ticked
  assert(parses("R3|0|0|0|3|1|",c)&&c.tasks==kTaskSnapshot&&decide_story(page,c,active,completed)==kStoryPage);
  page.status=completed;assert(decide_story(page,c,active,completed)==kStoryNone);
  Story single;single.id="S:2";single.kind=kStorySpecial;single.status=active;single.progress=1;single.target=1;
  assert(decide_story(single,c,active,completed)==kStoryPage);single.progress=0;assert(decide_story(single,c,active,completed)==kStoryNone);
  page.status=active;page.parts={{"",active,5,5}};assert(decide_story(page,c,active,completed)==kStoryNone);  // a part without an id
  assert(decide_story(page,Config{},active,completed)==kStoryNone);}
 std::puts("PASS research policy: unrestricted evolution goals and progress deduplication, wire config bounds, claim-before-remove, selected templates only, bonus/special/claimed tasks protected, bounded removal retries, unlisted ids forgotten, story parts before the page, branching and unticked kinds left alone");
 return 0;
}
