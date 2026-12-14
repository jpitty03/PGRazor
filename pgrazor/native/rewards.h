// Rewards the game showed nowhere (no item bubbles or reward toasts for them), for a pop-up after the batch: Radius spin (radius_spin.cpp) and catches on the
// map (map_catch.cpp). Pure C++: each module reads the response with its own il2cpp helpers, adds it here and emits
// the wire text as op-19 "rewards"; Java (RewardToast) shows it when Show rewards is on.
// Wire: "kind|count|xp|stardust|candy|xl|Name:n,Name:n" (kind spin or catch; names are the game's Item enum names).
#pragma once
#include <cstdint>
#include <map>
#include <string>

struct PgrRewards {
 int count=0,xp=0,stardust=0,candy=0,xl=0;
 std::map<std::string,int> items;
 int64_t first_ms=0;
 void add(const PgrRewards &o){
  if(o.count>0&&!count)first_ms=o.first_ms;
  count+=o.count;xp+=o.xp;stardust+=o.stardust;candy+=o.candy;xl+=o.xl;
  for(auto &i:o.items)items[i.first]+=i.second;
 }
 void item(const std::string &name,int n){if(n>0&&!name.empty()&&name.find_first_of("|:,")==std::string::npos)items[name]+=n;}
 std::string wire(const char *kind)const{
  std::string s=std::string(kind)+"|"+std::to_string(count)+"|"+std::to_string(xp)+"|"+std::to_string(stardust)+"|"+std::to_string(candy)+"|"+std::to_string(xl)+"|";
  bool first=true;for(auto &i:items){if(!first)s+=",";first=false;s+=i.first+":"+std::to_string(i.second);}
  return s;
 }
};
