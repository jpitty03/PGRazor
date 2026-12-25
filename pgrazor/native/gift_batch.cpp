#include "gift_batch.h"
#include "scene_cache.h"
#include <vector>
#include <map>
#include <string>
#include <limits>


#include "shared_metadata.h"
#include "runtime_bootstrap.h"
#include "runtime_transport.h"
#include "vgp_results.h"
#include "remote_gym_policy.h"
#include "outgoing_gifts.h"
#include "incoming_gifts.h"
#include <dlfcn.h>
#include <unistd.h>
#include <time.h>
#include <cstring>
#include <cmath>
#include <set>
#include <algorithm>
#include <utility>
namespace {
using namespace pgr_shared_meta;

struct Failure {const char *where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(void *p){require(p,"missing runtime export");return reinterpret_cast<F>(p);}
PgrBootBinding boot{};const PgrSharedMetadataOutput *md=nullptr;
uint64_t owner=0,finished_token=0;
uint64_t clock_ms(clockid_t c=CLOCK_BOOTTIME){timespec t{};clock_gettime(c,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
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
std::string typename_of(void *type){char *p=fn<char*(*)(void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
void *field_info(void *k,const char *name,const char *type){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);
 auto ft=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);require(typename_of(ft)==type,name);
 require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),"instance field required");return f;
}
template<class T>T field(void *o,const char *name,const char *type){T value{};auto f=field_info(klass(o),name,type);fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&value);return value;}
template<class T>void put(void *o,const char *name,const char *type,T value){auto f=field_info(klass(o),name,type);fn<void(*)(void*,void*,void*)>(boot.runtime.field_set_value)(o,f,&value);}

void *method(void *k,const char *name,int count){void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(k,name,count);require(m,name);require(fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)==unsigned(count),name);return m;}
// The one-parameter overload of name whose parameter is the given type (DeletePostcards(String) vs
// DeletePostcards(List<String>)).
void *method_with(void *k,const char *name,const char *param){
 void *iter=nullptr,*found=nullptr;
 while(void *m=fn<void*(*)(void*,void**)>(exp("class_get_methods"))(k,&iter)){
  if(strcmp(fn<const char*(*)(void*)>(exp("method_get_name"))(m),name)||fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=1)continue;
  if(typename_of(fn<void*(*)(void*,unsigned)>(exp("method_get_param"))(m,0))!=param)continue;
  require(!found,name);found=m;
 }
 require(found,name);return found;
}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(klass(o),name,n),o,args);}
template<class T>T boxed(void *o,const char *type){require(o&&typename_of(fn<void*(*)(void*)>(boot.meta.class_get_type)(klass(o)))==type,type);T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");memcpy(&v,p,sizeof(v));return v;}
std::string string(void *o){if(!o)return {};require(klass(o)==cls("System","String"),"string identity");int n=fn<int(*)(void*)>(exp("string_length"))(o);require(n>=0&&n<=512,"string bound");auto p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(o);std::string s;for(int i=0;i<n;i++){if(p[i]>127)return "<non-ascii>";s+=char(p[i]);}return s;}
void *h(unsigned id){return const_cast<void*>(md->opt_handles[id]);}
Root type_object(void *k){return Root(fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k)));}
Root resolve(void *contract){
 Root map(pgr_scene_map(h(H_IL_MAP),h(H_IL_FIND_M)));if(!map)return {};
 Root container(invoke(h(H_IL_CONTAINER_M),map.get()));if(!container)return {};
 Root target=type_object(contract);void *resolve_args[]={target.get()};return Root(invoke(h(H_IL_RESOLVE_M),container.get(),resolve_args));
}
Root resolve(const char *ns,const char *name){return resolve(cls(ns,name));}
int literal(void *k,const char *name){void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,name);require(f,name);require((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)==0x8050,name);int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&n);return n;}
int result_value(void *o){auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),"Result");require(f,"Result");int n=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&n);return n;}
bool success(void *o){auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),"Result");require(f,"Result");auto k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));return result_value(o)==literal(k,"Success");}
int count(Root &list,int cap){int n=boxed<int>(call(list.get(),"get_Count"),"System.Int32");require(n>=0&&n<=cap,"collection bound");return n;}
Root item(Root &list,int index){void *args[]={&index};return Root(call(list.get(),"get_Item",1,args));}
// Pause between confirmed gift requests.
constexpr uint64_t kGiftPauseMs=300;
// Eligibility checks asked at once; they only read, so a refusal costs no pause.
constexpr size_t kParallelChecks=5;
constexpr uint64_t kRequestTimeoutMs=20000,kSkipNoteMs=2000;
void *virtual_call(Root &o,void *m,void **args=nullptr){void *v=fn<void*(*)(void*,void*)>(exp("object_get_virtual_method"))(o.get(),m);require(v,"virtual method");return invoke(v,o.get(),args);}
// G1|token|enabled|fullBag|pin: pin=1 pins each received gift's postcard (Vivillon Collector medal
// progress) and deletes that postcard again before the gift is opened.
struct Command {uint64_t token=0;bool enabled=false,full_bag=false,pin=false;};
bool parse(const char *s,size_t n,Command &out){
 uint64_t v[4]{};if(n<10||memcmp(s,"G1|",3)||!pgr_remote_gym::detail::fields(s+3,n-3,v,4,INT64_MAX)||!v[0]||v[1]>1||v[2]>1||v[3]>1)return false;
 out={v[0],v[1]!=0,v[2]!=0,v[3]!=0};return true;
}
struct Permission {Command command;bool valid=false,allowed=false,sticker=false;};
Permission permission(){
 Permission p;auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));if(!tr)return p;
 PgrRuntimeTransportSample a{},z{};if(tr->sample(&a)||!a.snapshot_fresh||a.fault)return p;
 char s[96]{};uint32_t n=0;int ready=0;
 if(tr->get_string(12,s,sizeof(s),&n)||n>=sizeof(s)||!parse(s,n,p.command))return p;
 // InventoryHost suppresses the friend-screen sender during G1. Read the saved
 // sticker choice directly from the same snapshot, without rearming that sender.
 int32_t options=0;
 if(tr->get_bool(12,&ready)||!tr->get_int||tr->get_int(2,&options)||options<0||options>7)return p;
 p.sticker=(options&PGR_OG_MASK_STICKER)!=0;
 if(tr->sample(&z)||!z.snapshot_fresh||z.fault||a.snapshot_seq!=z.snapshot_seq)return p;
 p.valid=true;p.allowed=ready==1;return p;
}
struct Friend {std::string id,nia,name;};  // name: codename, for the log only
// details: the game's own received-gift record, kept only when pinning (CreatePostcard takes it).
// pinnable=false when the gift already has a pinned postcard or is sponsored. postcard: the
// postcard this pass created, deleted again before the gift is opened.
struct Gift {uint64_t id=0;std::string sender,nia;Root details;bool pinnable=false,tried=false;std::string postcard;};
enum Stage {LIST,DISCOVER,SEND_CHECK,SEND,OPEN,PIN,UNPIN,DONE};
// One eligibility check in flight or answered: state 0 waiting, 1 may send, 2 refused (reason), 3 no answer.
struct Check {size_t index=0;Root promise;uint64_t since=0;int state=0;std::string reason;};
struct StickerReservation {Root service,id,item;};
struct Session {
 Command command;bool active=false,canceled=false;std::string account,cancel_why;
 Root player,friends,gifting,rpc,postcards,promise,enumerator;
 StickerReservation sticker;
 unsigned stickered=0;
 std::vector<Friend> recipients;std::vector<uint64_t> sendable;std::vector<Gift> received;
 std::set<std::string> seen_friends;std::set<uint64_t> seen_gifts;
 size_t friend_cursor=0,gift_cursor=0,open_cursor=0;unsigned scanned=0,sent=0,opened=0,skipped=0,pinned=0;
 Stage stage=LIST;uint64_t since=0,next=0,started=0;bool send_authorized=false;
 bool pin_off=false,open_off=false;  // pinning stopped (book full) / opening stopped but pins continue
 unsigned pin_failures=0;             // pin requests in a row that the game rejected
 std::vector<Check> checks;size_t next_check=0;  // answered in friend order; next_check: next friend to ask about
 uint64_t invalid_since=0;            // since when the command snapshot has been unreadable
 unsigned timeouts=0;                 // requests in a row that got no answer; two stop the batch
 unsigned unopened=0,unopened_noted=0;uint64_t skip_note=0;  // friends skipped for an unopened gift: one running count
 std::vector<std::pair<std::string,std::string>> regions;  // Vivillon region -> "progress/goal"
};
Session session;bool busy=false;
bool pinning(){return session.command.pin&&!session.pin_off;}
std::string quote(const std::string &s){std::string out="\"";for(unsigned char c:s){if(c=='"'||c=='\\')out+='\\';if(c>=32)out+=char(c);}return out+'"';}
void event(const char *phase,const std::string &message,int sticker=-1){
 auto tr=static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));if(!tr)return;
 std::string json="{\"kind\":\"gift-batch\",\"token\":"+quote(std::to_string(session.command.token))+",\"phase\":"+quote(phase)+",\"message\":"+quote(message)+",\"sent\":"+std::to_string(session.sent)+",\"opened\":"+std::to_string(session.opened)+",\"skipped\":"+std::to_string(session.skipped)+",\"pinned\":"+std::to_string(session.pinned)+",\"stickered\":"+std::to_string(session.stickered);
 if(sticker>=0)json+=sticker?",\"sticker\":true":",\"sticker\":false";
 json+="}";
 PgrRuntimeTransportString strings[]={{"gift-batch",10},{json.c_str(),uint32_t(json.size())}};
 if(tr->emit(19,nullptr,0,strings,2))session.canceled=true;
}
bool release_sticker(){
 // Detach first. A stop or exception during the managed call must never return it twice.
 StickerReservation held=std::move(session.sticker);
 if(!held.id.h)return true;
 try{
  int32_t one=PGR_OG_RESERVE_COUNT;
  void *args[]={held.id.get(),&one};
  require(args[0]&&held.service,"Sticker reservation unavailable");
  invoke(h(H_GF_M_RETURN_STICKER),held.service.get(),args);
  return true;
 }catch(...){return false;}
}
void finish(const char *phase,const std::string &message){
 std::string text=message;
 if(!release_sticker()){phase="error";text="Could not release the sticker reservation";}
 for(size_t i=0;i<session.regions.size();i++)text+=(i?", ":"; Vivillon: ")+session.regions[i].first+" "+session.regions[i].second;
 event(phase,text);finished_token=session.command.token;
 if(session.enumerator){try{virtual_call(session.enumerator,h(H_INC_M_DISPOSE));}catch(...){}}
 session=Session{};
}
Root enumerate(Root &items){return Root(virtual_call(items,method(cls("System.Collections","IEnumerable"),"GetEnumerator",0)));}
bool move(Root &it){return boxed<bool>(virtual_call(it,h(H_INC_M_MOVE)),"System.Boolean");}
Root current(Root &it){return Root(virtual_call(it,h(H_INC_M_CURRENT)));}
Root reference(void *o,const char *name){
 auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);
 auto k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 require(k&&!fn<bool(*)(void*)>(boot.meta.class_is_valuetype)(k),"reference field");
 void *v=nullptr;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return Root(v);
}
Permission check_permission(){
 auto p=permission();require(p.valid&&p.allowed&&p.command.enabled&&p.command.token==session.command.token&&!session.canceled,"Batch stopped before request");
 require(string(call(session.player.get(),"get_PlayerId"))==session.account,"Account changed; batch stopped");
 require(!session.canceled,"Batch stopped before request");
 return p;
}
void submit(Stage stage,void *o,const char *name,int n=0,void **args=nullptr){
 check_permission();session.stage=stage;session.since=clock_ms();
 session.promise=Root(call(o,name,n,args));require(bool(session.promise),"Request outcome unknown; not retried");
}
void submit(Stage stage,void *o,void *m,void **args){
 check_permission();session.stage=stage;session.since=clock_ms();
 session.promise=Root(invoke(m,o,args));require(bool(session.promise),"Request outcome unknown; not retried");
}
// Services maintain their normal inventory/friend callbacks; no raw RPC or UI clicks.
void inventory(){
 Root rows(call(session.gifting.get(),"get_SendableGiftsInInventory"));require(bool(rows),"Sendable gifts unavailable");
 Root it=enumerate(rows);unsigned n=0;
 try{while(move(it)){
  require(++n<=1000,"Gift inventory exceeded bound");Root g=current(it);
  require(g&&klass(g.get())==cls("Holoholo.Rpc","GiftBoxProto"),"Gift inventory identity");
  uint64_t id=field<uint64_t>(g.get(),"GiftboxId","System.UInt64");
  if(id&&session.seen_gifts.insert(id).second)session.sendable.push_back(id);
 }virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){try{virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){}throw;}
}
void received_from(const Friend &f){
 Root id(fn<void*(*)(const char*)>(boot.runtime.string_new)(f.id.c_str()));void *args[]={id.get()};
 Root rows(call(session.friends.get(),"GetGiftboxDetails",1,args));if(!rows)return;
 Root it=enumerate(rows);unsigned n=0;
 try{while(move(it)){
  require(++n<=32&&session.received.size()<2000,"Received gift bound");Root g=current(it);
  require(g&&klass(g.get())==cls("Holoholo.Rpc","GiftBoxDetailsProto"),"Received gift identity");
  Gift gift;gift.id=field<uint64_t>(g.get(),"GiftboxId","System.UInt64");
  gift.sender=string(field<void*>(g.get(),"SenderId","System.String"));
  gift.nia=string(field<void*>(g.get(),"SenderNiaAccountId","System.String"));
  require(gift.sender==f.id,"Gift sender mismatch");
  if(gift.nia.empty())gift.nia=f.nia;
  if(session.command.pin){
   gift.pinnable=string(field<void*>(g.get(),"PinnedPostcardId","System.String")).empty()&&!field<bool>(g.get(),"IsSponsored","System.Boolean");
   if(gift.pinnable)gift.details=std::move(g);
  }
  if(gift.id&&session.seen_gifts.insert(gift.id).second)session.received.push_back(std::move(gift));
 }virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){try{virtual_call(it,h(H_INC_M_DISPOSE));}catch(...){}throw;}
}

void discover(){
 for(unsigned i=0;i<8;i++){
  if(!move(session.enumerator)){
   virtual_call(session.enumerator,h(H_INC_M_DISPOSE));session.enumerator.reset();inventory();session.stage=SEND_CHECK;
   event("running","Found "+std::to_string(session.recipients.size())+" friends, "+std::to_string(session.sendable.size())+" gifts to send");return;
  }
  require(++session.scanned<=2000,"Friend list exceeded bound");Root f=current(session.enumerator);require(bool(f),"Friend identity");
  require(std::string(fn<const char*(*)(void*)>(exp("class_get_name"))(klass(f.get())))=="FriendProto","Friend identity");
  Friend next{string(field<void*>(f.get(),"playerId_","System.String")),string(field<void*>(f.get(),"niaAccountId_","System.String")),
   string(field<void*>(f.get(),"codename_","System.String"))};
  if(!next.id.empty()&&next.id!=session.account&&session.seen_friends.insert(next.id).second){session.recipients.push_back(next);received_from(next);}
 }
}
// Name of the enum literal held in o.<name> (Result codes, VivillonRegion).
std::string enum_name(void *o,const char *name){
 auto f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(o),name);require(f,name);
 auto k=fn<void*(*)(void*)>(boot.meta.class_from_type)(fn<void*(*)(void*)>(boot.meta.field_get_type)(f));
 int value=0;fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&value);void *iter=nullptr;
 while(auto ef=fn<void*(*)(void*,void**)>(exp("class_get_fields"))(k,&iter)){
  if((fn<int(*)(void*)>(boot.meta.field_get_flags)(ef)&0x8050)!=0x8050)continue;
  int n=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(ef,&n);
  if(n==value)return fn<const char*(*)(void*)>(exp("field_get_name"))(ef);
 }return std::string("Unknown ")+name+" "+std::to_string(value);
}
void poll(){
 auto api=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));require(api,"Promise observer unavailable");
 PgrVgpResultsResult out{};int rc=api->poll(session.promise.get(),1,owner,&out);Root result;result.h=out.value_handle;
 if(!rc){
  if(clock_ms()-session.since<kRequestTimeoutMs)return;
  // No answer: that one item is left alone (never retried) and the batch moves on. Two in a row end it.
  if(session.stage==LIST||++session.timeouts>=2){finish("error","Request outcome unknown; not retried");return;}
  session.promise.reset();++session.skipped;
  if(session.stage==SEND)require(release_sticker(),"Could not release the sticker reservation");
  if(session.stage==SEND){++session.friend_cursor;session.send_authorized=false;session.stage=SEND_CHECK;}
  else if(session.stage==OPEN)++session.open_cursor;
  else{if(session.stage==UNPIN)session.received[session.open_cursor].postcard.clear();--session.skipped;session.stage=OPEN;}
  session.next=clock_ms()+kGiftPauseMs;event("running","No answer from the game; skipped one");
  if(session.canceled)finish("stopped","Batch stopped");
  return;
 }
 session.promise.reset();session.timeouts=0;
 // A postcard request the game rejects is not worth the whole batch: that postcard is left alone and
 // the batch moves on. Three rejected pins in a row stop pinning only.
 if(!(rc==PGR_VR_DONE&&result)&&(session.stage==PIN||session.stage==UNPIN)){
  std::string message;
  if(session.stage==PIN){
   if(++session.pin_failures>=3){session.pin_off=true;message="Pinning stopped: the game rejected 3 pin requests in a row";}
   else message="Postcard not pinned: request rejected ("+std::to_string(rc)+")";
  }else{message="Pinned postcard kept: request rejected ("+std::to_string(rc)+")";session.received[session.open_cursor].postcard.clear();}
  session.stage=OPEN;session.next=clock_ms()+kGiftPauseMs;
  event("running",message);
  if(session.canceled)finish("stopped","Batch stopped");
  return;
 }
 require(rc==PGR_VR_DONE&&result,"Request failed; batch stopped without retry");
 if(session.stage==LIST){
  if(session.canceled){finish("stopped","Batch stopped");return;}
  session.enumerator=enumerate(result);require(bool(session.enumerator),"Friend enumeration unavailable");session.stage=DISCOVER;return;
 }
 const char *type=session.stage==SEND?"SendGiftOutProto":
  session.stage==PIN?"CreatePostcardOutProto":session.stage==UNPIN?"DeletePostcardsOutProto":"OpenGiftOutProto";
 require(klass(result.get())==cls("Holoholo.Rpc",type),"Gift response identity mismatch");
 bool ok=success(result.get());std::string reason=ok?"Success":enum_name(result.get(),"Result");
 if(session.stage==PIN||session.stage==UNPIN){
  auto &g=session.received[session.open_cursor];std::string message;
  if(session.stage==PIN){
   if(ok){
    ++session.pinned;session.pin_failures=0;message="Postcard pinned";
    Root card=reference(result.get(),"Postcard");
    if(card)g.postcard=string(field<void*>(card.get(),"PostcardId","System.String"));
    if(g.postcard=="<non-ascii>")g.postcard.clear();
    Root medal=reference(result.get(),"ButterflyCollectorUpdatedRegion");
    if(medal){
     std::string region=enum_name(medal.get(),"Region");
     std::string progress=std::to_string(field<int32_t>(medal.get(),"Progress","System.Int32"))+"/"+std::to_string(field<int32_t>(medal.get(),"Goal","System.Int32"));
     bool known=false;for(auto &r:session.regions)if(r.first==region){r.second=progress;known=true;}
     if(!known)session.regions.emplace_back(region,progress);
     message+="; Vivillon "+region+" "+progress;
    }
   }else{
    message="Postcard not pinned: "+reason;
    if(reason=="ErrorPostcardInventoryFull"){session.pin_off=true;message="Postcard Book is full; pinning stopped";}
   }
  }else{
   message=ok?"Pinned postcard deleted":"Pinned postcard kept: "+reason;
   g.postcard.clear();
  }
  session.stage=OPEN;session.next=clock_ms()+kGiftPauseMs;
  event("running",message);
  if(session.canceled)finish("stopped","Batch stopped");
  return;
 }
 std::string message=ok?"Gift action confirmed":"Skipped: "+reason;
 if(session.stage==SEND){
  const std::string &name=session.friend_cursor<session.recipients.size()?session.recipients[session.friend_cursor].name:std::string();
  std::string who=name.empty()||name=="<non-ascii>"?"a friend":name;
  if(ok){++session.sent;++session.gift_cursor;if(session.sticker.id.h)++session.stickered;message="Gift sent to "+who;}
  else{++session.skipped;if(reason=="ErrorGiftDoesNotExist")++session.gift_cursor;message="Skipped "+who+": "+reason;}
  // A cleanup failure cannot undo a confirmed send. Keep the totals and stop without replay.
  require(release_sticker(),"Could not release the sticker reservation");
  ++session.friend_cursor;session.send_authorized=false;session.stage=SEND_CHECK;
 }else{
  if(ok)++session.opened;else ++session.skipped;
  ++session.open_cursor;
  if(reason=="ErrorPlayerLimitReached"||reason=="ErrorPlayerBagFull"){
   const char *why=reason=="ErrorPlayerLimitReached"?"Daily opening limit reached":"Opening stopped: item bag full";
   if(!pinning()){finish("done",why);return;}
   // Pinning does not need the gift opened: pin (and delete) the rest without opening them.
   session.open_off=true;session.next=clock_ms()+kGiftPauseMs;
   event("running",std::string(why)+"; pinning the remaining postcards");
   if(session.canceled)finish("stopped","Batch stopped");
   return;
  }
 }
 session.next=clock_ms()+kGiftPauseMs;
 event("running",message);
 if(session.canceled)finish("stopped","Batch stopped");
}
bool manual_request_pending(){
 auto og=static_cast<const PgrOutgoingGiftsApi*>(pgrazor_outgoing_gifts_api(1));PgrOutgoingGiftsSample a{};
 if(og&&!og->sample(&a)&&a.active)return true;
 auto ig=static_cast<const PgrIncomingGiftsApi*>(pgrazor_incoming_gifts_api(1));PgrIncomingGiftsSample b{};
 return ig&&!ig->sample(&b)&&b.owned&&b.attempted;
}
std::string friend_name(size_t i){
 const std::string &name=i<session.recipients.size()?session.recipients[i].name:std::string();
 return name.empty()||name=="<non-ascii>"?"a friend":name;
}
// Reads the answers of the checks in flight. Runs every tick, also while a gift is being sent, so a
// slow send is not counted against them.
void poll_checks(){
 auto api=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));require(api,"Promise observer unavailable");
 for(auto &c:session.checks){
  if(c.state||!c.promise)continue;
  PgrVgpResultsResult out{};int rc=api->poll(c.promise.get(),1,owner,&out);Root result;result.h=out.value_handle;
  if(!rc){if(clock_ms()-c.since>=kRequestTimeoutMs){c.promise.reset();c.state=3;}continue;}
  c.promise.reset();
  if(rc!=PGR_VR_DONE||!result){c.state=3;continue;}
  require(klass(result.get())==cls("Holoholo.Rpc","CheckSendGiftOutProto"),"Gift response identity mismatch");
  if(success(result.get())){c.state=1;continue;}
  c.reason=enum_name(result.get(),"Result");
  c.state=2;
 }
}
// One line for all the friends who still hold an unopened gift, refreshed while the pass runs.
void note_unopened(bool now){
 if(session.unopened==session.unopened_noted)return;
 if(!now&&clock_ms()-session.skip_note<kSkipNoteMs)return;
 session.unopened_noted=session.unopened;session.skip_note=clock_ms();
 event("running","Skipped "+std::to_string(session.unopened)+" (gift unopened)");
}
// Use the same verified sticker service and free-quantity check as the friend
// screen. Only reserve for an eligible send, never for the parallel friend checks.
int32_t sticker_int(void *m,void *o,void **args=nullptr){
 void *box=invoke(m,o,args);
 require(box&&klass(box)==md->opt_classes[OC_INT],"Invalid sticker count");
 auto value=fn<void*(*)(void*)>(boot.runtime.object_unbox)(box);
 require(value,"Sticker count unavailable");
 return *static_cast<int32_t*>(value);
}
Root sticker_ref(Root &obj,unsigned field_id){
 void *value=nullptr;
 require(obj&&h(field_id),"Sticker field unavailable");
 fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(obj.get(),h(field_id),&value);
 return Root(value);
}
void reserve_sticker(){
 require(md&&md->optional[OPT_GIFTS]==PGR_SHARED_OPT_AVAILABLE&&
         klass(session.rpc.get())==md->opt_classes[OC_GIFT_6149]&&
         h(H_GF_M_INVENTORY)&&h(H_GF_M_STICKER_COUNT)&&h(H_GF_M_STICKER_ITEM)&&h(H_GF_M_QUANTITY)&&
         h(H_GF_M_RESERVE)&&h(H_GF_M_RETURN_STICKER),"Sticker service unavailable");
 Root service=sticker_ref(session.rpc,H_GF_F_RPC_STICKERS);
 require(service&&klass(service.get())==md->opt_classes[OC_GIFT_6164],"Sticker service unavailable");
 uint8_t include_empty=0;void *params[]={&include_empty};
 Root list(invoke(h(H_GF_M_INVENTORY),service.get(),params));
 require(list&&klass(list.get())==h(H_GF_STICKER_LIST_CLASS),"Sticker inventory unavailable");
 const int32_t n=sticker_int(h(H_GF_M_STICKER_COUNT),list.get());
 require(n>=0&&n<=PGR_OG_STICKER_SCAN_MAX,"Invalid sticker inventory size");
 for(int32_t i=0;i<n;++i){
  void *at[]={&i};
  Root candidate(invoke(h(H_GF_M_STICKER_ITEM),list.get(),at));
  if(!candidate||klass(candidate.get())!=md->opt_classes[OC_STICKER_PROTO])continue;
  void *quantity_args[]={candidate.get()};
  if(sticker_int(h(H_GF_M_QUANTITY),service.get(),quantity_args)<=0)continue;
  Root id=sticker_ref(candidate,H_GF_F_STICKER_ID);
  if(!id||klass(id.get())!=md->opt_classes[OC_STRING])continue;
  int len=fn<int(*)(void*)>(exp("string_length"))(id.get());
  if(len<=0||len>PGR_OG_ID_MAX)continue;
  if(!check_permission().sticker)return;
  // Publish the reservation before invoking, including for a synchronous stop or throw.
  session.sticker={std::move(service),std::move(id),std::move(candidate)};
  int32_t one=PGR_OG_RESERVE_COUNT;void *args[]={session.sticker.id.get(),&one};
  invoke(h(H_GF_M_RESERVE),session.sticker.service.get(),args);
  return;
 }
}
void send_gift(size_t index){
 auto &f=session.recipients[index];Root id(fn<void*(*)(const char*)>(boot.runtime.string_new)(f.id.c_str()));
 Root nia(fn<void*(*)(const char*)>(boot.runtime.string_new)((f.nia.empty()?f.id:f.nia).c_str()));
 require(session.send_authorized,"Missing gift eligibility");bool override_stamp=false;uint64_t gift=session.sendable[session.gift_cursor];
 if(check_permission().sticker)reserve_sticker();
 auto send=method(klass(session.rpc.get()),"SendGift",5);
 if(session.sticker.id.h&&!check_permission().sticker){
  require(release_sticker(),"Could not release the sticker reservation");
 }
 event("running","Sending to "+friend_name(index),session.sticker.id.h?1:0);
 const auto current=check_permission();
 require(!session.sticker.id.h||current.sticker,"Sticker setting changed before sending");
 void *args[]={&gift,id.get(),nia.get(),session.sticker.item.get(),&override_stamp};
 require(args[1]&&args[2]&&(!session.sticker.id.h||args[3]),"Gift request unavailable");
 session.stage=SEND;session.since=clock_ms();
 session.promise=Root(invoke(send,session.rpc.get(),args));
 require(bool(session.promise),"Request outcome unknown; not retried");
}
// The send pass: several friends are asked about at once, the answers are taken in friend order, and
// each friend who may receive one is sent a gift before the next answer is looked at.
void send_step(){
 const auto to_open=[]{note_unopened(true);session.checks.clear();session.stage=OPEN;event("running","Opening received gifts");};
 if(session.gift_cursor>=session.sendable.size()&&(session.next_check<session.recipients.size()||!session.checks.empty())){
  // The list read at the start can be short of what the bag holds (Pixel 2026-12-18: 13 listed, 5 more
  // left in the bag afterwards), so it is read again before giving up on the friends still to ask.
  const size_t before=session.sendable.size();inventory();
  if(session.sendable.size()>before)event("running","Found "+std::to_string(session.sendable.size()-before)+" more gifts to send");
 }
 if(session.gift_cursor>=session.sendable.size()){
  if(session.next_check<session.recipients.size()||!session.checks.empty())event("running","Out of gifts; "+std::to_string(session.recipients.size()-session.next_check+session.checks.size())+" friends not checked");
  to_open();return;
 }
 while(!session.checks.empty()&&session.checks.front().state){
  Check c=std::move(session.checks.front());session.checks.erase(session.checks.begin());
  if(c.state==1){
   // The check's answer is what authorizes the send; an "unopened gift" answer stands (sends tried
   // past it were refused the same way, 0 of 75 on 2026-12-09).
   session.timeouts=0;session.friend_cursor=c.index;session.send_authorized=true;
   send_gift(c.index);return;
  }
  ++session.skipped;
  if(c.state==2){
   session.timeouts=0;
   if(c.reason=="ErrorPlayerHasUnopenedGift")++session.unopened;
   else event("running","Skipped "+friend_name(c.index)+": "+c.reason);
  }else{
   if(++session.timeouts>=2){finish("error","Request outcome unknown; not retried");return;}
   event("running","No answer from the game; skipped one");
  }
 }
 // Only the server is asked: the game's own record of a sent gift (GiftingService.HasSentGiftToFriend) also
 // marks friends who can be sent one (MuMu 2026-12-18: 33 of 38 marked, 17 of them then sent to). Never
 // more friends are asked about than there are gifts left to send.
 while(session.next_check<session.recipients.size()&&session.checks.size()<kParallelChecks&&
       session.checks.size()<session.sendable.size()-session.gift_cursor){
  auto &f=session.recipients[session.next_check];
  // The friend profile checks with the player id (FriendProfileInfoPanel.UpdateGiftingStatusAndButton reads
  // PlayerSummaryProto.playerId_); with the Nia account id the server answers ErrorPlayerHasUnopenedGift.
  check_permission();
  Root id(fn<void*(*)(const char*)>(boot.runtime.string_new)(f.id.c_str()));void *args[]={id.get()};
  Check c;c.index=session.next_check;c.since=clock_ms();c.promise=Root(call(session.rpc.get(),"CheckGiftingStatus",1,args));
  require(bool(c.promise),"Request outcome unknown; not retried");
  ++session.next_check;session.checks.push_back(std::move(c));
 }
 if(session.checks.empty()&&session.next_check>=session.recipients.size()){to_open();return;}
 note_unopened(false);
}
void advance(){
 if(session.stage==DISCOVER){discover();return;}
 if(session.stage==SEND_CHECK){send_step();return;}
 if(session.stage==OPEN){
  if(session.open_cursor>=session.received.size()){finish("done","Gift batch complete");return;}
  auto &g=session.received[session.open_cursor];
  // Pin first, then delete that postcard (medal progress stays), then open.
  if(pinning()&&g.pinnable&&!g.tried){
   g.tried=true;void *args[]={g.details.get(),nullptr,nullptr};
   submit(PIN,session.postcards.get(),"CreatePostcard",3,args);return;
  }
  g.details.reset();
  if(!g.postcard.empty()){
   Root card(fn<void*(*)(const char*)>(boot.runtime.string_new)(g.postcard.c_str()));void *args[]={card.get()};
   submit(UNPIN,session.postcards.get(),method_with(klass(session.postcards.get()),"DeletePostcards","System.String"),args);return;
  }
  if(session.open_off){
   if(!pinning()){finish("done","Opening and pinning stopped");return;}
   ++session.open_cursor;return;
  }
  if(!session.command.full_bag){Root bag=resolve("Niantic.Holoholo.Services","IItemBagService");require(bool(bag),"Item capacity unavailable");if(boxed<bool>(call(bag.get(),"get_IsFull"),"System.Boolean")){
   if(!pinning()){finish("done","Opening stopped: item bag full");return;}
   session.open_off=true;event("running","Item bag full; pinning the remaining postcards without opening");return;
  }}
  Root id(fn<void*(*)(const char*)>(boot.runtime.string_new)(g.sender.c_str()));
  Root nia(fn<void*(*)(const char*)>(boot.runtime.string_new)((g.nia.empty()?g.sender:g.nia).c_str()));
  void *args[]={&g.id,id.get(),nia.get()};submit(OPEN,session.rpc.get(),"OpenGift",3,args);
 }
}
}
void pgr_gift_batch_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata){
 if(busy||!tid||tid!=uint64_t(gettid())||(owner&&owner!=tid))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 try{
  auto p=permission();
  if(!session.active){
   if(!p.valid||p.command.token==finished_token)return;
   session.command=p.command;
   if(!p.command.enabled||!p.allowed){finish("stopped","Batch stopped before starting");return;}
   if(manual_request_pending())return;
   owner=tid;md=metadata;require(md,"Shared metadata unavailable");
   auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");
   session.active=true;session.started=clock_ms();
   session.player=resolve("Niantic.Holoholo","IPlayerService");require(bool(session.player),"Player service unavailable");
   session.account=string(call(session.player.get(),"get_PlayerId"));require(!session.account.empty(),"Account identity unavailable");
   session.friends=resolve("Niantic.Holoholo.Social","IFriendsRpcService");session.gifting=resolve("Niantic.Holoholo.Social.Gifting","IGiftingService");session.rpc=resolve("Niantic.Holoholo.Social.Gifting","IGiftingRpcService");
   require(session.friends&&session.gifting&&session.rpc,"Gift services unavailable");
   if(session.command.pin){session.postcards=resolve("Niantic.Holoholo.Collections","IPostcardCollectionService");require(bool(session.postcards),"Postcard service unavailable");}
   submit(LIST,session.friends.get(),"GetFriendsListWithCacheRefresh");event("running","Loading friends");return;
  }
  // A command snapshot that cannot be read for a moment (it is being rewritten) is not a stop: the tick is
  // skipped, and only two seconds without one end the batch.
  if(!p.valid&&!session.canceled){
   if(!session.invalid_since)session.invalid_since=clock_ms();
   if(clock_ms()-session.invalid_since<2000)return;
  }else session.invalid_since=0;
  if(!session.canceled){
   // Name the reason: "Batch stopped" alone can't tell a Stop press from gifts becoming unavailable.
   const char *why=!p.valid?"no command":!p.allowed?"gifts not allowed":!p.command.enabled?"stop requested":
    p.command.token!=session.command.token?"command replaced":clock_ms()-session.started>=1800000?"time limit":nullptr;
   if(why){session.canceled=true;session.cancel_why=why;}
  }
  require(string(call(session.player.get(),"get_PlayerId"))==session.account,"Account changed; batch stopped");
  if(!session.checks.empty())poll_checks();
  if(session.promise){poll();return;}
  if(session.canceled){finish("stopped",session.cancel_why.empty()?"Batch stopped":"Batch stopped: "+session.cancel_why);return;}
  if(clock_ms()<session.next)return;
  advance();
 }catch(const Failure &e){finish("error",e.where);}catch(...){finish("error","Gift batch stopped: native failure");}
}
void pgr_gift_batch_stop(){
 if(owner&&owner!=uint64_t(gettid()))return;
 session.canceled=true;if(!busy&&session.active)finish("stopped","Gift batch stopped");
}
