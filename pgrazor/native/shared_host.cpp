#include "game_bindings.h"
#include "shared_host.h"
#include "shared_catch.h"
#include "max_catch_flag.h"
#include "summary_completion.h"
#include "details_completion.h"
#include "details_recovery.h"
#include "catch_discovery.h"
#include "catch_canvas.h"
#include "catch_completion.h"
#include "catch_presentation.h"
#include "transfer_execution.h"
#include "evolve_transfer.h"
#include "hatch_transfer.h"
#include "transfer_facts.h"
#include "transfer_observers.h"
#include "pvp_keep.h"
#include "runtime_transport.h"
#include "runtime_bootstrap.h"
#include "interaction_observer.h"
#include <dlfcn.h>
#include "hook_engine.h"
#include <atomic>
#include <array>
#include <mutex>
#include <cstring>
#include <cstdlib>
#include <algorithm>
#include <string>
#include <cstdio>
#include <time.h>
#include <unistd.h>

// Live map catch record (auto_raid.cpp): takes the caught Pokemon before a transfer can release it.
extern "C" void pgr_catch_record_pokemon(uint64_t caught_id,void *pokemon) __attribute__((weak));
namespace {
using namespace pgr_shared_meta;
template<class T>const T *table(const void *p){return static_cast<const T*>(p);}
const auto sh=table<PgrSharedCatchApi>(pgrazor_shared_catch_api(1));
const auto sc=table<PgrSummaryCompletionApi>(pgrazor_summary_completion_api(1));
const auto dc=table<PgrDetailsCompletionApi>(pgrazor_details_completion_api(1));
const auto dr=table<PgrDetailsRecoveryApi>(pgrazor_details_recovery_api(1));
const auto cd=table<PgrCatchDiscoveryApi>(pgrazor_catch_discovery_api(1));
const auto cv=table<PgrCatchCanvasApi>(pgrazor_catch_canvas_api(1));
const auto tx=table<PgrTransferExecApi>(pgrazor_transfer_execution_api(1));
const auto tf=table<PgrTransferFactsApi>(pgrazor_transfer_facts_api(1));
const auto cc=table<PgrCatchCompletionApi>(pgrazor_catch_completion_api(1));
const auto bridge=table<PgrCatchApi>(pgrazor_catch_presentation_api(1));
const auto transport=table<PgrRuntimeTransportApi>(pgrazor_runtime_transport_api(1));
const auto transfer_policy=table<PgrTransferApi>(pgrazor_transfer_policy_api(1));
PgrSharedHostConfig cfg{},accepted_config{};
PgrMetaExports exports{};
PgrSharedMetaExtraExports extra{};
PgrSharedMetadataOutput md{};
std::mutex setup_mutex,options_mutex,event_mutex;
std::atomic<bool> ready{false},stopping{false},failed{false};
std::atomic<uint64_t> owner{0},frames{0},ticks{0};
std::atomic<uint32_t> capabilities{0},root_count{0},record_count{0};
PgrSharedHostOptions options{};
std::array<int32_t,2000> keep{};
uint64_t deadline=0,serial=0,next_key=0,last_scene=0,hit_window=0;
uint32_t hook_hits=0;
thread_local uint64_t pulse_generation=0;
uint64_t transport_sequence=0,transport_generation=0;
bool transport_keep_valid=true;
std::array<PgrSharedHostEvent,256> events{};
size_t event_head=0,event_count=0;
std::array<uint64_t,64> external_tokens{},external_caught_ids{};
std::array<PgrTransferExecEvent,128> external_events{};
size_t external_head=0,external_count=0;
bool external_submitting=false;
bool installed=false,busy=false,invoking=false;
void *invoking_gui=nullptr;
uint32_t opener_depth=0;
using New=void *(*)(void*,int);using Get=void *(*)(void*);using Free=void(*)(void*);
uint64_t now(){timespec t{};if(clock_gettime(CLOCK_BOOTTIME,&t)||t.tv_sec<0)return 0;return uint64_t(t.tv_sec)*1000+uint64_t(t.tv_nsec)/1000000;}
uint64_t tid(){return uint64_t(gettid());}
bool owned(){return owner.load()==tid()&&cfg.metadata.thread_current&&reinterpret_cast<void *(*)()>(cfg.metadata.thread_current)();}
void *target(void *h){return h?reinterpret_cast<Get>(extra.gchandle_get_target)(h):nullptr;}
void *hold(void *o,int pinned=0){if(!o)return nullptr;void *h=reinterpret_cast<New>(extra.gchandle_new)(o,pinned);if(h)root_count.fetch_add(1);return h;}
void free_root(void *&h){if(h){void *old=h;h=nullptr;reinterpret_cast<Free>(extra.gchandle_free)(old);root_count.fetch_sub(1);}}
bool exact(void *o,const void *k){return o&&k&&reinterpret_cast<void *(*)(void*)>(cfg.object_get_class)(o)==k;}
template<class T>T field(void *o,const void *f){T out{};if(o&&f)reinterpret_cast<void(*)(void*,const void*,void*)>(cfg.field_get_value)(o,f,&out);return out;}
void *h(int i){return const_cast<void*>(md.opt_handles[i]);}
void *k(int i){return const_cast<void*>(md.opt_classes[i]);}
void *c(int i){return const_cast<void*>(md.classes[i]);}
void *f(int i){return const_cast<void*>(md.fields[i]);}
void *m(int i){return const_cast<void*>(md.methods[i]);}
void transport_event(uint32_t,uint64_t,int,uint32_t,int,int,int);
void emit(uint32_t kind,uint64_t slot=0,int status=0,uint32_t flags=0,int before=0,int after=0,int reason=0){
 if(cfg.transport_flags&1){transport_event(kind,slot,status,flags,before,after,reason);return;}
 std::lock_guard<std::mutex> lock(event_mutex);
 if(event_count==events.size()){failed=true;stopping=true;return;}
 events[(event_head+event_count++)%events.size()]={1,sizeof(PgrSharedHostEvent),kind,flags,status,before,after,reason,++serial,slot,tid()};
}
void fault(int rc){failed=true;stopping=true;emit(8,0,rc);}
struct Gate {uint32_t flags,protect,count,keep_iv;uint64_t epoch,remaining;std::array<int32_t,2000> ids;};
Gate gate(){Gate g{};std::lock_guard<std::mutex> lock(options_mutex);g.flags=options.flags;g.protect=options.protect;g.keep_iv=options.keep_iv;g.epoch=options.epoch;g.count=options.keep_count;std::copy_n(keep.begin(),g.count,g.ids.begin());const auto n=now();g.remaining=!stopping&&!failed&&(g.flags&PGR_SHH_ALLOWED)&&n&&n<deadline?std::min<uint64_t>(2500,deadline-n):0;return g;}
bool scheduler_current(){return !pulse_generation||table<PgrUnitySchedulerApi>(pgrazor_unity_scheduler_api(2))->valid(pulse_generation)==1;}
bool transport_current(){if(!(cfg.transport_flags&1))return true;PgrRuntimeTransportSample s{};return transport->sample(&s)==0&&s.snapshot_fresh&&!s.fault&&s.snapshot_seq==transport_sequence&&s.generation==transport_generation;}
bool refresh_transport_current();
bool current(uint64_t epoch){if(!owned()||!scheduler_current()||!refresh_transport_current())return false;const auto g=gate();return g.remaining&&g.epoch==epoch;}
const char *keep_reason(int code){static const char *reasons[]={"none","keep-all","invalid-keep-list","unknown-species","custom-keep-list","unknown-iv","unknown-category","unknown-size","favorite-or-egg","iv-at-least-cutoff","protected-rare","protected-shiny","protected-event","protected-background","protected-xxs","protected-xxl","invalid-native-input","native-transfer-blocked","pvp-rank","protected-zero-iv","protected-costume","protected-shadow","protected-dynamax","protected-gigantamax","protected-raid","protected-research","unverified-form"};return code>=0&&code<27?reasons[code]:"native-transfer-blocked";}
bool publish(uint32_t opcode,const char *text=nullptr,int boolean=-1){PgrRuntimeTransportString s{text,text?uint32_t(std::strlen(text)):0};const int64_t value=boolean;const int rc=transport->emit(opcode,boolean<0?nullptr:&value,boolean<0?0:1,text?&s:nullptr,text?1:0);if(rc!=0&&rc!=PGR_TRANSPORT_STOPPED){failed=true;stopping=true;return false;}return true;}
void transport_event(uint32_t kind,uint64_t slot,int status,uint32_t flags,int before,int after,int reason){
 const char *name="native-shared-event",*why="";
 switch(kind){case 1:name="candidate-initialized";break;case 2:name="candidate-cancelled";break;case 3:name="summary-dismiss-invoked";break;case 4:name="details-dismiss-invoked";break;case 5:name="transfer-requested";break;
 case 6:name=status==PGR_TX_EVENT_COMPLETE&&(flags&1)?"transfer-confirmed":"transfer-error";why=status==PGR_TX_EVENT_TIMEOUT?"response-timeout":"server-result";break;
 case 7:name="transfer-kept";why=keep_reason(status);break;case 8:name="fault";break;case 9:name="metadata-ready";break;case 10:name="direct-catch-fallback";break;case 11:name="direct-catch-returned";break;case 12:name="candidate-armed";break;case 13:name="stopped";break;case 14:name="summary-canvas-hide";break;case 15:name="summary-canvas-before-dismiss";break;case 16:name="summary-alpha-hook";break;case 17:name="summary-ok-pressed";break;case 18:name="summary-ok-waiting";break;}
 char json[768];const int n=std::snprintf(json,sizeof(json),"{\"kind\":\"%s\",\"backend\":\"native\",\"boottimeMs\":%llu,\"tid\":%llu,\"slot\":%llu,\"status\":%d,\"invoked\":%s,\"stateBefore\":%d,\"stateAfter\":%d,\"guiGone\":%s,\"advanced\":%s,\"reason\":\"%s\",\"reasonCode\":%d,\"transferAvailable\":%s}",name,(unsigned long long)now(),(unsigned long long)tid(),(unsigned long long)slot,status,(flags&1)?"true":"false",before,after,(flags&2)?"true":"false",((flags&2)||((flags&4)&&after!=2))?"true":"false",why,reason,(capabilities&PGR_SHH_TRANSFER)?"true":"false");
 if(n<=0||size_t(n)>=sizeof(json)){failed=true;stopping=true;return;}
 PgrRuntimeTransportString strings[]={{"quick-close",11},{json,uint32_t(n)}};
 const int rc=transport->emit(19,nullptr,0,strings,2);if(rc!=0&&rc!=PGR_TRANSPORT_STOPPED){failed=true;stopping=true;return;}
 if(kind==9){publish(16,nullptr,1);publish(45,"Ready: Quick Catch",1);publish(23,(capabilities&PGR_SHH_TRANSFER)?"Ready: new catches only; IV below your keep cutoff":"Unavailable: native transfer prerequisites",(capabilities&PGR_SHH_TRANSFER)?1:0);}
 else if(kind==5)publish(56,"Transfer requested; waiting for bag update");
 else if(kind==6){if(status==PGR_TX_EVENT_COMPLETE&&(flags&1)){publish(56,"Transferred newly caught Pokemon");publish(22,"transferred");}else{char message[128];std::snprintf(message,sizeof(message),"Transfer Error: %s",why);publish(56,message);publish(22,"transfer-error");}}
 else if(kind==7){char message[128];std::snprintf(message,sizeof(message),"Kept: %s",why);publish(56,message);}
 else if(kind==8||kind==13){publish(45,kind==8?"Unavailable: native shared host fault":"Stopped",0);publish(23,"Unavailable: shared host stopped",0);}
}
bool parse_keep(const char *text,uint32_t bytes,std::array<int32_t,2000>&ids,uint32_t &count){count=0;if(bytes>10000)return false;std::array<bool,2001> seen{};uint32_t at=0;while(at<bytes){if(text[at]<'1'||text[at]>'9')return false;int value=0;unsigned digits=0;while(at<bytes&&text[at]>='0'&&text[at]<='9'){if(++digits>4)return false;value=value*10+text[at++]-'0';}if(value>2000||seen[value]||count==2000)return false;seen[value]=true;ids[count++]=value;if(at==bytes)break;if(text[at++]!=','||at==bytes)return false;}std::sort(ids.begin(),ids.begin()+count);return true;}
int update(const PgrSharedHostOptions*);
void poll_transport(){if(!(cfg.transport_flags&1))return;PgrRuntimeTransportSample start{},end{};int dismiss=0,allow_transfer=0,keep_all=0;int32_t protect=2047;char text[10000];uint32_t len=0,count=0,keep_iv=0;std::array<int32_t,2000> ids{};
 bool fresh=transport->sample(&start)==0&&start.snapshot_fresh&&!start.fault;
 if(fresh)fresh=transport->get_bool(25,&dismiss)==0&&transport->get_bool(5,&allow_transfer)==0&&transport->get_bool(35,&keep_all)==0&&transport->get_int(8,&protect)==0;
 bool valid_keep=true;if(fresh){const int rc=transport->get_string(4,text,sizeof(text),&len);if(rc==PGR_TRANSPORT_ERR_RANGE){valid_keep=false;len=0;}else if(rc)fresh=false;else valid_keep=parse_keep(text,len,ids,count);}
 // Keep-IV cutoff, string slot 25; missing or malformed keeps the original 90%.
 if(fresh&&transport->get_string(25,text,sizeof(text),&len)==0&&len<sizeof(text))keep_iv=pgr_transfer_keep_iv_parse(text,len);
 if(fresh)fresh=transport->sample(&end)==0&&end.snapshot_fresh&&!end.fault&&end.snapshot_seq==start.snapshot_seq&&end.generation==start.generation;
 if(!fresh){dismiss=allow_transfer=keep_all=0;count=0;keep_iv=0;protect=2047;valid_keep=true;transport_sequence=transport_generation=0;}else {transport_sequence=start.snapshot_seq;transport_generation=start.generation;}
 if(protect<0||protect>8191)protect=2047;
 // The overlay's Keep All flag gates manual catches below, not the VGP broker.
 const bool enabled=allow_transfer&&valid_keep&&(capabilities&PGR_SHH_TRANSFER);
 const uint32_t flags=(dismiss||allow_transfer?PGR_SHH_ALLOWED:0)|(dismiss?PGR_SHH_DISMISS:0)|(enabled?PGR_SHH_TRANSFER_ENABLED:0)|(keep_all?PGR_SHH_KEEP_ALL:0);
 uint64_t epoch=1;{std::lock_guard<std::mutex> lock(options_mutex);epoch=options.epoch?options.epoch:1;const bool changed=((options.flags^flags)&(PGR_SHH_ALLOWED|PGR_SHH_DISMISS|PGR_SHH_TRANSFER_ENABLED|PGR_SHH_KEEP_ALL))||options.protect!=uint32_t(protect)||options.keep_iv!=keep_iv||options.keep_count!=count||!std::equal(ids.begin(),ids.begin()+count,keep.begin())||transport_keep_valid!=valid_keep;
  if(changed||!(flags&PGR_SHH_ALLOWED)||now()>=deadline)++epoch;}
 transport_keep_valid=valid_keep;PgrSharedHostOptions next{1,sizeof(next),flags,uint32_t(protect),epoch,fresh?2500u:0u,ids.data(),count,keep_iv};if(update(&next)!=0){failed=true;stopping=true;}
}
struct Record {
 uint64_t key=0,slot=0,epoch=0,id=0,canvas=0,transfer_token=0;
 void *gui=nullptr,*state=nullptr,*proto=nullptr,*response=nullptr,*dismissed=nullptr,*data=nullptr,*pokemon=nullptr;
 bool details=false,cancelled=false,invoked=false,transfer_checked=false,evolve_queued=false,transfer_complete=false,transfer_failed=false,opening=false;
};
std::array<Record,4> records{};
struct Pending {void *response=nullptr,*layer=nullptr;uint64_t id=0,epoch=0,expires=0;bool returned=false;} pending;
void release_pending(){free_root(pending.response);free_root(pending.layer);pending={};}
bool bridge_armed=false; // see poll_bridge
void release(Record &r){Record old=r;r={};if(old.slot)record_count.fetch_sub(1);if(old.canvas&&(capabilities&PGR_SHH_CANVAS))cv->release(old.canvas,tid());free_root(old.gui);free_root(old.state);free_root(old.proto);free_root(old.response);free_root(old.dismissed);free_root(old.data);free_root(old.pokemon);}

Record *by_slot(uint64_t slot){for(auto &r:records)if(r.slot==slot&&slot)return &r;return nullptr;}
Record *by_gui(void *gui){if(!gui)return nullptr;for(auto &r:records)if(r.slot&&target(r.gui)==gui)return &r;return nullptr;}
void drain(){PgrSharedCatchEvent e{};while(sh->next_event(&e)==1){auto r=by_slot(e.slot);if(r&&!r->invoked){emit(2,r->slot,0,0,0,0,e.reason);release(*r);}}}
void cancel(Record &r,int reason=8){if(!r.slot||r.cancelled||r.invoked)return;r.cancelled=true;sh->cancel(r.slot,reason,tid());}
// The summary GUI left to the game after a Max, raid or Rocket catch. Every summary hook asks for a record,
// so the same GUI is skipped by all of them, not only the first.
void *skipped_summary=nullptr;
uint64_t skipped_at=0;
Record *create(void *gui,bool details=false){if(gui)if(auto r=by_gui(gui))return r;
 if(gui&&skipped_summary&&target(skipped_summary)==gui)return nullptr;
 auto g=gate();if(!g.remaining)return nullptr;
 // A Max Battle, raid or Rocket catch summary is left to the game: its own exit restores the map (see max_catch_flag.h).
 if(!details&&pgr_take_max_catch()){if(gui){free_root(skipped_summary);skipped_summary=hold(gui);skipped_at=now();}emit(2,0,0,0,0,0,9);return nullptr;}
 const uint64_t key=++next_key;uint64_t slot=0;const int rc=sh->upsert(key,details?1:0,tid(),&slot);drain();if(rc<0){fault(rc);return nullptr;}if(!slot)return nullptr;
 for(auto &r:records)if(!r.slot){r.key=key;r.slot=slot;r.epoch=g.epoch;r.details=details;record_count.fetch_add(1);if(gui){r.gui=hold(gui);if(!r.gui){cancel(r);drain();return nullptr;}}return &r;}
 sh->cancel(slot,8,tid());drain();fault(-13);return nullptr;
}
bool assign(void *&dst,void *object){void *fresh=hold(object);if(object&&!fresh)return false;free_root(dst);dst=fresh;return true;}
void gates(const Gate &g){const int enabled=g.remaining?1:0;sh->update(enabled,g.remaining,g.epoch,tid());sc->update(enabled,g.remaining,g.epoch,tid());
 if(capabilities&PGR_SHH_DETAILS)dc->update(enabled,g.remaining,g.epoch,tid());
 if(capabilities&PGR_SHH_CANVAS)cv->update(enabled&&(g.flags&PGR_SHH_DISMISS),g.remaining,g.epoch,tid());
 if(capabilities&PGR_SHH_TRANSFER)tx->update(enabled&&(g.flags&PGR_SHH_TRANSFER_ENABLED),g.remaining,g.epoch,tid());
 if(capabilities&PGR_SHH_DIRECT)cc->update(enabled&&(g.flags&PGR_SHH_DISMISS),g.remaining,g.epoch,tid());
}
// A Java snapshot may advance while an original constructs its UI. Refresh the
// complete policy coherently, rather than dropping an unchanged-policy capture.
// A changed/expired/revoked policy still advances the epoch and invalidates the
// HookFrame. Only the proven Unity owner can refresh; no managed calls occur here.
bool refresh_transport_current(){
 if(transport_current())return true;
 if(!owned()||!(cfg.transport_flags&1))return false;
 poll_transport();gates(gate());
 return transport_current();
}
PgrSummaryCompletionRequest summary_request(const Record &r){PgrSummaryCompletionRequest q{1,sizeof(q)};std::memcpy(q.expected_key,&r.id,8);q.epoch=r.epoch;q.tid=tid();q.gui=r.gui;q.state=r.state;q.proto=r.proto;q.response=r.response;q.dismissed=r.dismissed;return q;}
PgrDetailsCompletionRequest details_request(const Record &r){PgrDetailsCompletionRequest q{1,sizeof(q)};std::memcpy(q.expected_key,&r.id,8);q.epoch=r.epoch;q.tid=tid();q.gui=r.gui;q.view=r.state;q.response=r.response;q.data=r.data;q.pokemon=r.pokemon;q.dismissed=r.dismissed;return q;}

// Hooks retain pinned arguments across originals; records use independent roots.
struct HookFrame {
 uint64_t epoch=0;void *a=nullptr,*b=nullptr;bool observe=false;
 HookFrame(void *self,void *value=nullptr){frames.fetch_add(1);if(!ready||!owned())return;++opener_depth;observe=true;refresh_transport_current();auto g=gate();epoch=g.epoch;if(!g.remaining||!scheduler_current())return;const auto n=now();if(n-hit_window>=1000){hit_window=n;hook_hits=0;}if(++hook_hits>1000){fault(-21);return;}a=hold(self,1);b=hold(value,1);if((self&&!a)||(value&&!b)){fault(-12);}}
 bool active()const{return observe&&a&&current(epoch);}
 ~HookFrame(){free_root(b);free_root(a);if(observe)--opener_depth;frames.fetch_sub(1);}
};
std::array<std::atomic<void*>,10> originals{};
void *original(unsigned i){auto p=originals[i].load();if(!p){std::lock_guard<std::mutex> lock(setup_mutex);p=originals[i].load();}if(!p)std::abort();return p;}
using One=void(*)(void*,const void*);using Two=void(*)(void*,void*,const void*);using Scores=void(*)(void*,void*,int32_t,const void*);
// PoGO 0.435.1 inserted a System.Boolean followsDisguiseReveal parameter into
// EncounterSummaryState.Initialize, between the CatchPokemonOutProto argument and
// the trailing MethodInfo. hook_initialize forwards it (and the MethodInfo)
// unchanged; the other Two-shaped hooks are untouched by this ABI change.
using Init=void(*)(void*,void*,bool,const void*);
void hook_initialize(void *self,void *value,bool follows_disguise_reveal,const void *info){auto fn=reinterpret_cast<Init>(original(0));HookFrame frame(self,value);if(frame.active()){sh->cancel_all(7,tid());}
 try{fn(frame.a?target(frame.a):self,frame.b?target(frame.b):value,follows_disguise_reveal,info);}catch(...){if(frame.observe)fault(-11);throw;}
 if(!frame.active()||!exact(target(frame.a),c(2))||!exact(target(frame.b),c(3)))return;
 if(field<int32_t>(target(frame.b),f(5))!=md.success)return;auto gui=field<void*>(target(frame.a),f(3));if(!exact(gui,c(1)))return;
 Record *r=create(gui);if(!r)return;if(!assign(r->state,target(frame.a))||!assign(r->proto,target(frame.b))){fault(-12);return;}
 if(field<void*>(target(r->state),f(4))!=target(r->proto)||(r->response&&target(r->response)!=target(r->proto))){cancel(*r);return;}
 if(!assign(r->dismissed,field<void*>(target(r->gui),f(2)))){fault(-12);return;}
 r->id=field<uint64_t>(target(r->proto),f(0));sh->mark(r->slot,PGR_SH_STAGE_INIT,1|(r->id?2:0),tid());emit(1,r->slot);
 // Keep the successful catch summary hidden while its normal open/dismiss
 // lifecycle runs. The canvas lease restores visibility if Quick Catch stops.
 if((capabilities&PGR_SHH_CANVAS)&&(gate().flags&PGR_SHH_DISMISS)&&current(r->epoch)){
  uint64_t token=0;const int hidden=cv->hide_opening(r->gui,r->epoch,tid(),&token);if(hidden==1)r->canvas=token;PgrCatchCanvasSample sample{};cv->sample(&sample);emit(14,r->slot,hidden,0,int(sample.owned),int(sample.masked_count));
 }
}
void hook_scores(void *self,void *value,int32_t berry,const void *info){auto fn=reinterpret_cast<Scores>(original(1));HookFrame frame(self,value);try{fn(frame.a?target(frame.a):self,frame.b?target(frame.b):value,berry,info);}catch(...){if(frame.observe)fault(-11);throw;}
 if(!frame.active()||!exact(target(frame.a),c(1))||!exact(target(frame.b),c(3)))return;Record *r=create(target(frame.a));if(!r)return;if(!assign(r->response,target(frame.b))){fault(-12);return;}if(r->proto&&target(r->proto)!=target(r->response)){cancel(*r);return;}sh->mark(r->slot,PGR_SH_STAGE_SET_SCORES,0,tid());
}
void hook_open(void *self,const void *info){auto fn=reinterpret_cast<One>(original(2));HookFrame frame(self);
 pgr_interaction_owner::Phase phase(15);
 pgr_interaction_owner::Pins pins(phase.wanted(),extra.gchandle_new,extra.gchandle_get_target,extra.gchandle_free,frame.a?target(frame.a):self);
 pgr_interaction_owner::AbortBeforeRoots abort{phase};
 if(pins.valid)phase.enter(pins.at(0));
 try{fn(pins.at(0),info);}catch(...){phase.abort();if(frame.observe)fault(-11);throw;}
 phase.leave();
 if(frame.active()&&exact(target(frame.a),c(1)))if(auto r=create(target(frame.a)))sh->mark(r->slot,PGR_SH_STAGE_OPEN_COMPLETE,0,tid());}
void hook_dismiss(void *self,const void *info){auto fn=reinterpret_cast<One>(original(3));if(ready&&owned()&&!(invoking&&self==invoking_gui))if(auto r=by_gui(self))cancel(*r);fn(self,info);}
void hook_exit(void *self,const void *info){auto fn=reinterpret_cast<One>(original(4));
 pgr_interaction_owner::Phase phase(18);
 pgr_interaction_owner::Pins pins(phase.wanted(),extra.gchandle_new,extra.gchandle_get_target,extra.gchandle_free,self);
 pgr_interaction_owner::AbortBeforeRoots abort{phase};
 if(ready&&owned())for(auto &r:records)if(r.slot&&target(r.state)==pins.at(0))cancel(r);
 if(pins.valid)phase.enter(pins.at(0));
 fn(pins.at(0),info);phase.leave();}

// Optional details hooks and leaf configuration follow below.
template<class T,size_t N>void pointers(T &out,const std::array<void*,N>&p){out={};out.version=1;out.size=sizeof(out);static_assert(sizeof(T)>=8+N*8,"pointer config bounds");std::memcpy(reinterpret_cast<char*>(&out)+8,p.data(),N*8);}
// Keep shadow Pokemon: the display's Alignment field and its Shadow literal, by name. Any miss leaves the
// shadow fact unset, so a transfer with that protection on is kept (unknown) rather than deleted.
bool install_shadow_fact(void *display){
 if(!display||!exports.class_get_field_from_name||!exports.field_get_type||!exports.class_from_type||!exports.class_is_enum||
    !exports.field_get_flags||!extra.field_static_get_value)return false;
 auto field=reinterpret_cast<void*(*)(void*,const char*)>(exports.class_get_field_from_name);
 auto flags=reinterpret_cast<int(*)(void*)>(exports.field_get_flags);
 void *alignment=field(display,"Alignment");if(!alignment||(flags(alignment)&0x10))return false;
 void *k=reinterpret_cast<void*(*)(void*)>(exports.class_from_type)(reinterpret_cast<void*(*)(void*)>(exports.field_get_type)(alignment));
 if(!k||!reinterpret_cast<bool(*)(void*)>(exports.class_is_enum)(k))return false;
 void *literal=field(k,"Shadow");if(!literal||(flags(literal)&0x8050)!=0x8050)return false;
 int32_t value=0;reinterpret_cast<void(*)(void*,void*)>(extra.field_static_get_value)(literal,&value);
 if(value<=0)return false;
 pgr_transfer_facts_set_shadow(alignment,value);return true;
}
// Keep Dynamax / Gigantamax: the display's BreadModeEnum field and its Modifier literals, by name. Any
// miss leaves the Max fact unset, so a transfer with either protection on is kept (unknown).
bool install_max_fact(void *display){
 if(!display||!exports.class_get_field_from_name||!exports.field_get_type||!exports.class_from_type||!exports.class_is_enum||
    !exports.field_get_flags||!extra.field_static_get_value)return false;
 auto field=reinterpret_cast<void*(*)(void*,const char*)>(exports.class_get_field_from_name);
 auto flags=reinterpret_cast<int(*)(void*)>(exports.field_get_flags);
 void *bread=field(display,"BreadModeEnum");if(!bread||(flags(bread)&0x10))return false;
 void *k=reinterpret_cast<void*(*)(void*)>(exports.class_from_type)(reinterpret_cast<void*(*)(void*)>(exports.field_get_type)(bread));
 if(!k||!reinterpret_cast<bool(*)(void*)>(exports.class_is_enum)(k))return false;
 auto literal=[&](const char *name)->int32_t{
  void *f=field(k,name);if(!f||(flags(f)&0x8050)!=0x8050)return -1;
  int32_t value=-1;reinterpret_cast<void(*)(void*,void*)>(extra.field_static_get_value)(f,&value);return value>0?value:-1;
 };
 const int32_t dynamax=literal("BreadMode");if(dynamax<0)return false;
 pgr_transfer_facts_set_max(bread,dynamax,literal("BreadDoughMode"),literal("BreadDoughMode2"),literal("BreadSpecialMode"));return true;
}
// Keep raid Pokemon: the Pokemon's originDetail_ field and, in its class, the oneof-case field whose enum has
// a RaidDetail literal (that field's own name is obfuscated). Any miss leaves the raid fact unset, so a
// transfer with that protection on is kept (unknown).
bool g_research_fact=false;
bool install_raid_fact(void *pokemon){
 if(!pokemon||!exports.class_get_field_from_name||!exports.field_get_type||!exports.class_from_type||!exports.class_is_enum||
    !exports.field_get_flags||!extra.field_static_get_value||!extra.class_get_fields)return false;
 auto field=reinterpret_cast<void*(*)(void*,const char*)>(exports.class_get_field_from_name);
 auto flags=reinterpret_cast<int(*)(void*)>(exports.field_get_flags);
 auto class_of=[&](void *f){return reinterpret_cast<void*(*)(void*)>(exports.class_from_type)(reinterpret_cast<void*(*)(void*)>(exports.field_get_type)(f));};
 auto is_enum=reinterpret_cast<bool(*)(void*)>(exports.class_is_enum);
 void *origin=field(pokemon,"originDetail_");if(!origin||(flags(origin)&0x10))return false;
 void *detail=class_of(origin);if(!detail||is_enum(detail))return false;
 auto fields=reinterpret_cast<void*(*)(void*,void**)>(extra.class_get_fields);
 void *iter=nullptr,*found=nullptr,*found_enum=nullptr;int32_t raid=-1;
 auto literal_value=[&](void *k,const char *name)->int32_t{
  void *literal=field(k,name);if(!literal||(flags(literal)&0x8050)!=0x8050)return -1;
  int32_t value=-1;reinterpret_cast<void(*)(void*,void*)>(extra.field_static_get_value)(literal,&value);return value>0?value:-1;
 };
 while(void *f=fields(detail,&iter)){
  if(flags(f)&0x10)continue;
  void *k=class_of(f);if(!k||!is_enum(k))continue;
  if(!field(k,"RaidDetail"))continue;
  const int32_t value=literal_value(k,"RaidDetail");
  if(value<=0||found)return false;  // two candidates: refuse to guess
  found=f;found_enum=k;raid=value;
 }
 if(!found)return false;
 pgr_transfer_facts_set_raid(origin,found,raid);
 // Keep research Pokemon: the same oneof's QuestDetail case (research encounters). A miss leaves it unknown.
 const int32_t research=literal_value(found_enum,"QuestDetail");
 if(research>0&&research!=raid){pgr_transfer_facts_set_research(origin,found,research);g_research_fact=true;}
 return true;
}
// Keep costume for costume forms: the display's Form field (form_costume.cpp answers per form).
bool install_form_costume_fact(void *display){
 if(!display||!exports.class_get_field_from_name||!exports.field_get_flags)return false;
 void *form=reinterpret_cast<void*(*)(void*,const char*)>(exports.class_get_field_from_name)(display,"Form");
 if(!form||(reinterpret_cast<int(*)(void*)>(exports.field_get_flags)(form)&0x10))return false;
 pgr_transfer_facts_set_form_costume(form);return true;
}
int install_leaves(){
 PgrSharedCatchConfig policy{1,sizeof(policy),4,8000,2500,64,0,0};int rc=sh->install(&policy);if(rc)return rc;
 PgrSummaryCompletionConfig summary{};
 pointers(summary,std::array<void*,19>{cfg.object_get_class,cfg.field_get_value,cfg.runtime_invoke,cfg.object_unbox,c(1),c(2),c(3),c(6),f(3),f(4),f(5),f(0),f(1),f(2),m(5),m(1),extra.gchandle_new,extra.gchandle_get_target,extra.gchandle_free});summary.success_literal=md.success;summary.state_open=2;
 if((rc=sc->install(&summary)))return rc;capabilities=PGR_SHH_SUMMARY;
 if(md.optional[OPT_DETAILS]==PGR_SHARED_OPT_AVAILABLE){
  PgrDetailsCompletionConfig detail{};
  pointers(detail,std::array<void*,32>{cfg.object_get_class,cfg.field_get_value,cfg.runtime_invoke,cfg.object_unbox,extra.gchandle_new,extra.gchandle_get_target,extra.gchandle_free,k(OC_DGUI),k(OC_VIEW),c(3),k(OC_DATA),k(OC_PK),k(OC_ACTION),c(6),k(OC_INT),h(H_DET_LIST_CLASS),m(5),h(H_DET_CLICK),h(H_DET_COUNT),h(H_DET_ITEM),f(1),f(5),f(0),h(H_DET_VIEW_RESP),h(H_DET_ID),h(H_DET_DELEGATE_TARGET),h(H_DET_DATA),h(H_DET_CALLBACK),h(H_DET_ON_DISMISSED),h(H_DET_POST),h(H_DET_INDEX),h(H_DET_LIST)});
  detail.success_literal=md.success;detail.state_open=2;
  if((rc=dc->install(&detail)))return rc;if((rc=dr->install(&detail)))return rc;capabilities.fetch_or(PGR_SHH_DETAILS|PGR_SHH_RECOVERY);
  if(md.optional[OPT_CATCH_CANVAS]==PGR_SHARED_OPT_AVAILABLE){
   PgrCatchCanvasConfig canvas{};pointers(canvas,std::array<void*,14>{cfg.object_get_class,cfg.field_get_value,cfg.runtime_invoke,cfg.object_unbox,extra.gchandle_new,extra.gchandle_get_target,extra.gchandle_free,c(1),k(OC_DGUI),c(6),f(1),m(5),h(H_CC_METHOD),h(H_CC_CODE)});canvas.state_open=2;
   if((rc=cv->install(&canvas)))return rc;capabilities.fetch_or(PGR_SHH_CANVAS);
  }
  if(md.optional[OPT_CATCH_DISCOVERY]==PGR_SHARED_OPT_AVAILABLE&&md.optional[OPT_CATCH_SCENE]==PGR_SHARED_OPT_AVAILABLE){
   PgrCatchDiscoveryConfig discovery{};pointers(discovery,std::array<void*,12>{cfg.object_get_class,cfg.runtime_invoke,extra.gchandle_new,extra.gchandle_get_target,extra.gchandle_free,exports.class_get_type,extra.type_get_object,extra.array_length,h(H_CD_CLASS),k(OC_DGUI),h(H_CD_TOP),h(H_CS_FIND)});
   if((rc=cd->install(&discovery)))return rc;capabilities.fetch_or(PGR_SHH_DISCOVERY);
  }
  if(md.optional[OPT_TRANSFER]==PGR_SHARED_OPT_AVAILABLE&&cfg.string_length){
   PgrTransferFactsConfig facts{};pointers(facts,std::array<void*,34>{extra.gchandle_new,extra.gchandle_get_target,extra.gchandle_free,cfg.object_get_class,cfg.runtime_invoke,cfg.object_unbox,cfg.field_get_value,cfg.string_length,k(OC_PK),k(OC_DISPLAY),c(6),k(OC_INT),h(H_TR_EVENT_CLASS),k(OC_CHAR_SIZE),k(OC_STRING),h(H_TR_SIZE_M),h(H_TR_RARE_M),h(H_TR_SHINY_M),h(H_TR_EVENT_COUNT_M),h(H_DET_ID),h(H_TR_SPECIES),h(H_TR_DISPLAY),h(H_TR_EVENTS),h(H_TR_LIMITED),h(H_TR_ATTACK),h(H_TR_DEFENSE),h(H_TR_STAMINA),h(H_TR_FAVORITE),h(H_TR_EGG),h(H_TR_COSTUME),h(H_TR_ORIG_COSTUME),h(H_TR_BACKGROUND),h(H_TR_ART),h(H_TR_ART_ASSET)});
   facts.xxs=md.opt_ints[I_TR_SIZE_XXS];facts.xxl=md.opt_ints[I_TR_SIZE_XXL];facts.costume_none=md.opt_ints[I_TR_COSTUME_NONE];facts.art_none=md.opt_ints[I_TR_ART_NONE];facts.asset_none=md.opt_ints[I_TR_ASSET_NONE];std::copy_n(md.opt_ints+I_TR_SIZE_XXS,5,facts.sizes);
   if((rc=tf->install(&facts)))return rc;
   {
    // Which optional transfer facts are known; a protection whose fact is missing keeps every catch.
    const bool shadow=install_shadow_fact(k(OC_DISPLAY)),max=install_max_fact(k(OC_DISPLAY)),raid=install_raid_fact(k(OC_PK));
    const bool form_costume=install_form_costume_fact(k(OC_DISPLAY));
    char json[176];const int n=std::snprintf(json,sizeof(json),"{\"kind\":\"transfer-facts\",\"shadow\":%s,\"max\":%s,\"raid\":%s,\"research\":%s,\"formCostume\":%s}",shadow?"true":"false",max?"true":"false",raid?"true":"false",g_research_fact?"true":"false",form_costume?"true":"false");
    PgrRuntimeTransportString strings[]={{"quick-close",11},{json,uint32_t(n>0?n:0)}};
    if(n>0&&size_t(n)<sizeof(json))transport->emit(19,nullptr,0,strings,2);
   }
   PgrTransferExecConfig transfer{};pointers(transfer,std::array<void*,16>{extra.gchandle_new,extra.gchandle_get_target,extra.gchandle_free,cfg.object_get_class,cfg.runtime_invoke,cfg.field_get_value,h(H_TR_GET_M),h(H_TR_RELEASE_M),k(OC_BAG),k(OC_PK),h(H_TR_CB_CLASS),k(OC_RELEASE),h(H_DET_ID),h(H_TR_CB_POKEMON),h(H_TR_CB_BAG),h(H_TR_RESULT_STATUS)});transfer.success_literal=md.opt_ints[I_TR_RESULT_SUCCESS];
   if((rc=tx->install(&transfer)))return rc;
   PgrTransferObserversConfig observers{1,sizeof(observers),h(H_TR_RESULT_CODE),h(H_TR_ERROR_CODE),cfg.metadata.thread_current,extra.gchandle_new,extra.gchandle_get_target,extra.gchandle_free};
   if((rc=table<PgrTransferObserversApi>(pgrazor_transfer_observers_api(1))->install(&observers)))return rc;capabilities.fetch_or(PGR_SHH_TRANSFER);
  }
  if(md.optional[OPT_DIRECT_PRESENTATION]==PGR_SHARED_OPT_AVAILABLE){
   PgrCatchCompletionConfig completion{};pointers(completion,std::array<void*,14>{cfg.object_get_class,cfg.field_get_value,cfg.runtime_invoke,k(OC_VIEW),c(3),k(OC_PK),k(OC_ACTION),h(H_DP_ACTIVE),h(H_DET_DELEGATE_TARGET),h(H_DET_VIEW_RESP),f(5),f(0),h(H_DET_ID),h(H_DP_CALLBACK)});completion.success_literal=md.success;
   if((rc=cc->install(&completion)))return rc;
   PgrCatchConfig capture{1,sizeof(capture),h(H_DP_SHOW_CODE),reinterpret_cast<New>(extra.gchandle_new),reinterpret_cast<Free>(extra.gchandle_free),reinterpret_cast<Get>(extra.gchandle_get_target),reinterpret_cast<void *(*)(void*)>(cfg.object_get_class),k(OC_VIEW),k(OC_ACTION),k(OC_PK)};
   if((rc=bridge->install(&capture)))return rc;capabilities.fetch_or(PGR_SHH_DIRECT);
  }
 }
 return 0;
}
void hide_opening(Record &r){if(!(capabilities&PGR_SHH_CANVAS)||!r.gui||!current(r.epoch)||(gate().flags&PGR_SHH_DISMISS)==0)return;auto req=details_request(r);if(dc->validate(&req)!=1)return;uint64_t token=0;const int rc=cv->hide_opening(r.gui,r.epoch,tid(),&token);if(rc==1)r.canvas=token;}
Record *recover(void *gui){if(!(capabilities&PGR_SHH_RECOVERY)||!pending.response||!pending.returned||!current(pending.epoch)||now()>=pending.expires||invoking||!exact(gui,k(OC_DGUI)))return nullptr;
 if(auto r=by_gui(gui))return r;void *gui_root=hold(gui);if(!gui_root)return nullptr;
 PgrDetailsRecoveryRequest q{1,sizeof(q)};std::memcpy(q.expected_key,&pending.id,8);q.epoch=pending.epoch;q.tid=tid();const auto remaining_now=now();q.remaining_ms=remaining_now<pending.expires?std::min(gate().remaining,pending.expires-remaining_now):0;q.gui=gui_root;q.response=pending.response;
 PgrDetailsRecoveryOutput out{};const int rc=dr->recover(&q,&out);free_root(gui_root);if(rc!=1){dr->release(&out);return nullptr;}
 Record *r=current(q.epoch)?create(nullptr,true):nullptr;if(!r){dr->release(&out);return nullptr;}
 r->id=pending.id;r->gui=out.gui;r->state=out.state;r->response=out.response;r->data=out.data;r->pokemon=out.pokemon;r->dismissed=out.dismissed;root_count.fetch_add(6);out.gui=out.state=out.response=out.data=out.pokemon=out.dismissed=nullptr;dr->release(&out);
 sh->mark(r->slot,PGR_SH_STAGE_INIT,0,tid());sh->mark(r->slot,PGR_SH_STAGE_PRESENT,0,tid());if(field<int32_t>(target(r->gui),f(1))==2)sh->mark(r->slot,PGR_SH_STAGE_OPEN_COMPLETE,0,tid());release_pending();hide_opening(*r);return r;
}
using Present=void(*)(void*,void*,void*,bool,const void*);
void hook_present(void *self,void *pokemon,void *awards,bool flag,const void *info){auto fn=reinterpret_cast<Present>(original(5));HookFrame frame(self,pokemon);void *awards_root=frame.observe?hold(awards,1):nullptr;uint64_t slot=0;
 if(frame.active()&&exact(target(frame.a),k(OC_VIEW))&&exact(target(frame.b),k(OC_PK))){
  for(auto &r:records)if(r.slot&&r.details)cancel(r);
  void *response=field<void*>(target(frame.a),h(H_DET_VIEW_RESP));const uint64_t id=exact(response,c(3))?field<uint64_t>(response,f(0)):0;
  if(exact(response,c(3))&&field<int32_t>(response,f(5))==md.success&&id&&field<uint64_t>(target(frame.b),h(H_DET_ID))==id){
   void *response_root=hold(response);if(response_root){auto r=create(nullptr,true);if(r){r->id=id;r->response=response_root;response_root=nullptr;if(!assign(r->state,target(frame.a))||!assign(r->pokemon,target(frame.b)))fault(-12);slot=r->slot;if(target(pending.response)==target(r->response)&&!bridge_armed)release_pending();}free_root(response_root);}
  }
 }
 try{fn(frame.a?target(frame.a):self,frame.b?target(frame.b):pokemon,awards_root?target(awards_root):awards,flag,info);}catch(...){free_root(awards_root);if(frame.observe)fault(-11);throw;}free_root(awards_root);
 if(frame.active())if(auto r=by_slot(slot))sh->mark(r->slot,PGR_SH_STAGE_PRESENT,0,tid());
}
void hook_details_init(void *self,void *data,const void *info){auto fn=reinterpret_cast<Two>(original(6));HookFrame frame(self,data);uint64_t slot=0;
 if(frame.active()&&exact(target(frame.a),k(OC_DGUI))&&exact(target(frame.b),k(OC_DATA))){if(auto old=by_gui(target(frame.a)))cancel(*old);auto callback=field<void*>(target(frame.b),h(H_DET_ON_DISMISSED));auto view=exact(callback,k(OC_ACTION))?field<void*>(callback,h(H_DET_DELEGATE_TARGET)):nullptr;
  for(auto &r:records)if(r.slot&&r.details&&!r.cancelled&&!r.gui&&target(r.state)==view){if(!assign(r.gui,target(frame.a))||!assign(r.data,target(frame.b)))fault(-12);slot=r.slot;break;}}
 try{fn(frame.a?target(frame.a):self,frame.b?target(frame.b):data,info);}catch(...){if(frame.observe)fault(-11);throw;}
 if(frame.active())if(auto r=by_slot(slot)){auto callback=field<void*>(target(r->data),h(H_DET_ON_DISMISSED));if(!callback||field<void*>(target(r->gui),h(H_DET_CALLBACK))!=callback||field<void*>(target(r->gui),h(H_DET_DATA))!=target(r->data)){cancel(*r);return;}
 if(!assign(r->dismissed,callback)){fault(-12);return;}sh->mark(r->slot,PGR_SH_STAGE_INIT,0,tid());hide_opening(*r);}
}
void hook_details_open(void *self,const void *info){auto fn=reinterpret_cast<One>(original(7));HookFrame frame(self);uint64_t slot=0;if(frame.active()){auto r=by_gui(target(frame.a));if(!r)r=recover(target(frame.a));if(r&&r->details){slot=r->slot;hide_opening(*r);}}
 try{fn(frame.a?target(frame.a):self,info);}catch(...){if(frame.observe)fault(-11);throw;}if(frame.active())if(auto r=by_slot(slot)){hide_opening(*r);sh->mark(r->slot,PGR_SH_STAGE_OPEN_COMPLETE,0,tid());}}
void hook_details_exit(void *self,const void *info){auto fn=reinterpret_cast<One>(original(8));if(ready&&owned())for(auto &r:records)if(r.slot&&r.details&&target(r.state)==self)cancel(r);fn(self,info);}
void hook_details_click(void *self,const void *info){auto fn=reinterpret_cast<One>(original(9));if(ready&&owned()&&!invoking)if(auto r=by_gui(self))cancel(*r);fn(self,info);}
int install_hooks(){
 const void *addresses[]={md.method_code[2],md.method_code[3],md.method_code[4],md.method_code[1],md.method_code[0],h(H_DET_PRESENT_CODE),h(H_DET_INIT_CODE),h(H_DET_OPEN_CODE),h(H_DET_EXIT_CODE),h(H_DET_CLICK_CODE)};
 void *replacements[]={reinterpret_cast<void*>(hook_initialize),reinterpret_cast<void*>(hook_scores),reinterpret_cast<void*>(hook_open),reinterpret_cast<void*>(hook_dismiss),reinterpret_cast<void*>(hook_exit),reinterpret_cast<void*>(hook_present),reinterpret_cast<void*>(hook_details_init),reinterpret_cast<void*>(hook_details_open),reinterpret_cast<void*>(hook_details_exit),reinterpret_cast<void*>(hook_details_click)};
 const unsigned count=(capabilities&PGR_SHH_DETAILS)?10:5;
 for(unsigned i=0;i<count;++i){void *trampoline=nullptr;const int rc=pgrazor_hook(const_cast<void*>(addresses[i]),replacements[i],&trampoline);if(trampoline)originals[i]=trampoline;if(rc||!trampoline)return -20;}
 return 0;
}
struct Root {void *value=nullptr;explicit Root(void *object):value(hold(object)){}~Root(){free_root(value);}void *get()const{return target(value);}};
void *invoke(const void *method,void *receiver,void **args,bool *ok){void *exception=nullptr;void *result=reinterpret_cast<void *(*)(const void*,void*,void**,void**)>(cfg.runtime_invoke)(method,receiver,args,&exception);*ok=exception==nullptr;return result;}
// Report only the exact catch associated with this transfer, never the GUI slot.
void catch_outcome(uint64_t id,const char *state){
 if(!id||!(cfg.transport_flags&1))return;
 char detail[80];
 int n=std::snprintf(detail,sizeof(detail),"{\"id\":\"%llu\",\"state\":\"%s\"}",(unsigned long long)id,state);
 PgrRuntimeTransportString fields[]={{"aod-transfer",12},{detail,uint32_t(n)}};
 transport->emit(19,nullptr,0,fields,2);
}
void transfer_outcome(uint64_t id,const PgrTransferExecEvent &e){
 catch_outcome(id,e.kind==PGR_TX_EVENT_REQUEST?"pending":
     e.kind==PGR_TX_EVENT_COMPLETE&&(e.aux&1)?"transferred":"unconfirmed");
}
void transfer_drain(){if(!(capabilities&PGR_SHH_TRANSFER))return;PgrTransferExecEvent e{};while(tx->next_event(&e)==1){
 auto external=std::find(external_tokens.begin(),external_tokens.end(),e.token);
 if(e.token&&external!=external_tokens.end()){
  transfer_outcome(external_caught_ids[external-external_tokens.begin()],e);
  if(e.kind!=PGR_TX_EVENT_REQUEST)*external=0;
  if(pgr_evolve_transfer_event(&e)||pgr_hatch_transfer_event(&e))continue;
  if(external_count==external_events.size()){fault(-30);return;}
  external_events[(external_head+external_count++)%external_events.size()]=e;
  continue;
 }
 Record *matched=nullptr;for(auto &r:records)if(r.slot&&r.transfer_token==e.token){matched=&r;break;}
 if(matched)transfer_outcome(matched->id,e);
 if(matched&&e.kind!=PGR_TX_EVENT_REQUEST){matched->transfer_complete=e.kind==PGR_TX_EVENT_COMPLETE&&(e.aux&1);matched->transfer_failed=!matched->transfer_complete;uint64_t slot=0;sh->transfer_resolve(matched->key,tid(),&slot);}
 emit(e.kind==PGR_TX_EVENT_REQUEST?5:6,matched?matched->slot:0,e.kind,uint32_t(e.aux));}}
int transfer_ready(){return ready&&!stopping&&!failed&&(capabilities&PGR_SHH_TRANSFER)?1:0;}
int external_submit(const PgrTransferExecRequest *input,uint64_t *token){
 if(token)*token=0;
 if(!input||!token||input->version!=1||input->size!=sizeof(*input))return -1;
 if(!transfer_ready()||!owned()||busy||external_submitting)return -2;
 auto g=gate();if(!current(g.epoch)||!(g.flags&PGR_SHH_TRANSFER_ENABLED))return 0;
 auto slot=std::find(external_tokens.begin(),external_tokens.end(),uint64_t(0));
 const size_t active=std::count_if(external_tokens.begin(),external_tokens.end(),[](uint64_t v){return v!=0;});
 if(slot==external_tokens.end()||external_count+2*(active+1)>external_events.size())return -3;
 PgrTransferExecRequest request=*input;request.epoch=g.epoch;request.tid=tid();
 request.input.protect=g.protect;request.input.keep_all=0; // Background catches use main settings.
 request.input.keep_count=g.count;request.input.keep_ids=g.ids.data();request.input.keep_iv=g.keep_iv;
 if(transfer_policy->decide(&request.input)!=0)return 0;
 external_submitting=true;
 struct Clear {~Clear(){external_submitting=false;}} clear;
 external_caught_ids[slot-external_tokens.begin()]=request.captured_id;
 int rc=0;try{rc=tx->submit(&request,token);}catch(...){if(*token)*slot=*token;transfer_drain();throw;}
 if(*token)*slot=*token;
 transfer_drain();return rc;
}
int external_next_event(PgrTransferExecEvent *out){
 if(!out)return -1;if(!owned())return -2;
 if(!external_count){*out={};return 0;}
 *out=external_events[external_head];external_head=(external_head+1)%external_events.size();--external_count;return 1;
}
bool transfer(Record &r,bool direct=false){auto g=gate();if(!(capabilities&PGR_SHH_TRANSFER)||!(g.flags&PGR_SHH_TRANSFER_ENABLED))return false;
 if(r.transfer_token)return !r.transfer_complete&&!r.transfer_failed&&!(g.flags&PGR_SHH_DISMISS);
 if(r.transfer_checked)return false;r.transfer_checked=true;
 if(!current(r.epoch)||!r.pokemon||!r.state||!r.id)return false;
 Root bag(field<void*>(target(r.state),h(H_TR_BAG)));if(!exact(bag.get(),k(OC_BAG)))return false;
 void *args[]={&r.id};bool ok=false;void *found=invoke(h(H_TR_GET_M),bag.get(),args,&ok);if(!ok||!found)return false;
 Root pokemon(found);if(!exact(pokemon.get(),k(OC_PK))||field<uint64_t>(pokemon.get(),h(H_DET_ID))!=r.id)return false;
 if(pgr_catch_record_pokemon)pgr_catch_record_pokemon(r.id,pokemon.get());
 const int32_t species=field<int32_t>(pokemon.get(),h(H_TR_SPECIES));
 if(g.flags&PGR_SHH_KEEP_ALL||std::find(g.ids.begin(),g.ids.begin()+g.count,species)!=g.ids.begin()+g.count){catch_outcome(r.id,"kept");emit(7,r.slot,(g.flags&PGR_SHH_KEEP_ALL)?1:4);return false;}
 Root gm(field<void*>(target(r.state),h(H_TR_GM)));if(!gm.value)return false;
 PgrTransferFactsRequest req{1,sizeof(req),tid(),g.remaining,r.id,pokemon.get(),gm.get(),g.protect,0};PgrTransferFactsOut facts{};
 if(tf->inspect(&req,&facts)!=1||facts.species!=species)return false;
 g=gate();if(!current(r.epoch)||!(g.flags&PGR_SHH_TRANSFER_ENABLED))return false;
 if(direct){PgrCatchCompletionRequest q{1,sizeof(q),r.id,r.epoch,tid(),target(r.state),target(r.response),target(r.pokemon),target(r.dismissed)};if(cc->validate(&q)!=1)return false;}
 else {auto q=details_request(r);if(dc->validate(&q)!=1)return false;}
 if(!current(r.epoch))return false;
 PgrTransferExecRequest request{1,sizeof(request),r.id,r.epoch,tid(),bag.get(),pokemon.get(),{}};
 request.input={1,sizeof(PgrTransferInput),facts.attack,facts.defense,facts.stamina,facts.species,g.protect,facts.known,facts.flags,uint32_t((g.flags&PGR_SHH_KEEP_ALL)!=0),g.count,g.keep_iv,g.ids.data()};
 const int policy=transfer_policy->decide(&request.input);if(policy){catch_outcome(r.id,"kept");emit(7,r.slot,policy);return false;}
 // The keep-level, then PvP keep, run only when every other rule would transfer.
 if(pgr_level_keep){char level[48];if(pgr_level_keep(pokemon.get(),g.keep_iv,facts.species,tid(),level,sizeof(level))>0){
  catch_outcome(r.id,"kept");emit(7,r.slot,24);char message[128];std::snprintf(message,sizeof(message),"Kept: %s",level);publish(56,message);return false;}}
 if(pgr_pvp_keep){char pvp[96];if(pgr_pvp_keep(pokemon.get(),facts.attack,facts.defense,facts.stamina,facts.species,tid(),pvp,sizeof(pvp))>0){
  catch_outcome(r.id,"kept");emit(7,r.slot,18);char message[128];std::snprintf(message,sizeof(message),"Kept: %s",pvp);publish(56,message);return false;}}
 const int evolve=pgr_evolve_transfer_offer(&request,true);
 if(evolve!=0){r.evolve_queued=evolve==1;return false;}
 if(r.slot)sh->transfer_bind(r.slot,r.key,tid());
 // No tick/event drain can reenter this owner while submit calls managed code.
 // The compiled observer can synchronously enqueue COMPLETE; correlate before draining.
 const int result=tx->submit(&request,&r.transfer_token);
 if(result!=1&&!r.transfer_token){if(r.slot){uint64_t slot=0;sh->transfer_resolve(r.key,tid(),&slot);}r.transfer_failed=true;catch_outcome(r.id,"unconfirmed");emit(7,r.slot,17);}
 transfer_drain();return result==1&&!r.transfer_complete&&!r.transfer_failed&&!(g.flags&PGR_SHH_DISMISS);
}
// Present was observed and the armed bridge awaits its ShowPokemonInfo; recovery would
// only adopt the uninitialized details screen that presentation is about to replace.
bool presented_for_bridge(){if(!bridge_armed)return false;for(const auto &x:records)if(x.slot&&x.details&&!x.cancelled&&x.id==pending.id)return true;return false;}
void discover(){if(!(capabilities&PGR_SHH_DISCOVERY)||!pending.response||!pending.returned||invoking||!current(pending.epoch)||presented_for_bridge())return;
 PgrCatchDiscoveryRequest q{1,sizeof(q),tid(),gate().remaining,pending.layer};PgrCatchDiscoveryOutput out{};
 if(pending.layer){if(cd->top(&q,&out)==1&&out.count)recover(target(out.handles[0]));cd->release(&out);}
 const auto n=now();if(!pending.response||n-last_scene<250)return;last_scene=n;
 q.layer=nullptr;if(cd->scene(&q,&out)==1){for(uint32_t i=0;i<out.count&&pending.response;++i)recover(target(out.handles[i]));}cd->release(&out);
}
bool replay(PgrCatchCapture &capture,int why=0){int32_t values[]={int32_t(capture.confirm),int32_t(capture.persist),capture.open_hyper_training,int32_t(capture.hide_ar),int32_t(capture.post),int32_t(capture.suppress)};
 void *args[]={target(capture.pokemon),&values[0],&values[1],&values[2],target(capture.callback),nullptr,nullptr,&values[3],&values[4],&values[5]};bool ok=false;invoke(h(H_DP_SHOW),target(capture.service),args,&ok);emit(10,0,ok?0:-11,0,0,0,why);return ok;}
void complete_direct(PgrCatchCapture &capture,bool advanced){if(!capture.service)return;root_count.fetch_add((capture.service?1:0)+(capture.pokemon?1:0)+(capture.callback?1:0));
 Record r{};r.epoch=gate().epoch;r.pokemon=capture.pokemon;capture.pokemon=nullptr;r.dismissed=capture.callback;capture.callback=nullptr;
 int why=0;auto fallback=[&](){capture.pokemon=r.pokemon;capture.callback=r.dismissed;replay(capture,why);capture.pokemon=capture.callback=nullptr;};
 if(!pending.response){why=64;fallback();release(r);free_root(capture.service);return;}
 r.id=pending.id;r.state=hold(field<void*>(target(r.dismissed),h(H_DET_DELEGATE_TARGET)));r.response=hold(target(pending.response));
 auto request=[&](){return PgrCatchCompletionRequest{1,sizeof(PgrCatchCompletionRequest),r.id,r.epoch,tid(),target(r.state),target(r.response),target(r.pokemon),target(r.dismissed)};};
 auto q=request();const auto g=gate();
 // Fallback reason bits: 1 not advanced, 2 dismiss off, 4 stale epoch, 8 validation, 16 inactive view.
 if(!advanced)why|=1;if(!(g.flags&PGR_SHH_DISMISS))why|=2;if(!current(r.epoch))why|=4;
 if(!why&&cc->validate(&q)!=1)why|=8|(field<uint8_t>(target(r.state),h(H_DP_ACTIVE))!=1?16:0);
 if(why){fallback();release(r);free_root(capture.service);return;}
 transfer(r,true);q=request();uint64_t token=0;cc->acquire(r.epoch,tid(),&token);const int rc=token?cc->complete(&q,token):0;
 // The presented details record never initializes once its presentation was consumed.
 if(rc==1){for(auto &x:records)if(x.slot&&x.details&&!x.gui&&x.id==r.id)cancel(x);release_pending();emit(11);}else {q=request();if(cc->validate(&q)==1)fallback();}
 release(r);free_root(capture.service);
}
// 0.435.1 calls ShowPokemonInfo a few frames after the summary Dismiss returns, not
// inside it. Unless the bridge is still armed then, the details screen becomes visible
// with its loading background (the post-catch gray) ~500 ms before Initialize lets the
// canvas hide it. Keep the bridge armed tick to tick while the returned summary's
// response is pending; a capture completes on the next tick, and closing early with a
// capture replays the original presentation.
void poll_bridge(bool keep){if(!bridge_armed)return;bridge_armed=false;PgrCatchCapture capture{};const bool captured=bridge->end(&capture)==1;
 if(captured){complete_direct(capture,keep);return;}
 // An initialized details screen means the presentation went the ordinary way.
 for(const auto &x:records)if(x.slot&&x.details&&x.gui&&pending.response&&x.id==pending.id){release_pending();return;}
 if(keep&&pending.response&&pending.returned&&current(pending.epoch)&&now()<pending.expires&&(gate().flags&PGR_SHH_DISMISS))bridge_armed=bridge->begin(target(pending.response),int32_t(tid()))==0;}
void hide_after(Record &r,uint32_t flags,int after,int result){if((capabilities&PGR_SHH_CANVAS)&&result==1&&(flags&4)&&after!=2&&(gate().flags&PGR_SHH_DISMISS)&&current(r.epoch))cv->hide_dismissed(r.gui,r.epoch,tid(),after);}
// The hidden summary's open transition (~500 ms) shows only the camera clear colour:
// the encounter scene is already off. Dismiss accepts a still-opening GUI, so a
// confirmed summary is ready once Initialize and SetScores have been observed.
// Mark once: every progress mark restarts the strictly-later arming tick.
void mark_opening(){for(auto &r:records){if(!r.slot||r.opening||r.details||r.cancelled||r.invoked||!r.id||!r.state||!r.response||!current(r.epoch))continue;
 void *gui=target(r.gui);if(exact(gui,c(1))&&field<int32_t>(gui,f(1))==PGR_SC_STATE_OPENING){r.opening=true;sh->mark(r.slot,PGR_SH_STAGE_OPEN_COMPLETE,0,tid());}}}
// A Dismiss that left the summary open or opening did not advance it.
bool summary_advanced(uint32_t flags,int after){return (flags&PGR_SC_FLAG_GONE)||((flags&PGR_SC_FLAG_AFTER_KNOWN)&&after!=2&&after!=PGR_SC_STATE_OPENING);}
void complete_summary(Record &r){if(capabilities&PGR_SHH_CANVAS){PgrCatchCanvasSample sample{};cv->sample(&sample);emit(15,r.slot,int(r.canvas!=0),0,int(sample.owned),int(sample.masked_count));}auto q=summary_request(r);if(sc->validate(&q)!=1){cancel(r);return;}if(!current(r.epoch))return;
 poll_bridge(false); // close an earlier catch's window before arming this one
 if(capabilities&PGR_SHH_DETAILS){release_pending();pending.response=hold(target(r.proto));if(!pending.response){fault(-12);return;}pending.id=r.id;pending.epoch=r.epoch;pending.expires=now()+8000;
  if(capabilities&PGR_SHH_DISCOVERY){void *layer=field<void*>(target(r.gui),h(H_CD_LAYER));if(exact(layer,h(H_CD_CLASS)))pending.layer=hold(layer);}}
 bool opened=false;PgrCatchCapture capture{};if((capabilities&PGR_SHH_DIRECT)&&(gate().flags&PGR_SHH_DISMISS)&&pending.response)opened=bridge->begin(target(pending.response),int32_t(tid()))==0;
 // Some Dismisses present synchronously: present must keep pending for this bracket too.
 bridge_armed=opened;
 r.invoked=true;invoking=true;invoking_gui=target(r.gui);uint64_t token=0;sc->acquire(r.epoch,tid(),&token);PgrSummaryCompletionOutput out{};int rc=0;
 try{if(token)rc=sc->complete(&q,token,&out);}catch(...){if(opened)bridge->end(&capture);bridge_armed=false;invoking=false;invoking_gui=nullptr;complete_direct(capture,false);fault(-11);throw;}
 if(opened)bridge->end(&capture);bridge_armed=false;invoking=false;invoking_gui=nullptr;
 const bool advanced=summary_advanced(out.flags,out.after);const bool captured=capture.service!=nullptr;
 complete_direct(capture,rc==1&&advanced);
 if(pending.response){if(rc==1&&advanced){pending.returned=true;discover();}else release_pending();}
 if(opened&&!captured&&pending.response&&pending.returned)bridge_armed=bridge->begin(target(pending.response),int32_t(tid()))==0;
 hide_after(r,advanced?out.flags:0,out.after,rc);emit(3,r.slot,rc,out.flags,out.before,out.after);sh->finish(r.slot,advanced?1:0,tid());release(r);
}
void complete_details(Record &r){auto q=details_request(r);if(dc->validate(&q)!=1){cancel(r);return;}if(field<int32_t>(target(r.gui),f(1))!=2){cancel(r);return;}
 if(!current(r.epoch)||opener_depth)return;if(transfer(r))return;
 if(!(gate().flags&PGR_SHH_DISMISS)&&!r.transfer_complete&&!r.evolve_queued){cancel(r);return;}
 if(!current(r.epoch))return;r.invoked=true;invoking=true;invoking_gui=target(r.gui);uint64_t token=0;dc->acquire(r.epoch,tid(),&token);PgrDetailsCompletionOutput out{};int rc=0;
 try{if(token)rc=dc->complete(&q,token,&out);}catch(...){invoking=false;invoking_gui=nullptr;fault(-11);throw;}invoking=false;invoking_gui=nullptr;
 const bool advanced=(out.flags&2)||((out.flags&4)&&out.after!=2);hide_after(r,out.flags,out.after,rc);emit(4,r.slot,rc,out.flags,out.before,out.after);sh->finish(r.slot,advanced?1:0,tid());release(r);
}
// After a Max Battle, raid or Rocket catch, Quick Catch closes the summary with its own OK button, so the
// game's exit for that battle runs and restores the map. Unity's Button.onClick is invoked once the button
// is active and interactable; after 15 s it is left to the player.
struct OkCalls {bool tried=false,ok=false;void *(*field)(void*,const char*)=nullptr;void (*read)(void*,void*,void*)=nullptr;
 void *(*method)(void*,const char*,int)=nullptr;void *get_component=nullptr,*in_children=nullptr,*all_in_children=nullptr,*button_type=nullptr,*pgo_type=nullptr,*behaviour_type=nullptr;
 const char *(*class_name)(void*)=nullptr;size_t (*array_length)(void*)=nullptr;} ok_calls;
bool ok_calls_ready(){
 if(ok_calls.tried)return ok_calls.ok;ok_calls.tried=true;
 PgrBootBinding b{};if(table<PgrBootApi>(pgrazor_runtime_bootstrap_api(1))->snapshot(&b)||!b.handle)return false;
 const auto meta=table<PgrMetaApi>(pgrazor_runtime_metadata_api(1));
 auto find=[&](const char *ns,const char *name)->void*{PgrMetaClassQuery q{1,sizeof(q)};q.name_space=ns;q.name=name;PgrMetaClassResult r{};return meta->resolve_class(&q,&r)?nullptr:const_cast<void*>(r.klass);};
 // The summary's OK is the game's own PgoButton (Pixel, 2026-11-20); Unity's Button is kept as a fallback.
 void *button=find("UnityEngine.UI","Button"),*pgo=find("Niantic.Holoholo.UI","PgoButton"),*component=find("UnityEngine","Component");
 auto methods=reinterpret_cast<void*(*)(void*,void**)>(dlsym(b.handle,"il2cpp_class_get_methods"));
 auto name_of=reinterpret_cast<const char*(*)(void*)>(dlsym(b.handle,"il2cpp_method_get_name"));
 auto type_object=reinterpret_cast<void*(*)(void*)>(dlsym(b.handle,"il2cpp_type_get_object"));
 auto count=reinterpret_cast<uint32_t(*)(void*)>(b.meta.method_get_param_count);
 auto param=reinterpret_cast<void*(*)(void*,uint32_t)>(b.meta.method_get_param);
 auto type_name=reinterpret_cast<char*(*)(void*)>(b.meta.type_get_name);auto release=reinterpret_cast<void(*)(void*)>(b.meta.mem_free);
 if(!button||!component||!methods||!name_of||!type_object||!count||!param||!type_name||!release||!b.meta.class_get_type)return false;
 // Component.GetComponent(System.Type); the string overload has the same name and argument count.
 // GetComponent / GetComponentInChildren / GetComponentsInChildren taking only a System.Type.
 void *iter=nullptr;
 for(int n=0;n<512;++n){void *m=methods(component,&iter);if(!m)break;const char *mn=name_of(m);
  if(!mn||count(m)!=1)continue;
  void **slot=!std::strcmp(mn,"GetComponent")?&ok_calls.get_component:!std::strcmp(mn,"GetComponentInChildren")?&ok_calls.in_children:
              !std::strcmp(mn,"GetComponentsInChildren")?&ok_calls.all_in_children:nullptr;
  if(!slot||*slot)continue;
  char *t=type_name(param(m,0));const bool by_type=t&&!std::strcmp(t,"System.Type");if(t)release(t);
  if(by_type)*slot=m;}
 void *type=type_object(reinterpret_cast<void*(*)(void*)>(b.meta.class_get_type)(button));
 ok_calls.button_type=type?hold(type):nullptr;
 if(pgo){void *pt=type_object(reinterpret_cast<void*(*)(void*)>(b.meta.class_get_type)(pgo));ok_calls.pgo_type=pt?hold(pt):nullptr;}
 if(void *behaviour=find("UnityEngine","MonoBehaviour")){void *bt=type_object(reinterpret_cast<void*(*)(void*)>(b.meta.class_get_type)(behaviour));ok_calls.behaviour_type=bt?hold(bt):nullptr;}
 ok_calls.class_name=reinterpret_cast<const char*(*)(void*)>(dlsym(b.handle,"il2cpp_class_get_name"));
 ok_calls.array_length=reinterpret_cast<size_t(*)(void*)>(dlsym(b.handle,"il2cpp_array_length"));
 ok_calls.field=reinterpret_cast<void*(*)(void*,const char*)>(b.meta.class_get_field_from_name);
 ok_calls.read=reinterpret_cast<void(*)(void*,void*,void*)>(cfg.field_get_value);
 ok_calls.method=reinterpret_cast<void*(*)(void*,const char*,int)>(b.meta.class_get_method_from_name);
 ok_calls.ok=ok_calls.get_component&&(ok_calls.button_type||ok_calls.pgo_type)&&ok_calls.field&&ok_calls.read&&ok_calls.method;
 return ok_calls.ok;
}
void *class_of(void *o){return reinterpret_cast<void*(*)(void*)>(cfg.object_get_class)(o);}
bool call_bool(void *o,const char *name,bool *value){
 void *m=ok_calls.method(class_of(o),name,0);if(!m)return false;bool ok=false;void *box=invoke(m,o,nullptr,&ok);
 if(!ok||!box)return false;void *raw=reinterpret_cast<void*(*)(void*)>(cfg.object_unbox)(box);if(!raw)return false;
 *value=*static_cast<uint8_t*>(raw)!=0;return true;
}
// Why the OK press is still waiting, logged once per change (summary-ok-waiting, reasonCode).
int ok_wait=0;
void ok_waiting(int why){if(why!=ok_wait){ok_wait=why;emit(18,0,0,0,0,0,why);}}
// Lists the components under the OK rectangle once, for when no Unity Button is found there.
void describe_ok(void *rect){
 if(!ok_calls.all_in_children||!ok_calls.behaviour_type||!ok_calls.class_name||!ok_calls.array_length||!(cfg.transport_flags&1))return;
 bool ok=false;void *args[]={target(ok_calls.behaviour_type)};if(!args[0])return;
 Root all(invoke(ok_calls.all_in_children,rect,args,&ok));if(!ok||!all.get())return;
 std::string names;const size_t n=std::min<size_t>(ok_calls.array_length(all.get()),24);
 for(size_t i=0;i<n;++i){void *item=*reinterpret_cast<void**>(static_cast<char*>(all.get())+32+i*8);if(!item)continue;
  const char *name=ok_calls.class_name(class_of(item));if(!name)continue;
  if(!names.empty())names+=',';for(const char *c=name;*c&&names.size()<600;++c)if(*c!='"'&&*c!='\\')names+=*c;}
 char json[768];const int len=std::snprintf(json,sizeof(json),"{\"kind\":\"summary-ok-components\",\"backend\":\"native\",\"components\":\"%s\"}",names.c_str());
 if(len>0&&size_t(len)<sizeof(json)){PgrRuntimeTransportString strings[]={{"quick-close",11},{json,uint32_t(len)}};transport->emit(19,nullptr,0,strings,2);}
}
void press_skipped_ok(){
 if(!skipped_summary)return;
 void *gui=target(skipped_summary);const uint64_t t=now();
 if(!gui||!t||t-skipped_at>15000){ok_waiting(gui?9:8);free_root(skipped_summary);ok_wait=0;return;}
 if(t-skipped_at<1000)return;  // let the summary open and its score rollup start
 if(!ok_calls_ready()){ok_waiting(1);free_root(skipped_summary);ok_wait=0;return;}
 void *field=ok_calls.field(class_of(gui),"okButtonRect");if(!field){ok_waiting(2);free_root(skipped_summary);ok_wait=0;return;}
 void *rect_raw=nullptr;ok_calls.read(gui,field,&rect_raw);if(!rect_raw){ok_waiting(3);return;}
 Root rect(rect_raw);if(!rect.get()){ok_waiting(3);return;}
 // A PgoButton first, then a Unity Button, on the layout rectangle or one of its children.
 bool ok=false;Root button(nullptr);
 for(void *handle:{ok_calls.pgo_type,ok_calls.button_type}){
  void *type=target(handle);if(!type||button.get())continue;void *args[]={type};
  for(void *lookup:{ok_calls.get_component,ok_calls.in_children}){
   if(!lookup||button.get())continue;Root found(invoke(lookup,rect.get(),args,&ok));if(ok&&found.get())std::swap(button.value,found.value);}
 }
 if(!button.get()){if(ok_wait!=4)describe_ok(rect.get());ok_waiting(4);return;}
 bool active=false,interactable=false;
 if(!call_bool(button.get(),"get_isActiveAndEnabled",&active)){ok_waiting(5);return;}
 if(!active){ok_waiting(6);return;}
 if(!call_bool(button.get(),"get_Interactable",&interactable)&&!call_bool(button.get(),"IsInteractable",&interactable)){ok_waiting(5);return;}
 if(!interactable){ok_waiting(7);return;}
 void *on_click=ok_calls.method(class_of(button.get()),"get_OnClick",0);
 if(!on_click)on_click=ok_calls.method(class_of(button.get()),"get_onClick",0);
 if(!on_click){ok_waiting(10);return;}
 Root event(invoke(on_click,button.get(),nullptr,&ok));if(!ok||!event.get()){ok_waiting(10);return;}
 void *fire=ok_calls.method(class_of(event.get()),"Invoke",0);if(!fire){ok_waiting(10);return;}
 free_root(skipped_summary);ok_wait=0;  // pressed once, whatever the outcome
 invoke(fire,event.get(),nullptr,&ok);emit(17,0,ok?1:0);
}
int tick(uint64_t proven,uint64_t sequence){if(!ready)return -1;if(proven!=tid()||!owned())return -2;if(busy)return 0;
 struct Busy {Busy(){busy=true;}~Busy(){busy=false;}} scope;
 ticks.fetch_add(1);poll_transport();const auto g=gate();gates(g);
 if(capabilities&PGR_SHH_TRANSFER){tx->tick(tid(),stopping?1:0);transfer_drain();}
 if(capabilities&PGR_SHH_CANVAS)cv->tick(tid());
 if(pending.response&&(!current(pending.epoch)||now()>=pending.expires))release_pending();
 if(!opener_depth)poll_bridge(!stopping);
 PgrSharedCatchDecision decision{};sh->select(0,tid(),&decision);drain();
 if(stopping){if(!opener_depth){for(auto &r:records)release(r);release_pending();free_root(skipped_summary);free_root(ok_calls.button_type);free_root(ok_calls.pgo_type);free_root(ok_calls.behaviour_type);ok_calls=OkCalls{};}return 0;}
 discover();
 if(skipped_summary&&!opener_depth){if(g.remaining)press_skipped_ok();else ok_waiting(11);}
 if(!g.remaining||opener_depth||!sequence)return 0;
 mark_opening();
 const int rc=sh->select(sequence,tid(),&decision);drain();if(rc<0){fault(rc);return rc;}if(decision.action==PGR_SH_ACT_NONE)return 0;
 auto r=by_slot(decision.slot);if(!r||r->cancelled)return 0;if(decision.action==PGR_SH_ACT_ARM){emit(12,r->slot);return 0;}
 if(decision.action!=PGR_SH_ACT_DISMISS)return -3;if(r->details)complete_details(*r);else complete_summary(*r);drain();return 0;
}
int install_leaves();
int install_hooks();
int tick(uint64_t,uint64_t);
int stop(){const bool was=stopping.exchange(true);sh->stop(owner);sc->stop(owner);dc->stop(owner);cc->stop(owner);cv->stop();tx->update(0,0,0,0);if(!was)emit(13);return 0;}
int configure(const PgrSharedHostConfig *input);
// Pull only from54. The manager owns discovery and Unity-thread scheduling; this
// path never probes, attaches a thread, or accepts an unvalidated address.
std::atomic_flag default_busy=ATOMIC_FLAG_INIT;
PgrSharedHostConfig default_config{};
PgrMetaExports default_exports{};
PgrSharedMetaExtraExports default_extra{};
bool default_built=false;
int install_summary_alpha(){
 const auto meta=table<PgrMetaApi>(pgrazor_runtime_metadata_api(1));
 auto klass=[&](const char *ns,const char *name)->const void*{PgrMetaClassQuery q{1,sizeof(q)};q.name_space=ns;q.name=name;PgrMetaClassResult r{};return meta->resolve_class(&q,&r)?nullptr:r.klass;};
 const void *group=klass("UnityEngine","CanvasGroup"),*object=klass("UnityEngine","Object");
 if(!group||!object)return -1;
 PgrMetaFieldQuery q{1,sizeof(q)};q.owner=c(0);q.name="cachedRootCanvasGroup";q.offset=PGR_GAME_SHARED_HOST_CPP_CACHEDROOTCANVASGROUP_OFFSET;q.forbidden_mask=0x50;q.kind=PGR_MD_FIELD_REF;q.type_name="UnityEngine.CanvasGroup";
 PgrMetaFieldResult root{},native{};if(meta->validate_field(&q,&root))return -2;
 q.owner=object;q.name="m_CachedPtr";q.offset=PGR_GAME_SHARED_HOST_CPP_M_CACHEDPTR_OFFSET;q.kind=PGR_MD_FIELD_VALUE;q.value_size=8;q.type_name="System.IntPtr";
 if(meta->validate_field(&q,&native))return -3;
 PgrBootBinding binding{};if(table<PgrBootApi>(pgrazor_runtime_bootstrap_api(1))->snapshot(&binding)||!binding.handle)return -4;
 auto resolve=reinterpret_cast<void*(*)(const char*)>(dlsym(binding.handle,"il2cpp_resolve_icall"));if(!resolve)return -5;
 void *address=resolve("UnityEngine.CanvasGroup::set_alpha_Injected(System.IntPtr,System.Single)");if(!address)return -6;
 PgrCatchCanvasAlphaConfig alpha{1,sizeof(alpha),address,const_cast<void*>(root.field),const_cast<void*>(native.field),const_cast<void*>(group)};
 return table<PgrCatchCanvasApi3>(pgrazor_catch_canvas_api(3))->install_alpha(&alpha);
}
int configure_default(){
 if(default_busy.test_and_set(std::memory_order_acquire))return 1;
 struct Clear{~Clear(){default_busy.clear(std::memory_order_release);}} clear;
 if(!default_built){
  PgrBootBinding b{};const auto boot=table<PgrBootApi>(pgrazor_runtime_bootstrap_api(1));
  const int rc=boot->snapshot(&b);if(rc)return rc>0?1:rc;
  if(!b.handle||!b.module_base||!b.module_size||!b.runtime.thread_current)return -7;
  if(!reinterpret_cast<void *(*)()>(b.runtime.thread_current)())return 1;
  const auto metadata=table<PgrMetaApi>(pgrazor_runtime_metadata_api(1));
  int export_error=0;
  auto symbol=[&](const char *name){char full[80];std::snprintf(full,sizeof(full),"il2cpp_%s",name);void *address=dlsym(b.handle,full);
   if(address){PgrMetaCodeQuery q{1,sizeof(q),address,4,nullptr,0,0};if(metadata->validate_code(&q)!=0){export_error=-7;return static_cast<void*>(nullptr);}}
   return address;};
  PgrSharedMetaExtraExports e{};
  e.field_static_get_value=b.runtime.field_static_get_value;e.gchandle_new=b.runtime.gchandle_new;e.gchandle_get_target=b.runtime.gchandle_get_target;e.gchandle_free=b.runtime.gchandle_free;
  e.class_get_fields=symbol("class_get_fields");e.field_get_name=symbol("field_get_name");e.type_get_object=symbol("type_get_object");e.array_length=symbol("array_length");
  e.method_get_object=symbol("method_get_object");e.runtime_class_init=symbol("runtime_class_init");e.class_get_parent=symbol("class_get_parent");e.array_new=b.runtime.array_new;
  e.gc_wbarrier_set_field=symbol("gc_wbarrier_set_field");e.method_get_from_reflection=symbol("method_get_from_reflection");
  PgrSharedHostConfig c{};c.version=1;c.size=sizeof(c);c.metadata.version=2;c.metadata.size=sizeof(c.metadata);
  c.metadata.binding.version=1;c.metadata.binding.size=sizeof(c.metadata.binding);c.metadata.binding.module_base=b.module_base;c.metadata.binding.module_size=b.module_size;
  c.metadata.thread_current=b.runtime.thread_current;c.object_get_class=b.runtime.object_get_class;c.field_get_value=b.runtime.field_get_value;c.runtime_invoke=b.runtime.runtime_invoke;c.object_unbox=b.runtime.object_unbox;c.string_length=symbol("string_length");
  if(export_error)return export_error;
  default_exports=b.meta;default_extra=e;c.metadata.binding.exports=&default_exports;c.metadata.extra=&default_extra;c.exclusive_hooks=1;c.transport_flags=1;
  default_config=c;default_built=true;
 }
 if(!reinterpret_cast<void *(*)()>(default_config.metadata.thread_current)())return 1;
 default_config.metadata.owner_tid=tid();const int rc=configure(&default_config);
 if(rc==0&&(capabilities&PGR_SHH_CANVAS)){static bool attempted=false;if(!attempted){attempted=true;emit(16,0,install_summary_alpha());}}
 return rc;
}
int configure(const PgrSharedHostConfig *input){
 if(!input)return configure_default();
 if(!input||input->version!=1||input->size!=sizeof(*input)||input->exclusive_hooks!=1||(input->transport_flags&~1u)||!input->object_get_class||!input->field_get_value||!input->runtime_invoke||!input->object_unbox||!input->metadata.binding.exports||!input->metadata.extra)return -1;
 if(input->transport_flags&1){PgrRuntimeTransportSample snapshot{};if(transport->sample(&snapshot)!=0||snapshot.fault)return -6;}
 if(input->metadata.owner_tid!=tid())return -2;
 std::lock_guard<std::mutex> lock(setup_mutex);if(failed)return -3;if(ready)return std::memcmp(input,&accepted_config,sizeof(*input))==0?0:-4;
 cfg=*input;exports=*input->metadata.binding.exports;extra=*input->metadata.extra;cfg.metadata.binding.exports=&exports;cfg.metadata.extra=&extra;
 int rc=table<PgrSharedMetadataApi>(pgrazor_shared_metadata_api(2))->resolve(&cfg.metadata,&md);if(rc)return rc;
 owner=tid();rc=install_leaves();if(rc){failed=true;return rc;}rc=install_hooks();if(rc){failed=true;return rc;}installed=true;accepted_config=*input;ready=true;emit(9);return 0;
}
int update(const PgrSharedHostOptions *input){if(!input||input->version!=1||input->size!=sizeof(*input)||input->flags&~15u||input->protect&~8191u||pgr_transfer_keep_iv_percent(input->keep_iv)<0||input->keep_count>keep.size()||(input->keep_count&&!input->keep_ids)||!input->epoch)return -1;
 for(uint32_t i=0;i<input->keep_count;++i)if(input->keep_ids[i]<1||input->keep_ids[i]>2000)return -1;
 {std::lock_guard<std::mutex> lock(options_mutex);if(input->epoch<options.epoch)return -2;options=*input;options.keep_ids=nullptr;if(input->keep_count)std::copy_n(input->keep_ids,input->keep_count,keep.begin());const auto n=now();deadline=n&&(input->flags&1)?n+std::min<uint64_t>(2500,input->remaining_ms):0;}
 if(!(input->flags&1)){sh->update(0,0,input->epoch,0);sc->update(0,0,input->epoch,0);dc->update(0,0,input->epoch,0);cv->update(0,0,input->epoch,0);tx->update(0,0,input->epoch,0);cc->update(0,0,input->epoch,0);}return 0;
}
int sample(PgrSharedHostSample *out){if(!out)return -1;*out={1,sizeof(*out),uint32_t(ready.load()),capabilities.load(),uint32_t(stopping.load()),uint32_t(failed.load()),record_count.load(),root_count.load(),owner.load(),ticks.load(),frames.load()};return 0;}
int next_event(PgrSharedHostEvent *out){if(!out)return -1;std::lock_guard<std::mutex> lock(event_mutex);if(!event_count){*out={};return 0;}*out=events[event_head];event_head=(event_head+1)%events.size();--event_count;return 1;}
const PgrSharedMetadataOutput *metadata(){return ready?&md:nullptr;}
void pulse(void*,const PgrUnityPulse *p){if(!p||p->reserved||p->tid<=0)return;auto scheduler=table<PgrUnitySchedulerApi>(pgrazor_unity_scheduler_api(2));if(!scheduler||scheduler->valid(p->generation)!=1)return;const auto previous=pulse_generation;pulse_generation=p->generation;try{tick(uint64_t(p->tid),p->sequence);}catch(...){fault(-11);}pulse_generation=previous;}
const PgrSharedHostApi api{1,sizeof(api),configure,update,tick,stop,sample,next_event,metadata,pulse};
const PgrSharedHostTransferApi transfer_api{2,sizeof(transfer_api),transfer_ready,external_submit,external_next_event};
}
extern "C" const void *pgrazor_shared_host_api(uint32_t version){if(version==1)return &api;if(version==2)return &transfer_api;return nullptr;}
