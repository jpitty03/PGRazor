#pragma once
#include <algorithm>
#include <cstdlib>
#include <string>
#include <vector>

// Normalize Today progress labels without accepting a wallet balance or an arbitrary fraction.
inline bool today_value_label(std::string &s){
 if(s.empty()||s.size()>14)return false;
 auto slash=s.find('/');
 if(slash!=std::string::npos){
  std::string compact=s;
  compact.erase(std::remove(compact.begin(),compact.end(),' '),compact.end());
  slash=compact.find('/');
  if(!slash||slash>2||compact.substr(slash)!="/50"||compact.find_first_not_of("0123456789")!=slash)return false;
  s=compact.substr(0,slash);
 }
 return s.find_first_not_of("0123456789:")==std::string::npos;
}
struct TodayLabel {std::string value;std::vector<int> parents;};
// The two Today cards may be mounted independently while scrolling.
inline int today_values(const std::vector<TodayLabel> &labels,int earned,int coins,int gyms,std::string &timers){
 auto under=[](const TodayLabel &l,int id){
  return std::find(l.parents.begin(),l.parents.end(),id)!=l.parents.end();
 };
 int amount=-1;
 if(earned>=0&&coins>=0)for(int id:labels[earned].parents){
  if(gyms>=0&&under(labels[gyms],id))break;
  if(!under(labels[coins],id))continue;
  for(auto &l:labels)if(under(l,id)&&l.value.size()<=2&&l.value.find(':')==std::string::npos){
   if(amount>=0){amount=-1;break;}
   amount=std::atoi(l.value.c_str());
  }
  break;
 }
 if(amount>50)amount=-1;
 if(gyms<0)return amount;
 for(int id:labels[gyms].parents){
  // Stay within the card when the other headings have scrolled off screen.
  if((earned>=0&&under(labels[earned],id))||(coins>=0&&under(labels[coins],id)))break;
  if(earned<0&&coins<0&&labels[gyms].parents.size()>4&&id==labels[gyms].parents[4])break;
  for(auto &l:labels)if(under(l,id)&&l.value.find(':')!=std::string::npos){
   if(!timers.empty())timers+=",";
   timers+=l.value;
  }
  if(!timers.empty())break;
 }
 return amount;
}
