// Read only the currently displayed combatants. No tactics, party selection or attack calls.
// Included in smart_battle.cpp to share its metadata validation and owner-thread boundary.
namespace {
bool aod_foreground(){
 auto tr=transport();PgrRuntimeTransportSample sample{};int active=0;
 char config[16]{};uint32_t size=0;
 return tr&&tr->sample&&tr->get_bool&&tr->get_string&&tr->emit&&
    !tr->sample(&sample)&&sample.snapshot_fresh&&!sample.fault&&
    !tr->get_bool(3,&active)&&active==1&&!tr->get_string(20,config,sizeof(config)-1,&size)&&
    size==12&&!std::memcmp(config,"B2|",3)&&config[11]=='1';
}
std::string aod_move(int id){
 if(id<=0)return {};
 static std::unordered_map<int,std::string> labels;
 static bool tried=false;
 if(!tried){
  tried=true;
  for(const char *type:{"HoloPokemonMove","PokemonMove"}){
   try{
    void *k=cls("Holoholo.Rpc",type),*iter=nullptr;
    auto next=fn<void*(*)(void*,void**)>(exp("class_get_fields"));
    auto name=fn<const char*(*)(void*)>(exp("field_get_name"));
    while(void *f=next(k,&iter)){
     if((fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x8050)!=0x8050)continue;
     int value=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&value);
     auto label=pgr_format_pokemon_move_name(name(f));
     if(label.empty())continue;
     if(label.size()>5&&label.compare(label.size()-5,5,"_FAST")==0)label.resize(label.size()-5);
     bool first=true;
     for(char &ch:label){
      if(ch=='_'){ch=' ';first=true;continue;}
      if(!first)ch=char(std::tolower(static_cast<unsigned char>(ch)));
      first=false;
     }
     labels.emplace(value,label);
    }
    if(!labels.empty())break;
   }catch(const Failure&){}
  }
 }
 auto found=labels.find(id);
 return found==labels.end()?"Move #"+std::to_string(id):found->second;
}
std::string aod_roster(void *actor){
 if(!actor||klass(actor)!=vf.actor_k)return {};
 try{
  void *roster=at<void*>(actor,off(vf.actor_k,"Roster"));if(!roster)return {};
  int total=0,alive=0;
  each_entry(roster,[&](uint64_t,void *state){
   require(klass(state)==vf.pstate,"roster member");
   ++total;if(at<int32_t>(state,vf.hp)>0)++alive;
  });
  if(total>0&&total<=6)return ",\"total\":"+std::to_string(total)+",\"alive\":"+std::to_string(alive);
 }catch(const Failure&){}
 return {};
}
std::string aod_side(const Root &mon,bool legacy){
 void *p=mon.get();if(!p)return "null";
 int hp=-1,max=-1,energy=-1,dex=0,shields=-1;
 int attack=at<int32_t>(p,legacy?lf.current_attack:vf.current_attack);
 void *proto=at<void*>(p,legacy?lf.proto:vf.proto);
 if(proto&&klass(proto)==pf.k){dex=at<int32_t>(proto,pf.species);max=at<int32_t>(proto,pf.max_hp);}
 std::string roster;
 if(legacy){
  hp=at<int32_t>(p,lf.health);energy=at<int32_t>(p,lf.energy);
 }else{
  void *state=at<void*>(p,vf.state);
  if(state&&klass(state)==vf.pstate){
   hp=at<int32_t>(state,vf.hp);max=at<int32_t>(state,vf.max_hp);energy=at<int32_t>(state,vf.energy);
   void *bp=at<void*>(state,vf.battle_proto);
   if(bp&&klass(bp)==vf.bp)dex=at<int32_t>(bp,vf.bp_dex);
   void *actor=at<void*>(state,vf.actor);
   if(actor&&klass(actor)==vf.actor_k){
    roster=aod_roster(actor);
    try{
     void *n=invoke(vf.shields_left,actor);
     if(n&&klass(n)==vf.int32_k)shields=unbox<int32_t>(n);
    }catch(const Failure&){}
   }
  }
 }
 if(dex<=0)return "null";
 return "{\"dex\":"+std::to_string(dex)+",\"hp\":"+std::to_string(hp)+",\"maxHp\":"+std::to_string(max)+
        ",\"energy\":"+std::to_string(energy)+",\"shields\":"+std::to_string(shields)+roster+
        ",\"attack\":"+pgr_pokemon_dump_json_string(aod_move(attack))+"}";
}
int aod_balls(uint64_t now){
 static uint64_t next=0;static int count=-1;
 if(now<next)return count;
 next=now+5000;count=-1;
 try{
  Root items=resolve(cls("Niantic.Holoholo","IItemBag"));if(!items)return -1;
  int total=0;
  for(int id=1;id<=3;++id){
   void *args[]={&id};
   int n=unbox<int32_t>(call(items.get(),"GetItemCount",1,args));
   if(n<0||n>100000)return -1;
   total+=n;
  }
  count=total;
 }catch(const Failure&){}
 return count;
}
}
void pgr_aod_battle_sample(void *display,int battle){
 if(!display||!md||busy||owner.load()!=uint64_t(gettid())||!pgr_tactics::valid_battle(battle))return;
 static uint64_t next=0;
 const uint64_t now=clock_ms();if(now<next)return;
 next=now+950;
 if(!aod_foreground())return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}} guard;
 try{
  if(!initialized){
   auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));
   boot.version=1;boot.size=sizeof(boot);
   if(!api||!api->snapshot||api->snapshot(&boot))return;
   initialized=true;
  }
  Root button(display);
  load_proto_fields();
  void *k=klass(button.get());
  const bool legacy=k==legacy_display_class();
  Root me,foe;
  if(legacy){
   load_legacy_fields(k);
   void *a=at<void*>(button.get(),lf.a),*b=at<void*>(button.get(),lf.b);
   void *own=derives(a,lf.player)?a:derives(b,lf.player)?b:nullptr;
   if(!own)return;
   void *other=at<void*>(own,lf.opponent);
   if(!other)other=own==a?b:a;
   if(!derives(other,lf.pokemon)||derives(other,lf.player))return;
   me=Root(own);foe=Root(other);
  }else{
   load_vnext_fields(k);
   me=Root(at<void*>(button.get(),vf.own));
   if(!me||!is_battle_pokemon(me.get()))return;
   foe=Root(at<void*>(me.get(),vf.opponent));
   if(!foe||!is_battle_pokemon(foe.get()))return;
  }
  const auto own=aod_side(me,legacy),other=aod_side(foe,legacy);
  if(own=="null"&&other=="null")return;
  const std::string data=std::string("{\"battle\":\"")+battle_name(battle)+"\",\"me\":"+own+
      ",\"foe\":"+other+",\"balls\":"+std::to_string(aod_balls(now))+"}";
  if(!aod_foreground())return;
  PgrRuntimeTransportString args[]={{"aod-battle",10},{data.c_str(),uint32_t(data.size())}};
  transport()->emit(19,nullptr,0,args,2);
 }catch(...){/* Missing optional display metadata must never affect combat. */}
}
