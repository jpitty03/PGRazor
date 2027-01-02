// Link this fixture with the production vgp_controller.cpp, not its sibling implementations.
#define main baseline_vgp_controller_main
#include "vgp_controller_test.cpp"
#undef main
#include "smart_catch.h"
#include "smart_catch_binding.h"
#include "runtime_transport.h"
#include "shundo.h"
#include "auto_rocket.h"
#include <chrono>

static ShundoReservation reservation;
ShundoReservation pgr_shundo_reservation(){return reservation;}
bool ShundoReservation::covers_spot(void *candidate)const{return candidate==candObj.p()&&dex==25;}

namespace {
std::string smart_text="1;1;3;0;1;1500;30;3;1;";
int selected_calls=0,berry_calls=0,berry_confirmations=0,plans=0;
int desired_berry=705;
int berry_result=PGR_SMART_ISSUED;
int encounter_accepted=1;
int plan_status=0;
// Ludicrous fixtures: several distinct Pokemon, each with its own key.
bool any_target=false;
Obj extraObj[4]={Obj(&otherClass),Obj(&otherClass),Obj(&otherClass),Obj(&otherClass)};
void *multi_object(uint32_t i){return i==0?candObj.p():extraObj[(i-1)%4].p();}
int multi_at(void *,uint32_t i,uint64_t,uint64_t,uintptr_t *h){*h=gcNew(multi_object(i),0);return PGR_VD_OK;}
int multi_inspect(const PgrVgpCandidateRequest *req,PgrVgpCandidateResult *out){
 memset(out,0,sizeof(*out));out->version=PGR_VC_RESULT_VERSION;out->size=sizeof(*out);out->eligible=1;
 int index=-1;for(uint32_t i=0;i<5;i++)if(multi_object(i)==req->target)index=int(i);assert(index>=0);
 out->key[0]='L';out->key[1]=char('0'+index);out->key_len=2;return PGR_VC_ELIGIBLE;
}
uint64_t idle_clock=0,idle_deadline=0;
unsigned idle_enumerations=0;
uint32_t last_discovery_kind=0;
int idle_due(uint64_t){return idle_clock>=idle_deadline?PGR_VP_YES:PGR_VP_OK;}
int idle_arm(uint64_t,uint64_t delay){idle_deadline=idle_clock+delay;return 0;}
int idle_enumerate(uint32_t kind,uint64_t owner,uint64_t lease,PgrVgpDiscoveryEnumeration *out){
 last_discovery_kind=kind;++idle_enumerations;return dsc_enumerate(kind,owner,lease,out);
}
bool (*admission)(void*)=nullptr;void *admission_context=nullptr;
uint64_t clock_ms(){return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();}
int smart_string(uint32_t index,char *out,uint32_t cap,uint32_t *len){assert(index==7);*len=smart_text.size();if(cap<*len)return -1;memcpy(out,smart_text.data(),*len);return 0;}
int smart_emit(uint32_t opcode,const int64_t *,uint32_t,const PgrRuntimeTransportString *,uint32_t count){assert(opcode==19&&count==2);return 0;}
PgrRuntimeTransportApi smart_transport{};
int selected_capture(const PgrVgpActionsTarget *request,int ball,int grade,int curve,uintptr_t *handle){
 assert(request->tid==tid&&(any_target||request->target==candObj.p()));assert(ball==3&&grade==3&&curve==1);
 if(desired_berry)assert(berry_confirmations>=selected_calls+1);
 ++selected_calls;*handle=gcNew(promiseObj.p(),0);return PGR_VA_ISSUED;
}
PgrVgpSmartActionsApi selected_api{2,sizeof(selected_api),selected_capture};
// Run the complete encounter/berry/retry lifecycle with the map hidden by a menu.
PgrVgpControllerTick smart_tick(){auto t=makeTick();t.mask=1;t.flags=PGR_VGC_TF_MANUAL_READY;return t;}
PgrVgpControllerOut step(){return run(smart_tick());}
void next_poll(){usleep(110000);}
uint64_t begin_wait(){
 resetScenario();smart_text="1;1;3;0;1;1500;30;3;1;";g_pollRc=PGR_VR_PENDING;
 auto o=step();assert(o.phase==PGR_VGC_PH_ENCOUNTER);
 g_pollRc=PGR_VR_DONE;g_success=true;next_poll();o=step();
 assert(o.phase==PGR_VGC_PH_SMART_WAIT);return clock_ms();
}
PgrVgpControllerOut await_phase(uint32_t phase,uint64_t deadline){
 PgrVgpControllerOut o{};
 do{usleep(20000);o=step();if(o.phase==phase)return o;}while(clock_ms()<deadline);
 std::fprintf(stderr,"wanted phase %u, got %u status %u\n",phase,o.phase,o.status);assert(false);return o;
}
void confirm_berry_then_throw(){
 int before=selected_calls;g_pollRc=PGR_VR_PENDING;next_poll();auto o=step();assert(o.phase==PGR_VGC_PH_SMART_BERRY&&selected_calls==before);
 g_pollRc=PGR_VR_DONE;next_poll();o=step();assert(o.phase==PGR_VGC_PH_SMART_WAIT&&selected_calls==before);
 next_poll();o=step();assert(o.phase==PGR_VGC_PH_CATCH&&selected_calls==before+1);
}
void assert_clean(){PgrVgpControllerSample s{};assert(api->sample(&s)==0);if(s.roots||!roots.empty())std::fprintf(stderr,"roots=%llu handles=%zu phase=%u idle_clock=%llu\n",(unsigned long long)s.roots,roots.size(),s.phase,(unsigned long long)idle_clock);assert(s.roots==0&&roots.empty());}
}
extern "C" int pgr_smart_parse_settings(const char *text,size_t len,PgrSmartSettings *out){
 if(!out)return PGR_SMART_ERR_NULL_ARG;*out={};out->enabled=len>3&&text&&text[0]=='1'&&text[2]=='1';if(out->enabled&&std::string(text,len).find('L')!=std::string::npos)out->speed=5;return 0;
}
extern "C" int pgr_smart_ensure_bound(uint64_t owner){assert(owner==tid);return 0;}
extern "C" int pgr_smart_spawn_fresh(void *target,uint64_t owner){assert((any_target||target==candObj.p())&&owner==tid);return 1;}
extern "C" int pgr_smart_map_species(void *target,uint64_t owner){assert((any_target||target==candObj.p())&&owner==tid);return 0;}
extern "C" int pgr_smart_encounter_success(void *target,void *response,uint64_t){assert((any_target||target==candObj.p())&&response==respObj.p());return encounter_accepted;}
extern "C" int pgr_smart_plan(void *target,void *bag,uint64_t owner,PgrSmartDecision *out){
 assert((any_target||target==candObj.p())&&bag==ibagObj.p()&&owner==tid);++plans;*out={};if(plan_status)return plan_status;out->enabled=true;out->ball=3;out->grade=3;out->curve=true;out->berry=desired_berry;return 0;
}
void pgr_smart_set_admission_guard(bool (*guard)(void*),void *context){admission=guard;admission_context=context;}
extern "C" int pgr_smart_berry(void *target,void *bag,int32_t berry,uint64_t owner,uint64_t lease,uint64_t *promise,uint64_t *reflection){
 assert((any_target||target==candObj.p())&&bag==ibagObj.p()&&berry==705&&owner==tid&&lease>0);assert(admission&&admission(admission_context));
 ++berry_calls;*promise=gcNew(promiseObj.p(),0);*reflection=gcNew(reflObj.p(),0);return 1;
}
extern "C" int pgr_smart_berry_success(void *response,uint64_t owner){assert(response==respObj.p()&&owner==tid);++berry_confirmations;return berry_result;}
extern "C" const void *pgrazor_runtime_transport_api(uint32_t version){return version==1?&smart_transport:nullptr;}
extern "C" const void *pgrazor_vgp_actions_api(uint32_t version){return version==2?&selected_api:nullptr;}
extern "C" void pgr_vgp_smart_escape_status(int32_t);
int main(){
 api=static_cast<const PgrVgpControllerApi*>(pgrazor_vgp_controller_api(1));assert(api);tid=gettid();
 smart_transport.version=1;smart_transport.size=sizeof(smart_transport);smart_transport.get_string=smart_string;smart_transport.emit=smart_emit;
 auto cfg=makeConfig();assert(api->install(&cfg)==0);pgr_vgp_smart_escape_status(2);
 // Skip only the selected Rocket fort, without marking it seen or retaining its handle.
 resetScenario();
 auto spin=makeTick();spin.mask=2;
 pgr_rocket_spin::reserved_fort="STOP";
 assert(!(run(spin).flags&PGR_VGC_EV_SPIN_ISSUED));
 assert(g_seen.count("sSTOP")==0);assert_clean();
 pgr_rocket_spin::reserved_fort="different-stop";
 usleep(1100000); // allow the controller's next spin-only scan
 // A walking Sniper owns the destination from selection through cooldown. Its reservation
 // leaves other spawns and stops eligible, including with ordinary Autopilot catches.
 CND.inspect=[](const PgrVgpCandidateRequest *req,PgrVgpCandidateResult *out){
  int rc=cnd_inspect(req,out);
  if(req->action!=PGR_VC_ACTION_SPIN){std::strcpy(out->key,"p18446744073709551615");out->key_len=21;}
  return rc;
 };
 for(bool smart:{false,true}){
  resetScenario();smart_text=smart?"1;1;3;0;1;1500;30;3;1;":"1;0;3;0;1;1500;30;3;1;";
  std::strcpy(reservation.key,"p18446744073709551615");
  assert(step().phase==PGR_VGC_PH_NONE&&g_seen.empty());assert_clean();
  reservation={};reservation.dex=25;
  assert(step().phase==PGR_VGC_PH_NONE&&g_seen.empty());assert_clean();
  reservation={};std::strcpy(reservation.key,"p1844674407370955161");
  assert(step().phase==PGR_VGC_PH_ENCOUNTER);
  // Sniper selected this spawn while the encounter was pending. No berry or ball can follow.
  std::strcpy(reservation.key,"p18446744073709551615");g_pollRc=PGR_VR_DONE;
  assert(step().phase==PGR_VGC_PH_NONE&&selected_calls==0&&berry_calls==0);assert_clean();
 }
 resetScenario();reservation.throwing=true;
 auto both=smart_tick();both.mask=3;
 assert(run(both).flags&PGR_VGC_EV_SPIN_ISSUED);
 assert(g_seen.count("p18446744073709551615")&&g_touchMs["p18446744073709551615"]==30000);
 g_pollRc=PGR_VR_DONE;g_due=false;run(both);assert_clean();
 reservation={};g_due=true;
 assert(step().phase==PGR_VGC_PH_NONE);assert_clean(); // caught spawn still on map
 reservation={};begin_wait();
 std::strcpy(reservation.key,"p18446744073709551615");
 assert(step().phase==PGR_VGC_PH_NONE&&selected_calls==0&&berry_calls==0);assert_clean();
 reservation={};CND.inspect=cnd_inspect;
 // Visible map uses active-only discovery; menus retain inactive discovery.
 // Ordinary VGP remains active-only in either state.
 resetScenario();g_count=0;DSC.enumerate=idle_enumerate;
 auto visible=smart_tick();visible.flags|=PGR_VGC_TF_MAP_VISIBLE;
 run(visible);assert(last_discovery_kind==PGR_VD_KIND_CATCH);
 step();assert(last_discovery_kind==PGR_VD_KIND_CATCH_LOADED);
 smart_text="1;0;3;0;1;1500;30;3;1;";
 run(visible);assert(last_discovery_kind==PGR_VD_KIND_CATCH);
 step();assert(last_discovery_kind==PGR_VD_KIND_CATCH);
 smart_text="1;1;3;0;1;1500;30;3;1;";idle_enumerations=0;assert_clean();
 // Thirty minutes of simulated 10 Hz host ticks: empty discovery must remain
 // bounded, release all roots, and still find a new target at the next deadline.
 resetScenario();g_count=0;POL.due=idle_due;POL.arm=idle_arm;DSC.enumerate=idle_enumerate;
 for(idle_clock=0;idle_clock<1800000;idle_clock+=100){step();assert_clean();}
 assert(idle_enumerations==1800&&selected_calls==0&&berry_calls==0);
 g_count=1;auto found=step();assert(found.phase==PGR_VGC_PH_ENCOUNTER);
 auto disabled=smart_tick();disabled.mask=0;g_pollRc=PGR_VR_DONE;next_poll();run(disabled);assert_clean();
 POL.due=pol_due;POL.arm=pol_arm;DSC.enumerate=dsc_enumerate;
 uint64_t entered=begin_wait();
 // Neither berry nor throw may issue in the first 1.2 seconds following encounter success.
 while(clock_ms()-entered<1150){usleep(20000);auto o=step();assert(o.phase==PGR_VGC_PH_SMART_WAIT&&berry_calls==0&&selected_calls==0);}
 await_phase(PGR_VGC_PH_SMART_BERRY,entered+2200);uint64_t elapsed=clock_ms()-entered;
 assert(elapsed>=1200&&elapsed<=2000);assert(berry_calls==1&&selected_calls==0);
 confirm_berry_then_throw();assert(selected_calls==1&&berry_confirmations==1);
 // Each escaped throw receives another delay and berry confirmation; initial + three retries maximum.
 for(int attempt=1;attempt<=4;attempt++){
  g_catchStatus=2;g_statusKnown=true;g_success=false;g_pollRc=PGR_VR_DONE;g_due=false;next_poll();auto o=step();
  if(attempt==4){assert(o.phase==PGR_VGC_PH_NONE&&selected_calls==4);assert_clean();break;}
  assert(o.phase==PGR_VGC_PH_SMART_WAIT);auto retry_started=clock_ms();g_due=true;
  await_phase(PGR_VGC_PH_SMART_BERRY,retry_started+2200);assert(clock_ms()-retry_started>=1200);
  confirm_berry_then_throw();assert(selected_calls==attempt+1);
 }
 assert(berry_calls==4&&berry_confirmations==4);for(int i=0;i<3;i++){next_poll();step();}assert(selected_calls==4);assert_clean();
 // Disabling settings during the encounter delay cancels the pending action and all roots.
 begin_wait();smart_text="1;0;3;0;1;1500;30;3;1;";next_poll();step();assert(selected_calls==4);assert_clean();
 // Losing manual readiness cancels the pending action before another ball can be issued.
 begin_wait();next_poll();auto t=smart_tick();t.flags&=~PGR_VGC_TF_MANUAL_READY;run(t);assert(selected_calls==4);assert_clean();
 // A real manual encounter still blocks menu catching, including a fresh scan.
 begin_wait();Obj gui(&nameplateClass),manual(&wildClass);
 assert(api->observe(gui.p(),manual.p(),tid)==0);next_poll();step();assert(selected_calls==4);
 g_due=true;next_poll();auto blocked=step();assert(blocked.phase==PGR_VGC_PH_NONE);
 assert(api->observe(gui.p(),nullptr,tid)==0);assert_clean();
 // Permanent stop during the delay also releases pending roots and prevents later ticks issuing throws.
 resetScenario();encounter_accepted=0;g_pollRc=PGR_VR_PENDING;step();
 g_pollRc=PGR_VR_DONE;next_poll();auto declined=step();
 assert(declined.status==PGR_VGC_ST_REJECTED&&selected_calls==4&&berry_calls==4);assert_clean();encounter_accepted=1;
 // A species off the catch-only list is left alone: no berry, no throw, no roots kept.
 {plan_status=PGR_SMART_SKIP_SPECIES;const int plans_before=plans;uint64_t entered=begin_wait();
  auto skipped=await_phase(PGR_VGC_PH_NONE,entered+2200);
  assert(plans==plans_before+1&&skipped.status==PGR_VGC_ST_WATCHING&&selected_calls==4&&berry_calls==4);assert_clean();plan_status=0;}
 // A refused wild berry used to pause both lanes with -41 on v0.3.26.
 {const auto started=begin_wait();
  await_phase(PGR_VGC_PH_SMART_BERRY,started+2200);
  berry_result=PGR_SMART_NOT_SUCCESS;
  next_poll();auto refused=step();
  assert(refused.phase==PGR_VGC_PH_SMART_WAIT && refused.error==0 && !(refused.flags&PGR_VGC_EV_SMART_BERRY));
  next_poll();assert(step().phase==PGR_VGC_PH_CATCH && berry_calls==5 && selected_calls==5);
  berry_result=PGR_SMART_ISSUED;g_due=false;g_pollRc=PGR_VR_DONE;g_statusKnown=true;g_catchStatus=1;g_success=true;
  next_poll();step();assert_clean();}
 // Ludicrous: five Pokemon from one scan are encountered together, each lane waits Fastest's time, then
 // the five balls go out one at a time (never two unanswered) and all resolve well inside the 3 s or
 // more five Fastest catches in a row would take.
 {resetScenario();any_target=true;desired_berry=0;smart_text="1;1;3;0;1;1500;30;3;1;L";
  DSC.at=multi_at;CND.inspect=multi_inspect;g_count=5;g_pollRc=PGR_VR_PENDING;
  const int before=selected_calls;const uint64_t started=clock_ms();
  auto o=step();assert(o.phase==PGR_VGC_PH_ENCOUNTER);
  {PgrVgpControllerSample s{};assert(api->sample(&s)==0);assert(s.roots==20);}  // five lanes: target, bags, promise
  g_pollRc=PGR_VR_DONE;g_success=true;g_statusKnown=true;g_catchStatus=1;
  for(int i=0;i<6;i++){o=step();assert(!(o.flags&PGR_VGC_EV_CATCH_RESULT)&&selected_calls==before);}
  int caught=0;
  while(caught<5&&clock_ms()-started<3000){usleep(20000);o=step();caught+=(o.flags&PGR_VGC_EV_CATCH_RESULT)&&o.success?1:0;
   assert(selected_calls-before-caught<=1);}  // one ball out at a time
  const uint64_t took=clock_ms()-started;
  for(int i=0;i<4&&o.phase!=PGR_VGC_PH_NONE;i++)o=step();
  assert(o.phase==PGR_VGC_PH_NONE&&caught==5&&selected_calls==before+5&&took>=500&&took<2000);assert_clean();
  // A caught result waits while another catch's transfer holds the single transfer slot, then goes through.
  resetScenario();g_count=2;g_pollRc=PGR_VR_PENDING;
  auto t=smart_tick();t.flags|=PGR_VGC_TF_TRANSFER_ENABLED;
  o=run(t);assert(o.phase==PGR_VGC_PH_ENCOUNTER);
  g_pollRc=PGR_VR_DONE;g_success=true;g_statusKnown=true;g_catchStatus=1;
  {const uint64_t s=clock_ms();while(!(o.flags&PGR_VGC_EV_CATCH_RESULT)&&clock_ms()-s<3000){usleep(20000);o=run(t);}}
  assert((o.flags&PGR_VGC_EV_CATCH_RESULT)&&o.phase==PGR_VGC_PH_INVENTORY_WAIT);
  o=run(t);assert((o.flags&PGR_VGC_EV_TRANSFER_READY)&&o.phase==PGR_VGC_PH_HANDED_OFF);
  uint64_t token=o.transfer_token;freeExports(o);
  // The other lane still throws while the transfer is out; only its result waits.
  {const uint64_t s=clock_ms();while(selected_calls<before+7&&clock_ms()-s<3000){usleep(20000);o=run(t);assert(!(o.flags&PGR_VGC_EV_CATCH_RESULT));}}
  assert(selected_calls==before+7);
  for(int i=0;i<3;i++){o=run(t);assert(!(o.flags&PGR_VGC_EV_CATCH_RESULT)&&o.phase==PGR_VGC_PH_HANDED_OFF);}
  assert(api->transfer_feedback(token,PGR_VGC_FB_SUCCESS,tid)==0);
  o=run(t);assert(o.status==PGR_VGC_ST_TRANSFERRED&&!(o.flags&PGR_VGC_EV_CATCH_RESULT));
  o=run(t);assert((o.flags&PGR_VGC_EV_CATCH_RESULT)&&o.success&&o.phase==PGR_VGC_PH_INVENTORY_WAIT);
  o=run(t);assert(o.flags&PGR_VGC_EV_TRANSFER_READY);token=o.transfer_token;freeExports(o);
  assert(api->transfer_feedback(token,PGR_VGC_FB_SUCCESS,tid)==0);
  o=run(t);assert(o.status==PGR_VGC_ST_TRANSFERRED&&o.phase==PGR_VGC_PH_NONE);assert_clean();
  any_target=false;desired_berry=705;smart_text="1;1;3;0;1;1500;30;3;1;";DSC.at=dsc_at;CND.inspect=cnd_inspect;}
 {const int thrown=selected_calls,berries=berry_calls;
  begin_wait();assert(api->stop(tid)==0);assert_clean();next_poll();step();assert(selected_calls==thrown&&berry_calls==berries);assert_clean();}
 std::puts("smart catch production controller pacing, berry confirmation, retry cap, cancellation and Ludicrous lanes passed");
}
