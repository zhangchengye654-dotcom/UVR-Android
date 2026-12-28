#include <jni.h>
#include <unistd.h>
#include <sys/stat.h>
#include <algorithm>
#include <cerrno>
#include <memory>
#include <new>
#define DR_MP3_NO_STDIO
#define DR_MP3_IMPLEMENTATION
#include "dr_mp3.h"

namespace {
// Never read past the byte range granted by the document provider. Pipes and
// containers are left to the platform codec.
struct Stream {
    int fd;
    int64_t start, size, pos;
    bool failed=false;
};
size_t readBytes(void* opaque,void* dst,size_t count) {
    auto& s=*static_cast<Stream*>(opaque);
    size_t want=std::min<uint64_t>(s.size-s.pos,count);
    size_t copied=0;
    while (copied<want) {
        ssize_t n=pread(s.fd,static_cast<char*>(dst)+copied,want-copied,s.start+s.pos);
        if (n<0 && errno==EINTR) continue;
        if (n<=0) { s.failed=true; break; }
        copied+=n;
        s.pos+=n;
    }
    return copied;
}
drmp3_bool32 seekBytes(void* opaque,int offset,drmp3_seek_origin origin) {
    auto& s=*static_cast<Stream*>(opaque);
    int64_t base=origin==DRMP3_SEEK_SET?0:(origin==DRMP3_SEEK_CUR?s.pos:s.size);
    if (offset < -base || offset>s.size-base) return DRMP3_FALSE;
    s.pos=base+offset;
    return DRMP3_TRUE;
}
drmp3_bool32 tellBytes(void* opaque,drmp3_int64* cursor) {
    *cursor=static_cast<Stream*>(opaque)->pos;
    return DRMP3_TRUE;
}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_app_uvr_mobile_Decoder_fastMp3(JNIEnv* env,jclass,jint fd,jlong start,jlong length,
        jint output,jint rate,jint channels,jlong durationUs,jint clipStart,jint clipLength,jobject listener) {
    struct stat st{};
    if (fstat(fd,&st) || !S_ISREG(st.st_mode) || start<0 || start>=st.st_size) return JNI_FALSE;
    int64_t end=st.st_size-start;
    if (length>=0 && length<end) end=length;
    Stream input{fd,start,end,0};
    jmethodID callback=env->GetMethodID(env->GetObjectClass(listener),"decoded","(JJ)V");
    if (!callback) return JNI_FALSE;
    constexpr unsigned frames=16384;
    std::unique_ptr<drmp3_int16[]> pcm(new(std::nothrow) drmp3_int16[frames*2]);
    std::unique_ptr<drmp3> decoder(new(std::nothrow) drmp3{});
    if (!pcm || !decoder ||
        !drmp3_init(decoder.get(),readBytes,seekBytes,tellBytes,nullptr,&input,nullptr)) return JNI_FALSE;
    auto cleanup=std::unique_ptr<drmp3,decltype(&drmp3_uninit)>(decoder.get(),drmp3_uninit);
    if (channels<1 || channels>2 || channels!=int(decoder->channels) ||
        rate!=int(decoder->sampleRate) || rate<8000) return JNI_FALSE;
    const int64_t begin=int64_t(rate)*clipStart;
    const int64_t limit=clipLength ? begin+int64_t(rate)*clipLength : INT64_MAX;
    int64_t total=0;
    for (;;) {
        auto n=drmp3_read_pcm_frames_s16(decoder.get(),frames,pcm.get());
        if (!n) break;
        auto buf=reinterpret_cast<char*>(pcm.get());
        auto skip=std::clamp<int64_t>(begin-total,0,n);
        buf+=skip*channels*2;
        size_t bytes=(std::min<int64_t>(n,limit-total)-skip)*channels*2;
        while (bytes) {
            ssize_t size=write(output,buf,bytes);
            if (size<0 && errno==EINTR) continue;
            if (size<=0) {
                env->ThrowNew(env->FindClass("java/io/IOException"),"写入音频缓存失败，请检查可用空间");
                return JNI_FALSE;
            }
            bytes-=size;
            buf+=size;
        }
        total+=n;
        env->CallVoidMethod(listener,callback,jlong(total*1000000/rate),durationUs);
        if (env->ExceptionCheck()) return JNI_FALSE;
        if(total>=limit) break;
    }
    return total>begin && !input.failed;
}
