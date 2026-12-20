// Exercises the production map-catch state machine (several catches side by side) with counted game calls.
#include "runtime_transport.h"
#include "safari_ball_policy.h"
#include "throws.h"
#include "vgp_results.h"
#include <algorithm>
#include <cassert>
#include <deque>
#include <list>
#include <cstring>
#include <cstdio>
#include <map>
#include <set>
#include <vector>
#include <string>
struct Failure{std::string where;};
void require(bool ok,const char* why){if(!ok)throw Failure{why};}
std::map<uintptr_t,void*> roots;uintptr_t sequence=1;
struct Root{
 uintptr_t h=0;Root()=default;explicit Root(void* p){if(p){h=sequence++;roots[h]=p;}}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;
 Root(Root&& other):h(other.h){other.h=0;}~Root(){reset();}
 Root& operator=(Root&& other){reset();h=other.h;other.h=0;return *this;}
 void reset(){if(h){assert(roots.erase(h)==1);h=0;}}
 void* get()const{return h?roots.at(h):nullptr;}explicit operator bool()const{return get()!=nullptr;}
};
// Twelve map Pokemon, ids 1..12, each with its own requests and answers.
constexpr int N=12;
struct Mon{int self,enc,berry,cap,enc_r,berry_r,cap_r;bool alive=true;int result=1,rc=PGR_VR_PENDING,enc_rc=PGR_VR_DONE;int encounters=0,berries=0,captures=0,polls=0,removes=0;float size=2;};
Mon mon[N];
Mon& of(void* p){for(auto& m:mon)for(int* q:{&m.self,&m.enc,&m.berry,&m.cap,&m.enc_r,&m.berry_r,&m.cap_r})if(q==p)return m;assert(false);return mon[0];}
int transfers=0,transfer_rc=1,ball=1,values=0,open_transfers=0;void* last_transfer=nullptr;
bool no_settings=false;bool transfer_throws=false,fresh=true,foreground=true,eligible=true,fail_capture=false;
int64_t now=10000;constexpr int64_t kPromiseTimeoutMs=15000,kThrowCadenceMs=350;
std::string account="one",settings="C4|0|1|75|0|0|1|0|1";
PgrThrowValue last{};
int64_t clock_ms(){return now;}
std::string json_quote(const std::string& value){return "\""+value+"\"";}
int sample(PgrRuntimeTransportSample* out){*out={};out->snapshot_fresh=fresh;out->snapshot_seq=1;return 0;}
int str(uint32_t slot,char* out,uint32_t cap,uint32_t* size){assert(slot==15&&cap>settings.size());*size=settings.size();memcpy(out,settings.data(),*size);return 0;}
int boolean(uint32_t slot,int* out){assert(slot==3);*out=foreground;return 0;}
int emit(uint32_t,const int64_t*,uint32_t,const PgrRuntimeTransportString*,uint32_t){return 0;}
PgrRuntimeTransportApi tr{};
const PgrRuntimeTransportApi* transport(){return &tr;}
void live_catch_record(void*,void*,const char* =nullptr){}
void catch_reward(void*,void*){}
int inspections=0;
void pgr_aod_pokemon_details(uint64_t id,void* response){
 assert(id==1&&response==&mon[0].enc_r);
 ++inspections;
}
#include "map_auto_throw_controller.inc"
const MapTapAdapter& map_tap_adapter(){
 static const MapTapAdapter a{
  +[]()->std::string{return account;},+[](void*){return eligible;},+[](void* t)->uint64_t{return uint64_t(&of(t)-mon)+1;},+[](void* t){return of(t).alive;},
  +[](void* t){++of(t).encounters;return Root(&of(t).enc);},
  +[](void* t,void* promise,uint64_t,Root& out)->int{assert(&of(t)==&of(promise));Mon& m=of(t);if(m.enc_rc==PGR_VR_DONE)out=Root(&m.enc_r);return m.enc_rc;},
  +[](void* r){return r==&of(r).berry_r?701:0;},
  +[](void* t,int item){assert(item==701);++of(t).berries;return Root(&of(t).berry);},
  +[](void* q,uint64_t,Root& out,int& status)->int{out=Root(&of(q).berry_r);status=1;return PGR_VR_DONE;},
  +[](PgrThrowValue& value){if(no_settings)return false;++values;value={};value.item=1;value.radius=values%2?.8f:.4f;value.bullseye=1;value.spinning=values%2;return true;},
  +[](void*,void*,const PgrCatchChanceOptions&,const PgrThrowValue&){return ball;},
  +[](void* t,const PgrThrowValue& value){++of(t).captures;last=value;return fail_capture?Root():Root(&of(t).cap);},
  +[](void* q,uint64_t,Root& out,int& status){Mon& m=of(q);++m.polls;status=m.result;if(m.rc==PGR_VR_DONE)out=Root(&m.cap_r);return m.rc;},
  +[](void* t){++of(t).removes;of(t).alive=false;},
  +[](void* r,uint64_t)->int{assert(r==&of(r).cap_r);++transfers;last_transfer=&of(r);if(transfer_throws)throw Failure{"storage unavailable"};return transfer_rc;},
  +[](void* t,float* v){v[0]=v[1]=v[2]=of(t).size;return true;},+[](void* t,const float* v){of(t).size=v[0];}
 };return a;
}
void reset(){
 map_block_all("test");map_prune();assert(map_taps.empty()&&roots.empty());map_finished.clear();map_left.clear();map_finished_order.clear();
 for(auto& m:mon)m=Mon{};transfers=values=0;transfer_rc=1;transfer_throws=no_settings=false;fresh=foreground=eligible=true;fail_capture=false;ball=1;now+=100000;
 account="one";settings="C4|0|1|75|0|0|1|0|1";map_last_tap_ms=map_transfer_next_ms=map_transfer_progress_ms=map_lease_lost_ms=0;
}
void tick(bool blocked=false,int64_t delta=16,bool vgp=false){now+=delta;step_map_auto_throw(1,blocked,vgp);}
bool tap(int i,bool gate=true,bool vgp=false){return map_tap_consume(&mon[i].self,gate,vgp);}
void begin_capture(int i=0){assert(tap(i));assert(!mon[i].encounters);tick();assert(mon[i].encounters==1);tick();assert(mon[i].captures==1);}
int main(){
 tr.sample=sample;tr.get_string=str;tr.get_bool=boolean;tr.emit=emit;
 reset();
 assert(map_tap_consume(&mon[0].self,true,false,true,false,true));
 tick();tick();
 assert(inspections==1&&!mon[0].captures&&!transfers&&mon[0].alive);
 assert(map_tap_consume(&mon[0].self,true,false,true,true,false));
 tick();tick();mon[0].rc=PGR_VR_DONE;tick();
 assert(mon[0].captures==1&&!transfers&&!mon[0].alive);
 reset();
 // A single automatic batch waits for the background worker and starts together.
 settings="C4|0|1|75|0|0|0|0|0";
 for(int i=0;i<5;++i)assert(map_tap_consume(&mon[i].self,true,true,true));
 tick(false,16,true);for(int i=0;i<5;++i)assert(!mon[i].encounters);
 tick();tick();for(int i=0;i<5;++i)assert(mon[i].encounters==1&&mon[i].captures==1);
 reset();
 // Reproduction of the first live failure: inactive slot-12 v1 is normal, not a running job.
 for(auto raw:{"","1|0|0|0|0|0|0|0","1|99|0|10|5|1|3|0"})assert(map_command_idle(raw,strlen(raw)));
 for(auto raw:{"1|0|1|0|0|0|0|0","1|0|0|0|0|0|0|1","R2|1|1","1|0|0|0|0|0|0|0|junk","1||0|0|0|0|0|0"})assert(!map_command_idle(raw,strlen(raw)));
 for(auto raw:{"C1|1|0|75","C2|1|0|75|0|0","C3|1|0|75|0|0|1|0"}){auto c=pgr_parse_catch_chance(raw);assert(c.valid&&!c.onmap);}
 assert(pgr_parse_catch_chance(settings.c_str()).onmap);
 for(auto raw:{"C4|1|0|75|0|0|1|0|2","C4|1|0|75|0|0|1|-1|1","C4|1|0|75|0|0|1|0|1x"})assert(!pgr_parse_catch_chance(raw).valid);
 // Not taken: mode off, gate closed, unsupported Pokemon, cooldown. The game's own tap runs then.
 reset();settings="C4|0|1|75|0|0|0|0|1";assert(!tap(0));
 reset();assert(!tap(0,false));eligible=false;assert(!tap(0));settings="C4|0|1|75|0|0|1|5000|1";eligible=true;assert(!tap(0));assert(roots.empty()&&!mon[0].encounters);
 // The throw goes out in the frame the encounter answer is seen, and the catch ends in the frame of its answer.
 reset();begin_capture();mon[0].rc=PGR_VR_DONE;tick();assert(mon[0].removes==1&&transfers==1&&map_taps.empty()&&roots.empty());
 mon[0].alive=true;assert(tap(0)&&map_taps.empty()&&mon[0].encounters==1&&mon[0].removes==2); // never caught twice; a leftover is removed
 // Every quick tap starts its own catch; a second tap on the same Pokemon joins the first.
 reset();for(int i=0;i<5;i++)assert(tap(i));assert(tap(2));assert(map_tap_count()==5);tick();for(int i=0;i<5;i++)assert(mon[i].encounters==1);
 tick();for(int i=0;i<5;i++)assert(mon[i].captures==1);assert(map_balls_in_flight(1)==5&&map_balls_in_flight(2)==0);
 for(int i:{3,0,4,1,2})mon[i].rc=PGR_VR_DONE;tick();for(int i=0;i<5;i++)assert(mon[i].removes==1&&mon[i].captures==1);
 // One transfer at a time, a step apart.
 while(!map_taps.empty()){const int before=transfers;tick(false,kMapTransferStepMs);assert(transfers<=before+1);}assert(roots.empty());
 for(int i=0;i<5;i++)assert(map_left.count({"one",uint64_t(i)+1})&&mon[i].size==2); // known to be gone, and full size for reuse
 // A limited number of requests are open at once; the rest follow as answers arrive.
 reset();for(int i=0;i<N;i++){mon[i].enc_rc=PGR_VR_PENDING;assert(tap(i));}tick();int sent=0;for(auto& m:mon)sent+=m.encounters;assert(sent==int(kMapInFlight));
 for(auto& m:mon){m.enc_rc=PGR_VR_DONE;m.rc=PGR_VR_DONE;}for(int i=0;i<60;i++){tick(false,kMapTransferStepMs);assert(map_in_flight()<=kMapInFlight);}
 for(auto& m:mon)assert(m.encounters==1&&m.captures==1&&m.removes==1);assert(transfers==N&&map_taps.empty()&&roots.empty());
 // One catch failing leaves the others alone.
 reset();for(int i=0;i<3;i++)tap(i);mon[1].enc_rc=PGR_VR_REJECTED;tick();tick();assert(map_tap_count()==2&&mon[0].captures==1&&!mon[1].captures&&mon[2].captures==1);
 mon[0].rc=mon[2].rc=PGR_VR_DONE;tick();tick();assert(mon[2].captures==1);tick(false,100);tick(false,100);assert(transfers==2&&map_taps.empty());assert(tap(1)&&map_taps.empty()); // uncertain: not retried
 assert(map_left.size()==2&&!map_left.count({"one",2})); // an unknown outcome is not treated as gone
 // The tapped Pokemon swells, shrinks away, stays hidden while its requests run, and is never sized to zero.
 reset();mon[0].enc_rc=PGR_VR_PENDING;tap(0);tick();assert(mon[0].size>2);tick(false,kMapShrinkMs);assert(mon[0].size>0&&mon[0].size<.01f);
 // It comes back at full size when the catch is refused.
 mon[0].enc_rc=PGR_VR_REJECTED;tick();assert(mon[0].size==2&&map_taps.empty());
 // Breaks free: back on the map, then hidden again by the next ball, with fresh throw values.
 reset();begin_capture();tick(false,300);assert(mon[0].size<.01f);mon[0].result=2;mon[0].rc=PGR_VR_DONE;tick();assert(mon[0].size==2);mon[0].rc=PGR_VR_PENDING;
 tick(false,kThrowCadenceMs-1);assert(mon[0].captures==1&&mon[0].size==2);tick();assert(mon[0].captures==2&&values>=2&&!last.missed);tick(false,kMapShrinkMs);assert(mon[0].size<.01f);
 mon[0].result=3;mon[0].rc=PGR_VR_DONE;tick();assert(map_taps.empty()&&roots.empty()&&!transfers&&mon[0].removes==1);
 // Berries: one before each ball, again after a break-free.
 reset();settings="C4|0|1|75|701|0|1|0|1";tap(0);tick();tick();assert(mon[0].berries==1&&!mon[0].captures);tick();assert(mon[0].captures==1);
 mon[0].result=2;mon[0].rc=PGR_VR_DONE;tick();mon[0].rc=PGR_VR_PENDING;tick(false,kThrowCadenceMs);assert(mon[0].berries==2);tick();assert(mon[0].captures==2);
 // Turned off, or another automation starting: running requests end normally, nothing new is sent.
 reset();begin_capture();settings="C4|0|1|75|0|0|0|0|1";tick();settings="C4|0|1|75|0|0|1|0|1";mon[0].result=2;mon[0].rc=PGR_VR_DONE;tick();tick(false,kThrowCadenceMs);assert(mon[0].captures==1&&map_taps.empty()&&mon[0].size==2);
 reset();begin_capture();mon[0].result=2;mon[0].rc=PGR_VR_DONE;tick(true);tick();assert(mon[0].captures==1&&map_taps.empty());
 for(int failure=0;failure<5;failure++){
  reset();begin_capture();
  if(failure==0)tick(false,15001);
  if(failure==1){mon[0].rc=PGR_VR_REJECTED;tick();}
  if(failure==2){mon[0].result=88;mon[0].rc=PGR_VR_DONE;tick();}
  if(failure==3){foreground=false;tick();foreground=true;}
  if(failure==4){fresh=false;tick();assert(map_tap_count()==1);tick(false,kMapLeaseMs);fresh=true;tick();}
  assert(mon[0].captures==1&&map_taps.empty()&&roots.empty()&&mon[0].size==2);mon[0].alive=true;assert(tap(0)&&map_taps.empty());
 }
 // A single unreadable settings frame is skipped.
 reset();begin_capture();fresh=false;tick();fresh=true;mon[0].rc=PGR_VR_DONE;tick();assert(transfers==1&&map_taps.empty());
 reset();begin_capture();account="two";const int polled=mon[0].polls;tick();assert(mon[0].polls==polled&&map_taps.empty()&&roots.empty());
 reset();ball=0;tap(0);tick();tick();assert(!mon[0].captures&&map_taps.empty()&&mon[0].size==2);
 reset();fail_capture=true;tap(0);tick();tick();assert(mon[0].captures==1&&map_taps.empty());assert(tap(0)&&map_taps.empty());
 // While a catch needs the map, a tap that cannot be caught does not open an encounter over it; during the
 // transfer hand-off it opens as usual.
 reset();begin_capture();eligible=false;assert(tap(1)&&map_tap_count()==1);assert(tap(1,false));transfer_rc=0;mon[0].rc=PGR_VR_DONE;tick();assert(map_tap_active()&&!tap(1)&&!tap(1,false));
 // A tap while VGP+ is busy waits, sends nothing, and starts once VGP+ is idle; so does every further tap.
 // A PokeStop hit while catching, or just after the latest tap, is not opened; afterwards it is.
 reset();transfer_rc=0;assert(!map_stray_tap(now));tap(0);assert(map_stray_tap(now));tick(false,2000);tick();assert(map_stray_tap(now));
 mon[0].rc=PGR_VR_DONE;tick();assert(!map_tap_catching()&&!map_stray_tap(now));
 reset();transfer_rc=0;begin_capture();mon[0].rc=PGR_VR_DONE;tick();assert(!map_tap_catching()&&map_stray_tap(now)&&!map_stray_tap(now+600));
 // Throw settings missing for a frame only delay the ball; a lasting loss ends the catch without one.
 reset();no_settings=true;tap(0);tick();tick();tick(false,1000);assert(map_tap_count()==1&&!mon[0].captures);no_settings=false;tick();assert(mon[0].captures==1);
 reset();no_settings=true;tap(0);tick();tick();tick(false,1600);assert(map_taps.empty()&&!mon[0].captures&&mon[0].size==2);
 reset();assert(tap(0,true,true)&&tap(1,true,true)&&!map_tap_active());tick(false,300,true);assert(!mon[0].encounters&&!map_tap_active());
 tick();assert(map_tap_active()&&mon[0].encounters==1&&mon[1].encounters==1);
 // Gone (despawned or caught by VGP+) while waiting: dropped without a request, and tappable again.
 reset();tap(0,true,true);mon[0].alive=false;tick(false,300,true);assert(map_taps.empty()&&!mon[0].encounters);mon[0].alive=true;assert(tap(0)&&map_tap_active());
 // VGP+ stays busy past the limit: dropped, shown again, nothing sent, tappable again.
 reset();tap(0,true,true);tick(false,5000,true);assert(map_tap_count()==1);tick(false,1100,true);assert(map_taps.empty()&&!mon[0].encounters&&mon[0].size==2);assert(tap(0)&&map_tap_active());
 reset();tap(0,true,true);settings="C4|0|1|75|0|0|0|0|1";tick();assert(map_taps.empty()&&!mon[0].encounters);
 reset();tap(0,true,true);tick(true);assert(map_taps.empty()&&!mon[0].encounters);
 // One the game removed itself is not removed again.
 reset();begin_capture();mon[0].alive=false;mon[0].rc=PGR_VR_DONE;tick();assert(map_taps.empty()&&!mon[0].removes&&transfers==1);
 // Storage catching up: VGP+ stays paused, catches take turns, and mode changes do not drop the hand-off.
 reset();transfer_rc=0;begin_capture(0);mon[0].rc=PGR_VR_DONE;tick();begin_capture(1);mon[1].rc=PGR_VR_DONE;tick(false,100);void* first=last_transfer;tick(false,100);assert(last_transfer!=first&&map_tap_active()&&!map_tap_catching());
 settings="C4|0|1|75|0|0|0|0|1";transfer_rc=1;tick(true,100);tick(true,100);assert(map_taps.empty()&&roots.empty());
 // Storage never lists it: given up after the limit, kept. A hand-off that works restarts the wait of the rest.
 reset();begin_capture();mon[0].rc=PGR_VR_DONE;transfer_rc=0;tick();tick(false,19000);assert(map_tap_count()==1);tick(false,1100);assert(map_taps.empty());
 reset();transfer_rc=0;begin_capture(0);mon[0].rc=PGR_VR_DONE;tick();begin_capture(1);mon[1].rc=PGR_VR_DONE;tick();tick(false,19000);transfer_rc=1;tick(false,100);transfer_rc=0;assert(map_tap_count()==1);tick(false,5000);assert(map_tap_count()==1);transfer_rc=1;tick(false,100);assert(map_taps.empty());
 // Cannot be transferred, or the hand-off fails: finished once, nothing retried.
 reset();begin_capture();mon[0].rc=PGR_VR_DONE;transfer_rc=-1;tick();tick(false,100);assert(transfers==1&&map_taps.empty());
 reset();begin_capture();mon[0].rc=PGR_VR_DONE;transfer_throws=true;tick();tick(false,100);assert(transfers==1&&map_taps.empty()&&roots.empty());
 // Finished encounters are remembered up to a limit, the oldest forgotten first: a long session keeps working.
 reset();for(uint64_t i=1;i<=kMapFinished+2;i++)map_remember("one",i);assert(map_finished.size()==kMapFinished&&!map_finished.count({"one",2})&&map_finished.count({"one",kMapFinished+2}));
 assert(tap(0)&&map_tap_count()==1);
 reset();puts("PASS production map Auto Throw: parallel catches, in-flight limit, isolated failures, shrink and restore, break-free retry, berries, VGP+ wait, transfer queue, off/owner/account/foreground/lease, uncertain dedup, no ball");
}
