#pragma once
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <map>
#include <set>
#include <utility>
#include <vector>
#include <string>
// Pure field research policy: the Java wire config and the per-quest decision. No game calls.
namespace pgr_research {
constexpr size_t kMaxTemplates=300,kMaxTemplateBytes=96;
// story: which story research is claimed (bit 1 Special, bit 2 Timed, bit 4 every other kind that is not
// field research: weekly, pass and walking tasks). tasks: which tasks are completed
// for the player (bit 1 snapshots, bit 2 throws, bit 4 berries, bit 8 unrestricted evolution tasks).
constexpr int kStorySpecial=1,kStoryTimed=2,kStoryOther=4,kTaskSnapshot=1,kTaskThrow=2,kTaskBerry=4,kTaskEvolve=8;
struct Config {bool valid=false,remove=false,claim=false,catch_encounters=false;int story=0,tasks=0;std::set<std::string> templates;};
inline const std::string &key_of(const std::string &id){return id;}
template<class V>inline const std::string &key_of(const std::pair<const std::string,V> &entry){return entry.first;}
// Template ids are the game's quest template keys, e.g. CHALLENGE_CATCH_EASY_POKEMON.
inline bool template_char(char c){return (c>='A'&&c<='Z')||(c>='0'&&c<='9')||c=='_';}
// "R3|remove|claim|catch|story|tasks|T1,T2,..." with 0/1 flags, two masks (story 0..7, tasks 0..15) and an
// optional, duplicate-free template list.
inline bool flag(char c){return c=='0'||c=='1';}
inline bool parse(const char *s,size_t n,Config &out){
 out=Config{};if(!s||n<13||n>kMaxTemplates*(kMaxTemplateBytes+1)+14||std::memcmp(s,"R3|",3))return false;
 if(!flag(s[3])||s[4]!='|'||!flag(s[5])||s[6]!='|'||!flag(s[7])||s[8]!='|')return false;
 if(s[9]<'0'||s[9]>'7'||s[10]!='|'||s[11]<'0'||s[11]>'9')return false;
 Config c;c.remove=s[3]=='1';c.claim=s[5]=='1';c.catch_encounters=s[7]=='1';c.story=s[9]-'0';c.tasks=s[11]-'0';
 size_t at=12;
 if(s[at]!='|'){
  if(n<14||s[11]!='1'||s[12]<'0'||s[12]>'5'||s[13]!='|')return false;
  c.tasks=10+s[12]-'0';++at;
 }
 ++at;
 while(at<n){
  size_t end=at;while(end<n&&s[end]!=',')++end;
  if(end==at||end-at>kMaxTemplateBytes)return false;
  for(size_t i=at;i<end;++i)if(!template_char(s[i]))return false;
  if(!c.templates.insert(std::string(s+at,end-at)).second||c.templates.size()>kMaxTemplates)return false;
  if(end==n)break;
  at=end+1;if(at==n)return false;  // trailing comma
 }
 c.valid=true;out=c;return true;
}
struct Quest {int context=0,status=0,progress=0,target=0;bool bonus=false;std::string id,templ;};
// Unknown, unreadable and non-empty condition lists all stay manual. A task that
// asks for a particular result (QuestEvolveIntoPokemon) is a different quest type.
inline bool any_evolution(const std::string &type,int conditions,int progress,int target){
 return type=="QuestEvolvePokemon"&&conditions==0&&progress>=0&&progress<target;
}
// A single evolution can credit several tasks. Reserve every matching goal at its
// current progress before sending the request, even if its response is lost.
using EvolutionGoals=std::map<std::string,int>;
struct EvolutionGate {
 EvolutionGoals open,attempted;
 void refresh(EvolutionGoals goals){
  for(auto it=attempted.begin();it!=attempted.end();){
   if(!goals.count(it->first))it=attempted.erase(it);else ++it;
  }
  open=std::move(goals);
 }
 bool needed()const{
  for(const auto &goal:open){
   auto it=attempted.find(goal.first);
   if(it==attempted.end()||goal.second>it->second)return true;
  }
  return false;
 }
 bool reserve(const EvolutionGoals &live){
  if(open!=live||!needed())return false;
  for(const auto &goal:open){
   int &last=attempted[goal.first];if(goal.second>last)last=goal.second;
  }
  return true;
 }
};
enum Action {NONE,CLAIM,REMOVE};
// Only active field research (context == challenge) is ever touched. A met goal is claimed when
// claiming is on and is never removed; an unmet goal is removed only when its exact template is
// selected. Gym bonus tasks are never removed.
inline Action decide(const Quest &q,const Config &c,int challenge,int active){
 if(!c.valid||q.context!=challenge||q.status!=active||q.id.empty()||q.templ.empty())return NONE;
 if(q.target>0&&q.progress>=q.target)return c.claim?CLAIM:NONE;
 if(c.remove&&!q.bonus&&c.templates.count(q.templ))return REMOVE;
 return NONE;
}
// Story research (Special and Timed): a page of parts, each with its own goal. A part whose goal is met
// is claimed first; the page itself once every part is claimed. A quest without parts is claimed when
// its own goal is met. Research with a choice of rewards (branching) is never claimed for the player.
struct Part {std::string id;int status=0,progress=0,target=0;};
struct Story {std::string id;int kind=0,status=0,progress=0,target=0;bool branching=false;std::vector<Part> parts;};
constexpr int kStoryNone=-2,kStoryPage=-1;
// The index of the part to claim, kStoryPage for the page itself, or kStoryNone.
inline int decide_story(const Story &q,const Config &c,int active,int completed){
 if(!c.valid||!(c.story&q.kind)||q.branching||q.status!=active||q.id.empty())return kStoryNone;
 if(q.parts.empty())return q.target>0&&q.progress>=q.target?kStoryPage:kStoryNone;
 bool all=true;
 for(size_t i=0;i<q.parts.size();++i){const Part &p=q.parts[i];
  if(p.status==completed)continue;all=false;
  if(p.status==active&&!p.id.empty()&&p.target>0&&p.progress>=p.target)return int(i);}
 return all?kStoryPage:kStoryNone;
}
// A failed removal (refused, no answer, or interrupted) is retried while the task is still listed,
// later each time: 30 s after the first failure, 2 min after the second, then never. Repeating a
// removal is harmless; claims are never repeated.
inline uint64_t remove_retry_ms(int failed_attempts){return failed_attempts==1?30000:failed_attempts==2?120000:0;}
// Forgets quest ids that are no longer listed (keep is the request in flight). The game can grant a deleted
// quest again under its old id (Community Day party research did), and that new grant must be acted on.
template<class Ids,class Listed>inline void forget_unlisted(Ids &ids,const Listed &listed,const std::string &keep){
 for(auto it=ids.begin();it!=ids.end();){const std::string &id=key_of(*it);if(id==keep||listed.count(id))++it;else it=ids.erase(it);}
}
}  // namespace pgr_research
