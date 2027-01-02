// Standalone Android policy test, never packaged in the APK.
#include "transfer_policy.h"
#include "transfer_facts.h"
#include "pgrazor_native_api.h"
#include <dlfcn.h>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <algorithm>
int main(int argc,char **argv) {
 if(argc!=2)return 1;
 void *lib=dlopen(argv[1],RTLD_NOW|RTLD_LOCAL);if(!lib)return 2;
 auto get=reinterpret_cast<const void *(*)(uint32_t)>(dlsym(lib,"pgrazor_native_api"));
 auto core=get?static_cast<const pgrazor_native_api_v2 *>(get(2)):nullptr;
 auto api=core?static_cast<const PgrTransferApi *>(core->query_feature(4,1)):nullptr;
 if(!api||api->size!=16)return 3;
 PgrTransferInput v{1,sizeof(v),0,0,0,25,63,255,0,0,0,0,nullptr};
 if(api->decide(nullptr)!=16)return 4;
 // Reported configuration: keep rare, shiny and costume at the perfect IV threshold.
 {auto input=v;input.protect=131;input.keep_iv=PGR_TRANSFER_KEEP_IV_SET|100u;
  input.attack=1;input.defense=10;input.stamina=2;
  if(api->decide(&input)!=0)return 41;
  input.flags=PGR_TF_FLAG_COSTUME;if(api->decide(&input)!=20)return 42;
  input.flags=PGR_TF_FLAG_FORM_UNKNOWN;if(api->decide(&input)!=26)return 43;
  input.protect=3;if(api->decide(&input)!=0)return 44;
  input.flags|=PGR_TF_FLAG_SHINY;if(api->decide(&input)!=11)return 45;
  input.flags=PGR_TF_FLAG_FORM_UNKNOWN;input.attack=input.defense=input.stamina=15;
  if(api->decide(&input)!=9)return 46;}
 for(int a=0;a<16;++a)for(int d=0;d<16;++d)for(int s=0;s<16;++s){
  v.attack=a;v.defense=d;v.stamina=s;
  if(api->decide(&v)!=(a+d+s>=41?9:0))return 5;
 }
 // An explicit keep-IV cutoff replaces 90%: keep when (a+d+s)/45 >= percent/100.
 for(int pct=0;pct<=100;++pct){
  v.keep_iv=PGR_TRANSFER_KEEP_IV_SET|unsigned(pct);
  for(int sum=0;sum<=45;++sum){v.attack=std::min(sum,15);v.defense=std::min(sum-v.attack,15);v.stamina=sum-v.attack-v.defense;
   if(api->decide(&v)!=(sum*100>=pct*45?9:0))return 14;}
 }
 // Malformed keep_iv values fail closed (kept), never transfer.
 for(uint32_t bad:{PGR_TRANSFER_KEEP_IV_SET|101u,0x200u|90u,90u,0x1ffu}){v.keep_iv=bad;v.attack=v.defense=v.stamina=0;if(api->decide(&v)!=17)return 15;}
 v.keep_iv=0;
 // Slot 25 parsing: canonical "K1|<0..100>" only; anything else means the 90% default (0).
 struct {const char *s;uint32_t want;} cases[]={{"K1|90",PGR_TRANSFER_KEEP_IV_SET|90},{"K1|0",PGR_TRANSFER_KEEP_IV_SET},{"K1|100",PGR_TRANSFER_KEEP_IV_SET|100},
  {"K1|101",0},{"K1|",0},{"K1|09",0},{"K1|9a",0},{"K2|90",0},{"K1|1000",0},{"",0}};
 for(auto &c:cases)if(pgr_transfer_keep_iv_parse(c.s,uint32_t(std::strlen(c.s)))!=c.want)return 16;
 // "K2|<percent>|<level>" adds the keep-level (0..50) in bits 16..21; the IV cutoff reads the same.
 struct {const char *s;uint32_t want;} levels[]={{"K2|90|30",PGR_TRANSFER_KEEP_IV_SET|90|(30u<<16)},{"K2|100|50",PGR_TRANSFER_KEEP_IV_SET|100|(50u<<16)},
  {"K2|0|0",PGR_TRANSFER_KEEP_IV_SET},{"K2|90|51",0},{"K2|90|",0},{"K2|90|05",0},{"K2||30",0},{"K2|101|30",0},{"K2|90|30|",0},{"K2|90|3x",0},{"K3|90|30",0}};
 for(auto &c:levels)if(pgr_transfer_keep_iv_parse(c.s,uint32_t(std::strlen(c.s)))!=c.want)return 18;
 if(pgr_transfer_keep_level(PGR_TRANSFER_KEEP_IV_SET|90|(30u<<16))!=30||pgr_transfer_keep_level(PGR_TRANSFER_KEEP_IV_SET|90)!=0||
    pgr_transfer_keep_level(0)!=0||pgr_transfer_keep_level(PGR_TRANSFER_KEEP_IV_SET|90|(51u<<16))!=0)return 19;
 if(pgr_transfer_keep_iv_percent(PGR_TRANSFER_KEEP_IV_SET|85|(30u<<16))!=85||pgr_transfer_keep_iv_percent(PGR_TRANSFER_KEEP_IV_SET|85|(51u<<16))!=-1)return 20;
 // The keep-level does not change decide: a 0% Pokemon with the level set still transfers by these rules.
 v.keep_iv=PGR_TRANSFER_KEEP_IV_SET|90|(30u<<16);v.attack=v.defense=v.stamina=1;v.flags=0;v.protect=0;if(api->decide(&v)!=0)return 21;
 v.keep_iv=0;
 // "K3|<percent>|<level>|<shiny percent>" adds the shiny minimum IV in bits 22..28.
 struct {const char *s;uint32_t want;} shinies[]={{"K3|90|0|80",PGR_TRANSFER_KEEP_IV_SET|90|(80u<<22)},{"K3|100|50|100",PGR_TRANSFER_KEEP_IV_SET|100|(50u<<16)|(100u<<22)},
  {"K3|90|30|0",PGR_TRANSFER_KEEP_IV_SET|90|(30u<<16)},{"K3|90|30|101",0},{"K3|90|30|",0},{"K3|90|30",0},{"K3|90||80",0},{"K3|90|51|80",0},{"K3|90|30|080",0},{"K3|90|30|80|",0},{"K2|90|30|80",0},{"K3",0},{"K3|90|",0}};
 for(auto &c:shinies)if(pgr_transfer_keep_iv_parse(c.s,uint32_t(std::strlen(c.s)))!=c.want)return 47;
 if(pgr_transfer_shiny_min_iv(0)!=0||pgr_transfer_shiny_min_iv(PGR_TRANSFER_KEEP_IV_SET|90|(30u<<16)|(80u<<22))!=80||
    pgr_transfer_keep_level(PGR_TRANSFER_KEEP_IV_SET|90|(30u<<16)|(80u<<22))!=30||
    pgr_transfer_keep_iv_percent(PGR_TRANSFER_KEEP_IV_SET|90|(101u<<22))!=-1)return 48;
 // The shiny rule keeps a shiny whose percent, rounded as storage shows it, is at or above the minimum.
 {auto input=v;input.known=255;input.protect=2;input.flags=PGR_TF_FLAG_SHINY|1024|8192|32768|131072;
  const auto decide=[&](int a,int d,int s,unsigned minimum){input.attack=a;input.defense=d;input.stamina=s;
   input.keep_iv=PGR_TRANSFER_KEEP_IV_SET|100|(minimum<<22);return api->decide(&input);};
  if(decide(15,15,14,98)!=11)return 58; // 44/45 is 97.78%, shown as 98%
  if(decide(15,15,14,99)!=0)return 59;
  if(decide(15,15,13,98)!=0)return 60;  // 43/45 is 95.56%, shown as 96%
  if(decide(15,15,13,96)!=11)return 61;
  if(decide(15,15,13,97)!=0)return 62;
  if(decide(15,13,13,91)!=11||decide(15,13,13,92)!=0)return 63; // 41/45 is 91.11%, shown as 91%
  input.keep_iv=pgr_transfer_keep_iv_parse("K3|90|0|98",10);
  if(api->decide(&input)!=9)return 71; // general IV still protects 41/45
  input.protect|=PGR_TRANSFER_KEEP_HATCHED;
  input.flags|=PGR_TF_FLAG_HATCHED;
  if(decide(10,10,10,98)!=28)return 72;}
 // Below the minimum only the shiny rule is lost.
 {auto input=v;input.known=255;const uint32_t facts=1024|8192|32768|131072|PGR_TF_FLAG_MAX_BATTLE_KNOWN;
  for(int pct=0;pct<=100;++pct)for(int sum=0;sum<=44;++sum){
   input.attack=std::min(sum,15);input.defense=std::min(sum-input.attack,15);input.stamina=sum-input.attack-input.defense;
   input.keep_iv=PGR_TRANSFER_KEEP_IV_SET|100|(unsigned(pct)<<22);
   input.protect=2;input.flags=facts|PGR_TF_FLAG_SHINY;if(api->decide(&input)!=(std::lround(sum*100/45.0)>=pct?11:0))return 49;
   input.protect=0;if(api->decide(&input)!=0)return 50;
  }
  input.attack=input.defense=input.stamina=1;input.keep_iv=PGR_TRANSFER_KEEP_IV_SET|90|(80u<<22);input.protect=16383;
  struct {uint32_t flag;int reason;} others[]={{1,10},{4,12},{8,13},{16,14},{32,15},{64,8},{128,8},{PGR_TF_FLAG_COSTUME,20},{512,21},{2048,22},{4096,23},{16384,24},{65536,25},{PGR_TF_FLAG_MAX_BATTLE,27}};
  for(auto &o:others){input.flags=facts|PGR_TF_FLAG_SHINY|o.flag;if(api->decide(&input)!=o.reason)return 51;}
  input.flags=facts|PGR_TF_FLAG_SHINY;if(api->decide(&input)!=0)return 52;
  input.flags=(facts&~PGR_TF_FLAG_MAX_BATTLE_KNOWN)|PGR_TF_FLAG_SHINY;if(api->decide(&input)!=6)return 64;input.flags=facts|PGR_TF_FLAG_SHINY;
  // Unknown data stays kept: a missing IV, a missing shiny fact, or a malformed shiny minimum.
  input.attack=-1;if(api->decide(&input)!=5)return 53;input.attack=1;
  input.known=255^2;if(api->decide(&input)!=6)return 54;input.known=255;
  input.keep_iv=PGR_TRANSFER_KEEP_IV_SET|90|(101u<<22);if(api->decide(&input)!=17)return 55;
  input.keep_iv=PGR_TRANSFER_KEEP_IV_SET|90|(80u<<22);input.attack=input.defense=input.stamina=0;if(api->decide(&input)!=19)return 56;
  int32_t keep[]{25};input.keep_ids=keep;input.keep_count=1;if(api->decide(&input)!=4)return 57;}
 // Keep GBL reward Pokemon (protect 32768): kept as GBL reward (29), kept when unknown, ignored when off.
 {const unsigned known=1024|8192|32768|131072|(1u<<20);
  v.protect=PGR_TRANSFER_KEEP_GBL;v.flags=known;if(api->decide(&v)!=6)return 51;
  v.flags=known|PGR_TF_FLAG_GBL_KNOWN;if(api->decide(&v)!=0)return 52;
  v.flags=known|PGR_TF_FLAG_GBL_KNOWN|PGR_TF_FLAG_GBL;if(api->decide(&v)!=29)return 53;
  v.protect=0;if(api->decide(&v)!=0)return 54;
  v.protect=2048|4096|8192;v.flags=known|PGR_TF_FLAG_GBL_KNOWN|PGR_TF_FLAG_GBL;if(api->decide(&v)!=0)return 55;
  v.protect=PGR_TRANSFER_KEEP_GBL;v.flags=known|PGR_TF_FLAG_GBL_KNOWN|16384|65536|(1u<<19);if(api->decide(&v)!=0)return 56;}
 v.attack=v.defense=v.stamina=0;
 for(unsigned flags=0;flags<16384;++flags)for(unsigned protect=0;protect<2048;protect+=(protect<512?1:3)){
  v.flags=flags;v.protect=protect;int reason=0;
  if(flags&192)reason=8;
  else for(int bit=0;bit<6;++bit)if((flags&(1u<<bit))&&(protect&(1u<<bit))){reason=10+bit;break;}
  if(!reason&&(flags&256)&&(protect&128))reason=20; // costume kept only with its own bit
  if(!reason&&(protect&256)&&!(flags&1024))reason=6; // shadow protection with no shadow fact: keep
  if(!reason&&(protect&256)&&(flags&512))reason=21; // shadow kept only with its own bit
  if(!reason&&(protect&1536)&&!(flags&8192))reason=6; // Max protection with no Max fact: keep
  if(!reason&&(protect&512)&&(flags&2048))reason=22; // Dynamax kept only with its own bit
  if(!reason&&(protect&1024)&&(flags&4096))reason=23; // Gigantamax kept only with its own bit
  if(!reason&&(protect&64))reason=19; // 0/0/0 kept only with its own bit
  if(api->decide(&v)!=reason)return 6;
 }
 // Keep raid Pokemon (protect 2048): kept when the raid fact says raid, kept when the fact is unknown,
 // ignored when the bit is off; earlier reasons (shiny here) still come first.
 v.attack=v.defense=v.stamina=1;
 {const unsigned known=1024|8192;
  v.protect=2048;v.flags=known;if(api->decide(&v)!=6)return 30;
  v.flags=known|16384;if(api->decide(&v)!=6)return 31;
  v.flags=known|32768;if(api->decide(&v)!=0)return 32;
  v.flags=known|32768|16384;if(api->decide(&v)!=24)return 33;
  v.protect=0;if(api->decide(&v)!=0)return 34;
  v.protect=2048|2;v.flags=known|32768|16384|2;if(api->decide(&v)!=11)return 35;}
 // Keep research Pokemon (protect 4096): kept as research (25), kept when unknown, ignored when off.
 {const unsigned known=1024|8192|32768;
  v.protect=4096;v.flags=known;if(api->decide(&v)!=6)return 36;
  v.flags=known|131072;if(api->decide(&v)!=0)return 37;
  v.flags=known|131072|65536;if(api->decide(&v)!=25)return 38;
  v.protect=0;if(api->decide(&v)!=0)return 39;
  v.protect=4096|2048;v.flags=known|131072|65536|16384;if(api->decide(&v)!=24)return 40;}
 // Keep Max Battle Pokemon (protect 8192): kept as Max Battle (27), kept when unknown, ignored when off.
 // A raid or research catch, or a Dynamax Pokemon from elsewhere, does not count as a Max Battle catch.
 {const unsigned known=1024|8192|32768|131072;
  v.protect=8192;v.flags=known;if(api->decide(&v)!=6)return 41;
  v.flags=known|(1u<<20);if(api->decide(&v)!=0)return 42;
  v.flags=known|(1u<<20)|(1u<<19);if(api->decide(&v)!=27)return 43;
  v.protect=0;if(api->decide(&v)!=0)return 44;
  v.protect=2048|4096;if(api->decide(&v)!=0)return 45;
  v.protect=8192;v.flags=known|(1u<<20)|16384|65536|2048|4096;if(api->decide(&v)!=0)return 46;}
 // Keep GBL reward Pokemon (protect 32768): kept as GBL reward (29), kept when unknown, ignored when off.
 {const unsigned known=1024|8192|32768|131072|(1u<<20);
  v.protect=PGR_TRANSFER_KEEP_GBL;v.flags=known;if(api->decide(&v)!=6)return 51;
  v.flags=known|PGR_TF_FLAG_GBL_KNOWN;if(api->decide(&v)!=0)return 52;
  v.flags=known|PGR_TF_FLAG_GBL_KNOWN|PGR_TF_FLAG_GBL;if(api->decide(&v)!=29)return 53;
  v.protect=0;if(api->decide(&v)!=0)return 54;
  v.protect=2048|4096|8192;v.flags=known|PGR_TF_FLAG_GBL_KNOWN|PGR_TF_FLAG_GBL;if(api->decide(&v)!=0)return 55;
  v.protect=PGR_TRANSFER_KEEP_GBL;v.flags=known|PGR_TF_FLAG_GBL_KNOWN|16384|65536|(1u<<19);if(api->decide(&v)!=0)return 56;}
 v.attack=v.defense=v.stamina=0;
 // A hatch stays protected if the rule changes between classification and submission.
 v.protect=PGR_TRANSFER_KEEP_HATCHED;v.flags=0;if(api->decide(&v)!=0)return 47;
 v.flags=PGR_TF_FLAG_HATCHED;if(api->decide(&v)!=28)return 48;
 v.protect=0;if(api->decide(&v)!=0)return 49;
 v.flags=PGR_TF_FLAG_EGG;if(api->decide(&v)!=8)return 50;
 // Only an exact 0/0/0 is kept by bit 6; any other low IV still transfers.
 v.flags=0;v.protect=127;for(int a=0;a<3;++a)for(int d=0;d<3;++d)for(int s=0;s<3;++s){v.attack=a;v.defense=d;v.stamina=s;if(api->decide(&v)!=(a+d+s==0?19:0))return 13;}
 // Keep GBL reward Pokemon (protect 32768): kept as GBL reward (29), kept when unknown, ignored when off.
 {const unsigned known=1024|8192|32768|131072|(1u<<20);
  v.protect=PGR_TRANSFER_KEEP_GBL;v.flags=known;if(api->decide(&v)!=6)return 51;
  v.flags=known|PGR_TF_FLAG_GBL_KNOWN;if(api->decide(&v)!=0)return 52;
  v.flags=known|PGR_TF_FLAG_GBL_KNOWN|PGR_TF_FLAG_GBL;if(api->decide(&v)!=29)return 53;
  v.protect=0;if(api->decide(&v)!=0)return 54;
  v.protect=2048|4096|8192;v.flags=known|PGR_TF_FLAG_GBL_KNOWN|PGR_TF_FLAG_GBL;if(api->decide(&v)!=0)return 55;
  v.protect=PGR_TRANSFER_KEEP_GBL;v.flags=known|PGR_TF_FLAG_GBL_KNOWN|16384|65536|(1u<<19);if(api->decide(&v)!=0)return 56;}
 v.attack=v.defense=v.stamina=0;
 v.flags=0;v.protect=63;
 for(unsigned bit=0;bit<8;++bit){v.known=255^(1u<<bit);if(api->decide(&v)!=(bit==4||bit==5?7:6))return 7;}
 v.known=255;int32_t ids[]{25,150};v.keep_ids=ids;v.keep_count=2;
 if(api->decide(&v)!=4)return 8;
 v.species=-1;if(api->decide(&v)!=3)return 9;
 v.keep_count=0xffffffff;if(api->decide(&v)!=2)return 10;
 v.keep_all=1;if(api->decide(&v)!=1)return 11;
 v.keep_all=0;v.keep_count=0;v.attack=-1;if(api->decide(&v)!=5)return 12;
 // Keep Meltan (protect 65536, reason 30): the legendary rule (bit 0) no longer covers Meltan,
 // only its own sub-option does; Melmetal still comes under the legendary rule.
 {auto input=v;input.known=255;input.keep_iv=0;input.attack=input.defense=input.stamina=1;input.keep_count=0;input.keep_ids=nullptr;
  const unsigned facts=PGR_TF_FLAG_RARE|PGR_TF_FLAG_MELTAN|1024|8192|32768|131072|(1u<<20);
  input.species=808;input.flags=facts;input.protect=1;if(api->decide(&input)!=0)return 57;
  input.protect=PGR_TRANSFER_KEEP_MELTAN;if(api->decide(&input)!=30)return 58;
  input.protect=1|PGR_TRANSFER_KEEP_MELTAN;if(api->decide(&input)!=30)return 59;
  input.protect=0;if(api->decide(&input)!=0)return 60;
  input.flags=facts|PGR_TF_FLAG_SHINY;input.protect=1|2;if(api->decide(&input)!=11)return 61;
  input.flags=facts&~PGR_TF_FLAG_MELTAN;input.species=809;input.protect=1;if(api->decide(&input)!=10)return 62;
  input.protect=PGR_TRANSFER_KEEP_MELTAN;if(api->decide(&input)!=0)return 63;}
 std::puts("PASS native transfer policy: exhaustive IV thresholds (default 90% and every keep-IV cutoff), shiny minimum IV, 0/0/0 keep, costume, shadow, Dynamax, Gigantamax, raid, research, hatch, GBL reward, Meltan and Max Battle keep, category masks, unknown data and custom keep priority");
 return 0;
}
