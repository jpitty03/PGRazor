#pragma once
#include <stdint.h>
#include <cstring>
struct PgrSharedMetadataOutput;
// Egg Preview: labels each egg in the game's egg list with the species (and, from trainer level 30,
// the IVs) it will hatch into, worked out locally by egg_preview_model.h from the egg's own
// possible-hatch list. No request is sent. Hooks EggListAdapter.CreateView, which builds one egg
// cell. Setting rides transport string slot 27 ("E1|0/1"). Unity owner thread only.
void pgr_egg_preview_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata);
void pgr_egg_preview_stop(uint64_t tid);

namespace pgr_egg_preview {
// "E1|0" or "E1|1"; anything else is invalid (off).
struct Config {bool valid=false,enabled=false;};
inline Config parse(const char *s,uint32_t n){
 Config c;
 if(!s||n!=4||std::memcmp(s,"E1|",3)!=0||(s[3]!='0'&&s[3]!='1'))return c;
 c.valid=true;c.enabled=s[3]=='1';return c;
}
}
