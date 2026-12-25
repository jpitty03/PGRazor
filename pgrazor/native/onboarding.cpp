// A new imported PTC account's first steps, done on the game's own screens as a player would:
//   Welcome -> terms (accept) -> notices (their main button) -> the professor's lines (tapped through)
//   -> look (the first one) -> a starter on the map (tapped; Auto throw, forced on by Java, catches it)
//   -> trainer name (typed and confirmed).
// The name comes from Java in the slot 17 string ("K5|c|i|f|login|name"); no name means off, and every
// screen is then left alone. Java restarts the game after the starter (the game's own first steps do not
// notice a catch made for it, but the server does) and takes over again once the account has a trainer.
// Unity thread only. Nothing here is hooked: each step looks for the open screen and uses its handlers.
#include "onboarding.h"
#include "cutscene_skip.h"
#include "runtime_bootstrap.h"
#include "runtime_metadata.h"
#include "runtime_transport.h"
#include "scene_cache.h"
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <map>
#include <string>
#include <time.h>
#include <unistd.h>

namespace {
struct Failure {std::string where;};
void require(bool ok,const char *where){if(!ok)throw Failure{where};}
template<class F>F fn(const void *p){require(p!=nullptr,"missing runtime export");return reinterpret_cast<F>(const_cast<void*>(p));}

PgrBootBinding boot{};
bool busy=false,ready=false;

int64_t clock_ms(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return int64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
void *exp(const char *name){std::string n="il2cpp_";n+=name;void *p=dlsym(boot.handle,n.c_str());require(p,name);return p;}
uintptr_t root(void *o){return o?fn<uintptr_t(*)(void*,int)>(boot.runtime.gchandle_new)(o,0):0;}
void *target(uintptr_t h){return h?fn<void*(*)(uintptr_t)>(boot.runtime.gchandle_get_target)(h):nullptr;}
void unroot(uintptr_t &h){if(h){fn<void(*)(uintptr_t)>(boot.runtime.gchandle_free)(h);h=0;}}
struct Root {
 uintptr_t h=0;Root()=default;explicit Root(void *v):h(root(v)){}
 Root(const Root&)=delete;Root& operator=(const Root&)=delete;
 Root(Root&&o)noexcept:h(o.h){o.h=0;}
 Root& operator=(Root&&o)noexcept{if(this!=&o){unroot(h);h=o.h;o.h=0;}return *this;}
 ~Root(){unroot(h);}
 void *get()const{return target(h);}explicit operator bool()const{return get()!=nullptr;}
};
void *klass(void *o){require(o,"null object");return fn<void*(*)(void*)>(boot.runtime.object_get_class)(o);}
// A class by name, or null when this game version has none (each screen is optional).
void *cls(const char *ns,const char *name){
 static std::map<std::string,void*> cache;std::string key=std::string(ns)+"."+name;auto it=cache.find(key);if(it!=cache.end())return it->second;
 const auto *api=static_cast<const PgrMetaApi*>(pgrazor_runtime_metadata_api(1));require(api,"metadata API");
 PgrMetaClassQuery q{};q.version=1;q.size=sizeof(q);q.name_space=ns;q.name=name;q.canonical_match=PGR_MD_MATCH_EXACT;
 PgrMetaClassResult out{};return cache[key]=api->resolve_class(&q,&out)==0?const_cast<void*>(out.klass):nullptr;
}
void *need(const char *ns,const char *name){void *k=cls(ns,name);require(k,name);return k;}
std::string typename_of(void *type){char *p=fn<char*(*)(void*)>(boot.meta.type_get_name)(type);require(p,"type name");std::string s=p;fn<void(*)(void*)>(boot.meta.mem_free)(p);return s;}
template<class T>T read(void *o,void *f){T v{};fn<void(*)(void*,void*,void*)>(boot.runtime.field_get_value)(o,f,&v);return v;}
// A method by name and parameter count, looked for up the class's parents too.
void *method(void *k,const char *name,int count){
 for(void *c=k;c;c=fn<void*(*)(void*)>(exp("class_get_parent"))(c)){
  void *m=fn<void*(*)(void*,const char*,int)>(boot.meta.class_get_method_from_name)(c,name,count);if(m)return m;
 }
 require(false,name);return nullptr;
}
// The overload of name taking exactly these two parameter types.
void *overload2(void *k,const char *name,const char *a,const char *b){
 for(void *c=k;c;c=fn<void*(*)(void*)>(exp("class_get_parent"))(c)){
  void *iter=nullptr;
  while(void *m=fn<void*(*)(void*,void**)>(exp("class_get_methods"))(c,&iter)){
   if(std::strcmp(fn<const char*(*)(void*)>(exp("method_get_name"))(m),name)||fn<unsigned(*)(void*)>(boot.meta.method_get_param_count)(m)!=2)continue;
   if(fn<bool(*)(void*)>(exp("method_is_generic"))(m))continue;
   if(typename_of(fn<void*(*)(void*,unsigned)>(exp("method_get_param"))(m,0))==a&&typename_of(fn<void*(*)(void*,unsigned)>(exp("method_get_param"))(m,1))==b)return m;
  }
 }
 require(false,name);return nullptr;
}
void *invoke(void *m,void *o,void **args=nullptr){void *ex=nullptr;void *v=fn<void*(*)(void*,void*,void**,void**)>(boot.runtime.runtime_invoke)(m,o,args,&ex);require(!ex,"managed call failed");return v;}
void *call(void *o,const char *name,int n=0,void **args=nullptr){return invoke(method(klass(o),name,n),o,args);}
template<class T>T unbox(void *o){require(o,"boxed value");T v{};auto p=fn<void*(*)(void*)>(boot.runtime.object_unbox)(o);require(p,"boxed value");std::memcpy(&v,p,sizeof(v));return v;}
std::string text(void *s,int max=128){
 if(!s)return {};const int n=fn<int(*)(void*)>(exp("string_length"))(s);if(n<=0||n>max)return {};
 const uint16_t *p=fn<const uint16_t*(*)(void*)>(boot.runtime.string_chars)(s);std::string out;
 for(int i=0;i<n;++i)out+=p[i]<0x80?char(p[i]):'?';
 return out;
}
void *managed_string(const std::string &s){void *v=fn<void*(*)(const char*)>(exp("string_new"))(s.c_str());require(v,"string");return v;}
bool alive(void *o){
 if(!o)return false;void *args[]={o};
 static void *m=nullptr;if(!m)m=method(need("UnityEngine","Object"),"op_Implicit",1);
 return unbox<bool>(invoke(m,nullptr,args));
}
void *type_object(void *k){return fn<void*(*)(void*)>(exp("type_get_object"))(fn<void*(*)(void*)>(boot.meta.class_get_type)(k));}
size_t array_length(void *a){return a?fn<size_t(*)(void*)>(exp("array_length"))(a):0;}
void *element(void *a,size_t i){return reinterpret_cast<void**>(static_cast<char*>(a)+32)[i];}
int32_t gui_state(void *gui){
 static void *f=nullptr;
 if(!f){f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(need("Niantic.Holoholo.NUI","GuiController"),"currentState");require(f,"currentState");}
 return read<int32_t>(gui,f);
}
// The loaded objects of a class, inactive ones included.
Root all_of(void *k){
 static void *find=nullptr;if(!find)find=method(need("UnityEngine","Resources"),"FindObjectsOfTypeAll",1);
 void *args[]={type_object(k)};return Root(invoke(find,nullptr,args));
}
// The open (state 2) instance of a screen class; with opening_too, one still opening (1) as well.
Root screen(void *k,bool opening_too=false){
 if(!k)return Root();
 Root arr=all_of(k);const size_t n=array_length(arr.get());
 for(size_t i=0;i<n&&i<16;++i){
  void *o=element(arr.get(),i);if(!o||!alive(o))continue;
  const int32_t s=gui_state(o);
  if(s==2||(opening_too&&s==1))return Root(o);
 }
 return Root();
}
// The components of a class under a component's object, in the order the game lays them out.
Root children(void *component,void *k,bool inactive=false){
 static void *get=nullptr;if(!get)get=overload2(need("UnityEngine","Component"),"GetComponentsInChildren","System.Type","System.Boolean");
 void *args[]={type_object(k),&inactive};return Root(invoke(get,component,args));
}
std::string object_name(void *component){Root go(call(component,"get_gameObject"));return go?text(call(go.get(),"get_name")):std::string();}
bool contains(const std::string &hay,const char *needle){
 std::string a;for(char c:hay)a+=char(c|0x20);return a.find(needle)!=std::string::npos;
}
// Presses a game button as a tap would: a PgoButton's OnClick, or a Unity Button's Press. False when it cannot be pressed now.
bool press(void *b,bool pgo){
 if(!b||!alive(b)||!unbox<bool>(call(b,"get_isActiveAndEnabled")))return false;
 if(pgo){
  if(!unbox<bool>(call(b,"get_Interactable")))return false;
  Root event(call(b,"get_OnClick"));if(!event)return false;
  call(event.get(),"Invoke");return true;
 }
 if(!unbox<bool>(call(b,"IsInteractable")))return false;
 call(b,"Press");return true;
}
// The names of the pressable buttons under a screen ("P:" a PgoButton, "B:" a Unity Button), for the log.
std::string describe(void *gui){
 std::string out;
 for(int kind=0;kind<2;++kind){
  void *k=kind==0?cls("Niantic.Holoholo.UI","PgoButton"):cls("UnityEngine.UI","Button");if(!k)continue;
  Root arr=children(gui,k);const size_t n=array_length(arr.get());
  for(size_t i=0;i<n&&i<24;++i){void *b=element(arr.get(),i);if(b&&alive(b))out+=(out.empty()?"":",")+std::string(kind==0?"P:":"B:")+object_name(b);}
 }
 return out;
}
// Presses the first pressable button under a screen whose object name has `word` in it (any, when null),
// skipping names with `avoid` in them. PgoButtons first, then Unity Buttons.
bool press_named(void *gui,const char *word,const char *avoid=nullptr){
 for(int kind=0;kind<2;++kind){
  void *k=kind==0?cls("Niantic.Holoholo.UI","PgoButton"):cls("UnityEngine.UI","Button");if(!k)continue;
  Root arr=children(gui,k);const size_t n=array_length(arr.get());
  for(size_t i=0;i<n&&i<24;++i){
   void *b=element(arr.get(),i);if(!b||!alive(b))continue;
   const std::string name=object_name(b);
   if(word&&!contains(name,word))continue;
   if(avoid&&contains(name,avoid))continue;
   if(press(b,kind==0))return true;
  }
 }
 return false;
}

// --- Transport ------------------------------------------------------------------------------
const PgrRuntimeTransportApi *transport(){return static_cast<const PgrRuntimeTransportApi*>(pgrazor_runtime_transport_api(1));}
std::string quote(const std::string &s){std::string out="\"";for(unsigned char c:s){if(c=='"'||c=='\\')out+='\\';if(c>=32&&c<127)out+=char(c);}return out+'"';}
// On the cutscene-skip channel, which Java already reads before an account is verified.
void event(const char *phase,const std::string &detail=std::string()){
 auto tr=transport();if(!tr)return;
 std::string json=std::string("{\"kind\":\"setup\",\"phase\":")+quote(phase)+(detail.empty()?"":",\"detail\":"+quote(detail))+"}";
 PgrRuntimeTransportString s[]={{"cutscene-skip",13},{json.c_str(),uint32_t(json.size())}};tr->emit(19,nullptr,0,s,2);
}
// The trainer name from "K5|c|i|f|login|name": 3 to 15 letters and digits, "0" (only end the first steps), or "" (off).
std::string configured(){
 auto tr=transport();char s[48];uint32_t n=0;PgrRuntimeTransportSample a{};
 if(!tr||tr->sample(&a)||!a.snapshot_fresh||a.fault)return {};
 if(tr->get_string(17,s,sizeof(s),&n)||n<12||n>=sizeof(s)||std::memcmp(s,"K5|",3))return {};
 int bars=0;uint32_t at=0;for(uint32_t i=0;i<n;++i)if(s[i]=='|'&&++bars==5){at=i+1;break;}
 if(bars!=5)return {};
 if(n-at==1&&s[at]=='0')return "0";
 if(n-at<3||n-at>15)return {};
 for(uint32_t i=at;i<n;++i){const char c=s[i];if(!((c>='0'&&c<='9')||(c>='a'&&c<='z')||(c>='A'&&c<='Z')))return {};}
 return std::string(s+at,n-at);
}

// Which of the game's first-steps marks this account has, e.g. "LegalScreen=1 ... " (for the log).
std::string marks(){
 static const char *names[]={"LegalScreen","AvatarSelection","AccountCreation","PokemonCapture","NameSelection","FirstTimeExperienceComplete","PokestopTutorial","StarterPokemonCaptured","V1StartTutorial","V2StartTutorial"};
 void *k=need("Niantic.Holoholo","PlayerService");
 Root arr=all_of(k);if(!array_length(arr.get()))return "no player service object";
 void *player=element(arr.get(),0);void *e=need("Holoholo.Rpc","TutorialCompletion");void *m=method(k,"IsTutorialComplete",1);
 std::string out;
 for(const char *name:names){
  void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(e,name);if(!f)continue;
  int32_t v=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&v);void *args[]={&v};
  out+=std::string(name)+"="+(unbox<bool>(invoke(m,player,args))?"1 ":"0 ");
 }
 return out;
}

// name: has a trainer name. over: first steps marked as over. contacts: the "add friends from your contacts" prompt marked as shown.
struct Marks {bool valid=false,name=false,over=false,contacts=false;};
// MegaFtueNeverAgain: the "Start your Mega Evolution journey" prompt (Let's do it / Maybe later), not to be asked.
const char *const kContactMarks[]={"AddressBookImportPrompt","AddressBookImportPromptV2","MegaFtueNeverAgain"};
bool has_mark(void *player,const char *name){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(need("Holoholo.Rpc","TutorialCompletion"),name);if(!f)return true;  // not in this game version
 int32_t v=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&v);void *args[]={&v};
 return unbox<bool>(invoke(method(klass(player),"IsTutorialComplete",1),player,args));
}
void *player_service(){Root arr=all_of(need("Niantic.Holoholo","PlayerService"));return array_length(arr.get())?element(arr.get(),0):nullptr;}
int32_t mark_value(const char *name){
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(need("Holoholo.Rpc","TutorialCompletion"),name);require(f,name);
 int32_t v=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&v);return v;
}
Marks read_marks(){
 Marks m;Root player(player_service());if(!player)return m;
 void *is=method(klass(player.get()),"IsTutorialComplete",1);
 int32_t a=mark_value("NameSelection"),b=mark_value("FirstTimeExperienceComplete");
 void *x[]={&a};m.name=unbox<bool>(invoke(is,player.get(),x));
 void *y[]={&b};m.over=unbox<bool>(invoke(is,player.get(),y));
 m.contacts=true;for(const char *name:kContactMarks)if(!has_mark(player.get(),name))m.contacts=false;
 m.valid=true;return m;
}

// --- Steps ----------------------------------------------------------------------------------
int64_t next_at=0,starter_at=0,name_at=0,noted_at=0;
std::string tried_name,noted;
bool refused_sent=false;
// One line per new situation, so a screen this does not know shows up in the log once.
void note(const std::string &what){
 const int64_t now=clock_ms();if(what==noted&&now-noted_at<30000)return;
 noted=what;noted_at=now;event("note",what);
}
void wait(int64_t ms){next_at=clock_ms()+ms;}

// The trainer name screen: the name goes into its input field (which tells the screen, as typing does),
// then Next. A name still on screen ten seconds later was refused; Java sends another.
bool step_name(const std::string &name){
 Root gui=screen(cls("Niantic.Holoholo.UI","PlayerNameEntryGuiController"));if(!gui)return false;
 const int64_t now=clock_ms();
 if(tried_name==name){
  if(!refused_sent&&now-name_at>10000){refused_sent=true;event("name-refused");}
  return true;
 }
 bool typed=false;
 if(void *input=cls("TMPro","TMP_InputField")){
  Root arr=children(gui.get(),input);
  if(array_length(arr.get())){void *field=element(arr.get(),0);if(field&&alive(field)){void *args[]={managed_string(name)};call(field,"set_text",1,args);typed=true;}}
 }
 void *args[]={managed_string(name)};call(gui.get(),"UserInputChanged",1,args);
 call(gui.get(),"NextPressed");
 tried_name=name;name_at=now;refused_sent=false;
 event("name-entered",typed?"field":"handler");wait(1500);return true;
}
bool first_screens(const std::string &name,bool full);
// One step. A named account whose first steps the game has not marked as over gets that mark through the
// game's player service: the game sets it in its own catch step, which a catch made for it never runs,
// and without it every start opens on Welcome. "done" goes to Java once it is set and no first screen is up.
void step(const std::string &name){
 const bool full=name!="0";
 const bool acted=first_screens(name,full);
 const Marks m=read_marks();if(!m.valid)return;
 static int64_t marked_at=0,done_at=0;const int64_t now=clock_ms();
 if(m.name&&!m.over&&now-marked_at>10000){
  marked_at=now;Root player(player_service());
  int32_t v=mark_value("FirstTimeExperienceComplete");bool flag=false;void *args[]={&v,&flag};
  call(player.get(),"CompleteTutorial",2,args);event("finishing");
 }
 // The contacts prompt opens on a new account some levels in, long after setup, and would stop anything
 // running then. It is marked as shown (which is all Cancel on it does) so it does not open.
 static int64_t contacts_at=0;
 if(m.name&&!m.contacts&&now-contacts_at>10000){
  contacts_at=now;Root player(player_service());
  for(const char *name:kContactMarks){
   if(has_mark(player.get(),name))continue;
   int32_t v=mark_value(name);bool flag=false;void *args[]={&v,&flag};
   call(player.get(),"CompleteTutorial",2,args);
  }
  event("prompts-off");
 }
 if(m.over&&m.contacts&&!acted&&now-done_at>5000){done_at=now;event("done");}
}
bool first_screens(const std::string &name,bool full){
 // The contacts prompt, should it be up: its Cancel.
 if(void *k=cls("Niantic.Platform.AddressBookImport.Internal","NewUserInitialOnboardingGuiController")){
  Root arr=all_of(k);const size_t n=array_length(arr.get());
  for(size_t i=0;i<n&&i<4;++i){
   void *o=element(arr.get(),i);if(!o||!alive(o)||!unbox<bool>(call(o,"get_isActiveAndEnabled")))continue;
   call(o,"OnCancel");event("contacts-prompt-cancelled");wait(2000);return true;
  }
 }
 if(Root gui=screen(cls("Niantic.Holoholo.Orientation","FirstTimePokestopGuiController"))){call(gui.get(),"OnLetsGoPressed");event("tip");wait(2000);return true;}
 // A notice or question on top of everything: its main (first) button - OK, Accept, Yes.
 if(!full){}else if(Root modal=screen(cls("Niantic.Holoholo.UI","ModalDialog"))){
  // Its own answer handler first (what OK does); a dialog that stays gets its first button pressed instead.
  static int tries=0;static int64_t last=0;const int64_t now=clock_ms();
  if(now-last>15000)tries=0;
  last=now;
  if(tries==0)note("notice: "+describe(modal.get()));
  if(tries%2==0){
   void *base=need("Niantic.Holoholo.UI","BaseModalDialog");
   void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(need("Niantic.Holoholo.UI","ModalEvent"),"OK");require(f,"ModalEvent.OK");
   int32_t ok=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&ok);
   void *args[]={&ok};invoke(method(base,"ButtonPressed",1),modal.get(),args);event("notice","ok");
  }else if(press_named(modal.get(),nullptr))event("notice","button");
  ++tries;wait(2000);
  return true;
 }
 if(!full){}else if(Root gui=screen(cls("Niantic.Holoholo.Orientation","EulaGuiController"))){
  // News by email is ticked on this screen; nobody chose that here, so it is unticked before accepting.
  bool emails=unbox<bool>(call(gui.get(),"get_EmailsOptedIn"));
  if(emails){call(gui.get(),"ToggleEmailsOptedIn");emails=unbox<bool>(call(gui.get(),"get_EmailsOptedIn"));}
  if(emails){bool off=false;void *args[]={&off};call(gui.get(),"set_EmailsOptedIn",1,args);emails=unbox<bool>(call(gui.get(),"get_EmailsOptedIn"));}
  if(emails){note("terms: email news still ticked");return true;}
  call(gui.get(),"PressAccept");event("terms","no email news");wait(2000);return true;
 }
 if(full&&step_name(name))return true;
 if(!full){}else if(Root gui=screen(cls("Niantic.Holoholo.Avatar","FirstTimeUserNeutralAvatarSelectionGuiController"))){
  // Any look will do (it can be changed later): the first choice, then Next once the screen offers it.
  if(press_named(gui.get(),"next")||press_named(gui.get(),"continue")){event("look");wait(2500);return true;}
  if(press_named(gui.get(),nullptr,"next")){event("look-picked");wait(1200);return true;}
  note("look: "+describe(gui.get()));return true;
 }
 if(Root gui=screen(cls("Niantic.Holoholo.Referral","ReferralEntryGuiController"))){
  if(press_named(gui.get(),"continue")){event("welcome");wait(2000);}else note("welcome: "+describe(gui.get()));
  return true;
 }
 if(void *k=cls("Niantic.Holoholo.UI.Conversations","ConversationLayoutGui")){
  if(Root gui=screen(k)){
   // The professor's lines: what a tap on the speech box does.
   void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(k,"ConversationTapped");
   void *tapped=f?read<void*>(gui.get(),f):nullptr;
   if(tapped){call(tapped,"Invoke");wait(700);}else note("conversation: no tap handler");
   return true;
  }
 }
 // The starters on the map: tap one, once the map is free. Auto throw does the rest.
 if(!full)return false;
 if(void *k=cls("Niantic.Holoholo.Orientation","StarterMapPokemon")){
  const int64_t now=clock_ms();
  if(now-starter_at<20000)return true;
  if(screen(cls("Niantic.Holoholo.Encounter","EncounterGuiController"),true))return true;
  Root arr=all_of(k);const size_t n=array_length(arr.get());
  for(size_t i=0;i<n&&i<8;++i){
   void *o=element(arr.get(),i);if(!o||!alive(o))continue;
   Root go(call(o,"get_gameObject"));if(!go||!unbox<bool>(call(go.get(),"get_activeInHierarchy")))continue;
   void *args[]={nullptr,nullptr};call(o,"OnTap",2,args);
   starter_at=now;event("starter");wait(3000);return true;
  }
 }
 return false;
}
}  // namespace

namespace {
int64_t dialogue_at=0,notice_next=0;
// The message box a dialogue left behind, if it has exactly one button: nothing to choose, so OK.
void step_notice_after_dialogue(){
 Root modal=screen(cls("Niantic.Holoholo.UI","ModalDialog"));if(!modal)return;
 void *k=cls("UnityEngine.UI","Button");if(!k)return;
 Root arr=children(modal.get(),k);const size_t n=array_length(arr.get());int buttons=0;
 for(size_t i=0;i<n&&i<16;++i){void *b=element(arr.get(),i);if(b&&alive(b)&&unbox<bool>(call(b,"get_isActiveAndEnabled"))&&!contains(object_name(b),"background"))++buttons;}
 if(buttons!=1){dialogue_at=0;event("notice-left",describe(modal.get()));return;}
 void *f=fn<void*(*)(void*,const char*)>(boot.meta.class_get_field_from_name)(need("Niantic.Holoholo.UI","ModalEvent"),"OK");require(f,"ModalEvent.OK");
 int32_t ok=0;fn<void(*)(void*,void*)>(boot.runtime.field_static_get_value)(f,&ok);
 void *args[]={&ok};invoke(method(need("Niantic.Holoholo.UI","BaseModalDialog"),"ButtonPressed",1),modal.get(),args);
 dialogue_at=0;event("notice-after-dialogue");
}
}
void pgr_onboarding_tick(uint64_t tid){
 if(busy||!tid||tid!=uint64_t(gettid()))return;
 struct Guard{Guard(){busy=true;}~Guard(){busy=false;}}guard;
 const std::string name=configured();
 const int64_t now=clock_ms();
 // Once per launch: an account still shown the game's Welcome has first steps open; which ones goes in the log.
 static int64_t first=0;static bool checked=false;if(!first)first=now;
 if(!checked&&now-first>25000){
  checked=true;
  try{
   if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
   if(screen(cls("Niantic.Holoholo.Referral","ReferralEntryGuiController")))event("marks",marks());
  }catch(const Failure &f){event("marks","failed: "+f.where);}catch(...){}
 }
 static uint32_t seen_taps=0;const uint32_t taps=pgr_cutscene_dialogue_taps();
 if(taps!=seen_taps){seen_taps=taps;dialogue_at=now;}
 if(dialogue_at&&now-dialogue_at>6000)dialogue_at=0;
 if(dialogue_at&&now>=notice_next){
  notice_next=now+500;
  try{
   if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
   step_notice_after_dialogue();
  }catch(const Failure &f){dialogue_at=0;event("notice-left","failed: "+f.where);}catch(...){dialogue_at=0;}
 }
 if(name.empty()){tried_name.clear();next_at=0;return;}
 if(now<next_at)return;
 next_at=now+500;
 try{
  if(!ready){auto api=static_cast<const PgrBootApi*>(pgrazor_runtime_bootstrap_api(1));boot.version=1;boot.size=sizeof(boot);require(api&&api->snapshot(&boot)==0,"Runtime unavailable");ready=true;}
  step(name);
 }catch(const Failure &f){note("failed: "+f.where);next_at=clock_ms()+2000;}
 catch(...){note("failed");next_at=clock_ms()+2000;}
}
