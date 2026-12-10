#include "trade.h"
#include "batch_evolution_policy.h"
#include "scene_cache.h"
#include "shared_metadata.h"
#include "runtime_bootstrap.h"
#include "runtime_transport.h"
#include "vgp_results.h"
#include <android/log.h>
#include <dlfcn.h>
#include <unistd.h>
#include <time.h>
#include <cstring>
#include <map>
#include <set>
#include <string>
#include <vector>
#include <utility>

// Trades with a friend through the game's own trade RPCs (OpenTrading, GetTrading, UpdateTrading,
// ConfirmTrading, CancelTrading), the calls its trade screens make, sent through its IRpcHandler. Both
// accounts are the user's own and only one is signed in at a time, so one STEP command takes the trade as
// far as this account can (open or join it, offer the next tagged Pokemon, confirm) and reports "wait" when
// it needs the other account; Java then switches accounts and sends STEP again there. CODE, ADD and ACCEPT
// make the two accounts friends first (friend code, request by code, accept that one request).
namespace {
using namespace pgr_shared_meta;

struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(void *p){require(p,"missing runtime export");return reinterpret_cast<F>(p);}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
uint64_t owner=0,finished_token=0;
uint64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
int64_t wall_ms(){timespec t{};clock_gettime(CLOCK_REALTIME,&t);return int64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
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
template<class T>void put(void *o,const char *name,const char *type,T value){auto f=field_info(klass(o),name,type);fn<void(*)(void*,void*,void*)>(boot.runtime.field_set_value)(o,f,&value);}
void put_object(void *o,const char *name,const char *type,void *value){auto f=field_info(klass(o),name,type);fn<void(*)(void*,void*,void*)>(exp("field_set_value_object"))(o,f,value);}
void *method(void *k,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);require(fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==unsigned(count),name);return m;}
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
std::string string(void *o){if(!o)return {};require(klass(o)==cls("System","String"),"string identity");int n=fn<int(*)(void*)>(exp("string_length"))(o);require(n>=0&&n<=512,"string bound");auto p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(o);std::string s;for(int i=0;i<n;i++){if(p[i]>127)return "<non-ascii>";s+=char(p[i]);}return s;}
Root text(const std::string &s){return Root(fn<void*(*)(const char*)>(boot.runtime.string_new)(s.c_str()));}
void *h(unsigned id){return const_cast<void*>(md->opt_handles[id]);}
Root type_object(void *k){return Root(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k)));}
Root resolve(const char *ns,const char *name){
 Root map(pgr_scene_map(h(H_IL_MAP),h(H_IL_FIND_M)));if(!map)return {};
 Root container(invoke(h(H_IL_CONTAINER_M),map.get()));if(!container)return {};
 Root target=type_object(cls(ns,name));void *args[]={target.get()};return Root(invoke(h(H_IL_RESOLVE_M),container.get(),args));
}
// A reference-typed field (no type-name check: nested proto types have long generated names).
Root reference(void *o,const char *name){
 auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);
 auto k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 require(k&&!fn<bool(*)(void*)>(boot.meta.class_is_valuetype)(k),"reference field");
 void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return Root(v);
}
// Name of the enum literal held in o.<name>.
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
int literal(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)==0x8050,name);int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);return n;}
bool success(const std::string &name){
 if(name.size()!=7)return false;const char *s="success";for(size_t i=0;i<7;i++)if((name[i]|0x20)!=s[i])return false;return true;
}
void *virtual_call(Root &o,void *m,void **args=nullptr){void *v=fn<void*(*)(void*,void*)>(exp("object_get_virtual_method"))(o.get(),m);require(v,"virtual method");return invoke(v,o.get(),args);}
Root enumerate(Root &items){return Root(virtual_call(items,method(cls("System.Collections","IEnumerable"),"GetEnumerator",0)));}
bool move(Root &it){return boxed<bool>(virtual_call(it,h(H_INC_M_MOVE)),"System.Boolean");}
Root current(Root &it){return Root(virtual_call(it,h(H_INC_M_CURRENT)));}
int count(Root &list,int cap){int n=boxed<int>(call(list.get(),"get_Count"),"System.Int32");require(n>=0&&n<=cap,"collection bound");return n;}
Root item(Root &list,int index){void *args[]={&index};return Root(call(list.get(),"get_Item",1,args));}
std::string lower(std::string s){for(char &c:s)if(c>='A'&&c<='Z')c=char(c-'A'+'a');return s;}

// T1|token|enabled|op|a|b.
// op 1 STEP:   a = the partner's trainer name, b = the tag whose Pokemon are offered.
// op 2 CANCEL: a = the partner's trainer name.
// op 3 CODE:   this account's friend code.
// op 4 ADD:    a = the partner's 12-digit friend code (send a friend request).
// op 5 ACCEPT: a = the partner's trainer name (accept that one incoming request).
enum Op {STEP=1,CANCEL=2,CODE=3,ADD=4,ACCEPT=5};
struct Command {uint64_t token=0;bool enabled=false;int op=0;std::string a,b;};
bool digits(const std::string &s){if(s.empty())return false;for(char c:s)if(c<'0'||c>'9')return false;return true;}
bool name_ok(const std::string &s){if(s.empty()||s.size()>32)return false;for(char c:s)if(!((c>='0'&&c<='9')||(c>='a'&&c<='z')||(c>='A'&&c<='Z')))return false;return true;}
bool parse(const char *s,size_t n,Command &out){
 if(n<10||memcmp(s,"T1|",3))return false;
 std::vector<std::string> parts;size_t start=3;
 for(size_t i=3;i<=n;i++)if(i==n||s[i]=='|'){parts.emplace_back(s+start,i-start);start=i+1;}
 if(parts.size()!=5)return false;
 const std::string &token=parts[0],&enabled=parts[1],&op=parts[2];
 if(!digits(token)||token.size()>18||token[0]=='0')return false;
 if(enabled!="0"&&enabled!="1")return false;
 if(op.size()!=1||op[0]<'1'||op[0]>'5')return false;
 Command c;c.token=std::stoull(token);c.enabled=enabled=="1";c.op=op[0]-'0';c.a=parts[3];c.b=parts[4];
 if((c.op==STEP||c.op==CANCEL||c.op==ACCEPT)&&!name_ok(c.a))return false;
 if(c.op==STEP){if(c.b.empty()||c.b.size()>64)return false;for(unsigned char ch:c.b)if(ch<32||ch>126)return false;}
 else if(!c.b.empty())return false;
 if(c.op==CODE&&!c.a.empty())return false;
 if(c.op==ADD&&(c.a.size()!=12||!digits(c.a)))return false;
 out=c;return true;
}
struct Permission {Command command;bool valid=false,allowed=false;};
Permission permission(){
 Permission p;auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));if(!tr)return p;
 PgrRuntimeTransportSample a{},z{};if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return p;
 char s[192]{};uint32_t n=0;int ready=0;
 if(tr->get_string(12,s,sizeof(s),&n)||n>=sizeof(s)||!parse(s,n,p.command))return p;
 tr->get_bool(12,&ready);
 if(tr->sample(&z)||!z.snapshot_fresh||z.fault||a.snapshot_seq!=z.snapshot_seq)return p;
 p.valid=true;p.allowed=ready==1;return p;
}

std::string skipped_text();
// What one trade looks like from this account (TradingProto read with Player/Friend sorted to me/them).
struct View {
 std::string state="None",log;int64_t expires=0;
 uint64_t mine=0,theirs=0;int mine_dex=0,theirs_dex=0;bool me_ok=false,they_ok=false,player_is_me=true,afford=true;
 std::map<uint64_t,std::string> excluded;  // Pokemon the server will not trade, with its reason
};
enum Stage {IDLE,TAGS_WAIT,FRIENDS_WAIT,GET_WAIT,OPEN_WAIT,UPDATE_WAIT,CONFIRM_WAIT,CANCEL_WAIT,CODE_WAIT,FIND_WAIT,SEND_WAIT,INCOMING_WAIT,ACCEPT_WAIT};
struct Session {
 Command command;bool active=false,canceled=false;std::string account,friend_id;
 Root player,friends,rpc,promise;bool tags_loaded=false,tag_missing=false;uint64_t tag_id=0;Stage stage=IDLE;uint64_t since=0,started=0;
 std::map<std::string,std::pair<Root,void*>> senders;   // request type -> (reflection root, closed SendRpc)
 View view;bool opened=false;unsigned rpcs=0;std::set<uint64_t> refused;std::map<std::string,int> skipped;size_t candidates=0;uint64_t offered=0;
 std::string partner_id;  // ADD: the player FindPlayer returned
};
Session session;bool busy=false;
std::string quote(const std::string &s){std::string out="\"";for(unsigned char c:s){if(c=='"'||c=='\\')out+='\\';if(c>=32)out+=char(c);}return out+'"';}
std::string view_json(){
 const View &v=session.view;
 return ",\"state\":"+quote(v.state)+",\"expiresInMs\":"+std::to_string(v.expires?v.expires-wall_ms():0)
  +",\"mine\":"+quote(std::to_string(v.mine))+",\"theirs\":"+quote(std::to_string(v.theirs))
  +",\"mineDex\":"+std::to_string(v.mine_dex)+",\"theirsDex\":"+std::to_string(v.theirs_dex)
  +",\"meConfirmed\":"+(v.me_ok?"true":"false")+",\"theyConfirmed\":"+(v.they_ok?"true":"false")
  +",\"playerIsMe\":"+(v.player_is_me?"true":"false")+",\"afford\":"+(v.afford?"true":"false")
  +",\"excluded\":"+std::to_string(v.excluded.size())+",\"skipped\":"+quote(skipped_text())+",\"candidates\":"+std::to_string(session.candidates)
  +",\"rpcs\":"+std::to_string(session.rpcs)+",\"friend\":"+quote(session.friend_id)+",\"account\":"+quote(session.account);
}
void event(const char *phase,const std::string &result,const std::string &message,const std::string &extra=""){
 auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));
 std::string json="{\"kind\":\"trade\",\"token\":"+quote(std::to_string(session.command.token))+",\"phase\":"+quote(phase)+",\"op\":"+std::to_string(session.command.op)
  +",\"result\":"+quote(result)+",\"message\":"+quote(message)+view_json()+extra+"}";
 __android_log_print(ANDROID_LOG_INFO,"PGRazorTrade","%s",json.c_str());
 if(!tr)return;
 PgrRuntimeTransportString strings[]={{"trade",5},{json.c_str(),uint32_t(json.size())}};
 if(tr->emit(19,nullptr,0,strings,2))session.canceled=true;
}
void finish(const char *phase,const std::string &result,const std::string &message,const std::string &extra=""){
 event(phase,result,message,extra);finished_token=session.command.token;session=Session{};
}
void check_permission(){
 auto p=permission();require(p.valid&&p.allowed&&p.command.enabled&&p.command.token==session.command.token&&!session.canceled,"Stopped before request");
 require(string(call(session.player.get(),"get_PlayerId"))==session.account,"Account changed; stopped");
}
// The game's typed SendRpc<TRequest,TResponse>, closed once per request type.
void *sender(const char *request,const char *response){
 auto it=session.senders.find(request);if(it!=session.senders.end())return it->second.second;
 void *open=method(klass(session.rpc.get()),"SendRpc",5);require(fn<bool(*)(void*)>(boot.meta.method_is_generic)(open),"generic RPC");
 Root reflected(fn<void*(*)(void*,void*)>(exp("method_get_object"))(open,klass(session.rpc.get())));
 Root types(fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(cls("System","Type"),2));require(reflected&&types,"RPC reflection");
 void *ks[]={cls("Holoholo.Rpc",request),cls("Holoholo.Rpc",response)};
 for(int i=0;i<2;i++){Root t=type_object(ks[i]);void **slot=reinterpret_cast<void**>(static_cast<char*>(types.get())+32+i*8);fn<void(*)(void*,void**,void*)>(exp("gc_wbarrier_set_field"))(types.get(),slot,t.get());}
 void *args[]={types.get()};Root reflection(call(reflected.get(),"MakeGenericMethod",1,args));
 void *closed=fn<void*(*)(void*)>(exp("method_get_from_reflection"))(reflection.get());require(closed&&fn<bool(*)(void*)>(boot.meta.method_is_inflated)(closed),"closed RPC");
 session.senders[request]=std::make_pair(std::move(reflection),closed);return closed;
}
Root new_request(const char *type){Root r(fn<void*(*)(void*)>(boot.runtime.object_new)(cls("Holoholo.Rpc",type)));require(bool(r),"request allocation");call(r.get(),".ctor");return r;}
// One trade RPC to the friend: request type <name>Proto, response <name>OutProto, method <name>.
void send(Stage stage,const char *name,uint64_t pokemon=0,const std::string *log=nullptr,bool to_friend=true){
 check_permission();require(++session.rpcs<=12,"Too many trade requests in one step");
 std::string req=std::string(name)+"Proto",resp=std::string(name)+"OutProto";
 void *m=sender(req.c_str(),resp.c_str());Root request=new_request(req.c_str());
 if(to_friend){Root id=text(session.friend_id);put_object(request.get(),"PlayerId","System.String",id.get());}
 if(pokemon)put<uint64_t>(request.get(),"PokemonId","System.UInt64",pokemon);
 if(log){Root l=text(*log);put_object(request.get(),"TransactionLog","System.String",l.get());}
 int method_id=literal(cls("Holoholo.Rpc","Method"),name),zero=0,timeout=15000;void *args[]={&method_id,request.get(),&zero,&timeout,&zero};
 session.stage=stage;session.since=clock_ms();
 session.promise=Root(invoke(m,session.rpc.get(),args));require(bool(session.promise),"Request outcome unknown; not retried");
}
void submit_friends(Stage stage,const char *name,int n=0,void **args=nullptr){
 check_permission();session.stage=stage;session.since=clock_ms();
 session.promise=Root(call(session.friends.get(),name,n,args));require(bool(session.promise),"Request outcome unknown; not retried");
}
void read_player(void *p,bool me){
 View &v=session.view;
 Root pokemon=reference(p,"TradingPokemon");
 uint64_t id=0;int dex=0;
 if(pokemon){id=field<uint64_t>(pokemon.get(),"PokemonId","System.UInt64");dex=field<int32_t>(pokemon.get(),"PokedexEntryNumber","System.Int32");}
 bool ok=field<bool>(p,"HasConfirmed","System.Boolean");
 if(me){
  v.mine=id;v.mine_dex=dex;v.me_ok=ok;v.afford=field<bool>(p,"CanAffordTrading","System.Boolean");
  Root list=reference(p,"ExcludedPokemon");
  if(list){int n=count(list,25000);for(int i=0;i<n;i++){Root e=item(list,i);if(e)v.excluded[field<uint64_t>(e.get(),"PokemonId","System.UInt64")]=enum_name(e.get(),"ExclusionReason");}}
 }else{v.theirs=id;v.theirs_dex=dex;v.they_ok=ok;}
}
void read_trading(void *response){
 session.view=View{};Root t=reference(response,"Trading");if(!t)return;
 View &v=session.view;v.state=enum_name(t.get(),"State");
 v.expires=int64_t(field<uint64_t>(t.get(),"ExpirationMs","System.UInt64"));
 v.log=string(field<void*>(t.get(),"TransactionLog","System.String"));
 Root player=reference(t.get(),"Player"),other=reference(t.get(),"Friend");
 // Trade player ids are the friend-list ids, not this account's own player id, so sort the two sides by the
 // friend's id: whichever side is the friend is "them".
 std::string pid=player?string(field<void*>(player.get(),"PlayerId","System.String")):"";
 std::string fid=other?string(field<void*>(other.get(),"PlayerId","System.String")):"";
 if(!session.friend_id.empty()&&pid==session.friend_id)v.player_is_me=false;
 else if(!session.friend_id.empty()&&fid==session.friend_id)v.player_is_me=true;
 else v.player_is_me=pid.empty()||pid==session.account;
 Root &me=v.player_is_me?player:other;Root &them=v.player_is_me?other:player;
 if(me)read_player(me.get(),true);if(them)read_player(them.get(),false);
}
template<class T>T at(void *o,size_t off){T v{};memcpy(&v,static_cast<char*>(o)+off,sizeof(v));return v;}
// This account's Pokemon with the tag (by the id GetPokemonTags gave), minus the ones the trade excludes or
// the server refused. Read from the live Pokemon bag, which does not wait on the game's tag screens.
std::vector<uint64_t> tagged(){
 std::vector<uint64_t> out;session.skipped.clear();
 Root bag=resolve("Niantic.Holoholo","IPokemonBag");require(bool(bag),"Pokemon storage unavailable");
 Root all(call(bag.get(),"get_AllPokemon"));require(bool(all),"Pokemon storage list unavailable");
 void *k=klass(all.get());
 const int n=boxed<int>(invoke(method(k,"get_Count",0),all.get()),"System.Int32");require(n>=0&&n<=30000,"Pokemon storage size");
 void *pokemon=cls("Holoholo.Rpc","PokemonProto");
 Root hold(fn<void*(*)(void*,uintptr_t)>(boot.runtime.array_new)(pokemon,uintptr_t(n)));require(bool(hold),"storage copy");
 int zero=0;void *args[]={hold.get(),&zero};invoke(method(k,"CopyTo",2),all.get(),args);
 for(int i=0;i<n;i++){
  void *p=at<void*>(hold.get(),0x20+size_t(i)*8);if(!p||klass(p)!=pokemon)continue;
  // Not tradable: eggs, broken/fused/training Pokemon, and gym or Power Spot defenders.
  bool blocked=false;
  for(const char *f:{"isEgg_","isBad_","isComponent_","isFusion_","isActivelyTraining_"})blocked=blocked||field<bool>(p,f,"System.Boolean");
  bool deployed=!string(field<void*>(p,"deployedFortId_","System.String")).empty()||!string(field<void*>(p,"deployedStationId_","System.String")).empty();
  if(blocked||deployed){
   // Count it as skipped only if it carries the tag.
   Root t=reference(p,"pokemonTagIds_");int tn=t?count(t,1000):0;
   for(int j=0;j<tn;j++){Root v=item(t,j);if(v&&boxed<uint64_t>(v.get(),"System.UInt64")==session.tag_id){session.skipped[deployed?"GymDeployed":"Unavailable"]++;break;}}
   continue;
  }
  Root tags=reference(p,"pokemonTagIds_");if(!tags)continue;
  int m=count(tags,1000);bool has=false;
  for(int j=0;j<m&&!has;j++){Root v=item(tags,j);has=v&&boxed<uint64_t>(v.get(),"System.UInt64")==session.tag_id;}
  if(!has)continue;
  uint64_t id=field<uint64_t>(p,"id_","System.UInt64");
  if(!id)continue;
  // Known from the Pokemon itself, before any trade is open (the server's list only comes with one).
  if(field<int64_t>(p,"tradedTimeMs_","System.Int64")!=0){session.skipped["AlreadyTraded"]++;continue;}
  if(field<bool>(p,"favorite_","System.Boolean")){session.skipped["Favorite"]++;continue;}
  if(field<int>(p,"stamina_","System.Int32")<field<int>(p,"maxStamina_","System.Int32")){session.skipped["StaminaNotFull"]++;continue;}
  auto ex=session.view.excluded.find(id);
  if(ex!=session.view.excluded.end()){session.skipped[ex->second]++;continue;}
  if(session.refused.count(id)){session.skipped["Refused"]++;continue;}
  out.push_back(id);
 }
 return out;
}
// The tag id for the command's tag name, from this account's tags (GetPokemonTagsOutProto.Tag).
void read_tags(void *response){
 std::string r=enum_name(response,"Result");require(success(r),"Tags unavailable");
 Root list=reference(response,"Tag");std::string want=pgr_evolution::normalize_tag(session.command.b);
 session.tags_loaded=true;session.tag_missing=true;
 if(!list)return;
 int n=count(list,1000);
 for(int i=0;i<n;i++){
  Root t=item(list,i);if(!t)continue;
  if(pgr_evolution::normalize_tag(string(field<void*>(t.get(),"Name","System.String")))!=want)continue;
  session.tag_id=field<uint64_t>(t.get(),"Id","System.UInt64");session.tag_missing=session.tag_id==0;return;
 }
}
bool waiting_state(const std::string &s){return s=="Primordial"||s=="Wait";}
bool idle_state(const std::string &s){return s=="None"||s=="Unset"||s=="Finished";}
// Move the trade on as far as this account can, from the state just read.
// Tagged Pokemon that cannot be traded, as "Reason:count,Reason:count" (reason names are plain ASCII enums).
std::string skipped_text(){std::string out;for(auto &e:session.skipped){if(!out.empty())out+=",";out+=e.first+":"+std::to_string(e.second);}return out;}
// Offer this account's next tagged Pokemon (reading the tag first), or end with "None" when there is none.
void offer_next(){
 if(!session.tags_loaded){send(TAGS_WAIT,"GetPokemonTags",0,nullptr,false);return;}
 if(session.tag_missing){finish("done","None","No #"+pgr_evolution::normalize_tag(session.command.b)+" tag on this account");return;}
 auto ids=tagged();session.candidates=ids.size();
 if(ids.empty()){finish("done","None","No tagged Pokemon left to offer");return;}
 session.offered=ids.front();send(UPDATE_WAIT,"UpdateTrading",ids.front());
}
void decide(){
 const View &v=session.view;
 // The server takes an offer only once both accounts are in the trade (ErrorInvalidState before that), and
 // a finished trade cannot be cancelled away: it stays on this account for a while ("Finished").
 if(idle_state(v.state)||waiting_state(v.state)){
  if(!session.opened){
   // Nothing tradable on this account: say so now, before opening a trade and switching accounts for it.
   if(!session.tags_loaded){send(TAGS_WAIT,"GetPokemonTags",0,nullptr,false);return;}
   if(session.tag_missing){finish("done","None","No #"+pgr_evolution::normalize_tag(session.command.b)+" tag on this account");return;}
   session.candidates=tagged().size();
   if(!session.candidates){finish("done","None","No tagged Pokemon left to offer");return;}
   session.opened=true;send(OPEN_WAIT,"OpenTrading");return;
  }
  if(v.state=="Finished"){finish("done","Finished","Last trade still closing");return;}
  finish("done","Wait",waiting_state(v.state)?"Waiting for the other account to join":"Trade not open");return;
 }
 if(v.state=="Active"||v.state=="Confirmed"){
  if(!v.mine){offer_next();return;}
  if(!v.theirs){finish("done","Wait","Waiting for the other account's Pokemon");return;}
  if(!v.me_ok){
   if(!v.afford){finish("done","NoStardust","Not enough Stardust for this trade");return;}
   send(CONFIRM_WAIT,"ConfirmTrading",0,&v.log);return;
  }
  finish("done","Wait","Waiting for the other account to confirm");return;
 }
 finish("done",v.state,"Trade state "+v.state);
}
std::string traded_json(const View &before){
 return ",\"tradedMine\":"+quote(std::to_string(before.mine))+",\"tradedTheirs\":"+quote(std::to_string(before.theirs))
  +",\"tradedMineDex\":"+std::to_string(before.mine_dex)+",\"tradedTheirsDex\":"+std::to_string(before.theirs_dex);
}
void find_friend(void *list){
 Root items(list);Root it=enumerate(items);unsigned n=0;std::string want=lower(session.command.a);
 try{while(move(it)){
  require(++n<=2000,"Friend list exceeded bound");Root f=current(it);if(!f)continue;
  if(lower(string(field<void*>(f.get(),"codename_","System.String")))==want){session.friend_id=string(field<void*>(f.get(),"playerId_","System.String"));}
 }virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){try{virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){}throw;}
}
void poll(){
 auto api=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));require(api,"Promise observer unavailable");
 PgrVgpResultsResult out{};int rc=api->poll(session.promise.get(),PGR_VR_PHASE_ENCOUNTER,owner,&out);Root result;result.h=out.value_handle;
 if(!rc){if(clock_ms()-session.since>=25000)finish("error","Timeout","Request outcome unknown; not retried");return;}
 session.promise.reset();
 require(rc==PGR_VR_DONE&&result,"Request failed; not retried");
 switch(session.stage){
 case TAGS_WAIT:read_tags(result.get());decide();return;
 case FRIENDS_WAIT:{
  find_friend(result.get());
  if(session.friend_id.empty()||session.friend_id=="<non-ascii>"){session.friend_id.clear();finish("done","NotFriends",session.command.a+" is not a friend");return;}
  if(session.command.op==CANCEL){send(CANCEL_WAIT,"CancelTrading");return;}
  send(GET_WAIT,"GetTrading");return;
 }
 case GET_WAIT:{
  std::string r=enum_name(result.get(),"Result");read_trading(result.get());
  event("running",r,"Trade read");
  if(!success(r)&&session.view.state=="None"){session.opened=false;}
  decide();return;
 }
 case OPEN_WAIT:{
  std::string r=enum_name(result.get(),"Result");read_trading(result.get());event("running",r,"Trade opened");
  if(r=="ErrorPlayerAlreadyOpened"){finish("done","Wait","Waiting for the other account to join");return;}
  if(!success(r)){finish("done",r,"Trade not opened: "+r);return;}
  decide();return;
 }
 case UPDATE_WAIT:{
  std::string r=enum_name(result.get(),"Result");
  if(r=="ErrorInvalidPokemon"){session.refused.insert(session.offered);event("running",r,"Pokemon refused; trying the next");send(GET_WAIT,"GetTrading");return;}
  read_trading(result.get());event("running",r,"Pokemon offered");
  if(!success(r)){finish("done",r,"Pokemon not offered: "+r);return;}
  // Never offer again in a loop: the trade must now show the Pokemon on this account's side.
  if(session.view.mine!=session.offered){finish("error","Error","Offer did not show in the trade");return;}
  decide();return;
 }
 case CONFIRM_WAIT:{
  std::string r=enum_name(result.get(),"Result");View before=session.view;read_trading(result.get());
  if(r=="ErrorTransactionLogNotMatch"){event("running",r,"Trade changed; reading again");send(GET_WAIT,"GetTrading");return;}
  if(!success(r)){finish("done",r,"Trade not confirmed: "+r);return;}
  if(session.view.state=="Finished"){finish("done","Traded","Traded",traded_json(before));return;}
  finish("done","Wait","Waiting for the other account to confirm");return;
 }
 case CANCEL_WAIT:{
  std::string r=enum_name(result.get(),"Result");read_trading(result.get());
  finish("done",r,success(r)?"Trade cancelled":"Trade not cancelled: "+r);return;
 }
 case CODE_WAIT:{
  std::string r=enum_name(result.get(),"result_");std::string code=string(field<void*>(result.get(),"friendCode_","System.String"));
  if(!success(r)||code.size()!=12||!digits(code)){finish("done",success(r)?"NoCode":r,"Friend code unavailable");return;}
  finish("done","Success","Friend code read",",\"code\":"+quote(code));return;
 }
 case FIND_WAIT:{
  std::string r=enum_name(result.get(),"result_");Root player=reference(result.get(),"player_");
  if(!success(r)||!player){finish("done",success(r)?"PlayerNotFound":r,"No player for that code");return;}
  session.partner_id=string(field<void*>(player.get(),"playerId_","System.String"));
  if(session.partner_id.empty()||session.partner_id==session.account){finish("done","PlayerNotFound","No other player for that code");return;}
  Root code=text(session.command.a),id=text(session.partner_id);void *args[]={code.get(),id.get()};submit_friends(SEND_WAIT,"SendFriendRequest",2,args);return;
 }
 case SEND_WAIT:{
  std::string r=enum_name(result.get(),"result_");
  bool formed=false;try{formed=field<bool>(result.get(),"newFriendshipFormed_","System.Boolean");}catch(const Failure&){}
  finish("done",formed?"FriendshipFormed":r,success(r)||formed?"Friend request sent":"Friend request not sent: "+r);return;
 }
 case INCOMING_WAIT:{
  std::string r=enum_name(result.get(),"result_");if(!success(r)){finish("done",r,"Friend requests unavailable: "+r);return;}
  Root rows=reference(result.get(),"invites_");std::string id,nia;
  if(rows){Root it=enumerate(rows);unsigned n=0;
   try{while(move(it)){
    require(++n<=1000,"Friend request bound");Root d=current(it);if(!d)continue;
    Root invite=reference(d.get(),"invite_"),player=reference(d.get(),"player_");if(!invite||!player)continue;
    if(lower(string(field<void*>(player.get(),"codename_","System.String")))!=lower(session.command.a))continue;
    id=string(field<void*>(invite.get(),"playerId_","System.String"));nia=string(field<void*>(invite.get(),"niaAccountId_","System.String"));
   }virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){try{virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){}throw;}}
  if(id.empty()){finish("done","NoRequest","No friend request from "+session.command.a);return;}
  Root pid=text(id),pnia=text(nia);void *args[]={pid.get(),pnia.get()};submit_friends(ACCEPT_WAIT,"AcceptFriendRequest",2,args);return;
 }
 case ACCEPT_WAIT:{
  std::string r=enum_name(result.get(),"result_");finish("done",r,success(r)?"Friend request accepted":"Friend request not accepted: "+r);return;
 }
 default:finish("error","Error","Unexpected trade step");
 }
}
void begin(){
 switch(session.command.op){
 case CODE:{bool force=false;void *args[]={&force};submit_friends(CODE_WAIT,"GetMyFriendCode",1,args);return;}
 case ADD:{Root code=text(session.command.a);void *args[]={code.get()};submit_friends(FIND_WAIT,"FindPlayer",1,args);return;}
 case ACCEPT:submit_friends(INCOMING_WAIT,"GetIncomingFriendRequests");return;
 default:submit_friends(FRIENDS_WAIT,"GetFriendsListWithCacheRefresh");return;
 }
}
}
void pgr_trade_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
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
   session.rpc=resolve("Niantic.Holoholo.Rpc","IRpcHandler");require(bool(session.rpc),"RPC handler unavailable");
   begin();return;
  }
  if(!p.valid||!p.allowed||!p.command.enabled||p.command.token!=session.command.token||clock_ms()-session.started>=120000)session.canceled=true;
  require(string(call(session.player.get(),"get_PlayerId"))==session.account,"Account changed; stopped");
  if(session.promise){poll();return;}
  if(session.canceled){finish("stopped","Stopped","Stopped");return;}
 }catch(const Failure &e){
  std::string why=e.where;
  if(why=="managed call failed"&&!managed_detail.empty())why+=" ("+managed_detail+")";
  managed_detail.clear();finish("error","Error",why);
 }catch(...){finish("error","Error","Trade stopped: native failure");}
}
void pgr_trade_stop(){
 if(owner&&owner!=uint64_t(gettid()))return;
 session.canceled=true;if(!busy&&session.active)finish("stopped","Stopped","Stopped");
}
