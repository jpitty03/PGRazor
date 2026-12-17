#include "storage_background_model.h"
#include <cassert>
#include <cmath>
#include <cstdio>
using namespace pgr_storage_background;
static bool near(float a,float b){return std::fabs(a-b)<1e-4f;}
int main(){
 // A tall picture in a square box: full width, a centered band of the height.
 UvRect r=cover_uv(0.5f,1.f,0.5f);assert(near(r.x,0)&&near(r.w,1)&&near(r.h,0.5f)&&near(r.y,0.25f));
 // Lower center, clamped at the bottom.
 r=cover_uv(0.5f,1.f,0.45f);assert(near(r.y,0.2f));
 r=cover_uv(0.5f,1.f,0.f);assert(near(r.y,0));
 r=cover_uv(0.5f,1.f,1.f);assert(near(r.y,0.5f));
 // A wide picture: full height, a centered band of the width.
 r=cover_uv(2.f,1.f,0.5f);assert(near(r.y,0)&&near(r.h,1)&&near(r.w,0.5f)&&near(r.x,0.25f));
 // Same aspect: everything.
 r=cover_uv(1.25f,1.25f,0.5f);assert(near(r.x,0)&&near(r.y,0)&&near(r.w,1)&&near(r.h,1));
 // Bad input: everything.
 r=cover_uv(0,1,0.5f);assert(near(r.w,1)&&near(r.h,1));
 r=cover_uv(NAN,1,0.5f);assert(near(r.w,1)&&near(r.h,1));
 r=cover_uv(1,-1,0.5f);assert(near(r.w,1)&&near(r.h,1));

 assert(near(bottom_fraction(-30,-100,200),0.35f));
 assert(near(bottom_fraction(-100,-100,200),kBottomMin));
 assert(near(bottom_fraction(100,-100,200),kBottomMax));
 assert(near(bottom_fraction(0,0,0),kBottomDefault));
 assert(near(bottom_fraction(NAN,0,100),kBottomDefault));

 // Opaque edges, a light wash in the middle, symmetric.
 assert(fade_alpha(0,0.5f)==255&&fade_alpha(1,0.5f)==255&&fade_alpha(0.5f,0)==255);
 assert(fade_alpha(0.5f,0.4f)==uint8_t(kFadeWash*255.f+0.5f));
 assert(fade_alpha(0.1f,0.4f)==fade_alpha(0.9f,0.4f));
 assert(fade_alpha(0.5f,0.8f)>fade_alpha(0.5f,0.2f));  // top fades over a longer stretch than the bottom
 assert(fade_alpha(0.5f,1)==255);
 assert(fade_alpha(0.1f,0.5f)>fade_alpha(0.2f,0.5f));

 assert(!idle(1000,1000)&&!idle(1000,2000)&&!idle(kIdleMs,1)&&idle(kIdleMs+1,1));
 std::printf("storage_background_model_test: OK\n");
 return 0;
}
