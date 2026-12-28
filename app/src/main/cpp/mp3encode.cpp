#include <jni.h>
#include <unistd.h>
#include <vector>
#include <memory>
#include <algorithm>
#include "lame.h"

// LAME is a separate, replaceable shared library. Source is unmodified.
extern "C" JNIEXPORT jboolean JNICALL
Java_app_uvr_mobile_Exporter_mp3(JNIEnv* env, jclass, jint input, jint output, jlong frames,
                                jint bitrate, jobject callback) {
    try {
        std::unique_ptr<lame_global_flags,decltype(&lame_close)> handle(lame_init(),lame_close);
        auto p=handle.get();
        auto progress=env->GetMethodID(env->GetObjectClass(callback),"update","(JJ)V");
        if(!progress||!p) return false;
        lame_set_num_channels(p,2);
        lame_set_in_samplerate(p,44100);
        lame_set_out_samplerate(p,44100);
        lame_set_brate(p,bitrate);
        lame_set_quality(p,4);
        lame_set_bWriteVbrTag(p,1);
        lame_set_num_samples(p,frames);
        if(lame_init_params(p)<0) return false;
        std::vector<short> pcm(65536);
        std::vector<unsigned char> data(65536);
        auto send=[&](int n) {
            if(n<0)return false;
            for(int done=0;done<n;){
                auto r=write(output,data.data()+done,n-done);
                if(r<=0)return false;
                done+=r;
            }
            return true;
        };
        jlong offset=0;
        while(offset<frames) {
            int chunk=std::min<jlong>(frames-offset,pcm.size()/2);
            if(pread(input,pcm.data(),chunk*4,44+offset*4)!=chunk*4)return false;
            if(!send(lame_encode_buffer_interleaved(p,pcm.data(),chunk,data.data(),data.size())))return false;
            offset+=chunk;
            env->CallVoidMethod(callback,progress,offset,frames);
            if(env->ExceptionCheck())return false;
        }
        if(!send(lame_encode_flush(p,data.data(),data.size())))return false;
        size_t size=lame_get_lametag_frame(p,data.data(),data.size());
        return size<=data.size() && (!size || pwrite(output,data.data(),size,0)==ssize_t(size));
    }catch(...){return false;}
}
