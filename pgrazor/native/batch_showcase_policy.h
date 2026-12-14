#ifndef PGR_BATCH_SHOWCASE_POLICY_H
#define PGR_BATCH_SHOWCASE_POLICY_H

// Pure policy for Auto Showcase Enter (transport slot 33, "SC1|...").
// No managed calls: batch_showcase.cpp gathers facts and asks this header what to do.

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <string>

namespace pgr_showcase {

constexpr int kMaxShowcases=5;
constexpr int kMaxDaily=50;
constexpr int kMinRadiusM=100,kMaxRadiusM=50000;
constexpr double kEnterRangeM=40.0;

struct Config {
    uint64_t token=0,hop_seq=0;
    int mode=0;  // 0 idle/stop, 1 preview, 2 run
    int max_showcases=kMaxShowcases,max_daily=10,attempts_today=0,active=0,scope=0,radius_m=2000,day_key=0;
    std::string zone;
};

inline bool whole(const std::string &text,int64_t low,int64_t high,int64_t &out) {
    if(text.empty()||text.size()>19)return false;
    int64_t value=0;
    for(char c:text) {
        if(c<'0'||c>'9')return false;
        const int digit=c-'0';
        if(value>(high-digit)/10)return false;
        value=value*10+digit;
    }
    if(value<low||value>high)return false;
    out=value;
    return true;
}

// SC1|token|mode|maxShowcases|maxDaily|attemptsToday|activeShowcases|scope|radiusM|hopSeq|dayKey|zoneId
inline bool parse(const char *data,size_t size,Config &out) {
    if(!data)return false;
    std::string f[12];size_t n=0,start=0;
    for(size_t i=0;i<=size;i++) {
        if(i==size||(data[i]=='|'&&n+1<12)) {f[n++].assign(data+start,i-start);start=i+1;}
    }
    if(n!=12||f[0]!="SC1")return false;
    int64_t token,mode,max_show,max_daily,attempts,active,scope,radius,hop,day;
    if(!whole(f[1],0,INT64_MAX,token)||!whole(f[2],0,2,mode)||!whole(f[3],1,kMaxShowcases,max_show)||
       !whole(f[4],1,kMaxDaily,max_daily)||!whole(f[5],0,kMaxDaily,attempts)||!whole(f[6],0,kMaxShowcases,active)||
       !whole(f[7],0,1,scope)||!whole(f[8],kMinRadiusM,kMaxRadiusM,radius)||!whole(f[9],0,INT64_MAX,hop)||
       !whole(f[10],19000101,21001231,day))return false;
    const int year=int(day/10000),month=int((day/100)%100),date=int(day%100);
    static const int month_days[]={31,28,31,30,31,30,31,31,30,31,30,31};
    if(month<1||month>12)return false;
    const bool leap=(year%4==0&&(year%100!=0||year%400==0));
    const int last=month_days[month-1]+(month==2&&leap?1:0);
    if(date<1||date>last)return false;
    if(mode!=0&&token==0)return false;
    for(char c:f[11])if(!((c>='A'&&c<='Z')||(c>='a'&&c<='z')||c=='/'||c=='_'||c=='-'))return false;
    Config c;
    c.token=uint64_t(token);c.mode=int(mode);c.max_showcases=int(max_show);c.max_daily=int(max_daily);c.attempts_today=int(attempts);
    c.active=int(active);c.scope=int(scope);c.radius_m=int(radius);c.hop_seq=uint64_t(hop);c.day_key=int(day);c.zone=f[11];
    out=c;
    return true;
}

// Both hard caps in one place: at most 5 simultaneous showcases and at most maxDaily (<= 50) attempts a day.
inline bool slots_left(const Config &c,int run_completed) {
    return c.active+run_completed<std::min(c.max_showcases,kMaxShowcases);
}
inline bool attempts_left(const Config &c,int run_attempts) {
    return c.attempts_today+run_attempts<std::min(c.max_daily,kMaxDaily);
}

// EnterPokemonResultStatus
enum Status {kSuccess=1,kOutOfRange=3,kContestLimit=4,kPlayerLimit=5,kSameSeasonWinner=6,kSameCycleTrade=7};
enum class Outcome {Entered,Approach,SkipStop,StopRun,SkipPokemon,Unknown};

inline Outcome classify(int status) {
    switch(status) {
        case kSuccess:return Outcome::Entered;
        case kOutOfRange:return Outcome::Approach;
        case kContestLimit:return Outcome::SkipStop;
        case kPlayerLimit:return Outcome::StopRun;
        case kSameSeasonWinner:
        case kSameCycleTrade:return Outcome::SkipPokemon;
        default:return Outcome::Unknown;
    }
}

struct Facts {
    uint64_t id=0;
    bool is_egg=false,favorite=false,buddy=false,deployed=false,in_gym=false,unavailable=false,entered=false,restricted=false;
};

// First reason this Pokemon must not be entered, or nullptr when it is eligible.
inline const char *reject_reason(const Facts &f) {
    if(f.id==0)return "Missing inventory ID";
    if(f.is_egg)return "Egg";
    if(f.favorite)return "Favorite";
    if(f.buddy)return "Active buddy";
    if(f.deployed||f.in_gym)return "Deployed in a gym";
    if(f.unavailable)return "Unavailable";
    if(f.entered)return "Already entered";
    if(f.restricted)return "Restricted from this showcase";
    return nullptr;
}

inline double distance_m(double lat1,double lon1,double lat2,double lon2) {
    constexpr double kEarth=6371000.0,kRad=3.14159265358979323846/180.0;
    const double dlat=(lat2-lat1)*kRad,dlon=(lon2-lon1)*kRad;
    const double a=std::sin(dlat/2)*std::sin(dlat/2)+std::cos(lat1*kRad)*std::cos(lat2*kRad)*std::sin(dlon/2)*std::sin(dlon/2);
    return 2*kEarth*std::atan2(std::sqrt(a),std::sqrt(1-a));
}

// Radius scope (1) keeps only stops within radiusM of the anchor; the nearby scope (0) keeps what the game lists.
inline bool in_scope(const Config &c,double anchor_lat,double anchor_lon,double lat,double lon) {
    return c.scope==0||distance_m(anchor_lat,anchor_lon,lat,lon)<=double(c.radius_m);
}

}  // namespace pgr_showcase

#endif
