#pragma once
#include <cstdint>
#include <string>

namespace trainer_team {
enum class Team { Unknown, Unset, Red, Blue, Yellow };
inline const char *label(Team t) {
 switch(t) {
  case Team::Red:return "RED";
  case Team::Blue:return "BLUE";
  case Team::Yellow:return "YELLOW";
  case Team::Unset:return "UNSET";
  default:return "ERROR";
 }
}
struct Command { uint64_t token=0; Team choice=Team::Unknown; };
inline Command parse(const std::string &s) {
 if(s.compare(0,4,"TM1|")!=0)return {};
 size_t end=s.find('|',4);
 if(end==std::string::npos||end>22||end==4||s[4]=='0')return {};
 uint64_t id=0;
 for(size_t i=4;i<end;++i){
  if(s[i]<'0'||s[i]>'9')return {};
  id=id*10+uint64_t(s[i]-'0');
 }
 const auto name=s.substr(end+1);
 if(name=="READ")return {id,Team::Unknown};
 if(name=="RED")return {id,Team::Red};
 if(name=="BLUE")return {id,Team::Blue};
 if(name=="YELLOW")return {id,Team::Yellow};
 return {};
}
// Each assignment must follow a live, unassigned read on this account and this request.
// Keep the consumed token even after the response or a cancellation.
struct Check {
 uint64_t token=0;
 std::u16string player;
 Team observed=Team::Unknown,submitted=Team::Unknown;
 bool accepted=false;
 bool observe(Command c,const std::u16string &id,Team value){
  if(!c.token||c.token<=token||id.empty()||c.choice!=Team::Unknown||value==Team::Unknown)return false;
  token=c.token;player=id;observed=value;submitted=Team::Unknown;accepted=false;
  return true;
 }
 bool join(Command c,const std::u16string &id,Team live){
  if(c.token!=token||id.empty()||player!=id||observed!=Team::Unset||live!=Team::Unset||
     submitted!=Team::Unknown||c.choice==Team::Unknown||c.choice==Team::Unset)return false;
  submitted=c.choice;
  return true;
 }
 bool confirmed(const std::u16string &id,Team live)const{
  return accepted&&!id.empty()&&player==id&&submitted!=Team::Unknown&&submitted==live;
 }
};
}
