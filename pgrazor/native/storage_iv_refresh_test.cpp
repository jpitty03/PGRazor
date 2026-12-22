// Drives the production cell hook and tick over a small fake of the managed UI: changing the storage mode
// (which "Hide overlay" sends as 0) must change the cells already on screen without another Initialize.
#include "storage_iv.cpp"
#undef NDEBUG
#include <cassert>
#include <cstdio>
#include <map>
#include <memory>

namespace {
// One node stands for a GameObject, its Transform and its components.
struct Node {
 std::string cls,name,text;
 unsigned char raw[16]{};                 // boxed value
 std::map<std::string,Node*> refs;        // object fields
 std::map<std::string,float> numbers;     // value fields
 Node *parent=nullptr;std::vector<Node*> children;
 bool active=true,destroyed=false,broken=false;
};
std::vector<std::unique_ptr<Node>> heap;
Node *make(const std::string &cls,const std::string &name="",Node *parent=nullptr){
 heap.push_back(std::make_unique<Node>());Node *n=heap.back().get();n->cls=cls;n->name=name;n->parent=parent;
 if(parent)parent->children.push_back(n);
 return n;
}
template<class T>Node *box(const char *cls,T v){Node *n=make(cls);std::memcpy(n->raw,&v,sizeof(v));return n;}
const char *intern(const std::string &s){static std::map<std::string,std::unique_ptr<std::string>> all;auto &p=all[s];if(!p)p=std::make_unique<std::string>(s);return p->c_str();}

std::map<uintptr_t,Node*> handles;uintptr_t serial=0;
uintptr_t handle_new(void *o,int){handles[++serial]=static_cast<Node*>(o);return serial;}
void *handle_target(uintptr_t h){return handles.at(h);}
void handle_free(uintptr_t h){assert(handles.erase(h)==1);}
void *object_class(void *o){return const_cast<char*>(intern(static_cast<Node*>(o)->cls));}
void *object_new(void *k){return make(static_cast<const char*>(k));}
void *object_unbox(void *o){return static_cast<Node*>(o)->raw;}
void *string_new(const char *s){Node *n=make("String");n->text=s;return n;}
void *array_new(void*,uintptr_t n){static std::vector<std::unique_ptr<char[]>> arrays;arrays.emplace_back(new char[32+n*8]());return arrays.back().get();}
void *field_named(void*,const char *name){return const_cast<char*>(intern(name));}
int field_flags(void*){return 0;}
void *field_type(void *f){return f;}
char *type_name(const void *t){
 const std::string f=static_cast<const char*>(t);
 return strdup(f=="PokemonProto"?"Holoholo.Rpc.PokemonProto":f=="pokemonDisplay_"?"Holoholo.Rpc.PokemonDisplayProto":f=="Shiny"?"System.Boolean":
               f.find("ultiplier")!=std::string::npos?"System.Single":"System.Int32");
}
void field_value(void *o,void *f,void *out){
 Node *n=static_cast<Node*>(o);const std::string name=static_cast<const char*>(f);
 if(name=="cpText"||name=="PokemonProto"||name=="pokemonDisplay_"){*static_cast<void**>(out)=n->refs[name];return;}
 const float v=n->numbers[name];
 if(name=="Shiny")*static_cast<uint8_t*>(out)=v!=0;
 else if(name.find("ultiplier")!=std::string::npos)*static_cast<float*>(out)=v;
 else *static_cast<int*>(out)=int(v);
}
void *method_named(void*,const char *name,int){return const_cast<char*>(intern(name));}
void *type_of_class(void *k){return k;}
const char *const kFind="Find",*const kGetComponent="GetComponent",*const kInstantiate="Instantiate",*const kNewObject=".ctor",*const kSetParent="SetParent";
int invokes=0;
void adopt(Node *n,Node *parent){n->parent=parent;parent->children.push_back(n);}
void *runtime_invoke(void *m,void *o,void **args,void **ex){
 ++invokes;const std::string name=static_cast<const char*>(m);Node *n=static_cast<Node*>(o);
 if(n&&(n->destroyed||(n->broken&&name=="set_text"))){*ex=n;return nullptr;}
 if(name=="get_transform"||name=="get_gameObject"||name=="GetComponent"||name=="get_texture")return n;
 if(name=="get_parent")return n->parent;
 if(name=="get_childCount")return box("Int32",int(n->children.size()));
 if(name=="GetChild")return n->children.at(size_t(*static_cast<int*>(args[0])));
 if(name=="Find"){for(Node *c:n->children)if(c->name==static_cast<Node*>(args[0])->text)return c;return nullptr;}
 if(name=="Instantiate"){Node *from=static_cast<Node*>(args[0]);return make(from->cls,from->name,static_cast<Node*>(args[1]));}
 if(name==".ctor"){n->name=static_cast<Node*>(args[0])->text;return nullptr;}
 if(name=="SetParent"){adopt(n,static_cast<Node*>(args[0]));return nullptr;}
 if(name=="get_activeSelf")return box("Boolean",n->active);
 if(name=="SetActive"){n->active=*static_cast<bool*>(args[0]);return nullptr;}
 if(name=="set_text"){n->text=static_cast<Node*>(args[0])->text;return nullptr;}
 if(name=="get_fontSize")return box("Int32",24);
 if(name=="get_preferredWidth")return box("Single",40.f);
 if(name=="get_sprite")return n->refs["sprite"];
 if(name=="set_sprite"){n->refs["sprite"]=static_cast<Node*>(args[0]);return nullptr;}
 if(name=="get_rect"||name.rfind("get_anchor",0)==0||name=="get_pivot"||name=="get_sizeDelta"){Node *b=make("Rect");const float r[4]={0,0,100,100};std::memcpy(b->raw,r,16);return b;}
 if(name=="GetSiblingIndex"){auto &v=n->parent->children;return box("Int32",int(std::find(v.begin(),v.end(),n)-v.begin()));}
 if(name=="SetSiblingIndex"){auto &v=n->parent->children;v.erase(std::find(v.begin(),v.end(),n));v.insert(v.begin()+*static_cast<int*>(args[0]),n);return nullptr;}
 if(name.rfind("set_",0)==0)return nullptr;
 std::printf("unexpected call %s\n",name.c_str());assert(false);return nullptr;
}
int resolve_class(const PgrMetaClassQuery *q,PgrMetaClassResult *r){r->klass=intern(q->name);return 0;}

char config[]="S2|3|1|3";uint32_t fresh=1;std::string last_status;
int sample(PgrRuntimeTransportSample *out){*out={};out->snapshot_fresh=fresh;return 0;}
int get_string(uint32_t slot,char *b,uint32_t cap,uint32_t *n){assert(slot==14&&cap>=8);if(!fresh)return -19;std::memcpy(b,config,8);*n=8;return 0;}
int emit(uint32_t,const int64_t*,uint32_t,const PgrRuntimeTransportString *s,uint32_t){last_status.assign(s[1].ptr,s[1].len);return 0;}

// A storage cell as the game lays it out.
struct Screen {Node *cell,*header,*cp,*stock;};
Screen new_cell(){
 Node *cell=make("PokemonInventoryCellView","cell");Screen s{cell,nullptr,nullptr,nullptr};
 s.header=make("RectTransform","WidgetHeader",cell);s.cp=make("Text","CP",s.header);cell->refs["cpText"]=s.cp;
 make("Image","PokemonIcon",cell);make("RectTransform","ModifiersAbove",cell);
 s.stock=make("Image","ModifiersBelow/SpecialIcons/ShinyIcon",cell);return s;
}
Node *new_pokemon(int atk,bool shiny=false){
 Node *p=make("PokemonProto"),*d=make("PokemonDisplayProto");p->refs["pokemonDisplay_"]=d;d->numbers["Shiny"]=shiny;
 p->numbers["individualAttack_"]=float(atk);p->numbers["individualDefense_"]=14;p->numbers["individualStamina_"]=13;p->numbers["cpMultiplier_"]=0.5f;return p;
}
// The game sets its own shiny icon for each Pokemon it puts in a cell.
int game_initializes=0;bool game_icon=true;
void game_initialize(void *self,void *initializer,const void*){
 ++game_initializes;Node *p=static_cast<Node*>(initializer)->refs["PokemonProto"];
 const bool shiny=game_icon&&p&&p->refs["pokemonDisplay_"]->numbers["Shiny"]!=0;
 for(Node *c:static_cast<Node*>(self)->children)if(c->name=="ModifiersBelow/SpecialIcons/ShinyIcon")c->active=shiny;
}
void collect(Node *n){for(auto &h:handles)if(h.second==n)h.second=nullptr;}  // what the GC does to weak handles
void show_cell(Screen &s,Node *pokemon){Node *i=make("Initializer");i->refs["PokemonProto"]=pokemon;hook_initialize(s.cell,i,nullptr);}
Node *child(Node *n,const char *name){for(Node *c:n->children)if(c->name==name)return c;return nullptr;}
bool labelled(const Screen &s){Node *p=child(s.header,"PGRazorIv");return p&&p->active;}
std::string text(const Screen &s){Node *p=child(s.header,"PGRazorIv");return p?p->children.at(0)->text:"";}
bool sparkling(const Screen &s){Node *p=child(s.cell,"PGRazorShiny");return p&&p->active;}
void storage_mode(char m){config[3]=m;pgr_storage_iv_tick(uint64_t(gettid()),nullptr);}
int failures=0;
#define CHECK(x) do{if(!(x)){++failures;std::printf("FAIL line %d: %s\n",__LINE__,#x);}}while(0)
}  // namespace

extern "C" {
const void *pgrazor_runtime_transport_api(uint32_t){static PgrRuntimeTransportApi a=[]{PgrRuntimeTransportApi t{};t.sample=sample;t.get_string=get_string;t.emit=emit;return t;}();return &a;}
const void *pgrazor_runtime_bootstrap_api(uint32_t){return nullptr;}
const void *pgrazor_runtime_metadata_api(uint32_t){static PgrMetaApi a=[]{PgrMetaApi t{};t.resolve_class=resolve_class;return t;}();return &a;}
__attribute__((visibility("default"),used)) int il2cpp_type_get_type(const void*){return 0x12;}
__attribute__((visibility("default"),used)) void *il2cpp_type_get_object(void *t){return t;}
__attribute__((visibility("default"),used)) const char *il2cpp_class_get_name(void *k){return static_cast<const char*>(k);}
__attribute__((visibility("default"),used)) void il2cpp_gc_wbarrier_set_field(void*,void **slot,void *v){*slot=v;}
}
int pgrazor_hook(void*,void*,void**){return -1;}

int main(){
 boot.handle=dlopen(nullptr,RTLD_NOW);assert(boot.handle);
 auto &r=boot.runtime;auto &m=boot.meta;
 r.gchandle_new=r.gchandle_new_weakref=(void*)handle_new;r.gchandle_get_target=(void*)handle_target;r.gchandle_free=(void*)handle_free;
 r.object_get_class=(void*)object_class;r.object_new=(void*)object_new;r.object_unbox=(void*)object_unbox;r.string_new=(void*)string_new;r.array_new=(void*)array_new;
 r.runtime_invoke=(void*)runtime_invoke;r.field_get_value=(void*)field_value;
 m.class_get_field_from_name=(void*)field_named;m.field_get_flags=(void*)field_flags;m.field_get_type=(void*)field_type;m.type_get_name=(void*)type_name;m.mem_free=(void*)std::free;
 m.class_get_method_from_name=(void*)method_named;m.class_get_type=(void*)type_of_class;
 instantiate=(void*)intern(kInstantiate);get_component=(void*)intern(kGetComponent);find_child=(void*)intern(kFind);new_game_object=(void*)intern(kNewObject);set_parent=(void*)intern(kSetParent);
 original.store(game_initialize);ready=pokemon_arg=true;installed.store(true);table_tries=kTableTries;
 sparkle_sprite=handle_new(make("Sprite"),0);

 // Hide and restore while the cells stay on screen.
 storage_mode('3');
 Screen plain=new_cell(),shiny=new_cell();
 show_cell(plain,new_pokemon(15));show_cell(shiny,new_pokemon(10,true));
 CHECK(labelled(plain)&&labelled(shiny)&&sparkling(shiny)&&!shiny.stock->active);
 const std::string before=text(plain);CHECK(before.find("15/14/13")!=std::string::npos);
 storage_mode('0');
 CHECK(!labelled(plain));CHECK(!labelled(shiny));CHECK(!sparkling(shiny));CHECK(shiny.stock->active);
 storage_mode('3');
 CHECK(labelled(plain)&&text(plain)==before);CHECK(labelled(shiny)&&sparkling(shiny)&&!shiny.stock->active);
 CHECK(game_initializes==2);

 // Opened while hidden, restored inside storage; a reused cell shows its current Pokemon.
 storage_mode('0');
 Screen late=new_cell();show_cell(late,new_pokemon(1));show_cell(late,new_pokemon(7));CHECK(!labelled(late));
 storage_mode('3');CHECK(labelled(late)&&text(late).find("7/14/13")!=std::string::npos);
 Screen empty=new_cell();show_cell(empty,nullptr);
 storage_mode('0');storage_mode('3');CHECK(!labelled(empty));

 // The game's shiny icon comes back after the Pokemon was collected, and only where PGRazor hid it.
 Screen gone=new_cell();Node *collected=new_pokemon(5,true);
 show_cell(gone,collected);CHECK(sparkling(gone)&&!gone.stock->active);
 collect(collected);storage_mode('0');
 CHECK(!labelled(gone)&&!sparkling(gone));CHECK(gone.stock->active);
 storage_mode('3');CHECK(!sparkling(gone)&&gone.stock->active);
 // A recycled cell: the next Pokemon does not inherit the icon, collected or not.
 for(bool collect_next:{false,true}){
  Screen recycled=new_cell();show_cell(recycled,new_pokemon(6,true));CHECK(sparkling(recycled)&&!recycled.stock->active);
  Node *next=new_pokemon(8);show_cell(recycled,next);CHECK(!sparkling(recycled)&&!recycled.stock->active);
  if(collect_next)collect(next);
  storage_mode('0');CHECK(!recycled.stock->active);
  storage_mode('3');CHECK(!recycled.stock->active&&!sparkling(recycled));
 }
 // Recycled to another shiny while hidden, then shown and hidden again.
 Screen again=new_cell();show_cell(again,new_pokemon(6));storage_mode('0');
 show_cell(again,new_pokemon(4,true));CHECK(again.stock->active);
 storage_mode('3');CHECK(sparkling(again)&&!again.stock->active);
 storage_mode('2');CHECK(sparkling(again)&&!again.stock->active);
 storage_mode('0');CHECK(!sparkling(again)&&again.stock->active);
 storage_mode('3');
 // An icon the game itself left off stays off.
 game_icon=false;Screen off=new_cell();show_cell(off,new_pokemon(2,true));game_icon=true;CHECK(sparkling(off));
 storage_mode('0');CHECK(!sparkling(off)&&!off.stock->active);storage_mode('3');

 // No work while nothing changes, and a stale snapshot (game in background) leaves cells alone.
 int calls=invokes;storage_mode('3');CHECK(invokes==calls);
 fresh=0;storage_mode('3');CHECK(invokes==calls&&labelled(plain));fresh=1;
 storage_mode('3');CHECK(invokes==calls);
 // A cell filled during the stale spell is drawn once the mode is known again.
 fresh=0;storage_mode('3');Screen stale=new_cell();show_cell(stale,new_pokemon(9));CHECK(!labelled(stale));
 fresh=1;storage_mode('3');CHECK(labelled(stale));

 // Destroyed and collected cells are dropped, and one bad cell does not stop the others.
 late.cell->destroyed=true;
 collect(empty.cell);
 child(plain.header,"PGRazorIv")->children.at(0)->broken=true;
 storage_mode('0');storage_mode('2');
 CHECK(labelled(shiny)&&text(shiny).find('%')!=std::string::npos&&text(shiny).find('/')==text(shiny).rfind("</") +1);
 CHECK(last_status.find("warning")!=std::string::npos&&!faulted.load());

 // After the sparkles stopped for the process, hiding still takes them off and brings the icon back.
 sparkle_failed=true;CHECK(sparkling(shiny)&&!shiny.stock->active);
 storage_mode('0');CHECK(!sparkling(shiny)&&shiny.stock->active);
 storage_mode('3');CHECK(!sparkling(shiny)&&shiny.stock->active);sparkle_failed=false;

 // Bounded: the oldest cells are forgotten and every handle is released with its cell.
 for(int i=0;i<400;i++){Screen s=new_cell();show_cell(s,new_pokemon(3));}
 CHECK(handles.size()<=1+2*160);
 for(auto &n:heap)if(n->cls=="PokemonInventoryCellView")n->destroyed=true;
 storage_mode('0');CHECK(handles.size()==1);
 if(failures)return 1;
 std::puts("PASS storage_iv_refresh: hide/restore on screen, reused, stale, destroyed and bounded cells");
}
