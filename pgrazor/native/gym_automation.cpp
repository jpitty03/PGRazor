#include "gym_automation.h"
#include "batch_evolution_policy.h"
#include <cmath>
#include <algorithm>
namespace pgr_gym {
// Base local Gym interaction radius; server responses still decide eligibility.
bool within_interaction_range(double meters){return std::isfinite(meters)&&meters>=0&&meters<=80;}
bool parse(const char *p,size_t len,Settings &out){
 out={};if(!p||len>kMaxConfig)return false;
 std::string tag="Gym";bool remote=false;
 if(len>2&&p[0]=='3'&&p[1]==';'){
  // The eighth separator starts the tag; what is before it is checked as a version 2 text.
  size_t at=0;int separators=0;while(at<len&&separators<8)if(p[at++]==';')++separators;
  if(separators<8||at<4||(p[at-2]!='0'&&p[at-2]!='1')||p[at-3]!=';'||!pgr_evolution::valid_tag(p+at,len-at))return false;
  tag.assign(p+at,len-at);remote=p[at-2]=='1';
  std::string v2(p,at-3);v2[0]='2';if(!parse(v2.data(),v2.size(),out))return false;
  out.remote=remote;out.tag=tag;return true;
 }
 if(len>64)return false;int v[7]{},n=0,digits=0;
 for(size_t i=0;i<=len;++i){char c=i==len?';':p[i];if(c==';'){if(!digits||n>=7)return false;++n;digits=0;}
  else {if(c<'0'||c>'9'||n>=7||++digits>4)return false;v[n]=v[n]*10+c-'0';}}
 if(!((n==6&&v[0]==1)||(n==7&&v[0]==2))||v[1]>1||v[2]>1||v[3]>1||v[4]>1000||v[5]>1000||v[6]>1)return false;
 out={bool(v[1]),bool(v[2]),bool(v[3]),v[4],v[5],bool(v[6]),remote,tag};return true;
}
double distance(double a,double b,double c,double d){
 if(!std::isfinite(a)||!std::isfinite(b)||!std::isfinite(c)||!std::isfinite(d)||std::abs(a)>90||std::abs(c)>90||std::abs(b)>180||std::abs(d)>180)return INFINITY;
 constexpr double r=0.017453292519943295;double x=sin((c-a)*r/2),y=sin((d-b)*r/2);
 double h=x*x+cos(a*r)*cos(c*r)*y*y;return 12742000*asin(sqrt(std::max(0.,std::min(1.,h))));
}
bool Defender::can_place(bool fallback) const{
 if(!id||!eligible||cp<1||species<1)return false;
 // The defender tag explicitly includes a favorite. A low CP alone never does.
 return tagged||(fallback&&!favorite&&!protected_fallback);
}
uint64_t choose(const std::vector<Defender>& candidates,const std::vector<int>& species,bool fallback){
 const Defender *best=nullptr;
 for(const auto &p:candidates){if(!p.can_place(fallback)||std::find(species.begin(),species.end(),p.species)!=species.end())continue;
  if(!best||(p.tagged&&!best->tagged)||(p.tagged==best->tagged&&(p.cp<best->cp||(p.cp==best->cp&&p.id<best->id))))best=&p;
 }return best?best->id:0;
}
int berry(int n,int r,const Settings &s){return n>s.nanab?703:r>s.razz?701:0;}
bool deploy_first(const Settings &s,int slots,bool allowed){return s.deploy&&allowed&&slots>=1&&slots<=6;}
bool History::spin_allowed(const std::string &id,uint64_t now){
 for(auto i=spins.begin();i!=spins.end();)if(i->second<=now)i=spins.erase(i);else ++i;
 return !id.empty()&&!spins.count(id)&&spins.size()<512;
}
bool History::spin_attempt(const std::string &id,uint64_t now){if(!spin_allowed(id,now))return false;spins[id]=now+300000;return true;}
void History::spin_until(const std::string &id,uint64_t until){auto i=spins.find(id);if(i!=spins.end())i->second=std::max(i->second,until);}
bool History::deploy_allowed(const std::string &id,uint64_t now){
 for(auto i=gyms.begin();i!=gyms.end();)if(i->second<=now)i=gyms.erase(i);else ++i;
 return !id.empty()&&gyms.find(id)==gyms.end()&&gyms.size()<512;
}
bool History::feed_allowed(uint64_t id,uint64_t now){
 for(auto i=feeds.begin();i!=feeds.end();)if(i->second.until<=now)i=feeds.erase(i);else ++i;
 auto i=feeds.find(id);return id&&(i!=feeds.end()?i->second.count<10:feeds.size()<10);
}
bool History::deploy_attempt(const std::string &id,uint64_t now){if(!deploy_allowed(id,now))return false;gyms[id]=now+600000;return true;}
bool History::feed_attempt(uint64_t id,uint64_t now){if(!feed_allowed(id,now))return false;auto &f=feeds[id];++f.count;f.until=now+1800000;return true;}
void History::refuse(uint64_t id,uint64_t now){if(id){auto i=feeds.find(id);if(i!=feeds.end())i->second={now+1800000,10};else if(feeds.size()<10)feeds[id]={now+1800000,10};}}
}
