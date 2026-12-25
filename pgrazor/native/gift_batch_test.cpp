// Standalone host/NDK fixture: compile this TU alone with -ldl -rdynamic.
// -rdynamic exposes the fake IL2CPP string export used by production dlsym.
// Never link or package this fixture into libpgrazor.
#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <map>
#include "gift_batch.cpp"

namespace {
std::map<uintptr_t,void*> roots;
uintptr_t next_root=1;
unsigned allocated=0,freed=0,polls=0,invocations=0,bootstraps=0;
int promise_object,response_object,player_object,string_object;
int response_class,enum_class,string_class,player_class,enum_type;
int result_field,success_field,bag_field,limit_field,other_field,unopened_field,player_method;
int result_code=1,poll_code=PGR_VR_DONE;
bool fresh=true,ready=true,changing=false;
unsigned samples=0;
std::string config="G1|42|1|0|0",account="account-a";
std::vector<std::string> events;
PgrSharedMetadataOutput bindings{};
int rpc,service,list,empty_sticker,owned_sticker,sticker_id,boxed_count;
int rpc_class,service_class,list_class,sticker_class,int_class,send_method;
int stock=0,reserved=0,returned=0,sends=0,scans=0,options=0;
bool attached=false,fail_reserve=false,fail_send=false,fail_return=false,revoke=false;
bool stop_during_reserve=false;
void setup_stickers(){
 md=&bindings;
 bindings.optional[OPT_GIFTS]=PGR_SHARED_OPT_AVAILABLE;
 bindings.opt_classes[OC_GIFT_6149]=&rpc_class;
 bindings.opt_classes[OC_GIFT_6164]=&service_class;
 bindings.opt_classes[OC_STICKER_PROTO]=&sticker_class;
 bindings.opt_classes[OC_STRING]=&string_class;
 bindings.opt_classes[OC_INT]=&int_class;
 bindings.opt_handles[H_GF_STICKER_LIST_CLASS]=&list_class;
 for(int i:{H_GF_F_RPC_STICKERS,H_GF_F_STICKER_ID,H_GF_M_INVENTORY,H_GF_M_STICKER_COUNT,
            H_GF_M_STICKER_ITEM,H_GF_M_QUANTITY,H_GF_M_RESERVE,H_GF_M_RETURN_STICKER})
  bindings.opt_handles[i]=&bindings.opt_handles[i];
}
void *make_string(const char *s){assert(s&&*s);return &string_object;}
void *unbox(void *p){assert(p==&boxed_count);return p;}
uintptr_t root_new(void *p,int pin){assert(p&&!pin);auto h=next_root++;roots[h]=p;++allocated;return h;}
void *root_get(uintptr_t h){assert(roots.count(h));return roots.at(h);}
void root_free(uintptr_t h){assert(roots.erase(h)==1);++freed;}
void *object_class(void *p){
 if(p==&rpc)return &rpc_class;
 if(p==&service)return &service_class;
 if(p==&list)return &list_class;
 if(p==&empty_sticker||p==&owned_sticker)return &sticker_class;
 if(p==&sticker_id)return &string_class;
 if(p==&boxed_count)return &int_class;
 if(p==&response_object)return &response_class;
 if(p==&player_object)return &player_class;
 if(p==&string_object)return &string_class;
 assert(false&&"unexpected managed object");return nullptr;
}
void *lookup_field(void *k,const char *name){
 if(k==&response_class&&!strcmp(name,"Result"))return &result_field;
 if(k==&enum_class&&!strcmp(name,"Success"))return &success_field;
 assert(false&&"unexpected field lookup");return nullptr;
}
void *field_type(void *f){assert(f==&result_field);return &enum_type;}
void *type_class(void *p){assert(p==&enum_type);return &enum_class;}
int flags(void *f){return f==&result_field?0:0x8050;}
void static_value(void *f,void *out){
 *static_cast<int*>(out)=f==&success_field?1:f==&bag_field?2:f==&limit_field?3:f==&unopened_field?5:4;
}
void read_value(void *o,void *f,void *out){
 if(o==&rpc){assert(f==h(H_GF_F_RPC_STICKERS));*static_cast<void**>(out)=&service;return;}
 if(o==&owned_sticker){assert(f==h(H_GF_F_STICKER_ID));*static_cast<void**>(out)=&sticker_id;return;}
 assert(o==&response_object&&f==&result_field);*static_cast<int*>(out)=result_code;
}
void *enum_fields(void *k,void **iter){
 assert(k==&enum_class);uintptr_t i=reinterpret_cast<uintptr_t>(*iter);
 void *fields[]={&success_field,&bag_field,&limit_field,&other_field,&unopened_field};
 if(i==5)return nullptr;*iter=reinterpret_cast<void*>(i+1);return fields[i];
}
const char *field_name(void *f){return f==&success_field?"Success":f==&bag_field?"ErrorPlayerBagFull":f==&limit_field?"ErrorPlayerLimitReached":f==&unopened_field?"ErrorPlayerHasUnopenedGift":"ErrorGiftDoesNotExist";}
int resolve_class(const PgrMetaClassQuery *q,PgrMetaClassResult *out){
 if(!strcmp(q->name,"String"))out->klass=&string_class;
 else if(!strcmp(q->name,"SendGiftOutProto")||!strcmp(q->name,"OpenGiftOutProto")||!strcmp(q->name,"CheckSendGiftOutProto"))out->klass=&response_class;
 else {assert(false&&"unexpected class resolution");return -1;}
 return 0;
}
void *lookup_method(void *k,const char *name,int n){
 if(k==&rpc_class){assert(!strcmp(name,"SendGift")&&n==5);return &send_method;}
 assert(k==&player_class&&!strcmp(name,"get_PlayerId")&&!n);return &player_method;
}
unsigned param_count(void *m){if(m==&send_method)return 5;assert(m==&player_method);return 0;}
void *invoke_method(void *m,void *o,void **args,void **ex){
 *ex=nullptr;++invocations;
 if(m==h(H_GF_M_INVENTORY)){assert(o==&service&&!*static_cast<uint8_t*>(args[0]));++scans;return &list;}
 if(m==h(H_GF_M_STICKER_COUNT)){assert(o==&list);boxed_count=2;return &boxed_count;}
 if(m==h(H_GF_M_STICKER_ITEM)){assert(o==&list);return *static_cast<int*>(args[0])?&owned_sticker:&empty_sticker;}
 if(m==h(H_GF_M_QUANTITY)){
  assert(o==&service);boxed_count=args[0]==&owned_sticker?stock:0;return &boxed_count;
 }
 if(m==h(H_GF_M_RESERVE)||m==h(H_GF_M_RETURN_STICKER)){
  assert(o==&service&&args[0]==&sticker_id&&*static_cast<int*>(args[1])==1);
  if(m==h(H_GF_M_RESERVE)){
   assert(stock>0&&reserved==returned);++reserved;
   if(fail_reserve)*ex=&service;
   if(revoke)options=0;
   if(stop_during_reserve)pgr_gift_batch_stop();
  }else{
   assert(returned<reserved);++returned;
   if(fail_return)*ex=&service;
  }
  return nullptr;
 }
 if(m==&send_method){
  assert(o==&rpc&&*static_cast<uint64_t*>(args[0])==7&&args[1]&&args[2]&&!*static_cast<bool*>(args[4]));
  attached=args[3]!=nullptr;++sends;
  assert(attached==(reserved>returned));
  if(attached)assert(args[3]==&owned_sticker);
  if(fail_send)*ex=&rpc;
  return &promise_object;
 }
 assert(m==&player_method&&o==&player_object);return &string_object;
}
const uint16_t *chars(void *o){assert(o==&string_object);static uint16_t buffer[64];assert(account.size()<64);for(size_t i=0;i<account.size();i++)buffer[i]=account[i];return buffer;}
int sample(PgrRuntimeTransportSample *out){*out={};out->snapshot_fresh=fresh;out->snapshot_seq=100+(changing?samples:0);++samples;return 0;}
int get_string(uint32_t slot,char *out,uint32_t cap,uint32_t *len){assert(slot==12&&config.size()<cap);*len=config.size();memcpy(out,config.data(),*len);return 0;}
int get_bool(uint32_t slot,int *out){assert(slot==12);*out=ready;return 0;}
int get_int(uint32_t slot,int32_t *out){assert(slot==2);*out=options;return 0;}
int emit(uint32_t op,const int64_t*,uint32_t n,const PgrRuntimeTransportString *s,uint32_t count){assert(op==19&&!n&&count==2);assert(std::string(s[0].ptr,s[0].len)=="gift-batch");events.emplace_back(s[1].ptr,s[1].len);return 0;}
int poll_result(void *p,uint32_t phase,uint64_t tid,PgrVgpResultsResult *out){assert(p==&promise_object&&phase==1&&tid==owner);++polls;*out={};if(poll_code==PGR_VR_DONE)out->value_handle=root_new(&response_object,0);return poll_code;}
int bootstrap(PgrBootBinding*){++bootstraps;return -1;}
PgrRuntimeTransportApi transport{};PgrVgpResultsApi results{};PgrMetaApi metadata{};PgrBootApi bootstrap_api{};
void clean(){session=Session{};assert(roots.empty()&&allocated==freed&&reserved==returned);}
void fixture(Stage stage=SEND){
 clean();events.clear();polls=invocations=0;fresh=ready=true;changing=false;samples=0;
 options=stock=reserved=returned=sends=scans=0;
 attached=fail_reserve=fail_send=fail_return=revoke=stop_during_reserve=false;
 config="G1|42|1|0|0";account="account-a";result_code=1;poll_code=PGR_VR_DONE;
 owner=gettid();finished_token=0;session.active=true;session.command={42,true,false,false};session.account=account;
 session.stage=stage;session.started=session.since=clock_ms();session.promise=Root(&promise_object);session.player=Root(&player_object);
}
}
extern "C" int il2cpp_string_length(void *o){if(o==&sticker_id)return 8;assert(o==&string_object);return account.size();}
extern "C" void *il2cpp_class_get_fields(void *k,void **iter){return enum_fields(k,iter);}
extern "C" const char *il2cpp_field_get_name(void *f){return field_name(f);}
extern "C" const void *pgrazor_runtime_transport_api(uint32_t v){assert(v==1);return &transport;}
extern "C" const void *pgrazor_vgp_results_api(uint32_t v){assert(v==1);return &results;}
extern "C" const void *pgrazor_runtime_metadata_api(uint32_t v){assert(v==1);return &metadata;}
extern "C" const void *pgrazor_runtime_bootstrap_api(uint32_t v){assert(v==1);return &bootstrap_api;}
extern "C" const void *pgrazor_incoming_gifts_api(uint32_t){return nullptr;}
extern "C" const void *pgrazor_outgoing_gifts_api(uint32_t){return nullptr;}
int main(){
 setup_stickers();
 transport.get_int=get_int;
 boot.runtime.object_unbox=reinterpret_cast<void*>(unbox);
 boot.runtime.string_new=reinterpret_cast<void*>(make_string);
 transport.sample=sample;transport.get_string=get_string;transport.get_bool=get_bool;transport.emit=emit;
 results.poll=poll_result;metadata.resolve_class=resolve_class;bootstrap_api.snapshot=bootstrap;
 boot.runtime.gchandle_new=reinterpret_cast<void*>(root_new);boot.runtime.gchandle_get_target=reinterpret_cast<void*>(root_get);boot.runtime.gchandle_free=reinterpret_cast<void*>(root_free);
 boot.runtime.object_get_class=reinterpret_cast<void*>(object_class);boot.runtime.field_get_value=reinterpret_cast<void*>(read_value);boot.runtime.field_static_get_value=reinterpret_cast<void*>(static_value);
 boot.runtime.runtime_invoke=reinterpret_cast<void*>(invoke_method);boot.runtime.string_chars=reinterpret_cast<void*>(chars);
 boot.meta.class_get_field_from_name=reinterpret_cast<void*>(lookup_field);boot.meta.field_get_type=reinterpret_cast<void*>(field_type);boot.meta.class_from_type=reinterpret_cast<void*>(type_class);boot.meta.field_get_flags=reinterpret_cast<void*>(flags);
 boot.meta.class_get_method_from_name=reinterpret_cast<void*>(lookup_method);boot.meta.method_get_param_count=reinterpret_cast<void*>(param_count);
 Command c;assert(parse("G1|42|1|0|0",11,c)&&c.token==42&&c.enabled&&!c.full_bag&&!c.pin);
 assert(parse("G1|42|1|1|1",11,c)&&c.full_bag&&c.pin);
 for(const char *s:{"G1|0|1|0|0","G1|42|2|0|0","G1|42|1|2|0","G1|42|1|0|2","G1|42|1|0","G1|42|1|0|1|1","G1|-1|1|0|0","G1|9223372036854775808|1|0|0","G1|42|1","G2|42|1|0|0"})assert(!parse(s,strlen(s),c));
 assert(permission().valid&&permission().allowed);fresh=false;assert(!permission().valid);fresh=true;changing=true;assert(!permission().valid);changing=false;ready=false;assert(permission().valid&&!permission().allowed);ready=true;
 fixture();poll_code=PGR_VR_PENDING;session.canceled=true;poll();assert(session.promise&&session.sent==0&&polls==1&&events.empty());
 session.timeouts=1;session.since=clock_ms()-20001;poll();assert(!session.active&&finished_token==42&&polls==2);assert(events.back().find("not retried")!=std::string::npos);
 pgr_gift_batch_tick(owner,nullptr);assert(polls==2&&bootstraps==0);clean();
 fixture();poll();assert(session.sent==1&&session.opened==0&&session.friend_cursor==1&&session.gift_cursor==1&&!session.promise);clean();
 fixture();result_code=4;poll();assert(session.sent==0&&session.skipped==1&&session.gift_cursor==1&&session.friend_cursor==1);clean();
 // One request without an answer skips that item and carries on; the second in a row ends the batch.
 fixture(OPEN);poll_code=PGR_VR_PENDING;session.since=clock_ms()-20001;poll();
 assert(session.active&&!session.promise&&session.open_cursor==1&&session.skipped==1&&session.timeouts==1&&events.back().find("No answer")!=std::string::npos);clean();
 fixture(UNPIN);session.command.pin=true;session.received.resize(1);session.received[0].postcard="card";poll_code=PGR_VR_PENDING;session.since=clock_ms()-20001;poll();
 assert(session.active&&session.stage==OPEN&&session.skipped==0&&session.received[0].postcard.empty());clean();
 fixture(OPEN);session.timeouts=1;poll();assert(session.timeouts==0);clean();
 // Checks are answered in parallel. "Unopened gift" answers stand and are counted in one line without names.
 const auto checks=[](int n){
  session.promise.reset();session.sendable={7};session.recipients={{"p1","n1","Ash"},{"p2","n2","Bo"}};session.next_check=2;
  for(int i=0;i<n;i++){Check c;c.index=size_t(i);c.since=clock_ms();c.promise=Root(&promise_object);session.checks.push_back(std::move(c));}
 };
 fixture(SEND_CHECK);checks(2);result_code=5;poll_checks();
 assert(polls==2&&session.checks[0].state==2&&session.checks[1].reason=="ErrorPlayerHasUnopenedGift"&&!session.checks[0].promise);
 send_step();assert(session.stage==OPEN&&session.skipped==2&&session.unopened==2&&session.sent==0&&session.checks.empty());
 assert(events.size()==2&&events[0].find("Skipped 2 (gift unopened)")!=std::string::npos&&events[0].find("Ash")==std::string::npos);clean();
 fixture(SEND_CHECK);checks(1);result_code=4;poll_checks();send_step();
 assert(session.skipped==1&&session.unopened==0&&events[0].find("Skipped Ash: ErrorGiftDoesNotExist")!=std::string::npos);clean();
 fixture(SEND_CHECK);checks(1);poll_checks();assert(session.checks[0].state==1);clean();
 // Start with an eligible friend. The batch owns sending even if manual auto-send is off.
 const auto eligible=[&](int mask=7,int available=1){
  fixture(SEND_CHECK);checks(1);session.rpc=Root(&rpc);options=mask;stock=available;
  poll_checks();assert(session.checks[0].state==1&&scans==0);
 };
 for(int mask:{0,3,4,7})for(int available:{0,1}){
  eligible(mask,available);send_step();
  bool expected=(mask&4)&&available;
  assert(sends==1&&attached==expected&&scans==int((mask&4)!=0)&&reserved==int(expected)&&!returned);
  assert(events.back().find(expected?"\"sticker\":true":"\"sticker\":false")!=std::string::npos);
  poll_code=PGR_VR_PENDING;poll();assert(!returned&&session.promise&&session.sent==0);
  poll_code=PGR_VR_DONE;poll();
  assert(session.sent==1&&session.stickered==unsigned(expected)&&returned==reserved);
  assert(events.back().find(expected?"\"stickered\":1":"\"stickered\":0")!=std::string::npos);clean();
 }
 // Inventory is checked for each recipient. The last sticker never gets reused.
 eligible();send_step();poll();stock=0;
 session.sendable.push_back(7);Check second;second.index=1;second.state=1;session.checks.push_back(std::move(second));
 send_step();assert(!attached&&sends==2&&scans==2);poll();assert(session.sent==2&&session.stickered==1);clean();
 eligible();revoke=true;send_step();assert(!attached&&returned==1);poll();clean();
 eligible();send_step();result_code=4;poll();assert(returned==1&&session.skipped==1&&!session.stickered);clean();
 eligible();send_step();poll_code=PGR_VR_PENDING;session.since=clock_ms()-20001;poll();
 assert(returned==1&&session.skipped==1&&!session.stickered&&!session.promise);clean();
 eligible();send_step();pgr_gift_batch_stop();pgr_gift_batch_stop();assert(returned==1&&!session.active);clean();
 eligible();send_step();account="other";pgr_gift_batch_tick(owner,md);assert(returned==1&&!session.active);clean();
 eligible();send_step();poll_code=PGR_VR_REJECTED;pgr_gift_batch_tick(owner,md);
 assert(returned==1&&sends==1&&!session.active);clean();
 eligible();fail_reserve=true;pgr_gift_batch_tick(owner,md);assert(!sends&&returned==1&&!session.active);clean();
 eligible();fail_send=true;pgr_gift_batch_tick(owner,md);assert(sends==1&&returned==1&&!session.active);clean();
 eligible();send_step();fail_return=true;pgr_gift_batch_tick(owner,md);
 assert(returned==1&&sends==1&&!session.active&&events.back().find("\"phase\":\"error\"")!=std::string::npos);
 assert(events.back().find("\"sent\":1")!=std::string::npos&&events.back().find("\"stickered\":1")!=std::string::npos);
 pgr_gift_batch_tick(owner,md);assert(sends==1&&returned==1);clean();
 eligible();stop_during_reserve=true;pgr_gift_batch_tick(owner,md);
 assert(reserved==1&&returned==1&&!sends&&!session.active);clean();
 eligible();bindings.optional[OPT_GIFTS]=PGR_SHARED_OPT_UNAVAILABLE;pgr_gift_batch_tick(owner,md);
 assert(!sends&&!scans&&!session.active);bindings.optional[OPT_GIFTS]=PGR_SHARED_OPT_AVAILABLE;clean();
 eligible();options=8;assert(!permission().valid);clean();
 // A check without an answer skips that friend; two in a row end the batch.
 fixture(SEND_CHECK);checks(1);poll_code=PGR_VR_PENDING;poll_checks();assert(session.checks[0].state==0&&session.checks[0].promise);
 session.checks[0].since=clock_ms()-20001;poll_checks();assert(session.checks[0].state==3);
 send_step();assert(session.active&&session.stage==OPEN&&session.skipped==1&&session.timeouts==1);clean();
 fixture(SEND_CHECK);checks(2);poll_code=PGR_VR_REJECTED;poll_checks();send_step();
 assert(!session.active&&finished_token==42&&events.back().find("not retried")!=std::string::npos);clean();
 for(int code:{2,3}){fixture(OPEN);result_code=code;poll();assert(!session.active&&finished_token==42);assert(events.back().find("\"opened\":0,\"skipped\":1")!=std::string::npos);clean();}
 // With pinning on, the opening limit only stops opening: remaining postcards are still pinned.
 fixture(OPEN);session.command.pin=true;result_code=3;poll();assert(session.active&&session.open_off&&session.open_cursor==1&&session.skipped==1);
 assert(events.back().find("pinning the remaining")!=std::string::npos);clean();
 // A rejected pin request skips that postcard instead of ending the batch; three in a row stop pinning only.
 fixture(PIN);session.command.pin=true;session.received.resize(1);poll_code=PGR_VR_REJECTED;poll();
 assert(session.active&&session.stage==OPEN&&session.pin_failures==1&&!session.pin_off&&events.back().find("request rejected")!=std::string::npos);
 for(int i=0;i<2;++i){session.stage=PIN;session.promise=Root(&promise_object);poll();}
 assert(session.active&&session.pin_off&&events.back().find("Pinning stopped")!=std::string::npos);clean();
 fixture(UNPIN);session.command.pin=true;session.received.resize(1);session.received[0].postcard="card";poll_code=PGR_VR_REJECTED;poll();
 assert(session.active&&session.stage==OPEN&&session.received[0].postcard.empty());clean();
 fixture();session.canceled=true;poll();assert(!session.active&&events.back().find("\"sent\":1")!=std::string::npos);clean();
 fixture();poll_code=PGR_VR_REJECTED;pgr_gift_batch_tick(owner,nullptr);assert(!session.active&&polls==1&&events.back().find("without retry")!=std::string::npos);clean();
 fixture();account="account-b";pgr_gift_batch_tick(owner,nullptr);assert(!session.active&&polls==0&&events.back().find("Account changed")!=std::string::npos);clean();
 fixture();session.promise.reset();session.canceled=true;pgr_gift_batch_tick(owner,nullptr);assert(!session.active&&polls==0);clean();
 // Exercise the actual submission guard: cancellation and command replacement must
 // fail before any managed request (or even account lookup) is invoked.
 fixture();session.promise.reset();session.canceled=true;
 bool blocked=false;try{submit(SEND,&response_object,"SendGift",5);}catch(const Failure&){blocked=true;}
 assert(blocked&&invocations==0&&!session.promise);clean();
 fixture();session.promise.reset();config="G1|99|1|0|0";blocked=false;
 try{submit(OPEN,&response_object,"OpenGift",3);}catch(const Failure&){blocked=true;}
 assert(blocked&&invocations==0&&!session.promise);clean();
 config="G1|43|0|0|0";events.clear();pgr_gift_batch_tick(owner,nullptr);assert(finished_token==43&&events.size()==1&&bootstraps==0);pgr_gift_batch_tick(owner,nullptr);assert(events.size()==1);clean();
 std::puts("PASS: gift batch parsing, sticker choice, depletion, reservation cleanup, permission, cancellation, account change, outcome counters, limits, pin-only continuation and no replay");
}
