// JNI glue for dev.pgrazor.NativeCore.
//
// RegisterNatives binds validation, owner-thread bootstrap and read-only health methods.
// The version script publishes only JNI_OnLoad and pgrazor_native_api.

#include <jni.h>

#include <atomic>
#include <stdint.h>
#include <time.h>

#include "pgrazor_native_api.h"
#include "pgrazor_internal.h"
#include "runtime_transport_jni.h"
#include "runtime_bootstrap.h"
#include "runtime_host.h"

namespace {

jint JNICALL jni_api_version(JNIEnv *, jclass) {
    return static_cast<jint>(PGRAZOR_NATIVE_API_VERSION);
}

jint JNICALL jni_policy_selfcheck(JNIEnv *, jclass) {
    return static_cast<jint>(pgrazor_policy_selfcheck());
}

jlong JNICALL jni_bootstrap_probe(JNIEnv *,jclass){
    const auto *api=static_cast<const PgrBootApi *>(pgrazor_runtime_bootstrap_api(1));
    PgrBootConfig config{};config.version=1;config.size=sizeof(config);config.reserved=1;
    PgrBootBinding result{};const int status=api->probe(&config,&result);
    const uint64_t packed=(static_cast<uint64_t>(static_cast<uint32_t>(status))<<32)|static_cast<uint32_t>(result.detail);
    return static_cast<jlong>(packed);
}

jint JNICALL jni_runtime_start(JNIEnv *,jclass,jint exclusive_owner){
    const auto *api=static_cast<const PgrRuntimeHostApi *>(pgrazor_runtime_host_api(1));
    PgrRuntimeHostConfig config{1,sizeof(config),static_cast<uint32_t>(exclusive_owner),0};
    return api->configure(&config);
}

// Read-only atomic host counters; no IL2CPP/managed calls from Java's transport thread.
jlongArray JNICALL jni_runtime_health(JNIEnv *env,jclass){
    const auto *api=static_cast<const PgrRuntimeHostApi *>(pgrazor_runtime_host_api(1));
    PgrRuntimeHostSample sample{};
    if(!api||api->sample(&sample))return nullptr;
    const jlong values[]={jlong(sample.installed),jlong(sample.stopping),jlong(sample.fault),
        jlong(sample.pulses),jlong(sample.generation),jlong(sample.owner_tid),jlong(sample.ready_mask)};
    jlongArray result=env->NewLongArray(7);
    if(result)env->SetLongArrayRegion(result,0,7,values);
    return result;
}

// Finger-down time (CLOCK_MONOTONIC ms, Android's uptimeMillis) of the player's latest touch, stored by Pad's
// touch watcher before Unity sees the touch. Map catch reads it when the game reports the tap (on lift).
std::atomic<int64_t> g_touch_down_ms{0};
void JNICALL jni_touch_down(JNIEnv *,jclass,jlong uptime_ms){g_touch_down_ms.store(uptime_ms,std::memory_order_release);}

const JNINativeMethod kMethods[] = {
    {const_cast<char *>("apiVersion"), const_cast<char *>("()I"),
     reinterpret_cast<void *>(&jni_api_version)},
    {const_cast<char *>("policySelfcheck"), const_cast<char *>("()I"),
     reinterpret_cast<void *>(&jni_policy_selfcheck)},
    {const_cast<char *>("bootstrapProbe"),const_cast<char *>("()J"),reinterpret_cast<void *>(&jni_bootstrap_probe)},
    {const_cast<char *>("runtimeStart"),const_cast<char *>("(I)I"),reinterpret_cast<void *>(&jni_runtime_start)},
    {const_cast<char *>("runtimeHealth"),const_cast<char *>("()[J"),reinterpret_cast<void *>(&jni_runtime_health)},
    {const_cast<char *>("touchDown"),const_cast<char *>("(J)V"),reinterpret_cast<void *>(&jni_touch_down)},
};

} // namespace

// How long the finger behind the tap the game just reported was held, in ms; -1 when unknown.
// Each finger-down is read once, so a tap Java never saw can't reuse an older touch.
extern "C" int64_t pgr_touch_held_ms() {
    const int64_t down=g_touch_down_ms.exchange(0,std::memory_order_acq_rel);
    if(down<=0)return -1;
    timespec now{};clock_gettime(CLOCK_MONOTONIC,&now);
    const int64_t held=int64_t(now.tv_sec)*1000+now.tv_nsec/1000000-down;
    return held>=0?held:-1;
}

extern "C" __attribute__((visibility("default")))
jint JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK || env == nullptr) {
        return JNI_ERR;
    }

    jclass clazz = env->FindClass("dev/pgrazor/NativeCore");
    if (clazz == nullptr) return JNI_ERR;

    if (env->RegisterNatives(clazz, kMethods,
                             static_cast<jint>(sizeof(kMethods) / sizeof(kMethods[0]))) != 0) {
        return JNI_ERR;
    }

    env->DeleteLocalRef(clazz);
    if(pgrazor_register_runtime_transport(env)!=0)return JNI_ERR;
    return JNI_VERSION_1_6;
}
