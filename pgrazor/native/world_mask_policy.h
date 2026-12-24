#pragma once
#include <cstdint>
#include <unordered_map>
// The camera masks Hide the 3D world holds at 0, and what to put back (see map_detail.inc).
// The game edits the same mask while it is held: it takes the WorldMap layer out while a menu covers
// the map and adds it again afterwards. An edit made on top of our 0 has only the layers just added, so
// it is added to the kept mask and never replaces it. Each camera keeps its own mask, because the main
// camera is not the same object in every scene.
struct WorldMasks {
 struct Kept {uintptr_t root;int mask;};
 std::unordered_map<void*,Kept> cameras;
 bool held()const{return !cameras.empty();}
 // One pass over the main camera, whose mask is `now`. root(camera) keeps a new one alive; set(0) hides it.
 template<class Root,class Set>bool hide(void *camera,int now,Root root,Set set){
  if(!now)return false;
  auto it=cameras.find(camera);if(it==cameras.end())it=cameras.emplace(camera,Kept{root(camera),0}).first;
  it->second.mask|=now;set(0);return true;
 }
 // Puts every camera's mask back with put(root, mask) and frees its root. A camera whose put throws keeps
 // its mask and root for the next pass, and the others are still restored.
 struct Shown {int restored=0,failed=0;};
 template<class Put,class Free>Shown show(Put put,Free free_root){
  Shown out;
  for(auto it=cameras.begin();it!=cameras.end();){
   const Kept k=it->second;
   try{put(k.root,k.mask);}catch(...){++out.failed;++it;continue;}
   it=cameras.erase(it);free_root(k.root);++out.restored;
  }
  return out;
 }
 // Forgets cameras the game destroyed; gone(root) frees the root when it says so.
 template<class Gone>void prune(Gone gone){
  for(auto it=cameras.begin();it!=cameras.end();)if(gone(it->second.root))it=cameras.erase(it);else ++it;
 }
};
