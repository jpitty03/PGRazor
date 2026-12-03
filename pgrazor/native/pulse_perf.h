// Opt-in timing of PGRazor's per-frame work, for finding what costs frame time on a device.
//
// Off by default: the only cost is one relaxed atomic load per probe. Turn it on with
//   adb shell setprop debug.pgrazor.perf 1
// (read every few seconds, so no restart is needed) and read it with
//   adb logcat -s PGRazorPerf
// Each window prints the frame pacing seen from the Unity loop (time between pulses), the time spent
// in each native host's tick, and the natural camera getter hook. Nothing is measured or logged
// while it is off.
#ifndef PGRAZOR_PULSE_PERF_H
#define PGRAZOR_PULSE_PERF_H
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <time.h>
#if defined(__ANDROID__)
#include <android/log.h>
#include <sys/system_properties.h>
#endif

namespace pgr_perf {
constexpr unsigned kHosts=12,kCollector=12,kReport=13,kBuckets=14;
constexpr uint64_t kWindowNs=5000000000ull;
inline std::atomic<bool> g_enabled{false};
// Written by the camera getter hook (Unity owner thread only), drained by the pulse on the same thread.
inline std::atomic<uint64_t> g_getter_calls{0},g_getter_ns{0},g_getter_max_ns{0};

inline uint64_t now_ns(){timespec t{};return clock_gettime(CLOCK_MONOTONIC,&t)?0:uint64_t(t.tv_sec)*1000000000ull+uint64_t(t.tv_nsec);}
inline bool enabled(){return g_enabled.load(std::memory_order_relaxed);}

struct Bucket{uint64_t sum=0,max=0,n=0;void add(uint64_t ns){sum+=ns;if(ns>max)max=ns;++n;}};
struct Window{
 Bucket bucket[kBuckets],pulse,frame;
 uint64_t over20=0,over34=0,over50=0,started=0,last_pulse=0,checked=0;
};
inline Window g_window;

// Scoped probe: records into a bucket when timing is on.
struct Probe{
 Bucket *b;uint64_t t;
 explicit Probe(Bucket *bucket):b(enabled()?bucket:nullptr),t(b?now_ns():0){}
 ~Probe(){if(b){const uint64_t e=now_ns();if(e>=t)b->add(e-t);}}
};
// Named sub-steps inside a host (PGR_LAP): each call site registers one bucket, once.
struct Named{const char *name=nullptr;Bucket b;};
constexpr unsigned kNamed=128;
inline Named g_named[kNamed];
inline unsigned g_named_count=0;
inline Bucket *named(const char *name){if(g_named_count>=kNamed)return nullptr;g_named[g_named_count].name=name;return &g_named[g_named_count++].b;}
// Splits a function into laps: mark() charges the time since the previous mark to a bucket.
struct Lap{
 uint64_t t=enabled()?now_ns():0;
 void mark(Bucket *b){if(!t)return;const uint64_t e=now_ns();if(b&&e>=t)b->add(e-t);t=e;}
};
#define PGR_LAP(lap,name) do{static pgr_perf::Bucket *const pgr_lap_bucket=pgr_perf::named(name);(lap).mark(pgr_lap_bucket);}while(0)
// Times the rest of the enclosing scope into a named sub-step.
#define PGR_SCOPE(name) static pgr_perf::Bucket *const pgr_scope_bucket=pgr_perf::named(name);pgr_perf::Probe pgr_scope_probe(pgr_scope_bucket)
inline void getter(uint64_t ns){
 g_getter_calls.fetch_add(1,std::memory_order_relaxed);g_getter_ns.fetch_add(ns,std::memory_order_relaxed);
 if(ns>g_getter_max_ns.load(std::memory_order_relaxed))g_getter_max_ns.store(ns,std::memory_order_relaxed);
}
inline void refresh_enabled(){
#if defined(__ANDROID__)
 char value[PROP_VALUE_MAX]={};
 g_enabled.store(__system_property_get("debug.pgrazor.perf",value)>0&&value[0]=='1',std::memory_order_relaxed);
#endif
}
// Called once at the start of every pulse on the Unity owner thread. `ms` is the pulse's own clock.
inline void frame(uint64_t ms){
 Window &w=g_window;
 if(ms-w.checked>=3000||ms<w.checked){w.checked=ms;const bool was=enabled();refresh_enabled();if(enabled()&&!was)w=Window{},w.checked=ms;}
 if(!enabled())return;
 const uint64_t now=now_ns();
 if(w.last_pulse&&now>w.last_pulse){
  const uint64_t dt=now-w.last_pulse;w.frame.add(dt);
  if(dt>20000000ull)++w.over20;if(dt>34000000ull)++w.over34;if(dt>50000000ull)++w.over50;
 }
 w.last_pulse=now;
 if(!w.started)w.started=now;
}
// Called at the end of every pulse: prints and clears the window when it is full.
inline void flush(){
 if(!enabled())return;
 Window &w=g_window;const uint64_t now=now_ns();
 if(!w.started||now-w.started<kWindowNs)return;
#if defined(__ANDROID__)
 static const char *const names[kBuckets]={"routes","shared","quick","encounter","camera","inventory","combat","spin","account","interaction","wait","spawn","collector","report"};
 char line[900];size_t n=0;
 const auto append=[&](int r){if(r>0){const size_t rem=sizeof(line)-1-n;n+=size_t(r)<rem?size_t(r):rem;}};
 const auto us=[](uint64_t ns){return double(ns)/1000.0;};
 const uint64_t frames=w.frame.n?w.frame.n:1,pulses=w.pulse.n?w.pulse.n:1;
 append(std::snprintf(line+n,sizeof(line)-n,"frames=%llu fps=%.1f frame_avg_ms=%.2f frame_max_ms=%.1f over20=%llu over34=%llu over50=%llu | pulse_avg_us=%.1f pulse_max_us=%.0f |",
  (unsigned long long)w.frame.n,double(w.frame.n)*1e9/double(now-w.started),us(w.frame.sum)/1000.0/double(frames),us(w.frame.max)/1000.0,
  (unsigned long long)w.over20,(unsigned long long)w.over34,(unsigned long long)w.over50,us(w.pulse.sum)/double(pulses),us(w.pulse.max)));
 for(unsigned i=0;i<kBuckets&&n<sizeof(line)-48;i++){
  const Bucket &b=w.bucket[i];if(!b.n)continue;
  append(std::snprintf(line+n,sizeof(line)-n," %s=%.1f/%.0f",names[i],us(b.sum)/double(b.n),us(b.max)));
 }
 const uint64_t calls=g_getter_calls.exchange(0),ns=g_getter_ns.exchange(0),mx=g_getter_max_ns.exchange(0);
 if(n<sizeof(line)-80)
  append(std::snprintf(line+n,sizeof(line)-n," | getter calls/frame=%.2f avg_us=%.2f max_us=%.0f",double(calls)/double(frames),calls?us(ns)/double(calls):0.0,us(mx)));
 __android_log_print(ANDROID_LOG_INFO,"PGRazorPerf","%s",line);
 // Sub-steps worth reading: anything averaging 5 us or peaking at 300 us in this window.
 n=0;line[0]=0;
 for(unsigned i=0;i<g_named_count&&n<sizeof(line)-64;i++){
  const Bucket &b=g_named[i].b;if(!b.n||(b.sum/b.n<5000&&b.max<300000))continue;
  append(std::snprintf(line+n,sizeof(line)-n," %s=%.1f/%.0f",g_named[i].name,us(b.sum)/double(b.n),us(b.max)));
 }
 if(n>0)__android_log_print(ANDROID_LOG_INFO,"PGRazorPerf","steps:%s",line);
#endif
 for(unsigned i=0;i<g_named_count;i++)g_named[i].b=Bucket{};
 const uint64_t last=w.last_pulse,checked=w.checked;w=Window{};w.started=now;w.last_pulse=last;w.checked=checked;
}
}  // namespace pgr_perf
#endif
