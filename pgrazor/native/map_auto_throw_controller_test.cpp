// Exercises the production map-catch state machine with counted game calls.
#include "runtime_transport.h"
#include "safari_ball_policy.h"
#include "throws.h"
#include "vgp_results.h"
#include <cassert>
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
int target,other,enc_promise,berry_promise,catch_promise,enc_response,berry_response,catch_response;
int encounters=0,berries=0,captures=0,polls=0,values=0,removes=0,transfers=0,transfer_rc=1,ball=1,result=1,rc=PGR_VR_PENDING;
bool transfer_throws=false;
bool fresh=true,foreground=true,eligible=true,alive=true,fail_capture=false;
int64_t now=10000;constexpr int64_t kPromiseTimeoutMs=15000,kThrowCadenceMs=1200;
std::string account="one",settings="C4|0|1|75|701|0|1|0|1";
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
#include "map_auto_throw_controller.inc"
const MapTapAdapter& map_tap_adapter(){
 static const MapTapAdapter a{
  +[]()->std::string{return account;},+[](void*){return eligible;},+[](void*)->uint64_t{return 42;},+[](void*){return alive;},
  +[](void*){++encounters;return Root(&enc_promise);},
  +[](void*,uint64_t,Root& out)->int{out=Root(&enc_response);return PGR_VR_DONE;},
  +[](void* response){return response==&berry_response?701:0;},
  +[](void*,int item){assert(item==701);++berries;return Root(&berry_promise);},
  +[](void*,uint64_t,Root& out,int& status)->int{out=Root(&berry_response);status=1;return PGR_VR_DONE;},
  +[](PgrThrowValue& value){++values;value={};value.item=1;value.radius=values%2?.8f:.4f;value.bullseye=1;value.spinning=values%2;return true;},
  +[](void*,void*,const PgrCatchChanceOptions&,const PgrThrowValue&){return ball;},
  +[](void*,const PgrThrowValue& value){++captures;last=value;return fail_capture?Root():Root(&catch_promise);},
  +[](void*,uint64_t,Root& out,int& status){++polls;status=result;if(rc==PGR_VR_DONE)out=Root(&catch_response);return rc;},
  +[](void*){++removes;},
  +[](void* r,uint64_t)->int{assert(r==&catch_response);++transfers;if(transfer_throws)throw Failure{"storage unavailable"};return transfer_rc;}
 };return a;
}
void reset(){
 map_reset();assert(roots.empty());map_finished.clear();encounters=berries=captures=polls=values=removes=transfers=0;transfer_rc=1;transfer_throws=false;
 fresh=foreground=eligible=alive=true;fail_capture=false;ball=1;result=1;rc=PGR_VR_PENDING;now=10000;
 account="one";settings="C4|0|1|75|701|0|1|0|1";
}
void tick(bool blocked=false,int64_t delta=300){now+=delta;try{step_map_auto_throw(1,blocked);}catch(const Failure& f){map_block(f.where);}}
void begin_capture(){
 assert(map_tap_consume(&target,true));assert(!encounters);
 tick();assert(encounters==1);tick();tick();assert(berries==1);tick();tick();assert(captures==1&&map_tap.promise);
}
int main(){
 tr.sample=sample;tr.get_string=str;tr.get_bool=boolean;tr.emit=emit;
 // Reproduction of the first live failure: inactive slot-12 v1 is normal, not a running job.
 for(auto raw:{"","1|0|0|0|0|0|0|0","1|99|0|10|5|1|3|0"})assert(map_command_idle(raw,strlen(raw)));
 for(auto raw:{"1|0|1|0|0|0|0|0","1|0|0|0|0|0|0|1","R2|1|1","1|0|0|0|0|0|0|0|junk","1||0|0|0|0|0|0"})assert(!map_command_idle(raw,strlen(raw)));
 for(auto raw:{"C1|1|0|75","C2|1|0|75|0|0","C3|1|0|75|0|0|1|0"}){auto c=pgr_parse_catch_chance(raw);assert(c.valid&&!c.onmap);}
 assert(pgr_parse_catch_chance(settings.c_str()).onmap);
 for(auto raw:{"C4|1|0|75|0|0|1|0|2","C4|1|0|75|0|0|1|-1|1","C4|1|0|75|0|0|1|0|1x"})assert(!pgr_parse_catch_chance(raw).valid);
 reset();settings="C4|0|1|75|0|0|0|0|1";assert(!map_tap_consume(&target,true));
 reset();assert(!map_tap_consume(&target,false));eligible=false;assert(!map_tap_consume(&target,true));assert(roots.empty());
 reset();begin_capture();for(int i=0;i<8;i++){assert(map_tap_consume(&target,true));assert(map_tap_consume(&other,true));tick();}
 assert(encounters==1&&berries==1&&captures==1);alive=false;rc=PGR_VR_DONE;tick();assert(!roots.empty()&&!transfers);tick();assert(roots.empty()&&transfers==1);
 alive=true;assert(map_tap_consume(&target,true));assert(!map_tap.target); // terminal target cannot be caught twice
 reset();begin_capture();result=2;rc=PGR_VR_DONE;tick();rc=PGR_VR_PENDING;
 tick(false,1200);assert(berries==2);tick();tick();assert(captures==2&&values>=4&&!last.missed);
 result=3;rc=PGR_VR_DONE;tick();assert(roots.empty());
 reset();begin_capture();settings="C4|0|1|75|701|0|0|0|1";result=2;rc=PGR_VR_DONE;tick();tick(false,1200);assert(captures==1&&roots.empty());
 for(int failure=0;failure<5;failure++){
  reset();begin_capture();
  if(failure==0){tick(false,15001);}
  if(failure==1){rc=PGR_VR_REJECTED;tick();}
  if(failure==2){result=88;rc=PGR_VR_DONE;tick();}
  if(failure==3){foreground=false;tick();foreground=true;}
  if(failure==4){fresh=false;tick();fresh=true;}
  assert(captures==1&&roots.empty());assert(map_tap_consume(&target,true));assert(!map_tap.target);
 }
 reset();begin_capture();account="two";tick();assert(captures==1&&roots.empty()&&polls==0);
 reset();ball=0;assert(map_tap_consume(&target,true));tick();tick();tick();assert(!captures&&!berries&&roots.empty());
 reset();settings="C4|0|1|75|701|0|1|5000|1";assert(!map_tap_consume(&target,true));assert(!encounters&&roots.empty());
 reset();begin_capture();rc=PGR_VR_DONE;result=2;tick(true);tick(false,1200);assert(captures==1&&roots.empty());
 reset();fail_capture=true;assert(map_tap_consume(&target,true));tick();tick();tick();tick();tick();assert(captures==1&&roots.empty());assert(map_tap_consume(&target,true));assert(!map_tap.target);
 // A tap while VGP+ is busy waits, sends nothing, and starts once VGP+ is idle.
 auto wtick=[&](bool busy,int64_t delta=300){now+=delta;try{step_map_auto_throw(1,false,busy);}catch(const Failure& f){map_block(f.where);}};
 reset();assert(map_tap_consume(&target,true,true));assert(map_tap.target&&!map_tap_active());
 assert(map_tap_consume(&other,true,false));assert(!map_tap_active()); // a second tap cannot replace or join it
 wtick(true);wtick(true);assert(!encounters&&map_tap.target&&!map_tap_active());
 wtick(false);assert(map_tap_active()&&!encounters);wtick(false);assert(encounters==1);
 // Gone (despawned or caught by VGP+) while waiting: dropped without a request, and tappable again.
 reset();assert(map_tap_consume(&target,true,true));alive=false;wtick(true);assert(roots.empty()&&!encounters);
 alive=true;assert(map_tap_consume(&target,true,false));assert(map_tap_active());
 // VGP+ stays busy past the limit: dropped, nothing sent, tappable again.
 reset();assert(map_tap_consume(&target,true,true));wtick(true,5000);assert(map_tap.target);wtick(true,1100);assert(roots.empty()&&!encounters);
 assert(map_tap_consume(&target,true,false));assert(map_tap_active());
 // Mode turned off, or another automation taking over, while waiting: dropped.
 reset();assert(map_tap_consume(&target,true,true));settings="C4|0|1|75|701|0|0|0|1";wtick(false);assert(roots.empty()&&!encounters);
 reset();assert(map_tap_consume(&target,true,true));now+=300;step_map_auto_throw(1,true,false);assert(roots.empty()&&!encounters);
 // A caught Pokemon the game left standing is taken off the map once; one the game removed is not touched.
 reset();begin_capture();rc=PGR_VR_DONE;result=1;tick();tick();assert(roots.empty()&&removes==1&&transfers==1);
 assert(map_tap_consume(&target,true));assert(!map_tap.target&&removes==2); // a later tap on a leftover removes it
 reset();begin_capture();alive=false;rc=PGR_VR_DONE;result=1;tick();tick();assert(roots.empty()&&removes==0);
 // A caught Pokemon goes to the transfer rules: VGP+ stays paused while storage catches up, then it is handed off once.
 reset();begin_capture();rc=PGR_VR_DONE;result=1;transfer_rc=0;tick();assert(map_tap_active()&&map_tap.phase==MapTapTransfer);
 for(int i=0;i<5;i++)tick();assert(transfers==5&&map_tap_active());transfer_rc=1;tick();assert(transfers==6&&roots.empty()&&!map_tap_active());
 assert(map_tap_consume(&target,true));assert(!map_tap.target); // never caught twice
 // Mode off or another automation starting does not drop the hand-off of a finished catch.
 reset();begin_capture();rc=PGR_VR_DONE;result=1;transfer_rc=0;tick();settings="C4|0|1|75|701|0|0|0|1";tick(true);assert(transfers==1&&map_tap.target);
 transfer_rc=1;tick(true);assert(transfers==2&&roots.empty());
 // Storage never lists it: given up after the limit, kept.
 reset();begin_capture();rc=PGR_VR_DONE;result=1;transfer_rc=0;tick();tick(false,19000);assert(map_tap.target);tick(false,1100);assert(roots.empty());
 // Cannot be transferred, or the hand-off fails: finished once, nothing retried.
 reset();begin_capture();rc=PGR_VR_DONE;result=1;transfer_rc=-1;tick();tick();assert(transfers==1&&roots.empty());
 reset();begin_capture();rc=PGR_VR_DONE;result=1;transfer_throws=true;tick();tick();assert(transfers==1&&roots.empty());
 // Foreground lost before the hand-off: abandoned (kept), no transfer.
 reset();begin_capture();rc=PGR_VR_DONE;result=1;transfer_rc=0;tick();foreground=false;tick();foreground=true;assert(roots.empty());
 // A fled Pokemon is never handed off.
 reset();begin_capture();rc=PGR_VR_DONE;result=3;tick();assert(roots.empty()&&!transfers);
 reset();puts("PASS production map Auto Throw: transfer hand-off after catch, waits for VGP+, removes leftovers, inactive-command regression, explicit tap, duplicates, berry breakout, settings per attempt, off/owner/account/foreground, uncertain dedup, no balls, roots and C1-C4");
}
