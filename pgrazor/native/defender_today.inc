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
 void *f=field_info(klass(o),name);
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
template<class Visit>void today_each(void *o,const char *name,int max,Visit visit){
 Root list(read<void*>(o,today_field(o,name,true)));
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
 void section(void *s){
  require(today_class(s)=="TodayViewSectionProto","Today section");
  Root coin(call(s,"get_Pokecoin"));
  if(coin){
   require(today_class(coin.get())=="PokecoinSectionProto"&&coins<0,"Today coins");
   coins=today_number<int32_t>(coin.get(),"CoinsEarnedToday","Int32");
   require(coins>=0&&coins<=50,"Today coin range");
  }
  Root defenders(call(s,"get_GymPokemon"));
  if(!defenders)return;
  require(!gyms&&today_class(defenders.get())=="GymPokemonSectionProto","Today defenders");
  gyms=true;
  today_each(defenders.get(),"PokemonInGym",20,[&](void *pk){
   require(today_class(pk)=="GymPokemonProto","Today defender");
   int64_t stamp=today_number<int64_t>(pk,"DeployedTimestampMs","Int64");
   int64_t now=wall_ms();
   require(stamp>0&&stamp<=now,"Today deployment time");
   int64_t age=(now-stamp)/1000;
   try{
    uint64_t id=uint64_t(today_number<int64_t>(pk,"PokemonId","Int64"));
    if(id)ages[id]=age;
   }catch(const Failure&){ /* A missing ID does not invalidate the timer. */ }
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
  return false;
 }
 auto api=static_cast<const PgrVgpResultsApi*>(pgrazor_vgp_results_api(1));
 require(api&&api->poll,"Today result observer");
 PgrVgpResultsResult out{};int rc=api->poll(today.request.get(),1,owner,&out);
 Root result;result.h=out.value_handle;
 if(!rc&&now-today.started<20000)return false;
 today.request=Root();
 require(rc==PGR_VR_DONE&&today_player()==today.player,"Today refresh");
 auto inner=[&](void *tab){
  if(!tab||today_class(tab)!="CustomizeQuestTabProto")return;
  today_each(tab,"Sections",200,[&](void *s){
   if(data.coins>=0&&data.gyms)return;
   TodayData part;
   try{part.section(s);}catch(const Failure&){part.gyms=false;}
   if(data.coins<0&&part.coins>=0&&part.coins<=50)data.coins=part.coins;
   if(!data.gyms&&part.gyms){data.gyms=true;data.timers=part.timers;data.ages=part.ages;}
  });
 };
 auto outer=[&](void *tab){
  if(tab&&today_class(tab)=="CustomizeQuestOuterTabProto")
   today_each(tab,"InnerTabs",20,inner);
 };
 if(result&&today_class(result.get())=="GetQuestUiOutProto"){
  // TodayView is a single tab. Newer layouts also nest tabs under OuterTabs.
  Root tab(read<void*>(result.get(),today_field(result.get(),"TodayView",true)));
  inner(tab.get());
  if(data.coins<0||!data.gyms)today_each(result.get(),"OuterTabs",12,outer);
 }else if(result){
  inner(result.get());
  outer(result.get());
 }
 if(data.coins<0){
  // A completion-only response leaves the refreshed outer tab on the service.
  Root cached(read<void*>(today.service.get(),today_field(today.service.get(),"efne",true)));
  outer(cached.get());
 }
 if(data.coins>=0)today.next=now+600000;
 return data.coins>=0;
}
