#ifndef PGR_BATCH_PURIFY_POLICY_H
#define PGR_BATCH_PURIFY_POLICY_H

// Pure policy for Mass Purify (transport slot 31, "P1|...") and Auto-Purify (slot 32, "AP1|...").
// No managed calls: the executor in batch_purify.cpp gathers facts and asks this header what to do.

#include "batch_evolution_policy.h"
#include <cstdint>
#include <cstdlib>
#include <map>
#include <string>

namespace pgr_purify {

constexpr int64_t kMaxReserve=2000000000;
constexpr int64_t kMaxPurify=100000;

struct BatchConfig {
    uint64_t token=0;
    int mode=0;  // 0 idle/stop, 1 preview, 2 run
    bool remove_tag=false,skip_high_iv=true,skip_pvp=true,skip_costume=true;
    int64_t max_purify=10,min_dust=0,min_candy=0;
    std::string tag;  // empty: every Shadow Pokemon
};

struct AutoConfig {
    bool allowed=false,skip_high_iv=true,skip_pvp=true;
    int64_t min_dust=0,min_candy=0;
};

// Splits on '|' into at most `limit` fields; the last field keeps any remaining text.
inline bool split(const char *data,size_t size,size_t limit,std::string *out,size_t &count) {
    count=0;
    if(!data)return false;
    size_t start=0;
    for(size_t i=0;i<=size;i++) {
        if(i==size||(data[i]=='|'&&count+1<limit)) {
            out[count++].assign(data+start,i-start);
            start=i+1;
        }
    }
    return true;
}

inline bool whole(const std::string &text,int64_t low,int64_t high,int64_t &out) {
    if(text.empty()||text.size()>19)return false;
    int64_t value=0;
    for(char c:text) {
        if(c<'0'||c>'9')return false;
        value=value*10+(c-'0');
    }
    if(value<low||value>high)return false;
    out=value;
    return true;
}

inline bool flag(const std::string &text,bool &out) {
    if(text!="0"&&text!="1")return false;
    out=text=="1";
    return true;
}

// P1|token|mode|removeTag|skipHighIv|skipPvp|skipCostume|maxPurify|minDust|minCandy|tag
inline bool parse_batch(const char *data,size_t size,BatchConfig &out) {
    std::string f[11];size_t n=0;
    if(!split(data,size,11,f,n)||n!=11||f[0]!="P1")return false;
    BatchConfig c;int64_t token=0,mode=0;
    if(!whole(f[1],0,INT64_MAX,token)||!whole(f[2],0,2,mode))return false;
    if(!flag(f[3],c.remove_tag)||!flag(f[4],c.skip_high_iv)||!flag(f[5],c.skip_pvp)||!flag(f[6],c.skip_costume))return false;
    if(!whole(f[7],1,kMaxPurify,c.max_purify)||!whole(f[8],0,kMaxReserve,c.min_dust)||!whole(f[9],0,kMaxReserve,c.min_candy))return false;
    if(!f[10].empty()&&!pgr_evolution::valid_tag(f[10].data(),f[10].size()))return false;
    if((mode!=0&&token==0)||(c.remove_tag&&f[10].empty()))return false;
    c.token=static_cast<uint64_t>(token);c.mode=static_cast<int>(mode);c.tag=f[10];
    out=c;
    return true;
}

// AP1|allowed|skipHighIv|skipPvp|dust|candy
inline bool parse_auto(const char *data,size_t size,AutoConfig &out) {
    std::string f[6];size_t n=0;
    if(!split(data,size,6,f,n)||n!=6||f[0]!="AP1")return false;
    AutoConfig c;
    if(!flag(f[1],c.allowed)||!flag(f[2],c.skip_high_iv)||!flag(f[3],c.skip_pvp))return false;
    if(!whole(f[4],0,kMaxReserve,c.min_dust)||!whole(f[5],0,kMaxReserve,c.min_candy))return false;
    out=c;
    return true;
}

// Facts the executor read from one PokemonProto and the game's services.
struct Facts {
    uint64_t id=0;
    int family=0,attack=-1,defense=-1,stamina=-1;
    int species=0;
    int64_t dust_cost=-1,candy_cost=-1;
    bool costs_known=true;
    bool is_egg=false,shadow=false,purified=false,favorite=false,unavailable=false,component=false,fused=false,
         training=false,escrow=false,deployed=false,buddy=false,costume=false,pvp_keep=false,tagged=true,uncertain=false;
};

inline bool high_iv(int attack,int defense,int stamina) {
    if(attack<0||defense<0||stamina<0||attack>15||defense>15||stamina>15)return true;  // unreadable: treat as protected
    return (attack+defense+stamina)*100>=45*90;
}

// First reason this Pokemon must not be purified, or nullptr when it is eligible.
inline const char *reject_reason(const Facts &f,bool skip_high_iv,bool skip_pvp,bool skip_costume) {
    if(f.id==0)return "Missing inventory ID";
    if(f.uncertain)return "Earlier purify outcome unconfirmed";
    if(!f.tagged)return "Tag mismatch";
    if(f.is_egg)return "Egg";
    if(!f.shadow||f.purified)return "Not a Shadow Pokemon";
    if(f.favorite)return "Favorite/starred";
    if(f.unavailable)return "Unavailable Pokemon";
    if(f.component)return "Fusion component";
    if(f.fused)return "Fused Pokemon";
    if(f.training)return "Actively training";
    if(f.escrow)return "Reserved for trade";
    if(f.deployed)return "Deployed/gym";
    if(f.buddy)return "Buddy";
    if(f.dust_cost<0||f.candy_cost<0||f.family<=0)return "Purify cost unavailable";
    if(skip_costume&&f.costume)return "Costume";
    if(skip_high_iv&&high_iv(f.attack,f.defense,f.stamina))return "High IV";
    if(skip_pvp&&f.pvp_keep)return "PvP";
    return nullptr;
}

// User-facing label for a PurifyPokemonOutProto status. Numeric status stays in logs.
inline std::string purify_status_reason(int status) {
    if(status==1)return "Success";
    if(status==3)return "Insufficient candy/dust or declined (status 3)";
    if(status==6)return "Game reports Pokemon is not Shadow";
    return "Game declined purify (status "+std::to_string(status)+")";
}

// Running cost of one preview or run: stock minus reserve must cover every reserved purification.
struct Budget {
    int64_t dust=0;
    std::map<int,int64_t> candy;

    bool can_afford(const Facts &f,int64_t dust_stock,int64_t candy_stock,int64_t min_dust,int64_t min_candy) const {
        if(f.family<=0||f.dust_cost<0||f.candy_cost<0||dust_stock<0||candy_stock<0)return false;
        if(min_dust<0||min_dust>kMaxReserve||min_candy<0||min_candy>kMaxReserve)return false;
        const auto it=candy.find(f.family);
        const int64_t candy_used=it==candy.end()?0:it->second;
        return dust_stock-dust-f.dust_cost>=min_dust&&candy_stock-candy_used-f.candy_cost>=min_candy;
    }
    bool reserve(const Facts &f,int64_t dust_stock,int64_t candy_stock,int64_t min_dust,int64_t min_candy) {
        if(!can_afford(f,dust_stock,candy_stock,min_dust,min_candy))return false;
        dust+=f.dust_cost;candy[f.family]+=f.candy_cost;
        return true;
    }
};

// Explains why a reserve failed. Exact shortfalls appear only when costs are known.
inline std::string reserve_shortfall_reason(const Facts &f,const Budget &used,
        int64_t dust_stock,int64_t candy_stock,int64_t min_dust,int64_t min_candy) {
    const char *generic="Stardust or candy would fall below the reserve";
    if(!f.costs_known||f.family<=0||f.dust_cost<0||f.candy_cost<0||dust_stock<0||candy_stock<0)return generic;
    if(min_dust<0||min_dust>kMaxReserve||min_candy<0||min_candy>kMaxReserve)return generic;
    const auto it=used.candy.find(f.family);
    const int64_t candy_used=it==used.candy.end()?0:it->second;
    const int64_t dust_short=used.dust+f.dust_cost+min_dust-dust_stock;
    const int64_t candy_short=candy_used+f.candy_cost+min_candy-candy_stock;
    if(dust_short<=0&&candy_short<=0)return generic;
    std::string out;
    if(dust_short>0)out="Stardust short by "+std::to_string(dust_short);
    if(candy_short>0){if(!out.empty())out+="; ";out+="Candy short by "+std::to_string(candy_short);}
    return out;
}

}  // namespace pgr_purify

#endif
