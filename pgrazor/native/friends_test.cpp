// Standalone host/NDK fixture: compile this TU alone with -ldl -rdynamic.
// -rdynamic exposes the fake IL2CPP exports used by production dlsym.
// Never link or package this fixture into libpgrazor.
#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <map>
#include "friends.cpp"

namespace {
std::map<uintptr_t,void*> roots;
uintptr_t next_root=1;
unsigned allocated=0,freed=0,polls=0,invocations=0;
struct Str {std::string s;};
int promise_object,response_object,player_object,service_object;
int response_class,enum_class,string_class,player_class,service_class;
int result_field,code_field,formed_field,success_field,error_field,player_method,friend_method;
int enum_type,string_type,bool_type;
Str account{"account-a"},code_text{"123456789012"};
std::string response_name="GetFriendCodeOutProto";
int result_code=1,poll_code=PGR_VR_DONE;bool formed=false;
bool fresh=true,ready=true;
std::string config="F1|42|1|1|";
std::vector<std::string> events;
uintptr_t root_new(void *p,int pin){assert(p&&!pin);auto h=next_root++;roots[h]=p;++allocated;return h;}
void *root_get(uintptr_t h){assert(roots.count(h));return roots.at(h);}
void root_free(uintptr_t h){assert(roots.erase(h)==1);++freed;}
void *object_class(void *p){
 if(p==&response_object)return &response_class;
 if(p==&player_object)return &player_class;
 if(p==&service_object)return &service_class;
 if(p==&account||p==&code_text)return &string_class;
 assert(false&&"unexpected managed object");return nullptr;
}
void *lookup_field(void *k,const char *name){
 if(k==&response_class&&!strcmp(name,"result_"))return &result_field;
 if(k==&response_class&&!strcmp(name,"friendCode_"))return &code_field;
 if(k==&response_class&&!strcmp(name,"newFriendshipFormed_"))return &formed_field;
 assert(false&&"unexpected field lookup");return nullptr;
}
void *field_type(void *f){return f==&result_field?(void*)&enum_type:f==&code_field?(void*)&string_type:(void*)&bool_type;}
char *type_name(void *t){return strdup(t==&string_type?"System.String":t==&bool_type?"System.Boolean":"Result");}
void *type_class(void *t){assert(t==&enum_type);return &enum_class;}
int flags(void *f){return f==&success_field||f==&error_field?0x8050:0;}
void static_value(void *f,void *out){*static_cast<int*>(out)=f==&success_field?1:7;}
void read_value(void *o,void *f,void *out){
 assert(o==&response_object);
 if(f==&result_field)*static_cast<int*>(out)=result_code;
 else if(f==&code_field)*static_cast<void**>(out)=&code_text;
 else *static_cast<bool*>(out)=formed;
}
void *enum_fields(void *k,void **iter){
 assert(k==&enum_class);uintptr_t i=reinterpret_cast<uintptr_t>(*iter);
 void *fields[]={&success_field,&error_field};if(i==2)return nullptr;*iter=reinterpret_cast<void*>(i+1);return fields[i];
}
const char *field_name(void *f){return f==&success_field?"Success":"ErrorRequestLimitReached";}
int resolve_class(const PgrMetaClassQuery *q,PgrMetaClassResult *out){
 if(!strcmp(q->name,"String"))out->klass=&string_class;else {assert(false&&"unexpected class resolution");return -1;}
 return 0;
}
void *lookup_method(void *k,const char *name,int n){
 if(k==&player_class&&!strcmp(name,"get_PlayerId")&&!n)return &player_method;
 if(k==&service_class)return &friend_method;
 assert(false&&"unexpected method lookup");return nullptr;
}
unsigned param_count(void *m){return m==&player_method?0:unsigned(m==&friend_method?1:0);}
void *invoke_method(void *m,void *o,void **,void **ex){*ex=nullptr;++invocations;if(m==&player_method){assert(o==&player_object);return &account;}return &promise_object;}
const uint16_t *chars(void *o){static uint16_t buffer[64];auto &s=static_cast<Str*>(o)->s;assert(s.size()<64);for(size_t i=0;i<s.size();i++)buffer[i]=s[i];return buffer;}
int sample(PgrRuntimeTransportSample *out){*out={};out->snapshot_fresh=fresh;out->snapshot_seq=100;return 0;}
int get_string(uint32_t slot,char *out,uint32_t cap,uint32_t *len){assert(slot==12&&config.size()<cap);*len=config.size();memcpy(out,config.data(),*len);return 0;}
int get_bool(uint32_t slot,int *out){assert(slot==12);*out=ready;return 0;}
int emit(uint32_t op,const int64_t*,uint32_t n,const PgrRuntimeTransportString *s,uint32_t count){assert(op==19&&!n&&count==2);assert(std::string(s[0].ptr,s[0].len)=="friends");events.emplace_back(s[1].ptr,s[1].len);return 0;}
int poll_result(void *p,uint32_t phase,uint64_t tid,PgrVgpResultsResult *out){assert(p==&promise_object&&phase==1&&tid==owner);++polls;*out={};if(poll_code==PGR_VR_DONE)out->value_handle=root_new(&response_object,0);return poll_code;}
int bootstrap(PgrBootBinding*){return -1;}
PgrRuntimeTransportApi transport{};PgrVgpResultsApi results{};PgrMetaApi metadata{};PgrBootApi bootstrap_api{};
void clean(){session=Session{};assert(roots.empty()&&allocated==freed);}
void fixture(Stage stage,const char *command){
 clean();events.clear();polls=invocations=0;fresh=ready=true;result_code=1;poll_code=PGR_VR_DONE;formed=false;
 config=command;owner=gettid();finished_token=0;Command c;assert(parse(command,strlen(command),c));
 session.active=true;session.command=c;session.account="account-a";session.stage=stage;session.started=session.since=clock_ms();
 session.promise=Root(&promise_object);session.player=Root(&player_object);session.friends=Root(&service_object);
}
bool has(const std::string &s){return events.back().find(s)!=std::string::npos;}
}
extern "C" int il2cpp_string_length(void *o){return int(static_cast<Str*>(o)->s.size());}
extern "C" void *il2cpp_class_get_fields(void *k,void **iter){return enum_fields(k,iter);}
extern "C" const char *il2cpp_field_get_name(void *f){return field_name(f);}
extern "C" const char *il2cpp_class_get_name(void *k){assert(k==&response_class);return response_name.c_str();}
extern "C" const void *pgrazor_runtime_transport_api(uint32_t v){assert(v==1);return &transport;}
extern "C" const void *pgrazor_vgp_results_api(uint32_t v){assert(v==1);return &results;}
extern "C" const void *pgrazor_runtime_metadata_api(uint32_t v){assert(v==1);return &metadata;}
extern "C" const void *pgrazor_runtime_bootstrap_api(uint32_t v){assert(v==1);return &bootstrap_api;}
int run();
int main(){try{return run();}catch(const Failure &e){std::fprintf(stderr,"FAIL at %s\n",e.where);std::_Exit(1);}}
int run(){
 transport.sample=sample;transport.get_string=get_string;transport.get_bool=get_bool;transport.emit=emit;
 results.poll=poll_result;metadata.resolve_class=resolve_class;bootstrap_api.snapshot=bootstrap;
 boot.runtime.gchandle_new=reinterpret_cast<void*>(root_new);boot.runtime.gchandle_get_target=reinterpret_cast<void*>(root_get);boot.runtime.gchandle_free=reinterpret_cast<void*>(root_free);
 boot.runtime.object_get_class=reinterpret_cast<void*>(object_class);boot.runtime.field_get_value=reinterpret_cast<void*>(read_value);boot.runtime.field_static_get_value=reinterpret_cast<void*>(static_value);
 boot.runtime.runtime_invoke=reinterpret_cast<void*>(invoke_method);boot.runtime.string_chars=reinterpret_cast<void*>(chars);
 boot.meta.class_get_field_from_name=reinterpret_cast<void*>(lookup_field);boot.meta.field_get_type=reinterpret_cast<void*>(field_type);boot.meta.class_from_type=reinterpret_cast<void*>(type_class);boot.meta.field_get_flags=reinterpret_cast<void*>(flags);
 boot.meta.type_get_name=reinterpret_cast<void*>(type_name);boot.meta.mem_free=reinterpret_cast<void*>(free);
 boot.meta.class_get_method_from_name=reinterpret_cast<void*>(lookup_method);boot.meta.method_get_param_count=reinterpret_cast<void*>(param_count);
 Command c;
 assert(parse("F1|42|1|1|",10,c)&&c.token==42&&c.enabled&&c.op==1&&c.arg.empty());
 assert(parse("F1|42|1|2|012345678901",22,c)&&c.op==2&&c.arg=="012345678901");
 assert(parse("F1|42|0|3|25",12,c)&&!c.enabled&&c.op==3&&c.arg=="25");
 assert(parse("F1|42|1|4|",10,c)&&c.op==4&&c.arg.empty());
 assert(parse("F1|42|1|5|E:y4mf+/x=_-",22,c)&&c.op==5&&c.arg=="E:y4mf+/x=_-");
 for(const char *s:{"F1|42|1|4|x","F1|42|1|5|","F1|42|1|5|bad id","F1|42|1|5|a,b","F1|42|1|5|a;b","F1|42|1|6|","F1|42|1|0|",
  "F1|0|1|1|","F1|42|2|1|","F1|42|1|1|5","F1|42|1|2|12345678901","F1|42|1|2|1234567890123","F1|42|1|2|12345678901a",
  "F1|42|1|3|0","F1|42|1|3|101","F1|42|1|3|","F1|42|1|2","F2|42|1|1|","F1|42|1|2|123456789012|1","F1|-1|1|1|","F1|042|1|1|"})assert(!parse(s,strlen(s),c));
 assert(permission().valid&&permission().allowed);fresh=false;assert(!permission().valid);fresh=true;ready=false;assert(permission().valid&&!permission().allowed);ready=true;
 // Prune: preserve both observed ID formats and the longest scan result through the reply.
 const std::string prefix="F1|123456789012345678|1|5|";
 for(const auto &id:{"E:"+std::string(43,'A')+"=","E:"+std::string(62,'B')+"+/","E:"+std::string(kMaxFriendString-2,'C')}){
  const auto wire=prefix+id;
  fixture(REMOVE_WAIT,wire.c_str());
  auto p=permission();
  assert(p.valid&&p.allowed&&p.command.op==REMOVE&&p.command.arg==id);
  response_name="RemoveFriendOutProto";poll();
  assert(!session.active&&has("\"result\":\"Success\"")&&has("\"code\":\""+id+"\""));clean();
 }
 const auto oversized=prefix+std::string(kMaxFriendString+1,'X');
 assert(!parse(oversized.data(),oversized.size(),c));
 // Own code: a successful read reports the 12-digit code.
 fixture(MY_CODE_WAIT,"F1|42|1|1|");response_name="GetFriendCodeOutProto";poll();
 assert(!session.active&&finished_token==42&&has("\"code\":\"123456789012\"")&&has("\"result\":\"Success\"")&&has("\"phase\":\"done\""));clean();
 fixture(MY_CODE_WAIT,"F1|42|1|1|");code_text.s="12345";poll();assert(!session.active&&has("\"result\":\"NoCode\""));code_text.s="123456789012";clean();
 // Send: the game's result name is reported for the code that was asked for.
 fixture(SEND,"F1|43|1|2|111122223333");response_name="SendFriendInviteOutProto";poll();
 assert(!session.active&&finished_token==43&&has("\"code\":\"111122223333\"")&&has("\"result\":\"Success\"")&&has("Friend request sent"));clean();
 fixture(SEND,"F1|43|1|2|111122223333");result_code=7;poll();assert(has("\"result\":\"ErrorRequestLimitReached\"")&&has("not sent"));clean();
 fixture(SEND,"F1|43|1|2|111122223333");result_code=7;formed=true;poll();assert(has("\"result\":\"FriendshipFormed\""));clean();
 // A response of the wrong type stops without retrying.
 fixture(SEND,"F1|43|1|2|111122223333");response_name="OpenGiftOutProto";pgr_friends_tick(owner,nullptr);assert(!session.active&&has("\"phase\":\"error\""));clean();
 // Accepting: a rejected request counts as failed and the run goes on.
 fixture(ACCEPT,"F1|44|1|3|5");session.invites.resize(2);poll_code=PGR_VR_REJECTED;poll();
 assert(session.active&&session.failed==1&&session.cursor==1&&!session.promise);clean();
 fixture(ACCEPT,"F1|44|1|3|5");session.invites.resize(2);response_name="AcceptFriendInviteOutProto";poll();assert(session.active&&session.accepted==1&&session.cursor==1);clean();
 // Timeout, rejection and cancellation.
 fixture(FIND,"F1|45|1|2|111122223333");poll_code=PGR_VR_PENDING;poll();assert(session.active&&polls==1&&events.empty());
 session.since=clock_ms()-20001;poll();assert(!session.active&&finished_token==45&&has("not retried"));clean();
 fixture(FIND,"F1|45|1|2|111122223333");poll_code=PGR_VR_REJECTED;pgr_friends_tick(owner,nullptr);assert(!session.active&&has("\"phase\":\"error\""));clean();
 fixture(FIND,"F1|45|1|2|111122223333");account.s="account-b";pgr_friends_tick(owner,nullptr);assert(!session.active&&polls==0&&has("Account changed"));account.s="account-a";clean();
 fixture(SEND,"F1|46|1|2|111122223333");session.promise.reset();session.canceled=true;bool blocked=false;
 try{submit(SEND,"SendFriendRequest",2);}catch(const Failure&){blocked=true;}assert(blocked&&invocations==0&&!session.promise);clean();
 fixture(SEND,"F1|46|1|2|111122223333");session.promise.reset();config="F1|47|1|2|111122223333";blocked=false;
 try{submit(SEND,"SendFriendRequest",2);}catch(const Failure&){blocked=true;}assert(blocked&&invocations==0);clean();
 // A stopped command is acknowledged once and never replayed.
 config="F1|48|0|1|";events.clear();pgr_friends_tick(owner,nullptr);assert(finished_token==48&&events.size()==1&&has("\"phase\":\"stopped\""));
 pgr_friends_tick(owner,nullptr);assert(events.size()==1);clean();
 std::puts("PASS: friends parsing, permission, own code, send results, accept counting, timeout, cancellation, account change and no replay");std::fflush(stdout);return 0;
}
