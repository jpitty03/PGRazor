#if defined(__APPLE__)
#define CLOCK_BOOTTIME CLOCK_MONOTONIC
#endif
#include "bag_priority.h"
#include <cassert>
#include <string>

namespace {
std::string wire="P1|1|10|5|2";
PgrRuntimeTransportApi transport{};
int read_config(uint32_t field,char *out,uint32_t cap,uint32_t *len){
  assert(field==32);*len=wire.size();
  if(cap<wire.size())return -1;
  std::memcpy(out,wire.data(),wire.size());return 0;
}
int emit(uint32_t,const int64_t*,uint32_t,const PgrRuntimeTransportString*,uint32_t){return 0;}
}
extern "C" const void *pgrazor_runtime_transport_api(uint32_t){return &transport;}
int main(){
  using namespace pgr_bag_priority;
  transport.get_string=read_config;transport.emit=emit;
  int32_t stock[]={30,8,2};
  assert(!spin_allowed());
  update(99,100,stock);assert(spin_allowed());
  update(100,100,stock);assert(!spin_allowed()&&held.load());
  update(95,100,stock);assert(!spin_allowed()&&held.load());
  stock[0]=10;stock[1]=5;
  update(90,100,stock);assert(spin_allowed()&&!held.load());
  wire="P1|1|0|0|0";assert(!spin_allowed());
  update(100,100,stock);assert(!spin_allowed());
  wire="P1|0|0|0|0";assert(spin_allowed());
  wire="P2|1|10|5|2|0";
  stock[0]=21;update(100,100,stock);assert(!held.load());
  stock[0]=10;update(89,100,stock);assert(!refilling.load());
  wire="P2|1|10|5|2|2";
  update(89,100,stock);assert(refilling.load());
  stock[0]=stock[1]=stock[2]=0;update(70,100,stock);assert(!refilling.load());
  wire="P2|1|10|5|2|68";update(70,100,stock);assert(refilling.load());
  stock[0]=11;update(71,100,stock);assert(!refilling.load());
  wire="P3|0|0|0|20|127|30";Config area;
  assert(config(area)&&area.area_m==30&&!area.enabled);
  wire="P3|1|0|0|20|127|90";assert(!config(area));
  wire="P4|0|0|0|20|127|30";assert(config(area)&&area.area_m==30&&!area.enabled);
  wire="D2|0|0|0|0|0";Config idle;assert(config(idle)&&!idle.enabled&&idle.actions==0);
  wire="D1|1|10|5|2";Config legacy;assert(config(legacy)&&legacy.enabled&&legacy.actions==-1&&legacy.reserve[2]==2);
  wire="invalid";assert(!spin_allowed());
}
