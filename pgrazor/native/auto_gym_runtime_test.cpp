// Exercise the production target selection and placement transitions without a live game.
#include "auto_gym.cpp"
#include <cassert>

static PgrGymDeployNote reported;
PgrGymDeployNote pgr_gym_last_deploy(){return reported;}
void pgr_gym_battle_won(const char*){}
void pgr_gym_allow_neutral(bool){}
extern "C" const void *pgrazor_runtime_transport_api(uint32_t){return nullptr;}
extern "C" const void *pgrazor_runtime_metadata_api(uint32_t){assert(false);return nullptr;}

int main(){
 const int64_t now=10000;
 Gym a;a.fort_id="A";a.enabled=a.friendly=true;a.slots=5;a.lat=37;a.lon=-122;
 Gym b=a;b.fort_id="B";b.lat+=0.0004;
 defenders.done_ms=1;
 session.command.deploy=true;session.command.token=1;session.command.radius_m=1000;
 session.target=a;session.stage=Stage::Deploy;session.deploy_from=session.deploy_started=now;

 // A different gym can report first. Neither that result nor an older attempt at A owns this step.
 reported={"B",-2,now+1};step_deploy(Permission{},now+2);
 assert(session.stage==Stage::Deploy&&quarantine.empty()&&deploy_possible());
 reported={"A",-2,now-1};step_deploy(Permission{},now+3);
 assert(session.stage==Stage::Deploy&&quarantine.empty());

 // All tagged defenders have the same species. Only A already has it.
 std::vector<pgr_gym::Defender> candidates;
 for(int i=1;i<=25;++i)candidates.push_back({uint64_t(i),242,500+i,true,true,false});
 candidates.front().favorite=true; // The tagged favorite can fill B, but cannot duplicate a species in A.
 assert(!pgr_gym::choose(candidates,{242},false));
 reported={"A",-2,now+4};step_deploy(Permission{},now+4);
 assert(session.stage==Stage::Settle&&deploy_possible()&&quarantine.size()==1);
 auto pick=[&](int64_t t){
  return select_target({a,b},a.lat,a.lon,session.command,quarantine,t,1000000,a.lat,a.lon,deploy_possible());
 };
 assert(pick(now+5)==1&&pick(now+4+pgr_gym::kNoMatchMs-1)==1);
 assert(pick(now+4+pgr_gym::kNoMatchMs)==0);
 assert(pgr_gym::choose(candidates,{},false)==1);

 // A recently won gym must still enter placement. Only its own success counts.
 session.target=b;after_clear(now+10,true);
 assert(session.stage==Stage::Deploy&&session.tally.defeated==1);
 reported={"A",1,now+11};step_deploy(Permission{},now+11);
 assert(session.stage==Stage::Deploy&&session.tally.deployed==0);
 reported={"B",1,now+12};step_deploy(Permission{},now+12);
 assert(session.tally.deployed==1&&defenders.forts.count("B"));

 // A server refusal still uses the longer deployment retry interval.
 session.target=a;after_clear(now+20,false);
 reported={"A",-1,now+21};step_deploy(Permission{},now+21);
 assert(session.stage==Stage::Settle&&quarantine.at("A")==now+21+kDeployDeclinedSkipMs);
 assert(session.tally.deployed==1&&deploy_possible());
 session.command.deploy=false;assert(!deploy_possible());
 std::puts("PASS Auto Gym: no match only skips that gym, stale and unrelated results ignored, next placement and post-battle deployment");
}
