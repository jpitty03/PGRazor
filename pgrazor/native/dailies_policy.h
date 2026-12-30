#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <string>
#include <unordered_set>
#include <vector>
// EZ Button Dailies: the pure parts (the Java command, the free-box safety rule, Buddy heart reading
// and the Mega choice). No game calls.
namespace pgr_dailies {
// Steps run by the native controller. Gifts and the Route are Java-side reuses of existing features.
enum Step {BOX=1,BUDDY=2,MEGA=3,RAID=4,STAMP=5,LEADER=6,INCENSE=7};
// Buddy options (bits). CYCLE: after the current buddy, swap through the Pokemon with the command's tag.
// BATTLE: background NPC training for BuddyCategoryBattle hearts (requires buddy on map).
enum BuddyOption {FEED=1,PLAY=2,SNAPSHOT=4,PHOTOBOMB=8,CYCLE=16,BATTLE=32};
constexpr unsigned MEGA_INCLUDE_MAX=1;
constexpr unsigned LEADER_FAST=1;
constexpr size_t kMaxTagBytes=64;
struct Command {uint64_t token=0;int step=0;unsigned options=0;double latitude=0,longitude=0;std::string tag;};
inline bool number(const char *s,size_t n,uint64_t max,uint64_t &out){
 if(n==0||n>20)return false;uint64_t v=0;
 for(size_t i=0;i<n;++i){if(s[i]<'0'||s[i]>'9')return false;const uint64_t d=uint64_t(s[i]-'0');if(d>max||v>(max-d)/10)return false;v=v*10+d;}
 out=v;return true;
}
inline bool coordinate(const char *s,size_t n,double limit,double &out){
 if(n==0||n>24)return false;char buf[32];std::memcpy(buf,s,n);buf[n]=0;
 for(size_t i=0;i<n;++i){const char c=buf[i];if(!((c>='0'&&c<='9')||c=='.'||(c=='-'&&i==0)))return false;}
 char *end=nullptr;const double v=std::strtod(buf,&end);
 if(end!=buf+n||!std::isfinite(v)||std::fabs(v)>limit)return false;out=v;return true;
}
// "D1|token|step|options|latitude|longitude", and "|tag" after it for a Buddy step with CYCLE (only then).
// The tag is UTF-8 without '|' or control characters, as Java's GymAutomationPreferences.normalizedTag keeps it.
inline bool tag_text(const char *s,size_t n){
 if(n==0||n>kMaxTagBytes)return false;
 for(size_t i=0;i<n;++i){const unsigned char c=static_cast<unsigned char>(s[i]);if(c<32||c==127||c=='|')return false;}
 return true;
}
inline bool parse(const char *s,size_t n,Command &out){
 out=Command{};if(!s||n<12||n>200||std::memcmp(s,"D1|",3))return false;
 const char *part[6];size_t len[6];size_t at=3;int parts=0;
 for(int i=0;i<6;++i){
  size_t end=at;while(end<n&&s[end]!='|')++end;
  if(i<4&&end==n)return false;
  part[i]=s+at;len[i]=end-at;parts=i+1;
  if(end==n)break;
  at=end+1;
  if(i==5)return false;  // a seventh part
 }
 if(parts<5)return false;
 Command c;uint64_t step=0,options=0;
 if(!number(part[0],len[0],UINT64_MAX,c.token)||!c.token)return false;
 if(!number(part[1],len[1],INCENSE,step)||step<BOX)return false;
 if(!number(part[2],len[2],255,options))return false;
 if(!coordinate(part[3],len[3],90,c.latitude)||!coordinate(part[4],len[4],180,c.longitude))return false;
 c.step=int(step);c.options=unsigned(options);
 if(c.step==MEGA&&(c.options&~MEGA_INCLUDE_MAX))return false;
 if(c.step==LEADER&&(c.options&~LEADER_FAST))return false;
 const bool cycle=c.step==BUDDY&&(c.options&CYCLE);
 if(cycle!=(parts==6))return false;
 if(cycle){if(!tag_text(part[5],len[5]))return false;c.tag.assign(part[5],len[5]);}
 out=c;return true;
}
// A tag as the game's tags compare here: no leading '#', ASCII letters in lower case.
inline std::string normalized_tag(std::string tag){
 if(!tag.empty()&&tag[0]=='#')tag.erase(0,1);
 for(char &c:tag)if(c>='A'&&c<='Z')c=char(c-'A'+'a');
 return tag;
}

// Buddy cycle: at most this many buddy swaps a run, the swap back to the first buddy included.
constexpr int kMaxBuddySwaps=20;
// swaps_left: the game's own count for today (BuddyPokemonService.BuddySwapsLeft); negative when unread.
inline int swap_budget(int swaps_left){return swaps_left<0?kMaxBuddySwaps:swaps_left<kMaxBuddySwaps?swaps_left:kMaxBuddySwaps;}
// The tagged Pokemon to visit after the current buddy, in tag order: no repeats, not the current buddy.
inline std::vector<uint64_t> buddy_order(uint64_t current,const std::vector<uint64_t> &tagged){
 std::vector<uint64_t> out;
 for(uint64_t id:tagged){
  if(!id||id==current)continue;
  bool seen=false;for(uint64_t o:out)seen=seen||o==id;
  if(!seen)out.push_back(id);
 }
 return out;
}
// How many of them fit in the budget. A current buddy needs one swap kept back to return to it.
inline size_t buddies_to_visit(bool has_current,size_t others,int budget){
 const int room=has_current?budget-1:budget;
 if(room<=0||others==0)return 0;
 return others<size_t(room)?others:size_t(room);
}

// A shop item may be claimed only when every one of these holds; anything else is never bought.
// vendor: the item has a store (real money) listing. prices: every virtual currency price it lists.
// box: a free box or bundle of items (HoloIapItemCategory Free, Bundle or Items), not avatar items,
// flair, stickers or postcards that also happen to be free.
struct ShopItem {
 bool vendor=true,can_buy=false,expired=true,web_sku=true,gift=true,box=false;
 int coin_cost=-1,limit=0,purchased=0;
 std::vector<int> prices;std::string category;  // category: for the log only
};
inline bool free_claimable(const ShopItem &i){
 if(!i.box||i.vendor||!i.can_buy||i.expired||i.web_sku||i.gift||i.coin_cost!=0)return false;
 for(int p:i.prices)if(p!=0)return false;
 return i.limit>=1&&i.purchased>=0&&i.purchased<i.limit;
}
// The same free item already bought up to its limit: today's box was claimed.
inline bool free_claimed(const ShopItem &i){
 if(!i.box||i.vendor||i.web_sku||i.gift||i.coin_cost!=0)return false;
 for(int p:i.prices)if(p!=0)return false;
 return i.limit>=1&&i.purchased>=i.limit;
}

// One Buddy category's hearts for today (BuddyShownHeartType values). unknown: no list for the category.
// excited: an excited buddy can still turn single hearts into double hearts, which the game shows as
// open, but a single heart is enough for the daily.
enum Hearts {UNKNOWN,OPEN,FULL};
inline Hearts hearts(const std::vector<int> &types,int unset){
 if(types.empty())return UNKNOWN;
 for(int t:types)if(t==unset)return OPEN;
 return FULL;
}

inline void append_cycle_heart_status(std::string &summary,const char *category,Hearts state){
 if(state==FULL)return;
 if(!summary.empty())summary+=", ";
 summary+=category;
 summary+=(state==OPEN?" open":" unconfirmed");
}

// A Pokemon that may Mega Evolve for free now. rested_ms: time since its last Mega Evolution ended.
// level: its Mega Level for that form (1 Base, 2 High, 3 Max); 0 when the game did not say.
// Max Level restarts the rest timer without raising its level, so it is opt-in.
struct Mega {uint64_t id=0;int species=0,form=0;int64_t rested_ms=0;int cost=-1,level=0;bool cooldown=true,deployed=true,active=false,before=false;};
constexpr int kMegaMaxLevel=3;
inline bool free_mega(const Mega &m,bool include_max=false){
 return m.id&&m.before&&!m.deployed&&!m.active&&!m.cooldown&&m.cost==0&&(include_max||m.level<kMegaMaxLevel);
}
inline int pick_mega(const std::vector<Mega> &all,bool include_max=false){
 int best=-1;
 for(size_t i=0;i<all.size();++i)if(free_mega(all[i],include_max)&&(best<0||all[i].rested_ms>all[size_t(best)].rested_ms))best=int(i);
 return best;
}

// Snapshot once, longest rested first. Keep IDs only: forms and costs must be checked again
// against the current bag before sending. Multiple free forms still get just one attempt.
struct MegaBatch {
 std::vector<uint64_t> ids;
 size_t cursor=0,done=0,failed=0,skipped=0;
 uint64_t progress_ms=0;
 void prepare(std::vector<Mega> &all,bool include_max,uint64_t now){
  std::stable_sort(all.begin(),all.end(),[](const Mega &a,const Mega &b){return a.rested_ms>b.rested_ms;});
  std::unordered_set<uint64_t> seen;
  for(const auto &m:all)if(free_mega(m,include_max)&&seen.insert(m.id).second)ids.push_back(m.id);
  progress_ms=now;
 }
 uint64_t take(){return cursor<ids.size()?ids[cursor++]:0;}
 void result(bool success,uint64_t now){
  if(success)++done;else ++failed;
  progress_ms=now;
 }
 void skip(uint64_t now){++skipped;progress_ms=now;}
 bool stalled(uint64_t now)const{return now-progress_ms>=180000;}
};

// Great-circle distance in metres.
inline double distance_m(double lat1,double lon1,double lat2,double lon2){
 const double r=6371008.8,p=3.14159265358979323846/180;
 const double a=std::sin((lat2-lat1)*p/2),b=std::sin((lon2-lon1)*p/2);
 const double h=a*a+std::cos(lat1*p)*std::cos(lat2*p)*b*b;
 return 2*r*std::asin(std::sqrt(std::fmin(1.0,h)));
}
}  // namespace pgr_dailies
