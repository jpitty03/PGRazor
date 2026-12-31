#pragma once
#include <stdint.h>
#include <stddef.h>
#include <string>
#include <map>
#include <vector>
struct PgrSharedMetadataOutput;
namespace pgr_gym {
// remote: while feeding is on, also feed the gyms the player defends elsewhere (remote_gym.cpp).
// tag: the storage tag that marks defenders, without its #.
struct Settings {bool deploy=false,feed=false,fallback=false;int nanab=50,razz=50;bool spin=false,remote=false;std::string tag="Gym";};
// "2;deploy;feed;fallback;nanab;razz;spin" or "3;deploy;feed;fallback;nanab;razz;spin;remote;tag" (the tag is last
// because it may hold any character but | and control characters); "1;..." has no spin.
constexpr size_t kMaxConfig=96;
bool parse(const char*,size_t,Settings&);
double distance(double,double,double,double);
bool within_interaction_range(double meters);
struct Defender {
 uint64_t id=0;int species=0,cp=0;
 bool eligible=false,tagged=false,protected_fallback=false,favorite=false;
 bool can_place(bool fallback) const;
};
// No request was sent. Give other gyms priority until this one's defenders can be checked again.
constexpr int64_t kNoMatchMs=60000;
uint64_t choose(const std::vector<Defender>&,const std::vector<int>&,bool fallback);
int berry(int nanab,int razz,const Settings&);
// Placing a defender comes before feeding: a gym is read first for deployment when deploying is on, the map
// shows a free slot (GymDisplay.SlotsAvailable 1..6; anything else is unknown) and it was not tried in the
// last ten minutes.
bool deploy_first(const Settings&,int slots_available,bool deploy_allowed);
// Entries are not evicted while live. Saturation refuses work instead of losing
// deduplication guarantees. Attempts count even when the network outcome is unknown.
struct History {
 std::map<std::string,uint64_t> gyms,spins;
 bool spin_allowed(const std::string&,uint64_t);
 bool spin_attempt(const std::string&,uint64_t);
 void spin_until(const std::string&,uint64_t);
 struct Feed {uint64_t until;unsigned count;};
 std::map<uint64_t,Feed> feeds;
 bool deploy_allowed(const std::string&,uint64_t);
 bool feed_allowed(uint64_t,uint64_t);
 bool deploy_attempt(const std::string&,uint64_t);
 bool feed_attempt(uint64_t,uint64_t);
 void refuse(uint64_t,uint64_t);
};
}
// Called only by the existing proven Unity owner; never starts a worker thread.
void pgr_gym_tick(uint64_t,const PgrSharedMetadataOutput*);
void pgr_gym_stop(uint64_t);

// Auto Gym (auto_gym.cpp) places defenders through this automation. While a session runs, a neutral gym
// (one it just defeated) counts as a deploy target too; otherwise only the player's team's gyms do.
void pgr_gym_allow_neutral(bool);
// The gym Auto Gym just won ("" for none). Its map data (IsInBattle, lockout timers) is not checked:
// it still shows the battle for a while, and whether the timers hold back the battle winner is unclear,
// so the server decides, and Auto Gym waits the lock out if it refuses.
void pgr_gym_battle_won(const char *fort_id);
// The last deployment outcome seen, for Auto Gym: the gym, 1 deployed / -1 declined or failed / -2 no
// eligible defender, and when (boot clock ms). outcome 0 when there was none.
struct PgrGymDeployNote {std::string fort;int outcome=0;uint64_t at=0;};
PgrGymDeployNote pgr_gym_last_deploy();

// Unity-owner arbitration and shared attempt ledger for one-shot remote feeding.
void pgr_gym_remote_hold(bool);
pgr_gym::History *pgr_gym_remote_history(const std::string &player);
// What automatic remote feeding is doing, shown as Gym automation's status. While feeding, the status is not
// overwritten by "nothing to do nearby" messages for a few seconds.
void pgr_gym_remote_status(const std::string &message,int dust,bool feeding);
