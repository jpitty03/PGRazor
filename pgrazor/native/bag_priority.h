#pragma once
#include "runtime_transport.h"
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <ctime>

namespace pgr_bag_priority {
struct Config {bool enabled=false;int actions=-1,area_m=0;int reserve[3]{};};
inline bool config(Config &c){
  auto t=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
  char s[80]{};uint32_t n=0;int on=0,a=0,b=0,d=0,end=0;
  // Older hosts have no priority setting. Preserve their ordinary spin behavior.
  if(!t||t->get_string(32,s,sizeof(s)-1,&n)!=0||n==0)return true;
  if(n>=sizeof(s))return false;
  s[n]=0;
  if(s[0]=='D'&&(s[1]=='1'||s[1]=='2'))s[0]='P'; // AOD observes gyms without changing legacy bag behavior
  if(s[1]=='4')s[1]='3'; // Today observer, same bag settings
  if(s[1]=='3'){
    if(std::sscanf(s,"P3|%d|%d|%d|%d|%d|%d%n",&on,&a,&b,&d,&c.actions,&c.area_m,&end)!=6||
       c.actions<0||c.actions>127||(c.area_m!=0&&c.area_m!=15&&c.area_m!=30&&c.area_m!=50))return false;
  }else if(s[1]=='2'){
    if(std::sscanf(s,"P2|%d|%d|%d|%d|%d%n",&on,&a,&b,&d,&c.actions,&end)!=5||c.actions<0||c.actions>127)return false;
  }else if(std::sscanf(s,"P1|%d|%d|%d|%d%n",&on,&a,&b,&d,&end)!=4)return false;
  if(end!=int(n)||
     (on!=0&&on!=1)||a<0||b<0||d<0||a>100000||b>100000||d>100000)return false;
  c.enabled=on;c.reserve[0]=a;c.reserve[1]=b;c.reserve[2]=d;return true;
}
inline uint64_t now(){
  timespec t{};return clock_gettime(CLOCK_BOOTTIME,&t)==0?uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000:0;
}
inline std::atomic<uint64_t> updated{0},signature{0};
inline std::atomic<bool> held{false},allowed{false},refilling{false};
inline void announce(int phase,const int32_t *balls=nullptr,int total=0,int maximum=0){
  static std::atomic<int> last{-1};static std::atomic<uint64_t> sent{0};
  int v=phase;uint64_t t=now();
  if(last.exchange(v)==v&&t>=sent.load()&&t-sent.load()<5000)return;
  sent=t;
  auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
  if(!tr||!tr->emit)return;
  const char name[]="bag-priority",*state=phase==1?"1":phase==2?"2":"0";
  PgrRuntimeTransportString s[]={{name,sizeof(name)-1},{state,1}};
  tr->emit(19,nullptr,0,s,2);
  if(balls){
    char text[120];int n=std::snprintf(text,sizeof(text),"%d|%d|%d|%d|%d",total,maximum,balls[0],balls[1],balls[2]);
    if(n>0&&size_t(n)<sizeof(text)){
      PgrRuntimeTransportString info[]={{"manager-bag",11},{text,uint32_t(n)}};
      tr->emit(19,nullptr,0,info,2);
    }
  }
}
inline uint64_t key(const Config &c){return (uint64_t(c.actions+1)*0x9e3779b97f4a7c15ULL)^(1+uint64_t(c.reserve[0])*1000000000000ULL+uint64_t(c.reserve[1])*1000000ULL+c.reserve[2]);}
inline void update(int total,int maximum,const int32_t *balls){
  Config c;if(!config(c)||!c.enabled){updated=0;held=false;allowed=false;refilling=false;announce(0,maximum>0&&total>=0?balls:nullptr,total,maximum);return;}
  const uint64_t k=key(c);
  bool h=signature.load()==k&&held.load();
  bool refill=signature.load()==k&&refilling.load();
  if(total<0||maximum<=0||!balls){updated=0;allowed=false;return;}
  const bool expendable=balls[0]>c.reserve[0]||balls[1]>c.reserve[1]||balls[2]>c.reserve[2];
  if(c.actions<0){
    if(total>=maximum&&expendable){h=true;refill=false;}
    if(h&&!expendable){h=false;refill=true;}
  }else{
    // Keep reserve protection independent of optional changes to the walking destination.
    if(!expendable){
      h=false;
      bool empty=balls[0]==0&&balls[1]==0&&balls[2]==0;
      refill=total<maximum&&(c.actions&(empty?4:2));
    }else if(total>=maximum){
      h=(c.actions&1)!=0;refill=false;
    }else if(c.actions&64)refill=false;
  }
  held=h;refilling=refill;allowed=!h&&total<maximum;signature=k;updated=now();
  announce(h?1:refill?2:0,balls,total,maximum);
}
inline bool spin_allowed(){
  Config c;if(!config(c))return false;
  if(!c.enabled)return true;
  uint64_t t=now(),u=updated.load();
  return u&&t>=u&&t-u<10000&&signature.load()==key(c)&&allowed.load();
}
}
