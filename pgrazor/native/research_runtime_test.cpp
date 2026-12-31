#include "research.cpp"
#include <cassert>
#include <cstdio>

static PgrRuntimeTransportApi wire{};
static bool enabled=true,fresh=true;
static int opened=0;
int pgrazor_hook(void*,void*,void**){return -1;}
extern "C" const void *pgrazor_runtime_bootstrap_api(uint32_t){return nullptr;}
extern "C" const void *pgrazor_runtime_metadata_api(uint32_t){return nullptr;}
extern "C" const void *pgrazor_runtime_transport_api(uint32_t){return &wire;}
extern "C" const void *pgrazor_vgp_results_api(uint32_t){return nullptr;}
extern "C" const void *pgrazor_vgp_aux_api(uint32_t){return nullptr;}
extern "C" int pgr_research_transfer_caught(uint64_t,uint64_t,uint64_t,uint64_t,uint64_t,uint64_t,int){return 0;}

int main(){
 wire.sample=[](PgrRuntimeTransportSample *s){s->snapshot_fresh=fresh;return 0;};
 wire.get_string=[](uint32_t slot,char *out,uint32_t cap,uint32_t *n){
  assert(slot==13&&cap>=14);
  *n=snprintf(out,cap,"R3|0|0|%d|0|0|",int(enabled));
  return 0;
 };
 wire.emit=[](uint32_t,const int64_t*,uint32_t,const PgrRuntimeTransportString*,uint32_t){return 0;};
 owner=gettid();pokemon_reward=7;tutorial_encounter=42;
 original_load=[](void*,void*,int32_t,NullableEncounterType,int32_t origin,const void*){
  assert(origin==3);++opened;return true;
 };
 auto load=[](int reward,NullableEncounterType encounter={}){
  return load_reward(nullptr,nullptr,reward,encounter,3,nullptr);
 };
 st.next_scan=5000;
 assert(!load(pokemon_reward)&&!st.next_scan);
 assert(!load(pokemon_reward,{true,1}));
 assert(!opened&&config().catch_encounters);
 assert(load(pokemon_reward,{true,tutorial_encounter}));
 assert(load(13));
 enabled=false;assert(load(pokemon_reward));
 enabled=true;fresh=false;assert(load(pokemon_reward));
 fresh=true;pgr_research_stop();assert(load(pokemon_reward));
 assert(opened==5);
 puts("PASS research rewards stay in the background, tutorial and other interactions pass through");
}
