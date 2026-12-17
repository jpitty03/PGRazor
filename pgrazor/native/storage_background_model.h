#pragma once
#include <stdint.h>
// Pure layout and cache rules for the storage list location backgrounds (storage_background.cpp).
// No runtime calls, so storage_background_model_test.cpp can pin them.
namespace pgr_storage_background {
struct UvRect {float x=0,y=0,w=1,h=1;};
inline float clamp01(float v){return v<0?0:v>1?1:v;}
// The part of a texture (width/height = texture_aspect) that fills a box of box_aspect without
// stretching, like CSS "cover": the full width or height, centered horizontally, and vertically
// centered on center_y (0 bottom, 1 top) as far as the texture allows. Bad input gives the whole
// texture.
inline UvRect cover_uv(float texture_aspect,float box_aspect,float center_y){
 UvRect r;
 if(!(texture_aspect>0)||!(box_aspect>0)||texture_aspect>1e4f||box_aspect>1e4f)return r;
 if(texture_aspect>box_aspect){r.w=box_aspect/texture_aspect;r.x=(1-r.w)*0.5f;}
 else{r.h=texture_aspect/box_aspect;r.y=clamp01(center_y)-r.h*0.5f;if(r.y<0)r.y=0;if(r.y>1-r.h)r.y=1-r.h;}
 return r;
}
// Where the backdrop ends at the bottom of the cell, as a fraction of the cell's height: the bottom
// of the Pokemon image (cell-local y), kept within a sane band. Default when it cannot be measured.
constexpr float kBottomDefault=0.2f,kBottomMin=0.08f,kBottomMax=0.45f;
inline float bottom_fraction(float icon_bottom_y,float cell_y,float cell_h){
 if(!(cell_h>1)||icon_bottom_y!=icon_bottom_y)return kBottomDefault;
 const float f=(icon_bottom_y-cell_y)/cell_h;
 return f<kBottomMin?kBottomMin:f>kBottomMax?kBottomMax:f;
}
// The fade drawn over the picture: the storage page's own color, transparent in the middle (apart
// from a light wash) and opaque at the edges, so the picture melts into the page. u, v in [0,1].
constexpr float kFadeEdge=0.28f,kFadeTop=0.6f,kFadeWash=0.6f;  // wash keeps the picture soft so the Pokemon stands out
inline float smooth(float t){t=clamp01(t);return t*t*(3-2*t);}
// v runs bottom (0) to top (1), as texture rows do; the top fades over a longer stretch, so the
// picture has no hard line where the cell starts.
inline uint8_t fade_alpha(float u,float v){
 const float du=u<1-u?u:1-u;
 const float inside=smooth(du/kFadeEdge)*smooth(v/kFadeEdge)*smooth((1-v)/kFadeTop);
 const float a=kFadeWash+(1-kFadeWash)*(1-inside);
 return uint8_t(clamp01(a)*255.f+0.5f);
}
// Cache: a loaded background is let go once no shown cell has used it for kIdleMs; a failed one is
// asked for again after kRetryMs; at most kMaxRequests are loading at once.
constexpr uint64_t kIdleMs=90000,kRetryMs=30000,kRequestTimeoutMs=30000;
constexpr int kMaxRequests=4;
inline bool idle(uint64_t now,uint64_t used){return now>used&&now-used>=kIdleMs;}
}
