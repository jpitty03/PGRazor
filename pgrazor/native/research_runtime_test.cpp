#include "encounter_berries.h"
#include "research.cpp"
#include <cassert>
#include <cstdio>

static bool screen_open=true;
extern "C" const void *pgrazor_encounter_berries_api(uint32_t version){
 assert(version==PGR_BERRY_API_VERSION);
 static pgr_berry_api_v1 api{};
 api.sample=[](pgr_berry_sample_v1 *out)->int{out->overlay_active=screen_open;return PGR_BERRY_OK;};
 return &api;
}
extern "C" const void *pgrazor_runtime_bootstrap_api(uint32_t){return nullptr;}
extern "C" const void *pgrazor_runtime_metadata_api(uint32_t){return nullptr;}
extern "C" const void *pgrazor_runtime_transport_api(uint32_t){return nullptr;}
extern "C" const void *pgrazor_vgp_results_api(uint32_t){return nullptr;}
extern "C" const void *pgrazor_vgp_aux_api(uint32_t){return nullptr;}
extern "C" int pgr_research_transfer_caught(uint64_t,uint64_t,uint64_t,uint64_t,uint64_t,uint64_t,int){return 0;}

int main(){
 try{
  assert(!begin_encounter(true,false));
  assert(!begin_encounter(false,true));
  for(auto phase:{E_BEGIN,E_CATCH}){
   st.enc=phase;
   st.enc_id="reward";
   st.enc_handled.insert(st.enc_id);
   st.throws=phase==E_BEGIN?0:1;
   throw_ball();
   assert(st.enc==E_IDLE&&!st.enc_handled.count("reward"));
  }
 }catch(const Failure &e){
  printf("FAIL research accessed game services during manual catch: %s\n",e.where);
  return 1;
 }
 screen_open=false;
 struct QuestAccess{};
 boot.runtime.gchandle_get_target=reinterpret_cast<void*>(+[](uintptr_t)->void*{throw QuestAccess{};});
 st.quests.h=1;
 try{begin_encounter(true,false);return 1;}
 catch(const QuestAccess &){st.quests.h=0;}
 puts("PASS research defers field and story encounters, first throws and retries until exit");
}
