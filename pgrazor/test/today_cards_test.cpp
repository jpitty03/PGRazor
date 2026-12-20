#include "../native/today_cards.h"
#include <cassert>

int main(){
 std::string timers;
 std::string cap="50 / 50",partial="7/50",bad="12/20",clock="12:34",empty="/50";
 assert(today_value_label(cap)&&cap=="50"&&today_value_label(partial)&&partial=="7");
 assert(!today_value_label(bad)&&!today_value_label(empty)&&today_value_label(clock));
 std::vector<TodayLabel> coin={{"Earned Today",{1,3,9}},{"PokéCoins",{2,3,9}},{"21",{4,3,9}},{"49",{8,9}}};
 std::vector<TodayLabel> gym={{"Pokémon in Gyms",{5,6,9}},{"00:20:00",{7,6,9}},{"00:09:00",{10,6,9}},{"12:00",{11,9}}};
 assert(today_values(coin,0,1,-1,timers)==21&&timers.empty());
 assert(today_values(gym,-1,-1,0,timers)==-1&&timers=="00:20:00,00:09:00");
 coin.insert(coin.end(),gym.begin(),gym.end());
 timers.clear();
 assert(today_values(coin,0,1,4,timers)==21&&timers=="00:20:00,00:09:00");
 coin.push_back({"42",{12,3,9}});
 timers.clear();
 assert(today_values(coin,0,1,4,timers)==-1&&timers=="00:20:00,00:09:00");
}
