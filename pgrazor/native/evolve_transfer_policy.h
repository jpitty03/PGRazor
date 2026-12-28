#pragma once
#include <cstdint>
#include <set>
#include <string>
namespace pgr_evolve_transfer {
struct Config {
 bool enabled=false;
 int mode=0,stages=1;
 int max_candy=0; // version 2: no evolution step costing more candy than this (0 = no limit)
 std::set<int> species;
 // Mode 0: current transfer rules; 1: only the listed species; 2: evolve only into a species the Pokedex lacks.
 bool selects(int original_species)const{return mode!=1||species.count(original_species)!=0;}
 bool new_entries_only()const{return mode==2;}
 // An evolution over the limit is skipped like one without enough candy: the Pokemon is transferred as is.
 bool affordable(int candy)const{return max_candy==0||candy<=max_candy;}
 bool operator==(const Config &o)const{return enabled==o.enabled&&mode==o.mode&&stages==o.stages&&max_candy==o.max_candy&&species==o.species;}
};
inline bool species_list(const char *s,size_t n,std::set<int>&out){
 std::set<int> parsed;size_t at=0;
 while(at<n){int id=0;const size_t start=at;
  while(at<n&&s[at]!=','){if(s[at]<'0'||s[at]>'9'||at-start>=4)return false;id=id*10+(s[at++]-'0');}
  if(at==start||id<1||id>2000||!parsed.insert(id).second)return false;
  if(at<n&&++at==n)return false;
 }
 out=std::move(parsed);return true;
}
// "1|enabled|mode|stages|species", or "2|enabled|mode|stages|maxCandy|species" (maxCandy 0..1000, 0 = no limit).
inline bool parse(const char *s,size_t n,Config &out){
 if(!s||n<8||n>10000||(s[0]!='1'&&s[0]!='2')||s[1]!='|'||s[3]!='|'||s[5]!='|'||s[7]!='|'
    ||(s[2]!='0'&&s[2]!='1')||s[4]<'0'||s[4]>'2'||(s[6]!='1'&&s[6]!='2'))return false;
 Config c;c.enabled=s[2]=='1';c.mode=s[4]-'0';c.stages=s[6]-'0';
 size_t at=8;
 if(s[0]=='2'){
  const size_t start=at;int max=0;
  while(at<n&&s[at]!='|'){if(s[at]<'0'||s[at]>'9'||at-start>=4)return false;max=max*10+(s[at++]-'0');}
  if(at==n||at==start||(at-start>1&&s[start]=='0')||max>1000)return false;
  c.max_candy=max;++at;
 }
 if(!species_list(s+at,n-at,c.species))return false;out=std::move(c);return true;
}
// A broken/cyclic evolution graph must never cause unbounded candy spending.
constexpr unsigned kMaxStages=8,kQueueLimit=64,kSeenLimit=4096;
// "New Pokedex entries only". `own` and `target` are pgr_pokedex_registered() for the Pokemon in hand and for
// its evolution. The player has the Pokemon in hand, so a Pokedex that does not list it yet is not up to date
// and its "not registered" proves nothing. `requested`: an evolution into the target was already sent.
enum class Entry {Evolve,Registered,Requested,Unknown};
inline Entry new_entry(int own,int target,bool requested){
 if(target==1)return Entry::Registered;
 if(requested)return Entry::Requested;
 return own==1&&target==0?Entry::Evolve:Entry::Unknown;
}
// How long a new catch waits for the Pokedex, and how long an evolution without a clear answer counts as sent.
constexpr uint64_t kPokedexWaitMs=5000,kRequestedMs=60000;
constexpr uint64_t kEntryCheckMs=2000;  // between Pokedex checks of sent evolutions
inline bool another_stage(const Config &c,unsigned completed){return completed<kMaxStages&&(completed==0||c.stages==2);}
}
