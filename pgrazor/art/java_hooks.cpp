#include <jni.h>
#include <lsplant.hpp>
#include <dobby.h>
#include <mutex>
#include <cstddef>
#include <cstdint>
#include <sys/mman.h>
#include <unistd.h>
#include <android/log.h>
#include <cstdio>
#include "art_symbols.h"
namespace {
bool initialized=false;
// Set from the "pgrazor.external" system property in JNI_OnLoad: the ptrace
// injector sets it before loading this library, the Zygisk path never does.
// The relaxed hook handling below applies to that path only, so Zygisk users
// keep the original strict behaviour (a declined hook aborts lsplant::Init).
bool externalPath=false;
PgrArtSymbols symbols;
std::mutex hooks;
// Dobby decodes and backs up the target's first instructions before its own RWX
// patch window. Android 10 maps ARM64 libart code execute-only, so that read
// faults; make only those execute-only pages readable first. Readable code
// (Android 9, Android 11+, x86_64) is never touched. A failed mprotect leaves the
// page as it was, which is the pre-fix behavior.
constexpr uintptr_t kHookReadBytes=64;
void make_hook_target_readable(void *target){
 const auto address=reinterpret_cast<uintptr_t>(target);
 if(!address||!symbols.execute_only(address))return;
 const long size=sysconf(_SC_PAGESIZE);if(size<=0)return;
 const auto page=static_cast<uintptr_t>(size);
 const uintptr_t first=address&~(page-1),last=(address+kHookReadBytes-1)&~(page-1);
 for(uintptr_t p=first;p<=last;p+=page)
  if(symbols.execute_only(p))mprotect(reinterpret_cast<void *>(p),page,PROT_READ|PROT_EXEC);
}
// Niantic's runtime protection pre-hooks some ART functions (e.g.
// ClassLinker::RegisterNative) with its own routing trampoline living in
// memfd:app-code-cache. Their entries are 12 bytes and their saved back-jump
// assumes the original code still starts at +12; ours is 16 bytes, so stacking
// on top corrupts their slot and the game SIGILLs at entry+12 (their routing
// tail-branches into the high half of our LDR/BR literal). Confirmed on device:
// the stack ran ours -> memfd trampoline -> RegisterNative+12 with the
// faulting word 0x00000078 = high half of our stub literal. Their memfd target
// is far outside LDR-literal reach, so their entry is the classic 12-byte
// absolute trampoline ADRP + (ADD|LDR) + BR; older builds only matched the
// 8-byte 32-bit LDR-literal + BR shape and missed it. Call this after
// make_hook_target_readable(). On a decline we return the target itself as
// lsplant's "original" backup, so calls route through the untouched foreign
// trampoline and the original engine keeps working. The pass-through applies
// on the ptrace path only (pgrazor.external, set by RootedEntry): there the
// game's own hooks are already in place when we load. Returning nullptr instead
// aborts lsplant::Init: Android 17's libart has no SetStatus(Status,Thread*)
// fallback symbol, so a declined Class::SetStatus hook would make mirror::
// Class::Init fail with "ART hooks unavailable" even though every hook stays
// safe (verified against the OPPO SDK 37 libart.so symbol table).
// The byte shapes below are architecture specific: arm64 trampolines are
// LDR-literal/BR or ADRP+imm/BR, x86_64 ones are RIP-relative jumps or
// movabs+jmp. Each arch gets its own matcher, compiled only on that arch;
// any other build fails closed (false = no pass-through, the original
// strict behaviour) instead of misreading foreign instructions.
#if defined(__aarch64__)
static bool is_br(uint32_t x){return (x&0xFFFFFC1Fu)==0xD61F0000u;} // BR Xn
static bool is_adrp(uint32_t x){return (x&0x9F000000u)==0x90000000u;}
bool foreign_inline_tramp(void *target){
 const auto *w=reinterpret_cast<const uint32_t *>(target);
 const uint32_t a=w[0],b=w[1],c=w[2];
 // Shape A: PC-relative LDR literal (32- or 64-bit) then BR.
 const bool ldr_lit=(a&0xFF000000u)==0x18000000u||(a&0xFF000000u)==0x58000000u;
 if(ldr_lit&&is_br(b))return true;
 // Shape B: ADRP + (ADD imm | LDR imm | MOVZ) then BR - absolute trampoline.
 const bool add_imm=(b&0xFFC00000u)==0x91000000u||(b&0xFFC00000u)==0x91400000u;
 const bool ldr_imm=(b&0xFFC00000u)==0xF9400000u||(b&0xFFC00000u)==0x39400000u;
 const bool movz=(b&0x7F800000u)==0x52800000u;
 if(is_adrp(a)&&(add_imm||ldr_imm||movz)&&is_br(c))return true;
 return false;
}
#elif defined(__x86_64__)
// MuMu / emulator builds run the game as x86_64. The classic absolute
// thunk shapes there: FF 25 disp32 (jmp [rip+x]) and REX.W mov r64,imm64
// (48/49 B8+r) followed by FF E0+r (jmp r64). Conservative by design: an
// unrecognised entry returns false and keeps the strict path.
bool foreign_inline_tramp(void *target){
 const auto *b=reinterpret_cast<const uint8_t *>(target);
 if(b[0]==0xFFu&&b[1]==0x25u)return true; // jmp [rip+disp32]
 // Only read the jmp-reg tail (bytes 10-11) once the 10-byte movabs prefix
 // matches, so a short target near a page boundary is never over-read.
 const bool movabs=(b[0]&0xFEu)==0x48u&&(b[1]>=0xB8u&&b[1]<=0xBFu); // 0x48/0x49 = REX.W[B]
 if(movabs&&b[10]==0xFFu&&(b[11]&0xF8u)==0xE0u)return true; // movabs(10) + jmp r64
 return false;
}
#else
// No trampoline matcher for this arch yet; fail closed.
bool foreign_inline_tramp(void *){return false;}
#endif

// lsplant inline_hooker for the ptrace path. foreign_inline_tramp above is
// arch-guarded, so the trampoline assumption it bakes in only applies where
// that arch's matcher is compiled in.
static void *hook_inline(void *target, void *hooker){
 make_hook_target_readable(target);
 if(externalPath&&foreign_inline_tramp(target)){
  __android_log_print(ANDROID_LOG_WARN,"pgrazor-art",
   "pass-through at %p: foreign trampoline; routing calls via raw entry",target);
  return target;
 }
 void *original=nullptr;
 const int rc=DobbyHook(target,hooker,&original);
 if(rc!=0)__android_log_print(ANDROID_LOG_WARN,"pgrazor-art","DobbyHook(%p) failed rc=%d",target,rc);
 else __android_log_print(ANDROID_LOG_INFO,"pgrazor-art","hooked %p -> %p",target,original);
 return rc==0?original:nullptr;
}
using CurrentThread = void *(*)();
using SuspendCtor = void (*)(void *, const char *, bool);
using ScopeDtor = void (*)(void *);
using GCCtor = void (*)(void *, void *, int, int);
CurrentThread current_thread = nullptr;
SuspendCtor suspend_ctor = nullptr;
ScopeDtor suspend_dtor = nullptr;
GCCtor gc_ctor = nullptr;
ScopeDtor gc_dtor = nullptr;
// Match the pinned LSPlant scope ABI: GC has three pointer-sized members;
// ScopedSuspendAll has no data members. Extra aligned storage is conservative.
struct PublicationScope {
 alignas(std::max_align_t) unsigned char gc[8 * sizeof(void *)]{};
 alignas(std::max_align_t) unsigned char suspend[8 * sizeof(void *)]{};
 bool active = false;
};
thread_local PublicationScope publication_scope;
bool load_publication_scopes() {
 current_thread = reinterpret_cast<CurrentThread>(symbols.find("_ZN3art6Thread14CurrentFromGdbEv"));
 suspend_ctor = reinterpret_cast<SuspendCtor>(symbols.find("_ZN3art16ScopedSuspendAllC2EPKcb"));
 suspend_dtor = reinterpret_cast<ScopeDtor>(symbols.find("_ZN3art16ScopedSuspendAllD2Ev"));
 gc_ctor = reinterpret_cast<GCCtor>(symbols.find("_ZN3art2gc23ScopedGCCriticalSectionC2EPNS_6ThreadENS0_7GcCauseENS0_13CollectorTypeE"));
 gc_dtor = reinterpret_cast<ScopeDtor>(symbols.find("_ZN3art2gc23ScopedGCCriticalSectionD2Ev"));
 return current_thread && suspend_ctor && suspend_dtor && gc_ctor && gc_dtor;
}
jboolean ready(JNIEnv *,jclass){return initialized?JNI_TRUE:JNI_FALSE;}
jobject install(JNIEnv *env,jclass,jobject target,jobject context,jobject callback){
 if(!initialized||!target||!context||!callback)return nullptr;
 try{
  std::lock_guard<std::mutex> guard(hooks);
  if(lsplant::IsHooked(env,target))return nullptr;
  return lsplant::Hook(env,target,context,callback);
 }catch(...){
  if(!env->ExceptionCheck()){
   jclass cls=env->FindClass("java/lang/IllegalStateException");
   if(cls){env->ThrowNew(cls,"ART hook installation failed");env->DeleteLocalRef(cls);}
  }
  return nullptr;
 }
}
jboolean deopt(JNIEnv *env,jclass,jobject method){
 if(!initialized||!method)return JNI_FALSE;
 try{
  std::lock_guard<std::mutex> guard(hooks);
  return lsplant::Deoptimize(env,method)?JNI_TRUE:JNI_FALSE;
 }catch(...){return JNI_FALSE;}
}
JNINativeMethod methods[]={
 {const_cast<char *>("ready"),const_cast<char *>("()Z"),reinterpret_cast<void *>(ready)},
 {const_cast<char *>("hook"),const_cast<char *>("(Ljava/lang/reflect/Method;Ljava/lang/Object;Ljava/lang/reflect/Method;)Ljava/lang/reflect/Method;"),reinterpret_cast<void *>(install)},
 {const_cast<char *>("deoptimize"),const_cast<char *>("(Ljava/lang/reflect/Method;)Z"),reinterpret_cast<void *>(deopt)}
};
}
// Called by the generated, build-local LSPlant HookHandler guard. Its scope
// covers native code activation AND LSPlant's backup-pointer assignment. Do not
// wrap InitJNI/InitNative wholesale: JNI/class creation must run unsuspended.
extern "C" __attribute__((visibility("hidden"))) bool pgrazor_art_publication_begin() noexcept {
 if (!current_thread || !suspend_ctor || !suspend_dtor || !gc_ctor || !gc_dtor ||
     publication_scope.active) return false;
 void *self = current_thread();
 if (!self) return false;
 // Same order and enum values as pinned LSPlant DoHook: debugger GC exclusion,
 // then suspend all mutators. JNI_OnLoad executes with the calling thread native.
 gc_ctor(publication_scope.gc, self, 10 /* kGcCauseDebugger */, 9 /* kCollectorTypeDebugger */);
 suspend_ctor(publication_scope.suspend, "PGRazor native hook publication", false);
 publication_scope.active = true;
 return true;
}
extern "C" __attribute__((visibility("hidden"))) void pgrazor_art_publication_end() noexcept {
 if (!publication_scope.active) return;
 suspend_dtor(publication_scope.suspend);
 gc_dtor(publication_scope.gc);
 publication_scope.active = false;
}
// Read by the patched LSPlant class.cxx / class_linker.cxx (same shared object)
// to keep their degraded registrations on the ptrace path only.
extern "C" bool pgrazor_external_path() noexcept { return externalPath; }
extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm,void *){
 JNIEnv *env=nullptr;if(vm->GetEnv(reinterpret_cast<void **>(&env),JNI_VERSION_1_6)!=JNI_OK)return JNI_ERR;
 try{
  // The Java-side ptrace entry point publishes pgrazor.external before loading
  // this library; System.getProperty is the only channel that sees System.setProperty.
  {
   jclass system=env->FindClass("java/lang/System");
   if(system){
    jmethodID getProp=env->GetStaticMethodID(system,"getProperty","(Ljava/lang/String;)Ljava/lang/String;");
    if(getProp){
     jstring key=env->NewStringUTF("pgrazor.external");
     if(key){
      jobject value=env->CallStaticObjectMethod(system,getProp,key);
      if(env->ExceptionCheck())env->ExceptionClear();
      if(value){externalPath=env->GetStringLength(reinterpret_cast<jstring>(value))>0;env->DeleteLocalRef(value);}
      env->DeleteLocalRef(key);
     }
    }
    env->DeleteLocalRef(system);
   }
  }
  if(symbols.load() && load_publication_scopes()){
   lsplant::InitInfo info;
   info.inline_hooker=&hook_inline;
   info.inline_unhooker=[](void *target){return DobbyDestroy(target)==0;};
   info.art_symbol_resolver=[](std::string_view name){return symbols.find(name);};
   info.art_symbol_prefix_resolver=[](std::string_view prefix){return symbols.find(prefix,true);};
   info.generated_class_name="PgrMethod_";info.generated_source_name="";
   initialized=lsplant::Init(env,info);
   __android_log_print(initialized?ANDROID_LOG_INFO:ANDROID_LOG_ERROR,"pgrazor-art",
    initialized?"lsplant::Init ok":"lsplant::Init FAILED - inspect art symbol misses above");
  }else __android_log_print(ANDROID_LOG_ERROR,"pgrazor-art","pgrazor art symbols load failed");
 }catch(...){initialized=false;}
 if(env->ExceptionCheck())return JNI_ERR;
 jclass cls=env->FindClass("dev/pgrazor/NativeJavaHooks");if(!cls)return JNI_ERR;
 const int status=env->RegisterNatives(cls,methods,sizeof(methods)/sizeof(methods[0]));env->DeleteLocalRef(cls);
 return status==0?JNI_VERSION_1_6:JNI_ERR;
}
