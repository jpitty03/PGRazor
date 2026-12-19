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
  wire="invalid";assert(!spin_allowed());
}
