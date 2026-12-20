// Read the same Today data as the Research UI without changing the active tab.
struct TodayRefresh {
 Root request,service;
 int64_t next=0,started=0;
 std::string player;
};
TodayRefresh today;
std::string today_class(void *o){
 require(o,"Today object");
 return fn<const char*(*)(void*)>(exp("class_get_name"))(klass(o));
}
void *today_field(void *o,const char *name,bool object){
 void *f=nullptr;
 try{f=field_info(klass(o),name);}
 catch(const Failure&){
  // Generated protobufs may expose a lowerCamelCase_ backing field.
  if(name[0]<'A'||name[0]>'Z')throw;
  std::string backing(name);
  backing[0]+='a'-'A';
  backing+="_";
  f=field_info(klass(o),backing.c_str());
 }
 void *t=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);
 void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(t);
 require(k,"Today field type");
 if(object)require(!fn<bool(*)(void*)>(exp("class_is_valuetype"))(k),"Today list type");
 return f;
}
template<class T>T today_number(void *o,const char *name,const char *expected){
 void *f=today_field(o,name,false);
 void *t=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);
 require(fn<void*(*)(void*)>(boot.meta.class_from_type)(t)==cls("System",expected),name);
 return read<T>(o,f);
}
// Some generated messages expose a property rather than a named backing field.
Root today_object(void *o,const char *name){
 try{return Root(read<void*>(o,today_field(o,name,true)));}
 catch(const Failure&){return Root(call(o,(std::string("get_")+name).c_str()));}
}
template<class Visit>void today_each(void *o,const char *name,int max,Visit visit){
 Root list=today_object(o,name);
 if(!list)return;
 int n=unbox<int>(call(list.get(),"get_Count"));
 require(n>=0&&n<=max,"Today list size");
 for(int i=0;i<n;i++){
  int index=i;void *args[]={&index};Root item(call(list.get(),"get_Item",1,args));
  if(item)visit(item.get());
 }
}
struct TodayData {
 int coins=-1;
 bool gyms=false;
 std::string timers;
 std::map<uint64_t,int64_t> ages;
 std::vector<uint64_t> order;
 void section(void *s){
  require(today_class(s)=="TodayViewSectionProto","Today section");
  // Read the two cards independently. A missing coin accessor must not discard defenders.
  try{
   Root coin=today_object(s,"Pokecoin");
   if(coin&&today_class(coin.get())=="PokecoinSectionProto"){
    int64_t value;
    try{value=today_number<int32_t>(coin.get(),"CoinsEarnedToday","Int32");}
    catch(const Failure&){
     Root boxed(call(coin.get(),"get_CoinsEarnedToday"));
     if(klass(boxed.get())==cls("System","Int32"))value=unbox<int32_t>(boxed.get());
     else if(klass(boxed.get())==cls("System","UInt32"))value=unbox<uint32_t>(boxed.get());
     else{require(klass(boxed.get())==cls("System","Int64"),"Today coin type");value=unbox<int64_t>(boxed.get());}
    }
    if(value>=0&&value<=50)coins=int(value);
   }
  }catch(const Failure&){}
  Root defenders=today_object(s,"GymPokemon");
  if(!defenders)return;
  require(!gyms&&today_class(defenders.get())=="GymPokemonSectionProto","Today defenders");
  gyms=true;
  today_each(defenders.get(),"PokemonInGym",20,[&](void *pk){
   require(today_class(pk)=="GymPokemonProto","Today defender");
   int64_t stamp=today_number<int64_t>(pk,"DeployedTimestampMs","Int64");
   int64_t now=wall_ms();
   require(stamp>0&&stamp<=now,"Today deployment time");
   int64_t age=(now-stamp)/1000;
   uint64_t id=0;
   try{
    try{id=today_number<uint64_t>(pk,"PokemonId","UInt64");}
    catch(const Failure&){id=uint64_t(today_number<int64_t>(pk,"PokemonId","Int64"));}
    if(id)ages[id]=age;
   }catch(const Failure&){ /* A missing ID does not invalidate the timer. */ }
   order.push_back(id);
   char buf[40];std::snprintf(buf,sizeof(buf),"%lld:%02d:%02d",(long long)(age/3600),int(age/60%60),int(age%60));
   if(!timers.empty())timers+=",";
   timers+=buf;
  });
 }
};
std::string today_player(){
 Root player=service("Niantic.Holoholo","IPlayerService");
 require(bool(player),"Today player");
 return text(call(player.get(),"get_PlayerId"));
}
bool refresh_today(int64_t now,TodayData &data){
 if(!today.request){
  if(now<today.next||session.active)return false;
  today.next=now+60000; // Retry failed reads sooner than normal refreshes.
  today.player=today_player();
  require(!today.player.empty(),"Today account");
  today.service=service("Niantic.Holoholo.UI.TodayView","IQuestListRpcService");
  require(today.service&&today_class(today.service.get())=="QuestListRpcService","Today service");
  today.started=now;
  today.request=Root(call(today.service.get(),"UpdateTodayView"));
  require(bool(today.request),"Today request unavailable");
  return false;
 }
 // UpdateTodayView can complete without a payload (the refreshed card is on
 // the quest service). The generic VGP poll rejects null completedValue.
 // Read the same typed completion/error flags here, allowing a void result
 // only when actual completion is confirmed and the account still matches.
 void *promise=today.request.get();
 auto promise_field=[&](const char *name,bool optional)->void*{
  void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(klass(promise),name);
  if(!f){require(optional,name);return nullptr;}
  require(!(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10),name);
  return f;
 };
 auto flag=[&](const char *name,bool optional){
  void *f=promise_field(name,optional);
  if(!f)return false;
  void *t=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);
  require(fn<void*(*)(void*)>(boot.meta.class_from_type)(t)==cls("System","Boolean"),name);
  return read<bool>(promise,f);
 };
 require(!flag("errorCalled",false)&&!flag("statusErrorCalled",true),"Today request failed");
 if(!flag("completeCalled",false)){
  require(now-today.started<20000,"Today request timed out");
  return false;
 }
 Root result;
 if(void *f=promise_field("completedValue",true)){
  void *type=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);
  void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(type);
  require(k,"Today result type");
  if(!fn<bool(*)(void*)>(exp("class_is_valuetype"))(k))result=Root(read<void*>(promise,f));
 }
 today.request=Root();
 require(today_player()==today.player,"Today account changed");
 auto inner=[&](void *tab){
  if(!tab||today_class(tab)!="CustomizeQuestTabProto")return;
  today_each(tab,"Sections",200,[&](void *s){
   if(data.coins>=0&&data.gyms)return;
   TodayData part;
   try{part.section(s);}catch(const Failure&){part.gyms=false;}
   if(data.coins<0&&part.coins>=0&&part.coins<=50)data.coins=part.coins;
   if(!data.gyms&&part.gyms){data.gyms=true;data.timers=part.timers;data.ages=part.ages;data.order=part.order;}
  });
 };
 auto outer=[&](void *tab){
  if(tab&&today_class(tab)=="CustomizeQuestOuterTabProto")
   today_each(tab,"InnerTabs",20,inner);
 };
 if(result&&today_class(result.get())=="GetQuestUiOutProto"){
  // TodayView is a single tab. Newer layouts also nest tabs under OuterTabs.
  try{Root tab=today_object(result.get(),"TodayView");
  inner(tab.get());}catch(const Failure&){}
  if(data.coins<0||!data.gyms)try{today_each(result.get(),"OuterTabs",12,outer);}catch(const Failure&){}
 }else if(result){
  inner(result.get());
  outer(result.get());
 }
 if(data.coins<0||!data.gyms){
  // A completion-only response leaves the refreshed outer tab on the service.
  // Prefer the known field; if its obfuscated name changes, find a unique
  // field of the exact outer-tab type rather than guessing another offset.
  Root cached;
  try{cached=Root(read<void*>(today.service.get(),today_field(today.service.get(),"efne",true)));
   if(cached&&today_class(cached.get())!="CustomizeQuestOuterTabProto")cached=Root();
  }catch(const Failure&){}
  if(!cached)try{
   void *iter=nullptr,*candidate=nullptr;
   auto fields=fn<void*(*)(void*,void**)>(exp("class_get_fields"));
   auto name=fn<const char*(*)(void*)>(exp("class_get_name"));
   auto is_value=fn<bool(*)(void*)>(exp("class_is_valuetype"));
   for(int i=0;i<256;++i){
    void *f=fields(klass(today.service.get()),&iter);if(!f)break;
    if(fn<int(*)(void*)>(boot.meta.field_get_flags)(f)&0x10)continue;
    void *t=fn<void*(*)(void*)>(boot.meta.field_get_type)(f);
    void *k=fn<void*(*)(void*)>(boot.meta.class_from_type)(t);
    if(!k||is_value(k))continue;
    const char *n=name(k);
    if(!n||std::strcmp(n,"CustomizeQuestOuterTabProto"))continue;
    if(candidate){candidate=nullptr;break;}
    candidate=f;
   }
   if(candidate)cached=Root(read<void*>(today.service.get(),candidate));
  }catch(const Failure&){}
  try{outer(cached.get());}catch(const Failure&){}
 }
 if(data.coins>=0&&data.gyms)today.next=now+600000;
 if(data.coins<0)emit("{\"phase\":\"today-refresh\",\"message\":\"Today refreshed but daily PokéCoin card was not available\"}");
 return data.coins>=0;
}
