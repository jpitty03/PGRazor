#pragma once
#include <algorithm>
#include <cstdlib>
#include <string>
#include <vector>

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
