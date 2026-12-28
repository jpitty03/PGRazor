// Compile this TU with gym_automation.cpp and -ldl. Exercises actual private poll/permission state.
#include <cassert>
#include <cstdio>
#include <map>
#include "remote_gym.cpp"
#include "automation_map_fixture.h"
namespace {
std::map<uintptr_t,void*> test_roots;uintptr_t next_root=1;
unsigned allocations=0,frees=0,polls=0,bootstraps=0,events=0;
int object_tokens[4]{};int poll_result=PGR_VR_PENDING;
bool fresh=true,changing=false,coordinates=true,active_flag=true,ready_flag=true,hold=false;
unsigned samples=0;double latitude=37,longitude=-122;
std::string config="1|123|1|10|20|1|30|0",gym_config="3;1;1;0;50;50;0;0;Gym",last_event,last_status;bool map_flag=true,last_feeding=false;
pgr_gym::History shared_history;
uintptr_t root_new(void *p,int){assert(p);auto h=next_root++;test_roots[h]=p;++allocations;return h;}
void *root_get(uintptr_t h){return test_roots.at(h);}
void root_free(uintptr_t h){assert(test_roots.erase(h)==1);++frees;}
int sample(PgrRuntimeTransportSample *s){*s={};s->snapshot_fresh=fresh;s->snapshot_seq=100+(changing?samples:0);++samples;return 0;}
int get_string(uint32_t f,char *p,uint32_t cap,uint32_t *n){assert(f==12||f==8);const std::string &s=f==12?config:gym_config;assert(cap>s.size());*n=s.size();memcpy(p,s.data(),*n);return 0;}
int get_bool(uint32_t f,int *v){assert(f==3||f==16||f==38);*v=f==3?active_flag:f==16?ready_flag:map_flag;return 0;}
int get_double(uint32_t f,double *v,int *has){assert(f<2);*has=coordinates;*v=f==0?latitude:longitude;return 0;}
int emit(uint32_t op,const int64_t*,uint32_t scalar_count,const PgrRuntimeTransportString *s,uint32_t n){assert(op==19&&!scalar_count&&n==2);last_event.assign(s[1].ptr,s[1].len);++events;return 0;}
int poll_promise(void *p,uint32_t phase,uint64_t tid,PgrVgpResultsResult *out){assert(p==&object_tokens[0]&&phase==1&&tid==owner);++polls;*out={};return poll_result;}
int bootstrap(PgrBootBinding*){++bootstraps;return -1;}
PgrRuntimeTransportApi transport{};PgrVgpResultsApi results{};PgrBootApi bootstrap_api{};
void pending_setup(){
 assert(test_roots.empty());session=Session{};shared_history=pgr_gym::History{};
 owner=gettid();session.active=true;session.command.token=123;session.command.mode=1;
 session.account="account-a";session.targets.push_back({"gym",42,42});
 session.promise=Root(&object_tokens[0]);session.reflection=Root(&object_tokens[1]);session.bag=Root(&object_tokens[2]);
 session.uncertain=true;
 session.since=clock_ms();session.started=session.since;polls=events=0;poll_result=PGR_VR_PENDING;hold=true;
 assert(shared_history.feed_attempt(42,session.since));
}
void cleared(){assert(!session.active&&!session.promise&&!session.reflection&&test_roots.empty());assert(allocations==frees&&!hold&&finished_token==123);}
}
void pgr_gym_remote_hold(bool value){hold=value;}
void pgr_gym_remote_status(const std::string &message,int,bool feeding){last_status=message;last_feeding=feeding;}
pgr_gym::History *pgr_gym_remote_history(const std::string &account){assert(account=="account-a");return &shared_history;}
extern "C" const void *pgrazor_runtime_transport_api(uint32_t v){assert(v==1);return &transport;}
extern "C" const void *pgrazor_vgp_results_api(uint32_t v){assert(v==1);return &results;}
extern "C" const void *pgrazor_runtime_bootstrap_api(uint32_t v){assert(v==1);return &bootstrap_api;}
extern "C" const void *pgrazor_runtime_metadata_api(uint32_t){assert(false&&"poll fixtures must not resolve managed metadata");return nullptr;}
int main(){
 transport.sample=sample;transport.get_string=get_string;transport.get_bool=get_bool;transport.get_double=get_double;transport.emit=emit;
 results.poll=poll_promise;bootstrap_api.snapshot=bootstrap;
 boot.runtime.gchandle_new=reinterpret_cast<void*>(root_new);boot.runtime.gchandle_get_target=reinterpret_cast<void*>(root_get);boot.runtime.gchandle_free=reinterpret_cast<void*>(root_free);
 auto p=permission();assert(p.valid&&p.allowed&&p.command.token==123);
 fresh=false;assert(!permission().valid);fresh=true;changing=true;assert(!permission().valid);changing=false;
 coordinates=false;assert(permission().valid&&!permission().allowed);coordinates=true;
 latitude=91;assert(!permission().allowed);latitude=37;longitude=181;assert(!permission().allowed);longitude=-122;
 active_flag=false;assert(!permission().allowed);active_flag=true;ready_flag=false;assert(!permission().allowed);ready_flag=true;
 config="1|123|1|0|0|0|0|3";assert(permission().valid);
 config="1|123|1|0|0|0|0|4";assert(!permission().valid);config="1|123|1|10|20|1|30|0";
 pending_setup();session.canceled=true;poll(shared_history);
 assert(session.active&&session.promise&&polls==1&&events==0&&session.berries==0); // cancellation cannot replay/drop submitted work
 poll_result=PGR_VR_REJECTED;poll(shared_history);cleared();assert(polls==2&&last_event.find("\"berries\":0")!=std::string::npos);
 assert(!shared_history.feed_allowed(42,clock_ms())); // uncertain/rejected outcomes reserve the window
 pending_setup();session.canceled=true;session.since=clock_ms()-16000;poll(shared_history);cleared();
 assert(polls==1&&last_event.find("not retried")!=std::string::npos&&!shared_history.feed_allowed(42,clock_ms()));
 pending_setup();poll_result=PGR_VR_ERR_SHAPE;poll(shared_history);cleared();assert(polls==1&&!shared_history.feed_allowed(42,clock_ms()));
 pending_setup();pgr_remote_gym_stop(owner+1);assert(session.active&&session.promise);
 pgr_remote_gym_stop(owner);cleared();assert(polls==0); // owner stop releases roots, never invokes a second RPC
 assert(!shared_history.feed_allowed(42,clock_ms())); // submitted outcome remains reserved on explicit stop
 pending_setup();finish("stopped","Account changed; submitted request not replayed");cleared();
 assert(!shared_history.feed_allowed(42,clock_ms())); // unknown result cannot leak to a later account/run
 // Actual entrypoint startup failure consumes the token; coherent repeated snapshots do not restart it.
 finished_token=0;PgrSharedMetadataOutput metadata{};owner=0;bootstraps=0;
 pgr_remote_gym_tick(gettid(),&metadata);assert(bootstraps==1&&finished_token==123&&!session.active);
 pgr_remote_gym_tick(gettid(),&metadata);assert(bootstraps==1);
 config="1|124|1|10|20|1|30|0";pgr_remote_gym_tick(gettid(),&metadata);assert(bootstraps==2&&finished_token==124);
 // --- Automatic passes: Gym automation's "Feed remote gyms" ---
 config="1|125|0|0|0|0|0|0";assert(permission().valid&&!permission().automatic); // the choice is off
 gym_config="3;1;0;0;50;60;0;1;Gym";assert(!permission().automatic); // it needs feeding
 gym_config="3;1;1;0;50;60;0;1;Gym";p=permission();
 assert(p.valid&&p.allowed&&p.automatic&&p.command.token==kAutomatic&&p.command.mode==1);
 assert(p.command.nanab_reserve==50&&p.command.razz_reserve==60&&!p.command.pinap_enabled); // Gym automation's reserves
 map_flag=false;p=permission();assert(p.valid&&p.automatic&&!p.allowed);
 map_fixture::masked=true;map_fixture::clear_ms=400;assert(permission().allowed);
 map_fixture::clear_ms=0;assert(!permission().allowed);map_fixture::masked=false;map_flag=true;
 config="1|124|2|0|0|0|0|0";p=permission();assert(!p.automatic&&p.command.mode==2&&p.command.token==124);
 session.command=p.command;inventory_event("\"count\":0");assert(last_event==R"({"token":"124","count":0})");
 finish("done","Defenders updated");assert(!hold&&finished_token==124&&last_event.find("berries,")==std::string::npos);
 unsigned completed=events,attempts=bootstraps;
 pgr_remote_gym_tick(gettid(),&metadata);
 assert(!session.active&&!hold&&events==completed&&bootstraps==attempts);
 config="1|125|1|10|20|1|30|0";p=permission();assert(!p.automatic&&p.command.token==125); // a manual batch goes first
 map_flag=false;assert(permission().allowed);map_flag=true; // and does not need the map
 config="X1|something else";assert(permission().automatic);
 // A pass that cannot start backs off instead of retrying every frame, and sends no manual event.
 bootstraps=0;events=0;pgr_remote_gym_tick(gettid(),&metadata);
 assert(bootstraps==1&&!session.active&&events==0&&finished_token==124&&auto_errors==1&&auto_next>clock_ms()+50000);
 assert(last_status=="Remote gyms: Runtime unavailable"&&!last_feeding);
 pgr_remote_gym_tick(gettid(),&metadata);assert(bootstraps==1);
 // Turning it off and on again starts at once; a manual command is not delayed by it.
 config="1|125|0|0|0|0|0|0";
 gym_config="3;1;1;0;50;60;0;0;Gym";pgr_remote_gym_tick(gettid(),&metadata);assert(bootstraps==1&&!auto_on);
 gym_config="3;1;1;0;50;60;0;1;Gym";pgr_remote_gym_tick(gettid(),&metadata);assert(bootstraps==2);
 config="1|126|1|10|20|1|30|0";pgr_remote_gym_tick(gettid(),&metadata);assert(bootstraps==3&&finished_token==126&&events==1);
 config="1|126|0|0|0|0|0|0";
 // An unconfirmed feed of a pass is reserved like a manual one; the pass ends and the next waits.
 finished_token=123;pending_setup();session.command.token=kAutomatic;auto_errors=0;session.since=clock_ms()-16000;poll(shared_history);cleared();
 assert(events==0&&auto_errors==1&&last_status.find("not retried")!=std::string::npos&&!shared_history.feed_allowed(42,clock_ms()));
 session.command.token=kAutomatic;session.berries=7;finish("done","Batch complete");
 assert(auto_errors==0&&last_status=="Remote gyms: 7 berries fed"&&auto_next>clock_ms()+kPassGapMs-5000&&finished_token==123&&events==0);
 assert(test_roots.empty()&&allocations==frees);
 std::puts("PASS remote_gym runtime: permissions, canceled pending, timeout, refusal, owner, no replay");
}
