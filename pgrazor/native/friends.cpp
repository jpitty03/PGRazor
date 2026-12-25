#include "friends.h"
#include "scene_cache.h"
#include "shared_metadata.h"
#include "runtime_bootstrap.h"
#include "runtime_transport.h"
#include "vgp_results.h"
#include <dlfcn.h>
#include <unistd.h>
#include <time.h>
#include <cstring>
#include <map>
#include <string>
#include <vector>
#include <utility>
#include <algorithm>

// Friend actions through the game's own friend service (FriendsRpcService), the calls its friend screens
// make: GetMyFriendCode, FindPlayer + SendFriendRequest (the "add by friend code" screen), and
// GetIncomingFriendRequests + AcceptFriendRequest. No hooks, no UI clicks, no raw RPC. Each command is one
// action; Java (Friends.java) keeps the queue and the pause between requests.
namespace {
using namespace pgr_shared_meta;

struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(void *p){require(p,"missing runtime export");return reinterpret_cast<F>(p);}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
uint64_t owner=0,finished_token=0;
uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
struct Root {
 uintptr_t h=0;
 Root()=default;explicit Root(void *v){if(v){h=fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(v,0);require(h,"GC root");}}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;
 Root(Root &&r) noexcept:h(r.h){r.h=0;}
 Root& operator=(Root &&r) noexcept {if(this!=&r){reset();h=r.h;r.h=0;}return *this;}
 ~Root(){reset();}void reset(){if(h){fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);h=0;}}
 void *get()const{return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
 explicit operator bool()const{return get()!=nullptr;}
};
void *klass(void *o){require(o,"null object");return fn<void*(*)(void*)>(boot.runtime.object_get_class)(o);}
void *cls(const char *ns,const char *name){
 static std::map<std::string,void*> cache;std::string key=std::string(ns)+"."+name;auto it=cache.find(key);if(it!=cache.end())return it->second;
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api,"metadata API");
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space=ns;q.name=name;q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult out{};require(api->resolve_class(&q,&out)==0,name);return cache[key]=const_cast<void*>(out.klass);
}
std::string class_name(void *o){const char *n=fn<const char*(*)(void*)>(exp("class_get_name"))(klass(o));return n?n:"";}
std::string typename_of(void *type){char *p=fn<char*(*)(void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
void *field_info(void *k,const char *name,const char *type){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);
 auto ft=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);require(typename_of(ft)==type,name);
 require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),"instance field required");return f;
}
template<class T>T field(void *o,const char *name,const char *type){T value{};auto f=field_info(klass(o),name,type);fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&value);return value;}
void *method(void *k,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);require(fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==unsigned(count),name);return m;}
// The game's exception text for the last managed call that threw (shown with "managed call failed").
std::string managed_detail;
void *invoke(void *m,void *o,void **args=nullptr){
 void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);
 if(ex){
  const char *name=fn<const char*(*)(void*)>(boot.meta.method_get_name)(m);char detail[384]{};
  if(auto format=reinterpret_cast<void(*)(void*,char*,int)>(dlsym(boot.handle,"il2cpp_format_exception")))format(ex,detail,sizeof(detail));
  managed_detail=std::string(name?name:"?")+": "+(detail[0]?detail:"managed exception");
  throw Failure{"managed call failed"};
 }
 return v;
}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(klass(o),name,n),o,args);}
template<class T>T boxed(void *o,const char *type){require(o&&typename_of(fn<void*(*)(void*)>(boot.meta.class_get_type)(klass(o)))==type,type);T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");memcpy(&v,p,sizeof(v));return v;}
// A player ID read during a scan must also fit in a removal command, including its E: prefix.
constexpr int kMaxFriendString=512;
std::string string(void *o){if(!o)return {};require(klass(o)==cls("System","String"),"string identity");int n=fn<int(*)(void*)>(exp("string_length"))(o);require(n>=0&&n<=kMaxFriendString,"string bound");auto p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(o);std::string s;for(int i=0;i<n;i++){if(p[i]>127)return "<non-ascii>";s+=char(p[i]);}return s;}
Root text(const std::string &s){return Root(fn<void*(*)(const char*)>(boot.runtime.string_new)(s.c_str()));}
void *h(unsigned id){return const_cast<void*>(md->opt_handles[id]);}
Root type_object(void *k){return Root(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k)));}
Root resolve(const char *ns,const char *name){
 Root map(pgr_scene_map(h(H_IL_MAP),h(H_IL_FIND_M)));if(!map)return {};
 Root container(invoke(h(H_IL_CONTAINER_M),map.get()));if(!container)return {};
 Root target=type_object(cls(ns,name));void *args[]={target.get()};return Root(invoke(h(H_IL_RESOLVE_M),container.get(),args));
}
Root reference(void *o,const char *name){
 auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);
 auto k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 require(k&&!fn<bool(*)(void*)>(boot.meta.class_is_valuetype)(k),"reference field");
 void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return Root(v);
}
// Name of the enum literal held in o.<name> (the protos' result_ codes).
std::string enum_name(void *o,const char *name){
 auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);
 auto k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 int value=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&value);void *iter=nullptr;
 while(auto ef=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(k,&iter)){
  if((fn<int(*)(void*)>(boot.meta.field_get_flags)(ef)&0x8050)!=0x8050)continue;
  int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(ef,&n);
  if(n==value)return fn<const char*(*)(void*)>(exp("field_get_name"))(ef);
 }return "Result"+std::to_string(value);
}
bool success(const std::string &name){
 if(name.size()!=7)return false;const char *s="success";for(size_t i=0;i<7;i++)if((name[i]|0x20)!=s[i])return false;return true;
}
void *virtual_call(Root &o,void *m,void **args=nullptr){void *v=fn<void*(*)(void*,void*)>(exp("object_get_virtual_method"))(o.get(),m);require(v,"virtual method");return invoke(v,o.get(),args);}
Root enumerate(Root &items){return Root(virtual_call(items,method(cls("System.Collections","IEnumerable"),"GetEnumerator",0)));}
bool move(Root &it){return boxed<bool>(virtual_call(it,h(H_INC_M_MOVE)),"System.Boolean");}
Root current(Root &it){return Root(virtual_call(it,h(H_INC_M_CURRENT)));}

// F1|token|enabled|op|arg. op 1: this account's friend code (arg empty). op 2: send a friend request to the
// 12-digit code in arg. op 3: accept up to arg (1..100) incoming friend requests. op 4: list friends with
// their details, for Prune (arg empty). op 5: remove the friend whose player id is arg.
enum Op {MY_CODE=1,ADD=2,ACCEPT_ALL=3,LIST=4,REMOVE=5};
constexpr size_t kMaxTokenDigits=18;
struct Command {uint64_t token=0;bool enabled=false;int op=0;std::string arg;};
bool digits(const char *s,size_t n){if(!n)return false;for(size_t i=0;i<n;i++)if(s[i]<'0'||s[i]>'9')return false;return true;}
bool parse(const char *s,size_t n,Command &out){
 if(n<10||memcmp(s,"F1|",3))return false;
 std::vector<std::pair<size_t,size_t>> parts;size_t start=3;
 for(size_t i=3;i<=n;i++)if(i==n||s[i]=='|'){parts.emplace_back(start,i-start);start=i+1;}
 if(parts.size()!=4)return false;
 auto part=[&](int i){return std::string(s+parts[i].first,parts[i].second);};
 std::string token=part(0),enabled=part(1),op=part(2),arg=part(3);
 if(!digits(token.data(),token.size())||token.size()>kMaxTokenDigits||token[0]=='0')return false;
 if(enabled!="0"&&enabled!="1")return false;
 if(op.size()!=1||op[0]<'1'||op[0]>'5')return false;
 Command c;c.token=std::stoull(token);c.enabled=enabled=="1";c.op=op[0]-'0';c.arg=arg;
 if((c.op==MY_CODE||c.op==LIST)&&!arg.empty())return false;
 if(c.op==REMOVE){
  if(arg.empty()||arg.size()>kMaxFriendString)return false;
  // Player ids are prefixed base64 ("E:y4mf…+…="): letters, digits and :+/=-_ only.
  for(char ch:arg)if(!((ch>='0'&&ch<='9')||(ch>='a'&&ch<='z')||(ch>='A'&&ch<='Z')||(ch&&strchr(":+/=-_",ch))))return false;
 }
 if(c.op==ADD&&(arg.size()!=12||!digits(arg.data(),arg.size())))return false;
 if(c.op==ACCEPT_ALL&&(arg.empty()||arg.size()>3||!digits(arg.data(),arg.size())||arg[0]=='0'||std::stoi(arg)>100))return false;
 out=c;return true;
}
struct Permission {Command command;bool valid=false,allowed=false;};
Permission permission(){
 Permission p;auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));if(!tr)return p;
 PgrRuntimeTransportSample a{},z{};if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return p;
 char s[sizeof("F1||1|5|")+kMaxTokenDigits+kMaxFriendString]{}; // sizeof includes the terminator
 uint32_t n=0;int ready=0;
 if(tr->get_string(12,s,sizeof(s),&n)||n>=sizeof(s)||!parse(s,n,p.command))return p;
 tr->get_bool(12,&ready);
 if(tr->sample(&z)||!z.snapshot_fresh||z.fault||a.snapshot_seq!=z.snapshot_seq)return p;
 p.valid=true;p.allowed=ready==1;return p;
}
struct Invite {std::string id,nia,name;};
// One friend for Prune. level / last: the game's FriendshipLevelMilestone / LastPlayedDateRange names ("" unknown).
struct Row {std::string id,name,level,last;int64_t created=0;bool lucky=false,nick=false,detailed=false;};
enum Stage {IDLE,MY_CODE_WAIT,FIND,SEND,INCOMING,ACCEPT,LIST_WAIT,DETAILS,DETAILS_WAIT,DETAILS_READ,REMOVE_WAIT};
constexpr unsigned kDetailsReads=9;     // reads of one details list, 600 ms apart, while the game fills it in
constexpr size_t kDetailsChunk=25;
struct Session {
 Command command;bool active=false,canceled=false;std::string account;
 Root player,friends,promise;Stage stage=IDLE;uint64_t since=0,next=0,started=0;
 std::string player_id,name;std::vector<Invite> invites;size_t cursor=0;unsigned accepted=0,failed=0;
 std::vector<Row> rows;
 unsigned details_retries=0;  // re-requests of one details chunk whose list changed while read
 Root details;unsigned details_reads=0;  // the game's list for the current chunk, and how often it was read
};
Session session;bool busy=false;
std::string quote(const std::string &s){std::string out="\"";for(unsigned char c:s){if(c=='"'||c=='\\')out+='\\';if(c>=32)out+=char(c);}return out+'"';}
// result: the game's own result name (Success, or its error literal) or one of ours (AlreadyFriends, ...).
void event(const char *phase,const std::string &result,const std::string &message,const std::string &code="",const std::string &extra=""){
 auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));if(!tr)return;
 std::string json="{\"kind\":\"friends\",\"token\":"+quote(std::to_string(session.command.token))+",\"phase\":"+quote(phase)+",\"op\":"+std::to_string(session.command.op)
  +",\"code\":"+quote(code)+",\"result\":"+quote(result)+",\"name\":"+quote(session.name)+",\"message\":"+quote(message)
  +",\"accepted\":"+std::to_string(session.accepted)+",\"failed\":"+std::to_string(session.failed)+extra+"}";
 PgrRuntimeTransportString strings[]={{"friends",7},{json.c_str(),uint32_t(json.size())}};
 if(tr->emit(19,nullptr,0,strings,2))session.canceled=true;
}
void finish(const char *phase,const std::string &result,const std::string &message,const std::string &code=""){
 event(phase,result,message,code.empty()&&(session.command.op==ADD||session.command.op==REMOVE)?session.command.arg:code);finished_token=session.command.token;session=Session{};
}
void check_permission(){
 auto p=permission();require(p.valid&&p.allowed&&p.command.enabled&&p.command.token==session.command.token&&!session.canceled,"Stopped before request");
 require(string(call(session.player.get(),"get_PlayerId"))==session.account,"Account changed; stopped");
}
void submit(Stage stage,const char *name,int n=0,void **args=nullptr){
 check_permission();session.stage=stage;session.since=clock_ms();
 session.promise=Root(call(session.friends.get(),name,n,args));require(bool(session.promise),"Request outcome unknown; not retried");
}
bool cached_friend(const std::string &id){
 try{Root s=text(id);void *args[]={s.get()};return boxed<bool>(call(session.friends.get(),"FriendIsCached",1,args),"System.Boolean");}catch(const Failure&){return false;}
}
bool request_pending(const std::string &id){
 try{
  Root set(call(session.friends.get(),"get_CachedOutgoingFriendRequests"));if(!set)return false;
  Root s=text(id);void *args[]={s.get()};return boxed<bool>(call(set.get(),"Contains",1,args),"System.Boolean");
 }catch(const Failure&){return false;}
}
void collect_invites(void *response){
 Root rows=reference(response,"invites_");if(!rows)return;
 Root it=enumerate(rows);unsigned n=0;unsigned cap=unsigned(std::stoi(session.command.arg));
 try{while(move(it)){
  require(++n<=1000,"Friend request bound");Root d=current(it);require(d&&class_name(d.get())=="IncomingFriendInviteDisplayProto","Friend request identity");
  Root invite=reference(d.get(),"invite_");if(!invite)continue;
  Invite v;v.id=string(field<void*>(invite.get(),"playerId_","System.String"));v.nia=string(field<void*>(invite.get(),"niaAccountId_","System.String"));
  Root player=reference(d.get(),"player_");if(player)v.name=string(field<void*>(player.get(),"codename_","System.String"));
  if(!v.id.empty()&&v.id!="<non-ascii>"&&session.invites.size()<cap)session.invites.push_back(v);
 }virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){try{virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){}throw;}
}
void collect_friends(Root &list){
 Root it=enumerate(list);unsigned n=0;
 try{while(move(it)){
  require(++n<=2000,"Friend list exceeded bound");Root f=current(it);require(f&&class_name(f.get())=="FriendProto","Friend identity");
  Row r;r.id=string(field<void*>(f.get(),"playerId_","System.String"));r.name=string(field<void*>(f.get(),"codename_","System.String"));
  r.created=field<int64_t>(f.get(),"createdMs_","System.Int64");
  if(!r.id.empty()&&r.id!="<non-ascii>"&&r.id!=session.account)session.rows.push_back(r);
 }virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){try{virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){}throw;}
}
// Friendship level, Lucky and nickname, read the way the friend screens do: through the game's
// ParsedFriendDetails built from the server's FriendDetailsProto. A friend it cannot parse keeps no level.
void friendship(void *details,Row &r){
 try{
  void *k=cls("Niantic.Holoholo.Social","ParsedFriendDetails");
  Root parsed(fn<void*(*)(void*)>(boot.runtime.object_new)(k));require(bool(parsed),"ParsedFriendDetails");
  void *args[]={details};invoke(method(k,".ctor",1),parsed.get(),args);
  Root data(call(parsed.get(),"get_FriendshipData"));if(!data)return;
  r.lucky=field<bool>(data.get(),"IsLucky","System.Boolean");
  r.nick=!string(field<void*>(data.get(),"Nickname","System.String")).empty();
  Root level=reference(data.get(),"FriendshipLevelData");if(level)r.level=enum_name(level.get(),"CurrentFriendshipMilestone");
 }catch(const Failure&){}
}
unsigned details_seen=0;  // entries in the last details list read (log only)
void collect_details(Root &list){
 // The game keeps adding to the returned List after the request completes (friends whose details were not
 // cached yet), so its enumerator throws "Collection was modified". A List is read by index instead, which
 // has no such check: whatever is there now is taken, and friends still missing stay undetailed.
 std::vector<Root> items;
 if(class_name(list.get())=="List`1"){
  int count=boxed<int32_t>(call(list.get(),"get_Count"),"System.Int32");
  require(count>=0&&count<=int(kDetailsChunk*2),"Friend details bound");
  void *item=method(klass(list.get()),"get_Item",1);
  for(int32_t i=0;i<count;i++){void *args[]={&i};items.emplace_back(invoke(item,list.get(),args));}
 }else{
  Root it=enumerate(list);unsigned n=0;
  try{while(move(it)){require(++n<=kDetailsChunk*2,"Friend details bound");items.push_back(current(it));}
   virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){try{virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){}throw;}
 }
 details_seen=unsigned(items.size());
 for(Root &d:items){
  if(!d)continue;
  require(class_name(d.get())=="FriendDetailsProto","Friend details identity");
  Root player=reference(d.get(),"player_");if(!player)continue;
  std::string id=string(field<void*>(player.get(),"playerId_","System.String"));
  for(auto &r:session.rows)if(r.id==id&&!r.detailed){
   r.detailed=true;r.last=enum_name(d.get(),"lastPlayedDateRange_");
   int64_t created=field<int64_t>(d.get(),"createdMs_","System.Int64");if(created>0)r.created=created;
   friendship(d.get(),r);break;
  }
 }
}
// Rows as one string field: id,name,createdMs,level,last,lucky,nick,detailed per friend, ';' between friends.
// Player ids, codenames and enum names hold no ',' or ';'.
std::string rows_field(size_t from,size_t to){
 std::string out;
 for(size_t i=from;i<to&&i<session.rows.size();i++){
  auto &r=session.rows[i];if(i>from)out+=";";
  out+=r.id+","+r.name+","+std::to_string(r.created)+","+r.level+","+r.last+","+(r.lucky?"1":"0")+","+(r.nick?"1":"0")+","+(r.detailed?"1":"0");
 }
 return ",\"rows\":"+quote(out);
}
// GetFriendDetails takes a List<string>: build one of the exact type its parameter names.
Root id_list(size_t from,size_t to){
 void *m=method(klass(session.friends.get()),"GetFriendDetails",2);
 void *type=fn<void*(*)(void*,unsigned)>(exp("method_get_param"))(m,0);require(type,"Friend id list type");
 void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(type);require(k,"Friend id list class");
 Root list(fn<void*(*)(void*)>(boot.runtime.object_new)(k));require(bool(list),"Friend id list");
 invoke(method(k,".ctor",0),list.get());
 void *add=method(k,"Add",1);
 for(size_t i=from;i<to;i++){Root id=text(session.rows[i].id);void *args[]={id.get()};invoke(add,list.get(),args);}
 return list;
}
void poll(){
 auto api=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));require(api,"Promise observer unavailable");
 PgrVgpResultsResult out{};int rc=api->poll(session.promise.get(),1,owner,&out);Root result;result.h=out.value_handle;
 if(!rc){if(clock_ms()-session.since>=20000)finish("error","Timeout","Request outcome unknown; not retried");return;}
 session.promise.reset();
 if(session.stage==ACCEPT&&!(rc==PGR_VR_DONE&&result)){
  ++session.failed;++session.cursor;session.next=clock_ms()+1500;event("running","Rejected","Friend request not accepted: request rejected");return;
 }
 require(rc==PGR_VR_DONE&&result,"Request failed; not retried");
 if(session.stage==LIST_WAIT){
  collect_friends(result);
  if(session.rows.empty()){finish("done","Success","No friends");return;}
  session.cursor=0;session.stage=DETAILS;session.next=clock_ms()+300;
  event("running","Found",std::to_string(session.rows.size())+" friends");return;
 }
 if(session.stage==DETAILS_WAIT){
  // The request completes before the game has filled the list in (friends whose details were not cached):
  // it is read now and again until this chunk is complete (DETAILS_READ).
  session.details=std::move(result);session.details_reads=0;session.stage=DETAILS_READ;session.next=0;return;
 }
 if(session.stage==REMOVE_WAIT){
  require(class_name(result.get())=="RemoveFriendOutProto","Remove response identity");
  std::string r=enum_name(result.get(),"result_");
  finish("done",r,success(r)?"Friend removed":"Friend not removed: "+r);return;
 }
 if(session.stage==MY_CODE_WAIT){
  require(class_name(result.get())=="GetFriendCodeOutProto","Friend code response identity");
  std::string r=enum_name(result.get(),"result_");std::string code=string(field<void*>(result.get(),"friendCode_","System.String"));
  if(!success(r)||code.size()!=12||!digits(code.data(),code.size())){finish("done",success(r)?"NoCode":r,"Friend code unavailable");return;}
  finish("done","Success","Friend code read",code);return;
 }
 if(session.stage==FIND){
  require(class_name(result.get())=="SearchPlayerOutProto","Player search response identity");
  std::string r=enum_name(result.get(),"result_");Root player=reference(result.get(),"player_");
  if(!success(r)||!player){finish("done",success(r)?"PlayerNotFound":r,"No player for that code");return;}
  session.player_id=string(field<void*>(player.get(),"playerId_","System.String"));
  session.name=string(field<void*>(player.get(),"codename_","System.String"));
  if(session.player_id.empty()||session.player_id=="<non-ascii>"){finish("done","PlayerNotFound","No player for that code");return;}
  if(session.player_id==session.account){finish("done","OwnCode","That is this account's own code");return;}
  if(cached_friend(session.player_id)){finish("done","AlreadyFriends","Already friends");return;}
  if(request_pending(session.player_id)){finish("done","AlreadySent","Friend request already sent");return;}
  session.next=clock_ms()+200;session.stage=SEND;return;
 }
 if(session.stage==SEND){
  require(class_name(result.get())=="SendFriendInviteOutProto","Friend request response identity");
  std::string r=enum_name(result.get(),"result_");
  bool formed=false;try{formed=field<bool>(result.get(),"newFriendshipFormed_","System.Boolean");}catch(const Failure&){}
  finish("done",formed?"FriendshipFormed":r,success(r)||formed?"Friend request sent":"Friend request not sent: "+r);return;
 }
 if(session.stage==INCOMING){
  require(class_name(result.get())=="GetIncomingFriendInvitesOutProto","Friend requests response identity");
  std::string r=enum_name(result.get(),"result_");if(!success(r)){finish("done",r,"Friend requests unavailable: "+r);return;}
  collect_invites(result.get());session.cursor=0;session.stage=ACCEPT;session.next=clock_ms()+500;
  event("running","Found",std::to_string(session.invites.size())+(session.invites.size()==1?" friend request":" friend requests"));return;
 }
 require(class_name(result.get())=="AcceptFriendInviteOutProto","Accept response identity");
 std::string r=enum_name(result.get(),"result_");
 if(success(r))++session.accepted;else ++session.failed;
 ++session.cursor;session.next=clock_ms()+1500;
 event("running",r,success(r)?"Friend request accepted":"Friend request not accepted: "+r);
}
void advance(){
 if(session.stage==IDLE){
  if(session.command.op==MY_CODE){bool force=false;void *args[]={&force};submit(MY_CODE_WAIT,"GetMyFriendCode",1,args);return;}
  if(session.command.op==ADD){Root code=text(session.command.arg);void *args[]={code.get()};submit(FIND,"FindPlayer",1,args);return;}
  if(session.command.op==LIST){submit(LIST_WAIT,"GetFriendsListWithCacheRefresh");return;}
  if(session.command.op==REMOVE){Root id=text(session.command.arg);void *args[]={id.get()};submit(REMOVE_WAIT,"RemoveFriend",1,args);return;}
  submit(INCOMING,"GetIncomingFriendRequests");return;
 }
 if(session.stage==DETAILS_READ){
  size_t from=session.cursor,to=std::min(session.rows.size(),from+kDetailsChunk);
  try{collect_details(session.details);}
  catch(const Failure&){
   // A list that is not a List is enumerated, which throws while the game is still changing it.
   if(managed_detail.find("Collection was modified")==std::string::npos)throw;
   managed_detail.clear();
   if(++session.details_reads<kDetailsReads){session.next=clock_ms()+600;return;}
   if(session.details_retries<3){
    ++session.details_retries;session.details.reset();session.stage=DETAILS;session.next=clock_ms()+1500;
    event("running","Retry","(retrying)");return;
   }
   throw Failure{"Friend details kept changing"};
  }
  size_t missing=0;for(size_t i=from;i<to;i++)if(!session.rows[i].detailed)++missing;
  if(missing&&++session.details_reads<kDetailsReads){session.next=clock_ms()+600;return;}
  session.details.reset();session.details_retries=0;
  event("running","Details",std::to_string(to)+"/"+std::to_string(session.rows.size()),"",
   ",\"seen\":"+std::to_string(details_seen)+",\"missing\":"+std::to_string(missing)+",\"reads\":"+std::to_string(session.details_reads)+rows_field(from,to));
  session.cursor=to;session.stage=DETAILS;session.next=clock_ms()+500;return;
 }
 if(session.stage==DETAILS){
  if(session.cursor>=session.rows.size()){finish("done","Success",std::to_string(session.rows.size())+" friends");return;}
  size_t to=std::min(session.rows.size(),session.cursor+kDetailsChunk);
  Root ids=id_list(session.cursor,to);bool online=false;void *args[]={ids.get(),&online};
  submit(DETAILS_WAIT,"GetFriendDetails",2,args);return;
 }
 if(session.stage==SEND){Root code=text(session.command.arg),id=text(session.player_id);void *args[]={code.get(),id.get()};submit(SEND,"SendFriendRequest",2,args);return;}
 if(session.stage==ACCEPT){
  if(session.cursor>=session.invites.size()){finish("done","Success",session.accepted==1?"Accepted 1 friend request":"Accepted "+std::to_string(session.accepted)+" friend requests");return;}
  auto &v=session.invites[session.cursor];session.name=v.name;
  Root id=text(v.id),nia=text(v.nia);void *args[]={id.get(),nia.get()};submit(ACCEPT,"AcceptFriendRequest",2,args);
 }
}
}
void pgr_friends_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 try{
  auto p=permission();
  if(!session.active){
   if(!p.valid||p.command.token==finished_token)return;
   session.command=p.command;
   if(!p.command.enabled||!p.allowed){finish("stopped","Stopped","Stopped before starting");return;}
   owner=tid;md=metadata;require(md,"Shared metadata unavailable");
   auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");
   session.active=true;session.started=clock_ms();
   session.player=resolve("Niantic.Holoholo","IPlayerService");require(bool(session.player),"Player service unavailable");
   session.account=string(call(session.player.get(),"get_PlayerId"));require(!session.account.empty(),"Account identity unavailable");
   session.friends=resolve("Niantic.Holoholo.Social","IFriendsRpcService");require(bool(session.friends),"Friend service unavailable");
   advance();return;
  }
  if(!p.valid||!p.allowed||!p.command.enabled||p.command.token!=session.command.token||clock_ms()-session.started>=600000)session.canceled=true;
  require(string(call(session.player.get(),"get_PlayerId"))==session.account,"Account changed; stopped");
  if(session.promise){poll();return;}
  if(session.canceled){finish("stopped","Stopped","Stopped");return;}
  if(clock_ms()<session.next)return;
  advance();
 }catch(const Failure &e){
  std::string why=e.where;
  if(why=="managed call failed"&&!managed_detail.empty())why+=" ("+managed_detail+")";
  managed_detail.clear();finish("error","Error",why);
 }catch(...){finish("error","Error","Friends stopped: native failure");}
}
void pgr_friends_stop(){
 if(owner&&owner!=uint64_t(gettid()))return;
 session.canceled=true;if(!busy&&session.active)finish("stopped","Stopped","Stopped");
}
