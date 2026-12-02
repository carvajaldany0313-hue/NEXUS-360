#include <aaudio/AAudio.h>
#include <jni.h>
#include <atomic>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <dlfcn.h>

namespace {
struct Engine {
    AAudioStream* in=nullptr;
    AAudioStream* out=nullptr;
    std::atomic<int> error{0}, level{0}, approvedOut{0}, approvedIn{0}, shortReads{0};
    std::atomic<bool> enabled{false};
    int rate=0;
    float prev=0, hp=0, low=0, presence=0, envelope=0, gain=0;
};
void onError(AAudioStream*,void* user,aaudio_result_t err){
    auto* e=static_cast<Engine*>(user);
    e->enabled.store(false);e->error.store(err);
}
aaudio_data_callback_result_t render(AAudioStream* stream,void* user,void* audio,int32_t frames){
    auto* e=static_cast<Engine*>(user);
    auto* dst=static_cast<int16_t*>(audio);
    if(frames<=0)return AAUDIO_CALLBACK_RESULT_CONTINUE;
    if(e->error.load()!=0||!e->in){
        std::fill_n(dst,frames,0);return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }
    // Consume audio immediately, without a second software queue or blocking writes.
    // If capture has fallen behind, discard a bounded amount of stale sound.
    for(int j=0;j<4;j++){
        auto pending=AAudioStream_getFramesWritten(e->in)-AAudioStream_getFramesRead(e->in);
        if(pending<=static_cast<int64_t>(frames)*2)break;
        int n=AAudioStream_read(e->in,dst,frames,0);
        if(n<0){e->error.store(n);break;}
        if(n<frames)break;
    }
    int n=AAudioStream_read(e->in,dst,frames,0);
    if(n<0){e->error.store(n);n=0;}
    if(n<frames)e->shortReads.fetch_add(1,std::memory_order_relaxed);
    n=std::min(n,frames);
    if(!e->enabled.load()||e->error.load()!=0||
       AAudioStream_getDeviceId(stream)!=e->approvedOut.load()||
       AAudioStream_getDeviceId(e->in)!=e->approvedIn.load()){
        e->gain=0;std::fill_n(dst,frames,0);return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }
    const float rate=static_cast<float>(e->rate);
    const float hpA=rate/(rate+2.f*3.14159265f*150.f);
    const float lpA=1.f-std::exp(-2.f*3.14159265f*3400.f/rate);
    const float prA=1.f-std::exp(-2.f*3.14159265f*1100.f/rate);
    const float attack=1.f-std::exp(-1.f/(rate*0.003f));
    const float release=1.f-std::exp(-1.f/(rate*0.10f));
    const float ramp=1.f-std::exp(-1.f/(rate*0.015f));
    const float level=e->level.load()/100.f;
    for(int i=0;i<n;i++){
        float x=dst[i]/32768.f;
        e->hp=hpA*(e->hp+x-e->prev);e->prev=x;
        e->low+=lpA*(e->hp-e->low);
        e->presence+=prA*(e->low-e->presence);
        float v=e->low+0.45f*(e->low-e->presence);
        float a=std::fabs(v);
        e->envelope+=(a>e->envelope?attack:release)*(a-e->envelope);
        // Gentle compression boosts quiet speech, with no look-ahead.
        float target=level*3.2f/(1.f+12.f*std::max(0.f,e->envelope-0.018f));
        e->gain+=ramp*(target-e->gain);
        float y=v*e->gain;
        float mag=std::fabs(y);
        if(mag>0.15f){float z=mag-0.15f;y=std::copysign(0.15f+0.10f*z/(0.10f+z),y);}
        dst[i]=static_cast<int16_t>(std::clamp(y,-0.25f,0.25f)*32767.f);
    }
    std::fill(dst+n,dst+frames,0);
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}
void destroy(Engine* e){
    if(!e)return;
    e->enabled.store(false);
    // Stop/close output first: its callback is the only reader of input.
    if(e->out){AAudioStream_requestStop(e->out);AAudioStream_close(e->out);}
    if(e->in){AAudioStream_requestStop(e->in);AAudioStream_close(e->in);}
    delete e;
}
bool openStream(Engine* e,bool output,int id,int rate){
    AAudioStreamBuilder* b=nullptr;
    if(AAudio_createStreamBuilder(&b)!=AAUDIO_OK)return false;
    AAudioStreamBuilder_setDirection(b,output?AAUDIO_DIRECTION_OUTPUT:AAUDIO_DIRECTION_INPUT);
    AAudioStreamBuilder_setDeviceId(b,id);
    AAudioStreamBuilder_setFormat(b,AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setChannelCount(b,1);
    AAudioStreamBuilder_setSharingMode(b,AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setPerformanceMode(b,AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    if(rate>0)AAudioStreamBuilder_setSampleRate(b,rate);
    // These optional policy setters were introduced in API 28. Resolve them dynamically
    // to preserve the app's Android 8 minimum; REALTIME itself requires Android 12.
    using Setter=void(*)(AAudioStreamBuilder*,int32_t);
    void* lib=dlopen("libaaudio.so",RTLD_NOW|RTLD_LOCAL);
    if(!lib){AAudioStreamBuilder_delete(b);return false;}
    if(output){
        auto usage=reinterpret_cast<Setter>(dlsym(lib,"AAudioStreamBuilder_setUsage"));
        auto content=reinterpret_cast<Setter>(dlsym(lib,"AAudioStreamBuilder_setContentType"));
        if(!usage||!content){dlclose(lib);AAudioStreamBuilder_delete(b);return false;}
        usage(b,AAUDIO_USAGE_VOICE_COMMUNICATION);content(b,AAUDIO_CONTENT_TYPE_SPEECH);
        AAudioStreamBuilder_setDataCallback(b,render,e);
    }else{
        auto preset=reinterpret_cast<Setter>(dlsym(lib,"AAudioStreamBuilder_setInputPreset"));
        if(!preset){dlclose(lib);AAudioStreamBuilder_delete(b);return false;}
        preset(b,AAUDIO_INPUT_PRESET_VOICE_COMMUNICATION);
    }
    AAudioStreamBuilder_setErrorCallback(b,onError,e);
    AAudioStream** target=output?&e->out:&e->in;
    auto res=AAudioStreamBuilder_openStream(b,target);
    AAudioStreamBuilder_delete(b);dlclose(lib);
    if(res!=AAUDIO_OK||!*target)return false;
    return AAudioStream_getChannelCount(*target)==1&&AAudioStream_getFormat(*target)==AAUDIO_FORMAT_PCM_I16;
}
Engine* ptr(jlong h){return reinterpret_cast<Engine*>(static_cast<intptr_t>(h));}
}
extern "C" JNIEXPORT jlong JNICALL Java_es_nexus360_audio_RealtimeEngine_open(JNIEnv*,jclass,jint out,jint in){
    auto* e=new Engine;
    if(!openStream(e,true,out,0)){destroy(e);return 0;}
    e->rate=AAudioStream_getSampleRate(e->out);
    if(e->rate<=0||!openStream(e,false,in,e->rate)||AAudioStream_getSampleRate(e->in)!=e->rate){destroy(e);return 0;}
    int burst=AAudioStream_getFramesPerBurst(e->out);
    if(burst>0)AAudioStream_setBufferSizeInFrames(e->out,burst*2);
    if(AAudioStream_requestStart(e->in)!=AAUDIO_OK||AAudioStream_requestStart(e->out)!=AAUDIO_OK){destroy(e);return 0;}
    return static_cast<jlong>(reinterpret_cast<intptr_t>(e));
}
extern "C" JNIEXPORT jintArray JNICALL Java_es_nexus360_audio_RealtimeEngine_stats(JNIEnv* env,jclass,jlong h){
    auto* e=ptr(h);
    jint values[]={e->error.load(),AAudioStream_getDeviceId(e->out),AAudioStream_getDeviceId(e->in),e->rate,
        AAudioStream_getBufferSizeInFrames(e->out),AAudioStream_getFramesPerBurst(e->out),
        AAudioStream_getXRunCount(e->out),AAudioStream_getPerformanceMode(e->out),e->shortReads.load()};
    jintArray result=env->NewIntArray(9);
    if(result)env->SetIntArrayRegion(result,0,9,values);
    return result;
}
extern "C" JNIEXPORT void JNICALL Java_es_nexus360_audio_RealtimeEngine_enable(JNIEnv*,jclass,jlong h,jint out,jint in,jint level){
    auto* e=ptr(h);e->approvedOut.store(out);e->approvedIn.store(in);e->level.store(std::clamp<int>(level,0,100));e->enabled.store(true);
}
extern "C" JNIEXPORT void JNICALL Java_es_nexus360_audio_RealtimeEngine_setLevel(JNIEnv*,jclass,jlong h,jint level){
    ptr(h)->level.store(std::clamp<int>(level,0,100));
}
extern "C" JNIEXPORT void JNICALL Java_es_nexus360_audio_RealtimeEngine_relaxBuffer(JNIEnv*,jclass,jlong h){
    auto* s=ptr(h)->out;
    int burst=AAudioStream_getFramesPerBurst(s), current=AAudioStream_getBufferSizeInFrames(s);
    if(burst>0&&current<burst*4)AAudioStream_setBufferSizeInFrames(s,std::min(current+burst,burst*4));
}
extern "C" JNIEXPORT void JNICALL Java_es_nexus360_audio_RealtimeEngine_close(JNIEnv*,jclass,jlong h){destroy(ptr(h));}
