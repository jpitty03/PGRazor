// Standalone fixture for the real smart_catch.cpp; no managed game or device required.
#include "smart_catch.h"
#include "research_throw.h"
#include "runtime_transport.h"
#include "vgp_incense.h"
#include <cassert>
#include <cmath>
#include <cstring>
#include <iostream>
#include <string>
#include <vector>
#include <unordered_map>
#include <unistd.h>
namespace {
void *tag(uintptr_t n){return reinterpret_cast<void*>(n);}
struct Obj {void *cls;uint64_t value=0;};
Obj wild{tag(1)},pokemon{tag(2)},display{tag(3)},bag{tag(4)},rpc{tag(5)},request{tag(6)},response{tag(7)},boxed_int{tag(9)},boxed_id{tag(11)},spawn{tag(12)},reflection{tag(20)},closed{tag(20)},promise{tag(21)},type{tag(8)};
Obj encounter_response{tag(30)},wild_proto{tag(31)},preview{tag(2)},preview_display{tag(3)},incense_map{tag(32)},incense_response{tag(33)};
void *encounter_ptr=&encounter_response,*wild_ptr=&wild_proto,*pokemon_ptr=&pokemon;
int encounter_status=1,incense_status=2;
struct Array {uint64_t header[4];void *items[2];} array_obj{};
std::unordered_map<uintptr_t,void*> roots;
uintptr_t next_root=1;int sends=0,stock[800]={},atk=0,def=0,sta=0,cp=100,species=25;
bool shiny=false,fresh=true,allowed=true,visible=true,revoke_reflection=false,throw_send=false;
bool mighty=false,safari_offered=true;
std::vector<std::string> safari_events;
int safari_reads=0;
bool safari_source(void *target,uint64_t owner,int item){assert(target==&wild&&owner==uint64_t(gettid())&&item==7);++safari_reads;return safari_offered;}
int emit(uint32_t op,const int64_t*,uint32_t,const PgrRuntimeTransportString *s,uint32_t n){assert(op==19&&n==2);safari_events.emplace_back(s[1].ptr,s[1].len);return 0;}
uint64_t encounter=0xfedcba9876543210ULL, sent_encounter=0;
int req_item=0;uint64_t req_encounter=0;void *req_spawn=nullptr;
std::string config="1;1;1;0;1;1500;30;3;1;";
int sample(PgrRuntimeTransportSample *out){out->snapshot_fresh=fresh;out->fault=0;return 0;}
int get_bool(uint32_t field,int *out){assert(field==36||field==38);*out=field==36?allowed:visible;return 0;}
int get_string(uint32_t field,char *out,uint32_t cap,uint32_t *len){assert(field==7);*len=config.size();if(cap<config.size())return -1;memcpy(out,config.data(),config.size());return 0;}
PgrRuntimeTransportApi transport{};
uintptr_t gc_new(void *o,int){auto h=next_root++;roots[h]=o;return h;}
void *gc_get(uintptr_t h){auto i=roots.find(h);return i==roots.end()?nullptr:i->second;}
void gc_free(uintptr_t h){assert(roots.erase(h)==1);}
void *object_class(void *o){return static_cast<Obj*>(o)->cls;}
void *object_new(void *cls){assert(cls==request.cls);req_item=0;req_encounter=0;req_spawn=nullptr;return &request;}
void *unbox(void *o){return &static_cast<Obj*>(o)->value;}
enum Fields {MAP=101,SPECIES,CP,ATK,DEF,STA,MULT,ADD,DISPLAY,SHINY,ITEM,ENCID,SPAWN,STATUS,RPC,STRONG,ENCOUNTER_STATUS,ENCOUNTER_POKEMON,WILD_POKEMON,INCENSE_RESPONSE,INCENSE_POKEMON,INCENSE_STATUS};
enum Methods {ENCOUNTER=201,SPAWN_ID,COUNT,CTOR,OPEN,MAKE,CLOSED};
void field_get(void *o,void *field,void *out){
 switch(uintptr_t(field)){
 case MAP:assert(o==&wild);*static_cast<void**>(out)=encounter_ptr;break;
 case ENCOUNTER_STATUS:assert(o==&encounter_response);*static_cast<int*>(out)=encounter_status;break;
 case ENCOUNTER_POKEMON:assert(o==&encounter_response);*static_cast<void**>(out)=wild_ptr;break;
 case WILD_POKEMON:assert(o==&wild_proto);*static_cast<void**>(out)=pokemon_ptr;break;
 case INCENSE_STATUS:assert(o==&incense_response);*static_cast<int*>(out)=incense_status;break;
 case INCENSE_RESPONSE:assert(o==&incense_map);*static_cast<void**>(out)=&incense_response;break;
 case INCENSE_POKEMON:assert(o==&incense_response);*static_cast<void**>(out)=pokemon_ptr;break;
 case SPECIES:*static_cast<int*>(out)=species;break;case CP:*static_cast<int*>(out)=cp;break;
 case ATK:*static_cast<int*>(out)=o==&preview?0:atk;break;case DEF:*static_cast<int*>(out)=o==&preview?0:def;break;case STA:*static_cast<int*>(out)=o==&preview?0:sta;break;
 case MULT:case ADD:*static_cast<float*>(out)=0;break;
 case DISPLAY:assert(o==&pokemon||o==&preview);*static_cast<void**>(out)=o==&preview?&preview_display:&display;break;case SHINY:*static_cast<uint8_t*>(out)=o==&preview_display?false:shiny;break;
 case ITEM:*static_cast<int*>(out)=req_item;break;case ENCID:*static_cast<uint64_t*>(out)=req_encounter;break;
 case SPAWN:*static_cast<void**>(out)=req_spawn;break;case STATUS:*static_cast<int*>(out)=int(response.value);break;
 case RPC:assert(o==&bag);*static_cast<void**>(out)=&rpc;break;default:assert(false);
 case STRONG:assert(o==&display);*static_cast<uint8_t*>(out)=mighty;break;
 }
}
void field_set(void *o,void *field,void *value){assert(o==&request);if(uintptr_t(field)==ITEM)req_item=*static_cast<int*>(value);else{assert(uintptr_t(field)==ENCID);req_encounter=*static_cast<uint64_t*>(value);}}
void set_ref(void *o,void *field,void *value){assert(o==&request&&uintptr_t(field)==SPAWN);req_spawn=value;}
void *invoke(void *method,void *o,void **args,void **exception){
 *exception=nullptr;
 switch(uintptr_t(method)){
 case COUNT:{assert(o==&bag);int item=*static_cast<int*>(args[0]);assert(item>=1&&item<800&&item!=4);boxed_int.value=stock[item];return &boxed_int;}
 case ENCOUNTER:assert(o==&wild);boxed_id.value=encounter;return &boxed_id;
 case SPAWN_ID:return &spawn;
 case CTOR:return nullptr;
 case MAKE:if(revoke_reflection)allowed=false;return &closed;
 case CLOSED:
  assert(o==&rpc);assert(*static_cast<int*>(args[0])==42);assert(args[1]==&request);
  assert(*static_cast<int*>(args[2])==0&&*static_cast<int*>(args[3])==10000&&*static_cast<int*>(args[4])==0);
  assert(req_spawn==&spawn);sent_encounter=req_encounter;++sends;
  if(throw_send){*exception=tag(999);return nullptr;}return &promise;
 default:assert(false);return nullptr;
 }
}
void *method_name(void *,const char *name,int count){if(!strcmp(name,"SendRpc")){assert(count==5);return tag(OPEN);}assert(!strcmp(name,"MakeGenericMethod")&&count==1);return tag(MAKE);}
bool is_generic(void *m){return m==tag(OPEN);}
unsigned param_count(void *m){assert(m==tag(OPEN)||m==tag(CLOSED));return 5;}
void *method_object(void *,void *){return &reflection;}
void *class_type(void *c){return c;}
void *type_object(void *){return &type;}
void barrier(void *,void **slot,void *value){*slot=value;}
void *from_reflection(void *o){assert(o==&closed);return tag(CLOSED);}
bool inflated(void *m){return m==tag(CLOSED);}
void *array_new(void *,uintptr_t size){assert(size==2);return &array_obj;}
PgrSmartBinding binding(){
 PgrSmartBinding b{};b.version=PGR_SMART_BINDING_VERSION;b.size=sizeof(b);
 b.gc_new=(void*)gc_new;b.gc_get=(void*)gc_get;b.gc_free=(void*)gc_free;b.object_get_class=(void*)object_class;b.object_new=(void*)object_new;b.object_unbox=(void*)unbox;b.runtime_invoke=(void*)invoke;
 b.field_get_value=(void*)field_get;b.field_set_value=(void*)field_set;b.field_set_value_object=(void*)set_ref;b.array_new=(void*)array_new;
 b.class_get_method_from_name=(void*)method_name;b.method_is_generic=(void*)is_generic;b.method_get_param_count=(void*)param_count;b.method_get_object=(void*)method_object;b.class_get_type=(void*)class_type;b.type_get_object=(void*)type_object;b.gc_wbarrier_set_field=(void*)barrier;b.method_get_from_reflection=(void*)from_reflection;b.method_is_inflated=(void*)inflated;
 b.class_wildmap=wild.cls;b.class_pokemon_proto=pokemon.cls;b.class_display_proto=display.cls;b.class_item_bag=bag.cls;b.class_rpc=rpc.cls;b.class_use_item_req=request.cls;b.class_use_item_out=response.cls;b.class_type=type.cls;b.class_int=boxed_int.cls;b.class_bool=tag(10);b.class_ulong=boxed_id.cls;b.class_string=spawn.cls;
 void **fields[]={&b.f_map_response,&b.f_proto_id,&b.f_proto_cp,&b.f_proto_atk,&b.f_proto_def,&b.f_proto_sta,&b.f_proto_cpmul,&b.f_proto_addcpmul,&b.f_proto_display,&b.f_display_shiny,&b.f_req_item,&b.f_req_encid,&b.f_req_spawn,&b.f_out_status,&b.f_bag_rpc};
 for(unsigned i=0;i<15;i++)*fields[i]=tag(MAP+i);
 b.class_encounter=encounter_response.cls;b.class_wild_proto=wild_proto.cls;b.f_encounter_status=tag(ENCOUNTER_STATUS);b.f_encounter_pokemon=tag(ENCOUNTER_POKEMON);b.f_wild_pokemon=tag(WILD_POKEMON);b.encounter_success=1;
 b.m_get_encounter_id=tag(ENCOUNTER);b.m_get_spawn_id=tag(SPAWN_ID);b.m_item_count=tag(COUNT);b.m_req_ctor=tag(CTOR);b.rpc_id=42;b.status_success=1;return b;
}
PgrSmartSettings parse(const std::string &s){PgrSmartSettings out{};assert(pgr_smart_parse_settings(s.data(),s.size(),&out)==0);return out;}
void pure_tests(){
 assert(pgr_smart_parse_settings(nullptr,0,nullptr)==PGR_SMART_ERR_NULL_ARG);
 auto s=parse("1;0;1;0;1;1500;30;3;1;");assert(!s.enabled&&s.ball==1);
 for(const std::string &bad:{"","2;1;1;0;1;1500;30;3;1;","1;1;4;0;1;1500;30;3;1;","1;1;1;707;1;1500;30;3;1;","1;1;1;0;2;1500;30;3;1;","1;1;1;0;1;10001;30;3;1;","1;1;1;0;1;1500;51;3;1;","1;1;1;0;1;1500;30;4;1;","1;1;1;0;1;1500;30;3;2;","1;1;1;0;1;1500;30;3;1;0","1;1;1;0;1;1500;30;3;1;2001","1;1;1;0;1;1500;30;3;1;1,","1;1;1;0;1;1500;30;3;1;1;;"})assert(!parse(bad).enabled);
 assert(!parse(std::string(PGR_SMART_CONFIG_MAX+1,'x')).enabled);
 std::string ids;for(int i=1;i<=200;i++){if(i>1)ids+=',';ids+=std::to_string(i);}assert(parse("1;1;1;0;1;1500;30;3;1;"+ids).species_count==200);assert(!parse("1;1;1;0;1;1500;30;3;1;"+ids+",201").enabled);
 s=parse("1;1;2;701;1;1500;30;2;0;25,1,25");assert(s.species_count==2&&s.species[0]==1&&s.species[1]==25);
 PgrSmartDecision d{};
 // Version 9 splits the premium rules, including when one Pokemon matches both.
 for(int shiny_rule=0;shiny_rule<2;++shiny_rule)for(int iv_rule=0;iv_rule<2;++iv_rule){
  auto split=parse("9;1;1;0;"+std::to_string(shiny_rule)+";0;0;3;1;0;75;;;0;0;0;0;0;"+std::to_string(iv_rule));
  assert(split.enabled&&split.premium==shiny_rule&&split.premium_iv==iv_rule);
  for(bool is_shiny:{false,true})for(int iv:{40,41,45,46})for(bool known:{false,true}){
   pgr_smart_decide(&split,is_shiny,iv,known,100,20,99,&d);
   const bool premium=(shiny_rule&&is_shiny)||(iv_rule&&known&&iv>=41&&iv<=45);
   assert(d.ball==(premium?3:1)&&d.berry==(premium?706:0));
  }
 }
 for(int on=0;on<2;++on){
  auto old=parse("8;1;1;0;"+std::to_string(on)+";0;0;3;1;0;75;;;0;0;0;0;0");
  assert(old.enabled&&old.premium==on&&old.premium_iv==on);
 }
 for(const std::string &bad:{"9;1;1;0;1;0;0;3;1;0;75;;;0;0;0;0;0", "9;1;1;0;1;0;0;3;1;0;75;;;0;0;0;0;0;2", "9;1;1;0;1;0;0;3;1;0;75;;;0;0;0;0;0;-1", "9;1;1;0;1;0;0;3;1;0;75;;;0;0;0;0;0;1;"})assert(!parse(bad).enabled);
 // Version 10: an ordered list of up to three unique standard berries; empty is Off.
 {auto v=parse("10;1;2;708,701;1;1500;30;3;1;0;75;;;0;0;0;0;0;1");assert(v.enabled&&v.berry_count==2&&v.berries[0]==708&&v.berries[1]==701);
  v=parse("10;1;2;;1;1500;30;3;1;0;75;;;0;0;0;0;0;1");assert(v.enabled&&v.berry_count==0);
  v=parse("10;1;2;701;1;1500;30;3;1;0;75;;;0;0;4;0;0;1");assert(v.enabled&&v.berry_count==1&&v.speed==4); // slowest speed
  v=parse("9;1;2;0;1;1500;30;3;1;0;75;;;0;0;0;0;0;1");assert(v.enabled&&v.berry_count==0);
  v=parse("9;1;2;706;1;1500;30;3;1;0;75;;;0;0;0;0;0;1");assert(v.enabled&&v.berry_count==1&&v.berries[0]==706);}
 // Version 11: legendary, mythical and Ultra Beast species get Ultra + Golden Razz on their own switch.
 {const size_t n=sizeof(PGR_SMART_RARE_SPECIES)/sizeof(PGR_SMART_RARE_SPECIES[0]);
  for(size_t i=1;i<n;++i)assert(PGR_SMART_RARE_SPECIES[i-1]<PGR_SMART_RARE_SPECIES[i]);
  for(int id:{144,145,146,150,151,251,384,493,494,718,793,800,809,890,898,1007,1025})assert(pgr_smart_rare_species(id));
  for(int id:{0,1,25,143,808,999,1009,1026,2000})assert(!pgr_smart_rare_species(id));
  auto v=parse("11;1;1;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0;1");assert(v.enabled&&v.premium_rare==1&&!v.premium&&!v.premium_iv);
  pgr_smart_decide(&v,false,0,false,100,20,144,&d);assert(d.ball==3&&d.berry==706);
  assert(pgr_smart_rule_berry(&v,false,0,false,144)==706&&pgr_smart_rule_berry(&v,false,0,false,25)==0);
  pgr_smart_decide(&v,false,0,false,100,20,808,&d);assert(d.ball==1&&d.berry==701);   // Meltan is not on the list
  pgr_smart_decide(&v,false,0,false,100,20,25,&d);assert(d.ball==1&&d.berry==701);
  v=parse("11;1;1;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0;0");assert(v.enabled&&!v.premium_rare);
  pgr_smart_decide(&v,false,0,false,100,20,144,&d);assert(d.ball==1&&d.berry==701);
  assert(!parse("10;1;1;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0").premium_rare);           // older configs: off
  for(const std::string &bad:{"11;1;1;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0","11;1;1;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0;2",
     "11;1;1;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0;1;","10;1;1;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0;1"})assert(!parse(bad).enabled);}
 // Version 12: Highest ball caps the fallback and auto ball of an ordinary catch; a rule's Ultra is exempt.
 {auto v=parse("11;1;1;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0;1");assert(v.max_ball==3);           // older: any ball
  v=parse("12;1;1;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0;1;2");assert(v.enabled&&v.max_ball==2&&v.premium_rare==1);
  assert(pgr_smart_ball_cap(&v,1)==2&&pgr_smart_ball_cap(&v,3)==3);                            // rule's Ultra kept
  v=parse("12;1;1;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0;1;1");assert(pgr_smart_ball_cap(&v,1)==1);
  v=parse("12;1;2;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0;1;1");assert(pgr_smart_ball_cap(&v,2)==2); // standard above the cap
  v=parse("12;1;3;701;0;0;0;3;1;1;75;;;0;0;0;0;0;0;1;1");assert(pgr_smart_ball_cap(&v,1)==1); // by catch chance: standard unused
  assert(pgr_smart_ball_cap(nullptr,1)==3);
  for(const std::string &bad:{"12;1;1;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0;1","12;1;1;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0;1;0",
     "12;1;1;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0;1;4","12;1;1;701;0;0;0;3;1;0;75;;;0;0;0;0;0;0;1;2;"})assert(!parse(bad).enabled);}
 for(const std::string &bad:{"10;1;2;0;1;1500;30;3;1;0;75;;;0;0;0;0;0;1","10;1;2;707;1;1500;30;3;1;0;75;;;0;0;0;0;0;1","10;1;2;701,701;1;1500;30;3;1;0;75;;;0;0;0;0;0;1",
   "10;1;2;701,703,705,706;1;1500;30;3;1;0;75;;;0;0;0;0;0;1","10;1;2;701,;1;1500;30;3;1;0;75;;;0;0;0;0;0;1","9;1;2;701,703;1;1500;30;3;1;0;75;;;0;0;0;0;0;1",
   "10;1;2;701;1;1500;30;3;1;0;75;;;0;0;0;0;0","10;1;2;701;1;1500;30;3;1;0;75;;;0;0;6;0;0;1"})assert(!parse(bad).enabled);
 // Ludicrous (5): Fastest's throw wait in each of eight lanes and an immediate rescan; every other speed one lane.
 {auto v=parse("10;1;2;701;1;1500;30;3;1;0;75;;;0;0;5;0;0;1");assert(v.enabled&&v.speed==5);
  assert(pgr_smart_throw_base_ms(5)==500&&pgr_smart_throw_jitter_ms(5)==201&&pgr_smart_rescan_ms(5)==1&&pgr_smart_catch_lanes(5)==8);
  for(int speed:{0,1,2,3,4})assert(pgr_smart_catch_lanes(speed)==1);}
 {auto list=parse("10;1;2;706,705,701;0;1500;30;3;1;0;75;25;;0;0;0;0;0;0");
  int none[3]={0,0,0},second[3]={0,4,9},first[3]={1,0,0},third[3]={0,0,2};
  assert(pgr_smart_standard_berry(&list,none)==0&&pgr_smart_standard_berry(&list,second)==705&&pgr_smart_standard_berry(&list,first)==706);
  assert(pgr_smart_standard_berry(&list,third)==701); // the first two are out: the third is used
  assert(pgr_smart_rule_berry(&list,false,0,false,25)==705&&pgr_smart_rule_berry(&list,false,0,false,1)==0);
  pgr_smart_decide(&list,false,0,false,100,-1,1,&d);assert(d.berry==706);   // the first standard berry before stock
  pgr_smart_decide(&list,false,0,false,100,-1,25,&d);assert(d.berry==705);} // candy rule beats the list
 pgr_smart_decide(&s,true,0,false,0,-1,25,&d);assert(d.ball==3&&d.berry==706); // premium beats candy
 pgr_smart_decide(&s,false,41,true,0,-1,25,&d);assert(d.ball==3&&d.berry==706);
 pgr_smart_decide(&s,false,40,true,1499,59,25,&d);assert(d.ball==2&&d.berry==705&&d.grade==2&&!d.curve);
 pgr_smart_decide(&s,false,45,false,1500,-1,99,&d);assert(d.ball==3&&d.berry==701); // invalid IV never implies premium
 pgr_smart_decide(&s,false,0,true,0,60,99,&d);assert(d.ball==3);
 s.high_cp=0;s.high_level=0;s.premium=0;s.premium_iv=0;pgr_smart_decide(&s,true,45,true,10000,100,25,&d);assert(d.ball==2&&d.berry==705);
 s.enabled=0;pgr_smart_decide(&s,true,45,true,10000,100,25,&d);assert(!d.enabled&&d.ball==0);
 // Version 2: auto ball and its target sit before the species list; version 1 means auto ball off.
 s=parse("2;1;2;701;1;1500;30;3;1;1;85;25");assert(s.enabled&&s.auto_ball==1&&s.auto_target==85&&s.species_count==1&&s.species[0]==25&&s.berry_count==1&&s.berries[0]==701);
 s=parse("1;1;2;0;1;1500;30;3;1;");assert(s.enabled&&!s.auto_ball&&s.auto_target==75);
 for(const std::string &bad:{"2;1;1;0;1;1500;30;3;1;2;75;","2;1;1;0;1;1500;30;3;1;1;0;","2;1;1;0;1;1500;30;3;1;1;100;","1;1;1;0;1;1500;30;3;1;1;75;","2;1;1;0;1;1500;30;3;1;1;75;;","3;1;1;0;1;1500;30;3;1;1;75;"})assert(!parse(bad).enabled);
 // Version 3 appends the catch-only list; empty catches every species.
 s=parse("3;1;2;0;1;1500;30;3;1;0;75;25;415,415,1");assert(s.enabled&&s.species_count==1&&s.catch_count==2&&s.catch_species[0]==1&&s.catch_species[1]==415);
 assert(pgr_smart_catch_wanted(&s,415)&&pgr_smart_catch_wanted(&s,1)&&!pgr_smart_catch_wanted(&s,25));
 s=parse("3;1;2;0;1;1500;30;3;1;0;75;;");assert(s.enabled&&s.catch_count==0&&pgr_smart_catch_wanted(&s,25));
 assert(parse("3;1;2;0;1;1500;30;3;1;0;75;"+ids+";"+ids).catch_count==200);
 for(const std::string &bad:{"3;1;2;0;1;1500;30;3;1;0;75;;0","3;1;2;0;1;1500;30;3;1;0;75;;2001","3;1;2;0;1;1500;30;3;1;0;75;;1,","3;1;2;0;1;1500;30;3;1;0;75;;;","2;1;2;0;1;1500;30;3;1;0;75;;415"})assert(!parse(bad).enabled);
 // The catch-only list holds every dex id (an inverted selection is "all but a few"); candy stays at 200.
 {std::string all;for(int i=1;i<=2000;i++){if(i>1)all+=',';all+=std::to_string(i);}
  s=parse("12;1;3;708,701,706;1;10000;50;3;1;1;99;"+ids+";"+all+";3;1;5;1;1;1;1;3");
  assert(s.enabled&&s.species_count==200&&s.catch_count==2000&&pgr_smart_catch_wanted(&s,2000)&&s.max_ball==3);
  assert(!parse("3;1;2;0;1;1500;30;3;1;0;75;;"+all+",1").enabled);
  std::string but;for(int i=1;i<=1025;i++)if(i!=16&&i!=19){if(!but.empty())but+=',';but+=std::to_string(i);}
  s=parse("3;1;2;0;1;1500;30;3;1;0;75;;"+but);
  assert(s.enabled&&s.catch_count==1023&&!pgr_smart_catch_wanted(&s,16)&&!pgr_smart_catch_wanted(&s,19)&&pgr_smart_catch_wanted(&s,1025));}
 // Version 4: throw variety appended; version 3 means variety off.
 assert(parse("3;1;2;0;1;1500;30;3;1;0;75;;").variety==0);
 s=parse("4;1;2;0;1;1500;30;3;1;0;75;25;415;2");assert(s.enabled&&s.variety==2&&s.catch_count==1&&s.species_count==1);
 assert(!s.mighty_safari);
 s=parse("5;1;2;0;1;1500;30;3;1;0;75;25;415;2;1");assert(s.enabled&&s.variety==2&&s.mighty_safari&&s.catch_count==1);
 assert(s.speed==0&&pgr_smart_throw_base_ms(s.speed)==1200&&pgr_smart_rescan_ms(s.speed)==2500);
 s=parse("6;1;2;0;1;1500;30;3;1;0;75;25;415;2;1;4");assert(s.enabled&&s.speed==4&&pgr_smart_throw_base_ms(4)==4200&&pgr_smart_rescan_ms(4)==6000&&pgr_smart_throw_base_ms(3)==2400&&pgr_smart_rescan_ms(3)==4000);
 assert(!parse("6;1;2;0;1;1500;30;3;1;0;75;25;415;2;1;6").enabled);
 s=parse("6;1;2;0;1;1500;30;3;1;0;75;25;415;2;1;2");assert(s.enabled&&s.mighty_safari&&s.speed==2&&s.catch_count==1);
 assert(pgr_smart_throw_base_ms(2)==500&&pgr_smart_throw_jitter_ms(2)==201&&pgr_smart_rescan_ms(2)==1000&&pgr_smart_throw_base_ms(1)==800&&pgr_smart_throw_base_ms(9)==1200);
 // Version 7: catch only shinies appended; version 6 means off.
 assert(!s.shiny_only);
 s=parse("7;1;2;0;1;1500;30;3;1;0;75;25;415;2;1;2;1");assert(s.enabled&&s.shiny_only&&s.speed==2&&s.mighty_safari&&s.catch_count==1);
 assert(!parse("7;1;2;0;1;1500;30;3;1;0;75;;;0;0;0;0").shiny_only&&parse("7;1;2;0;1;1500;30;3;1;0;75;;;0;0;0;0").enabled);
 // Version 8: catch only backgrounds appended; version 7 means off.
 assert(!s.background_only);
 s=parse("8;1;2;0;1;1500;30;3;1;0;75;25;415;2;1;2;0;1");assert(s.enabled&&s.background_only&&!s.shiny_only&&s.speed==2&&s.catch_count==1);
 for(const std::string &bad:{"8;1;2;0;1;1500;30;3;1;0;75;;;0;0;0;0","8;1;2;0;1;1500;30;3;1;0;75;;;0;0;0;0;2","8;1;2;0;1;1500;30;3;1;0;75;;;0;0;0;0;1;","7;1;2;0;1;1500;30;3;1;0;75;;;0;0;0;0;1"})assert(!parse(bad).enabled);
 {PgrSmartSettings r{};assert(pgr_smart_rarity_wanted(&r,false,false));
  r.shiny_only=1;assert(pgr_smart_rarity_wanted(&r,true,false)&&!pgr_smart_rarity_wanted(&r,false,true));
  r.background_only=1;assert(pgr_smart_rarity_wanted(&r,false,true)&&pgr_smart_rarity_wanted(&r,true,false)&&!pgr_smart_rarity_wanted(&r,false,false));
  r.shiny_only=0;assert(pgr_smart_rarity_wanted(&r,false,true)&&!pgr_smart_rarity_wanted(&r,true,false));}
 for(const std::string &bad:{"7;1;2;0;1;1500;30;3;1;0;75;;;0;0;0","7;1;2;0;1;1500;30;3;1;0;75;;;0;0;0;2","7;1;2;0;1;1500;30;3;1;0;75;;;0;0;0;-1","7;1;2;0;1;1500;30;3;1;0;75;;;0;0;0;1;","6;1;2;0;1;1500;30;3;1;0;75;;;0;0;0;1"})assert(!parse(bad).enabled);
 for(const std::string &bad:{"6;1;2;0;1;1500;30;3;1;0;75;;;0;0","6;1;2;0;1;1500;30;3;1;0;75;;;0;0;6","6;1;2;0;1;1500;30;3;1;0;75;;;0;0;-1","6;1;2;0;1;1500;30;3;1;0;75;;;0;0;1;","5;1;2;0;1;1500;30;3;1;0;75;;;0;0;1"})assert(!parse(bad).enabled);
 for(const std::string &bad:{"5;1;2;0;1;1500;30;3;1;0;75;;;0", "5;1;2;0;1;1500;30;3;1;0;75;;;0;2", "5;1;2;0;1;1500;30;3;1;0;75;;;0;-1", "5;1;2;0;1;1500;30;3;1;0;75;;;0;1;", "4;1;2;0;1;1500;30;3;1;0;75;;;0;1"})assert(!parse(bad).enabled);
 for(const std::string &bad:{"4;1;2;0;1;1500;30;3;1;0;75;;;4","4;1;2;0;1;1500;30;3;1;0;75;;;-1","4;1;2;0;1;1500;30;3;1;0;75;;","3;1;2;0;1;1500;30;3;1;0;75;;;1","4;1;2;0;1;1500;30;3;1;0;75;;;1;"})assert(!parse(bad).enabled);
 for(int variety=1;variety<=3;++variety){
  int seen[4]={};for(uint32_t r=0;r<1200;++r)++seen[pgr_smart_variety_grade(variety,r*2654435761u)];
  for(int g=0;g<4;++g){const bool in=g>=3-variety;assert(in?seen[g]>=1200/(variety+1)/2:seen[g]==0);}
 }
 s=parse("2;1;2;0;1;1500;30;3;1;1;75;");assert(s.catch_count==0);
 pgr_smart_decide(&s,false,20,true,100,10,99,&d);assert(d.ball==1);       // auto ball starts from a Poke Ball
 pgr_smart_decide(&s,true,20,true,100,10,99,&d);assert(d.ball==3&&d.berry==706); // premium still Ultra
 // Autoball ignores CP and level independently and together, preserving the saved values.
 pgr_smart_decide(&s,false,20,true,1500,10,99,&d);assert(d.ball==1);
 pgr_smart_decide(&s,false,20,true,100,60,99,&d);assert(d.ball==1);
 pgr_smart_decide(&s,false,20,true,2000,80,99,&d);assert(d.ball==1);
 s.premium_iv=1;s.premium_rare=1;
 pgr_smart_decide(&s,false,41,true,2000,80,99,&d);assert(d.ball==3&&d.berry==706);
 pgr_smart_decide(&s,false,20,true,2000,80,150,&d);assert(d.ball==3&&d.berry==706);
 pgr_smart_decide(&s,false,20,true,2000,80,151,&d);assert(d.ball==3&&d.berry==706);
 s.auto_ball=0;
 pgr_smart_decide(&s,false,20,true,1500,10,99,&d);assert(d.ball==3&&d.berry==0);
 pgr_smart_decide(&s,false,20,true,100,60,99,&d);assert(d.ball==3&&d.berry==0);
 pgr_smart_decide(&s,false,20,true,1499,59,99,&d);assert(d.ball==2&&d.berry==0);
 // Chance: 1-(1-p)^(berry*throw*curve); Excellent is 2-0.1, a curveball 1.7, Golden Razz 2.5.
 auto near=[](double a,double b){return a>b-1e-9&&a<b+1e-9;};
 assert(near(pgr_smart_chance(0.5,0,0,false),0.5));
 assert(near(pgr_smart_chance(0.5,706,3,true),1-std::pow(0.5,2.5*1.9*1.7)));
 assert(near(pgr_smart_chance(0.5,705,1,false),1-std::pow(0.5,1.2)));      // Pinap does not help the catch
 assert(pgr_smart_chance(0,701,3,true)==0&&pgr_smart_chance(1,0,0,false)==1);
 const double base[4]={0,0.41,0.55,0.66};int stock_all[4]={0,10,10,10};
 assert(pgr_smart_auto_ball(base,stock_all,1,0,3,true,75)==1);  // Poke 81.8%
 assert(pgr_smart_auto_ball(base,stock_all,1,0,3,true,90)==2);  // Great 92.4%
 assert(pgr_smart_auto_ball(base,stock_all,1,0,3,true,95)==3);  // Ultra 96.9%
 assert(pgr_smart_auto_ball(base,stock_all,1,0,3,true,99)==3);  // none reaches: best chance
 assert(pgr_smart_auto_ball(base,stock_all,3,0,3,true,50)==3);  // a rule's Ultra is the floor
 int no_ultra[4]={0,10,10,0};assert(pgr_smart_auto_ball(base,no_ultra,1,0,3,true,99)==2);
 int none[4]={0,0,0,0};assert(pgr_smart_auto_ball(base,none,1,0,3,true,75)==0);
 const double blank[4]={0,0,0,0};assert(pgr_smart_auto_ball(blank,stock_all,1,0,3,true,75)==0);
 assert(pgr_smart_auto_ball(base,stock_all,1,0,0,false,75)==3); // straight Default throw: Ultra 66% is best
}
double source_base[4]={0,0.41,0.55,0.66};bool source_ok=true;int source_calls=0;
bool capture_source(void *target,uint64_t,double out[4]){assert(target==&wild);++source_calls;if(!source_ok)return false;for(int i=0;i<4;i++)out[i]=source_base[i];return true;}
}
extern "C" const void *pgrazor_runtime_transport_api(uint32_t version){return version==1?&transport:nullptr;}
int main(){
 pure_tests();transport.version=1;transport.size=sizeof(transport);transport.sample=sample;transport.get_bool=get_bool;transport.get_string=get_string;
 {// Research reads the same string: Control.smartCatchConfig()'s version 12, with an inverted catch-only list over 4 KB.
  const std::string saved=config;std::string catches;for(int i=1;i<=1025;i++)if(i!=16){if(!catches.empty())catches+=',';catches+=std::to_string(i);}
  auto research=[&](const std::string &text){config=text;return pgr_research::throw_settings(&transport);};
  auto is=[](pgr_research::Throw t,int ball,int grade,bool curve){return t.ball==ball&&t.grade==grade&&t.curve==curve;};
  const std::string tail=";0;0;0;0;0;1;1;3";
  assert(is(research("12;1;2;706,701;1;1500;30;1;0;0;75;25;415"+tail),2,1,false));
  const std::string large="12;1;3;706,701;1;1500;30;2;0;0;75;1,4,7,25,133,147,246,371,374,443,633,704,782,885,996;"+catches+tail;
  assert(large.size()>4096&&is(research(large),3,2,false));
  assert(is(research("13;1;3;706;1;1500;30;2;0"),1,3,true)&&is(research(std::string(PGR_SMART_CONFIG_MAX+1,'1')),1,3,true));
  assert(is(pgr_research::throw_settings(nullptr),1,3,true));config=saved;}
 auto b=binding();assert(pgr_smart_bind(nullptr)==PGR_SMART_ERR_NULL_ARG);auto bad=b;bad.gc_new=nullptr;assert(pgr_smart_bind(&bad)==PGR_SMART_ERR_MISSING_PTR);bad=b;bad.version=1;assert(pgr_smart_bind(&bad)==PGR_SMART_ERR_BAD_VERSION);
 for(auto member:{&PgrSmartBinding::class_encounter,&PgrSmartBinding::class_wild_proto,&PgrSmartBinding::f_encounter_status,&PgrSmartBinding::f_encounter_pokemon,&PgrSmartBinding::f_wild_pokemon}){bad=b;bad.*member=nullptr;assert(pgr_smart_bind(&bad)==PGR_SMART_ERR_MISSING_PTR);}
 assert(pgr_smart_bind(&b)==0);assert(pgr_smart_bind(&b)==0);bad=b;bad.rpc_id++;assert(pgr_smart_bind(&bad)==PGR_SMART_ERR_RECONFIG);
 auto tid=uint64_t(gettid());PgrSmartDecision d{};stock[1]=10;stock[4]=999;stock[705]=5;
 config="1;1;3;705;1;1500;30;3;1;25";
 assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==1&&d.berry==705);assert(roots.empty());
 stock[705]=0;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.berry==0);assert(roots.empty());
 stock[1]=0;assert(pgr_smart_plan(&wild,&bag,tid,&d)==PGR_SMART_NO_BALLS);assert(roots.empty()); // Master stock cannot rescue
 stock[1]=10;assert(pgr_smart_plan(&wild,&bag,tid+1,&d)==0&&!d.enabled);assert(roots.empty());
 fresh=false;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&!d.enabled);fresh=true;
 uint64_t ph=99,rh=99;
 assert(pgr_smart_berry(&wild,&bag,705,tid,2500,&ph,&rh)==0&&ph==0&&rh==0&&sends==0);assert(roots.empty());
 stock[705]=5;assert(pgr_smart_berry(&wild,&bag,705,tid,2500,&ph,&rh)==1);assert(sends==1&&sent_encounter==encounter&&req_item==705&&roots.size()==2);gc_free(ph);gc_free(rh);assert(roots.empty());
 revoke_reflection=true;assert(pgr_smart_berry(&wild,&bag,705,tid,2500,&ph,&rh)==0&&ph==0&&rh==0&&sends==1);assert(roots.empty());revoke_reflection=false;allowed=true;
 visible=false;assert(pgr_smart_berry(&wild,&bag,705,tid,2500,&ph,&rh)==1&&sends==2);gc_free(ph);gc_free(rh);assert(roots.empty());visible=true;
 assert(pgr_smart_berry(&wild,&bag,4,tid,2500,&ph,&rh)==PGR_SMART_ERR_SHAPE&&sends==2);assert(roots.empty());
 throw_send=true;assert(pgr_smart_berry(&wild,&bag,705,tid,2500,&ph,&rh)==PGR_SMART_ERR_MANAGED&&sends==3&&ph==0&&rh==0);assert(roots.empty());
 // Auto ball through plan(): the source's rates, the stock, the rules and the no-rates fallback.
 pgr_smart_set_capture_source(capture_source);stock[1]=10;stock[2]=10;stock[3]=10;stock[705]=0;
 config="1;1;3;0;1;1500;30;3;1;";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==3&&source_calls==0); // version 1: off
 config="2;1;3;0;1;1500;30;3;1;0;75;";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==3&&source_calls==0);
 config="2;1;3;0;1;1500;30;3;1;1;75;";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==1&&source_calls==1);
 config="2;1;3;0;1;1500;30;3;1;1;90;";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==2);
 stock[2]=0;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==3);stock[2]=10;
 stock[3]=0;config="2;1;3;0;1;1500;30;3;1;1;99;";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==2);stock[3]=10;
 source_ok=false;config="2;1;2;0;1;1500;30;3;1;1;75;";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==2); // no rates: standard ball
 cp=2000;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==2); // no rates: still the standard ball
 source_ok=true;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==1); // 75% met by Poké Ball
 config="2;1;2;0;1;1500;30;3;1;1;90;";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==2);
 config="2;1;2;0;1;1500;30;3;1;0;75;";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==3);cp=100;
 stock[1]=0;stock[2]=0;stock[3]=0;assert(pgr_smart_plan(&wild,&bag,tid,&d)==PGR_SMART_NO_BALLS);stock[1]=10;stock[2]=10;stock[3]=10;
 assert(roots.empty());pgr_smart_set_capture_source(nullptr);
 // Regression: confirmed response has 13/14/15, while preview data has 0/0/0.
 config="9;1;1;0;0;0;0;3;1;0;75;;;0;0;0;0;0;1";
 atk=13;def=14;sta=15;stock[706]=5;
 assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==3&&d.berry==706);assert(roots.empty());
 stock[706]=0;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==3&&d.berry==0);stock[706]=5;
 pokemon_ptr=&preview;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==1&&d.berry==0);pokemon_ptr=&pokemon;
 // Shiny-only still selects premium independently from IV, using the response display.
 config="9;1;1;0;1;0;0;3;1;0;75;;;0;0;0;0;0;0";atk=def=sta=0;shiny=true;
 assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==3&&d.berry==706);
 pokemon_ptr=&preview;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==1&&d.berry==0);pokemon_ptr=&pokemon;
 shiny=false;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==1&&d.berry==0);
 // Missing, failed, or wrong-identity encounter data must not become a default throw.
 encounter_ptr=nullptr;assert(pgr_smart_plan(&wild,&bag,tid,&d)==PGR_SMART_ERR_IDENTITY&&!d.enabled);encounter_ptr=&encounter_response;
 encounter_ptr=&wild_proto;assert(pgr_smart_plan(&wild,&bag,tid,&d)==PGR_SMART_ERR_IDENTITY&&!d.enabled);encounter_ptr=&encounter_response;
 encounter_status=0;assert(pgr_smart_plan(&wild,&bag,tid,&d)==PGR_SMART_ERR_SHAPE&&!d.enabled);encounter_status=1;
 wild_ptr=nullptr;assert(pgr_smart_plan(&wild,&bag,tid,&d)==PGR_SMART_ERR_IDENTITY&&!d.enabled);wild_ptr=&pokemon;
 assert(pgr_smart_plan(&wild,&bag,tid,&d)==PGR_SMART_ERR_IDENTITY&&!d.enabled);wild_ptr=&wild_proto;
 pokemon_ptr=&wild_proto;assert(pgr_smart_plan(&wild,&bag,tid,&d)==PGR_SMART_ERR_IDENTITY&&!d.enabled);pokemon_ptr=&pokemon;
 assert(roots.empty());
 // Incense/lure response has a direct PokemonProto instead of a WildPokemonProto wrapper.
 PgrVgpIncense incense{};incense.klass=incense_map.cls;incense.f_response=tag(INCENSE_RESPONSE);incense.class_response=incense_response.cls;
 incense.f_result=tag(INCENSE_STATUS);incense.f_pokemon=tag(INCENSE_POKEMON);incense.success=2;
 g_pgr_vgp_kinds[0].store(&incense);shiny=true;
 assert(pgr_smart_plan(&incense_map,&bag,tid,&d)==0&&d.ball==3&&d.berry==706);
 // The incense walk's bird option never changes ordinary Autopilot filters.
 const auto previous=config;
 config="12;1;1;;0;0;0;1;0;0;75;;;0;0;0;1;0;0;0;1";shiny=false;
 for(int id:{144,145,146}){
  species=id;
  assert(pgr_smart_plan(&incense_map,&bag,tid,&d)==PGR_SMART_SKIP_SPECIES&&!d.enabled);
 }
 species=25;shiny=true;config=previous;
 incense_status=0;assert(pgr_smart_plan(&incense_map,&bag,tid,&d)==PGR_SMART_ERR_SHAPE&&!d.enabled);
 incense_status=2;shiny=false;g_pgr_vgp_kinds[0].store(nullptr);assert(roots.empty());
 // Catch-only list: an unlisted species is skipped before stock is read; a listed one is planned.
 config="3;1;3;0;1;1500;30;3;1;0;75;;415";assert(pgr_smart_plan(&wild,&bag,tid,&d)==PGR_SMART_SKIP_SPECIES&&!d.enabled);assert(roots.empty());
 stock[1]=0;stock[2]=0;stock[3]=0;assert(pgr_smart_plan(&wild,&bag,tid,&d)==PGR_SMART_SKIP_SPECIES);stock[1]=10;stock[2]=10;stock[3]=10;
 config="3;1;3;0;1;1500;30;3;1;0;75;;25,415";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.enabled&&d.ball==3);assert(roots.empty());
 // Standard berry list: the first in stock, in order; a rule berry never falls back to the list.
 stock[701]=0;stock[703]=3;stock[706]=0;stock[705]=0;
 config="10;1;3;706,703,701;0;1500;30;3;1;0;75;;;0;0;0;0;0;0";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.berry==703);
 stock[706]=2;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.berry==706);stock[706]=0;
 stock[703]=0;stock[701]=4;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.berry==701); // first two out: the third
 stock[701]=0;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.berry==0);                // all three out: no berry
 stock[703]=3;config="10;1;3;706,703;0;1500;30;3;1;0;75;25;;0;0;0;0;0;0";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.berry==0); // candy Pinap out of stock
 // Premium Golden Razz out of stock: Ultra Ball, no berry, even with list berries in stock (Shiny rule, then IV rule).
 shiny=true;config="10;1;1;703,701;1;0;0;3;1;0;75;;;0;0;0;0;0;0";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==3&&d.berry==0);
 shiny=false;atk=13;def=14;sta=15;config="10;1;1;703,701;0;0;0;3;1;0;75;;;0;0;0;0;0;1";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==3&&d.berry==0);
 atk=def=sta=0;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==1&&d.berry==703); // not premium: the list applies
 stock[703]=0;stock[706]=5;assert(roots.empty());
 response.value=1;assert(pgr_smart_berry_success(&response,tid)==1);response.value=0;assert(pgr_smart_berry_success(&response,tid)==PGR_SMART_NOT_SUCCESS);assert(pgr_smart_berry_success(&spawn,tid)==PGR_SMART_ERR_IDENTITY);
 // Event preference augments smart catching; it never overrides species filters,
 // accepts absent capability, or indexes the normal stock array with an event ID.
 transport.emit=emit;stock[7]=5;stock[706]=5;shiny=true;mighty=true;
 config="5;1;3;0;1;1500;30;3;1;1;75;;;0;1";
 assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==3&&safari_reads==0);
 assert(safari_events.back().find("metadata-unavailable")!=std::string::npos);
 pgr_smart_set_safari_source(tag(STRONG),7,safari_source);
 assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==7&&d.berry==706&&d.grade==3&&d.curve);
 assert(safari_events.back().find("safari-selected")!=std::string::npos);
 stock[1]=stock[2]=stock[3]=0;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==7);
 stock[7]=0;assert(pgr_smart_plan(&wild,&bag,tid,&d)==PGR_SMART_NO_BALLS&&safari_events.back().find("no-safari-balls")!=std::string::npos);
 stock[3]=10;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==3);
 stock[7]=5;safari_offered=false;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==3&&safari_events.back().find("not-offered")!=std::string::npos);
 safari_offered=true;mighty=false;int prior=safari_reads;assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==3&&safari_reads==prior);
 mighty=true;config="5;1;3;0;1;1500;30;3;1;1;75;;;0;0";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&d.ball==3&&safari_reads==prior);
 config="5;0;3;0;1;1500;30;3;1;1;75;;;0;1";assert(pgr_smart_plan(&wild,&bag,tid,&d)==0&&!d.enabled&&safari_reads==prior);
 config="5;1;3;0;1;1500;30;3;1;1;75;;415;0;1";assert(pgr_smart_plan(&wild,&bag,tid,&d)==PGR_SMART_SKIP_SPECIES&&safari_reads==prior);
 assert(roots.empty());
 std::cout<<"smart_catch parser, policy, auto ball, stock, RPC identity, revocation and GC fixture passed\n";
}
