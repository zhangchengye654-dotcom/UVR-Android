#include <jni.h>
#include <android/asset_manager_jni.h>
#include <android/log.h>
#include <unistd.h>
#include <sys/stat.h>
#ifdef __aarch64__
#include <sys/auxv.h>
#include <asm/hwcap.h>
#endif
#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <cstdio>
#include "pipelinecache.h"
#include <stdexcept>
#include <vector>
#include "net.h"
#include "gpu.h"
#include <chrono>
#include <string>
#include "cpu.h"
#include "kissfft/kiss_fftr.h"

namespace {
using std::vector;
using std::min;
using std::max;
using std::runtime_error;
constexpr int rate = 44100, hop = 1024;
constexpr double pi = 3.14159265358979323846;

void writeFull(int fd, const void* data, size_t size) {
    auto p = static_cast<const char*>(data);
    while (size) {
        ssize_t n = write(fd, p, size);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) throw runtime_error("写入音轨失败，请检查可用空间");
        p += n;
        size -= n;
    }
}

void wavHeader(int fd, int64_t frames) {
    const uint32_t bytes = static_cast<uint32_t>(4 * frames);
    uint8_t h[44]{};
    memcpy(h, "RIFF", 4);
    memcpy(h+8, "WAVEfmt ", 8);
    memcpy(h+36, "data", 4);
    auto put = [&](int pos, uint32_t x) { memcpy(h + pos, &x, 4); };
    put(4, bytes + 36); put(16, 16); put(20, 1 | 2 << 16);
    put(24, rate); put(28, rate*4); put(32, 4 | 16 << 16); put(40, bytes);
    writeFull(fd, h, sizeof h);
}

// Random access into the decoder's PCM spool. Use absolute sample positions so
// there is no resampling drift between overlapping windows or on long files.
class Audio {
    static constexpr int phases = 1024, taps = 48, half = taps/2;
    int fd, sr, channels;
    int64_t sourceFrames, offsetBytes;
    vector<float> filter;
    vector<int16_t> pcm;

public:
    int64_t frames;
    Audio(int file, int hz, int ch, bool wav, int startSec, int durationSec) : fd(file), sr(hz), channels(ch) {
        struct stat st{};
        if ((ch != 1 && ch != 2) || sr < 4000 || sr > 384000 ||
            fstat(fd, &st) || st.st_size < 2*ch)
            throw runtime_error("无法读取解码后的音频");
        offsetBytes = (wav ? 44 : 0) + int64_t(startSec)*sr*ch*2;
        sourceFrames = (st.st_size-offsetBytes) / (2*ch);
        if (durationSec>0) sourceFrames=min(sourceFrames,int64_t(durationSec)*sr);
        frames = (sourceFrames*rate + sr/2) / sr;
        if (frames <= 0 || frames > (UINT32_MAX - 36LL) / 4)
            throw runtime_error("时长超出 WAV 格式限制，请先剪短音频");
        if (sr == rate) return;
        double cutoff = min(1., double(rate)/sr) * .96;
        filter.resize(phases*taps);
        for (int q = 0; q < phases; ++q) {
            double total = 0;
            for (int i=0; i<taps; ++i) {
                double t = i-half+1-double(q)/phases;
                double a = pi*t;
                double window = .42 + .5*cos(a/half) + .08*cos(2*a/half);
                double w = window*(a == 0 ? cutoff : sin(a*cutoff)/a);
                filter[q*taps+i] = float(w);
                total += w;
            }
            for (int i=0; i<taps; ++i) filter[q*taps+i] /= float(total);
        }
    }

    void readBlock(int64_t from, int count, vector<float>& samples) {
        samples.assign(count*2, 0.f);
        const int64_t start = max<int64_t>(0, from);
        const int64_t end = min<int64_t>(frames, from+count);
        if (end <= start) return;
        const int64_t left = start*sr/rate - half;
        const int64_t right = end*sr/rate + half+2;
        const int64_t first = max<int64_t>(0, left);
        const int64_t last = min(sourceFrames, right);
        pcm.assign(size_t(right-left)*channels, 0);
        size_t bytes = (last-first)*channels*2;
        off_t offset = offsetBytes+first*channels*2;
        auto p = reinterpret_cast<char*>(pcm.data() + (first-left)*channels);
        while (bytes) {
            ssize_t n = pread(fd, p, bytes, offset);
            if (n < 0 && errno == EINTR) continue;
            if (n <= 0) throw runtime_error("读取音频缓存失败");
            offset += n;
            p += n;
            bytes -= n;
        }
        for (auto i=start; i<end; ++i) {
            float* f = &samples[(i-from)*2];
            int64_t position = i*sr;
            auto in = &pcm[(position/rate-left)*channels];
            if (sr == rate) {
                f[0] = float(in[0])/32768.f;
                f[1] = float(in[channels-1])/32768.f;
            } else {
                auto coeff = &filter[(position % rate)*phases/rate*taps];
                in -= (half-1)*channels;
                float a = 0, b = 0;
                for (int j=0; j<taps; ++j) {
                    a += in[j*channels] * coeff[j];
                    b += in[j*channels+channels-1] * coeff[j];
                }
                f[0] = a/32768.f;
                f[1] = b/32768.f;
            }
        }
    }
};

class Fourier {
    const int fft,trim;
    using Plan = std::unique_ptr<kiss_fftr_state, decltype(&free)>;
    Plan forward{kiss_fftr_alloc(fft,0,nullptr,nullptr),free};
    Plan inverse{kiss_fftr_alloc(fft,1,nullptr,nullptr),free};
    vector<float> window, time, synthesis;
    vector<kiss_fft_cpx> freq;
public:
    explicit Fourier(int n) : fft(n), trim(n/2), window(fft), time(fft), freq(trim+1) {
        if (!forward || !inverse) throw std::bad_alloc();
        for (int i=0; i<fft; ++i) window[i] = float(.5-.5*cos(2*pi*i/fft));
        // Voc FT uses a non-integral number of 1024-sample hops per window.
        // Precompute per-phase Hann normalization for all supported FFT sizes.
        vector<double> norm(hop);
        for(int j=0;j<fft;++j) norm[j%hop]+=double(window[j])*window[j];
        synthesis.resize(fft);
        for(int j=0;j<fft;++j) synthesis[j]=float(window[j]/(fft*norm[j%hop]));
    }
    ncnn::Mat analyze(const vector<float>& mix, int steps, int bins) {
        ncnn::Mat x(bins, steps, 4);
        if (x.empty()) throw std::bad_alloc();
        const int length = (steps-1)*hop;
        for (int c=0; c<2; ++c) {
            for (int t=0; t<steps; ++t) {
                int start = t*hop-trim;
                for (int j=0; j<fft; ++j) {
                    int p = std::abs(start+j);
                    if (p>=length) p=2*length-2-p;
                    time[j]=window[j]*mix[p*2+c];
                }
                kiss_fftr(forward.get(),time.data(),freq.data());
                float* re = x.channel(c*2).row(t);
                float* im = x.channel(c*2+1).row(t);
                re[0]=re[1]=re[2]=im[0]=im[1]=im[2]=0.f;
                for (int j=3; j<bins; ++j) {
                    re[j]=freq[j].r;
                    im[j]=freq[j].i;
                }
            }
        }
        return x;
    }
    void synthesize(const ncnn::Mat& x, int valid, float compensate, vector<float>& out) {
        out.assign(2*valid,0.f);
        std::fill(freq.begin()+x.w, freq.end(), kiss_fft_cpx{});
        for (int c=0; c<2; ++c) {
            for (int t=0; t<x.h; ++t) {
                const float* re = x.channel(2*c).row(t);
                const float* im = x.channel(2*c+1).row(t);
                for (int j=0;j<x.w;++j) freq[j]={re[j],im[j]};
                kiss_fftri(inverse.get(),freq.data(),time.data());
                const int offset = t*hop-fft;
                for (int j=max(0,-offset); j<min(fft,valid-offset); ++j)
                    out[(j+offset)*2+c] += time[j]*synthesis[j]*compensate;
            }
        }
    }
};

using Clock=std::chrono::steady_clock;
long long elapsedMs(Clock::time_point start) {
    return std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now()-start).count();
}
int threadCount(int requested) {
    return requested==0 ? std::clamp(ncnn::get_big_cpu_count(),2,4) : std::clamp(requested,1,6);
}
bool useHalf(int id) {
#ifdef __aarch64__
    return (id==0||id==5) && ncnn::cpu_support_arm_asimdhp();
#else
    return false;
#endif
}
void configure() {
    static const int configured=setenv("KMP_AFFINITY","disabled",1);
    (void)configured;
}

// Retain weights, not sample or activation buffers. Only the separation worker
// extracts. The Vulkan loader publishes a complete net before transferring ownership.
struct Identity {
    int id,threads;
    ino_t inode=0;
    explicit Identity(int model,int n,const std::string& path):id(model),threads(n) {
        if(id!=0) {
            struct stat st{};
            if(path.empty() || stat(path.c_str(),&st)) throw runtime_error("模型文件已移除");
            inode=st.st_ino;
        }
    }
    bool operator==(const Identity& b) const {
        return id==b.id && threads==b.threads && inode==b.inode;
    }
};

// The cache lives in this app's private code cache. ncnn verifies driver UUID,
// shaders and format. Never accept an imported model as a pipeline cache.
struct Pipelines {
    std::unique_ptr<ncnn::PipelineCache> cache;
    std::string path;
    bool restored=false;
    static constexpr size_t limit=16*1024*1024;
    void open(ncnn::Option& opt,const std::string& directory,int id) {
        auto* dev=ncnn::get_gpu_device();
        if(!dev||!dev->is_valid())throw runtime_error("Vulkan 设备不可用");
        if(directory.empty()||dev->info.bug_corrupted_online_pipeline_cache())return;
        path=directory+"/mdx-231-"+std::to_string(id)+".vk";
        cache=std::make_unique<ncnn::PipelineCache>(dev);
        struct stat st{};
        if(!stat(path.c_str(),&st)) {
            if(st.st_size>0 && size_t(st.st_size)<=limit && cache->load_cache(path.c_str())==0)
                restored=true;
            else unlink(path.c_str());
        }
        opt.pipeline_cache=cache.get();
    }
    void save() noexcept {
        if(!cache||restored)return;
        try {
            vector<unsigned char> data;
            if(cache->save_cache(data)!=0||data.empty()||data.size()>limit)return;
            auto tmp=path+".tmp";
            if(FILE* fp=fopen(tmp.c_str(),"wb")) {
                bool ok=fwrite(data.data(),1,data.size(),fp)==data.size();
                if(fclose(fp)!=0||!ok||rename(tmp.c_str(),path.c_str())!=0)unlink(tmp.c_str());
            }
        }catch(...){ /* Saving compiled shaders is optional. */ }
    }
};

struct Inference {
    Identity key;
    bool gpu,half;
    int verifiedMode=0,verifiedSteps=0;
    bool verifiedDenoise=false;
    Pipelines pipelines;
    ncnn::UnlockedPoolAllocator blobs;
    ncnn::PoolAllocator workspace;
    ncnn::Net net;
    Inference(AAssetManager* assets,const Identity& identity,bool fp16,bool vulkan,
              const std::string& file,const std::string& cacheDir=""):key(identity),gpu(vulkan),half(fp16) {
        int id=key.id,threads=key.threads;
        if (gpu) {
            static const bool available=ncnn::create_gpu_instance()==0 && ncnn::get_gpu_count()>0
                    && ncnn::get_default_gpu_index()>=0 && ncnn::get_gpu_info().type()<2
                    && !strstr(ncnn::get_gpu_info().device_name(),"SwiftShader")
                    && !strstr(ncnn::get_gpu_info().device_name(),"llvmpipe");
            if(!available) throw runtime_error("此设备不支持 Vulkan");
        }
        auto& opt = net.opt;
        opt.num_threads = threads;
        opt.openmp_blocktime = 0;
        opt.use_fp16_packed = opt.use_fp16_storage = opt.use_fp16_arithmetic = half;
        opt.use_bf16_storage = false;
        opt.use_vulkan_compute = gpu;
        if(gpu) {
            pipelines.open(opt,cacheDir,id);
            opt.use_fp16_packed=opt.use_fp16_storage=true;
            opt.use_fp16_arithmetic=false;
        }
        opt.use_winograd63_convolution = false;
        opt.blob_allocator = &blobs;
        opt.workspace_allocator = &workspace;
        // Reuse downsampling scratch buffers for later stages instead of keeping
        // separate allocations for every feature-map size.
        blobs.set_size_compare_ratio(0.f);
        workspace.set_size_compare_ratio(0.f);
        const std::string name=id==1?"hq":id==5?"kara":id==6?"hq5":id==7?"vocft":id==8?"reverb":"quick";
        if(net.load_param(assets,(name+".param").c_str()) ||
            (id==0 ? net.load_model(assets,"quick.bin") : net.load_model(file.c_str())))
            throw runtime_error("模型加载失败，请检查安装包或可用内存");
        if(gpu&&!net.opt.use_vulkan_compute)throw runtime_error("GPU 初始化失败");
        if(gpu)pipelines.save();
    }
    ncnn::Mat run(const ncnn::Mat& input) {
        ncnn::Mat y;
        auto ex = net.create_extractor();
        if (ex.input("input",input) || ex.extract("output",y) || y.empty() ||
            y.w!=input.w || y.h!=input.h || y.c!=4 || y.elemsize!=4 || y.elempack!=1)
            throw runtime_error("模型运行失败，请关闭其他应用后重试快速模式");
        return y;
    }
};

using Engine=std::unique_ptr<Inference>;

class ModelSlots {
    std::mutex lock;
    Engine cpu,accelerator;
    unsigned generation=0;
public:
    bool hasVulkan(const Identity& key) {
        std::lock_guard<std::mutex> g(lock);
        return accelerator&&accelerator->key==key;
    }
    Engine take(const Identity& key,bool gpu) {
        std::lock_guard<std::mutex> g(lock);
        auto& slot=gpu?accelerator:cpu;
        return slot && slot->key==key ? std::move(slot) : nullptr;
    }
    void put(Engine net) {
        if(!net)return;
        net->blobs.clear();
        net->workspace.clear();
        Engine old;
        {
            std::lock_guard<std::mutex> g(lock);
            auto& slot=net->gpu?accelerator:cpu;
            old=std::move(slot);
            slot=std::move(net);
        }
    }
    void clear() {
        Engine a,b;
        {
            std::lock_guard<std::mutex> g(lock);
            ++generation;
            a=std::move(cpu);b=std::move(accelerator);
        }
    }
    // A model that is still compiling must not reappear after memory pressure.
    bool prepare(AAssetManager* assets,const Identity& key,const std::string& file,bool gpu,const std::string& cacheDir) {
        Engine old;
        unsigned ticket;
        {
            std::lock_guard<std::mutex> g(lock);
            ticket=generation;
            auto& slot=gpu?accelerator:cpu;
            if(slot&&slot->key==key)return true;
            old=std::move(slot);
        }
        old.reset();
        auto start=Clock::now();
        Engine ready=std::make_unique<Inference>(assets,key,!gpu&&useHalf(key.id),gpu,file,cacheDir);
        __android_log_print(ANDROID_LOG_INFO,"UVR","MDX prepare id=%d gpu=%d shaderCache=%d load=%lldms",
                key.id,gpu,ready->pipelines.restored,elapsedMs(start));
        std::lock_guard<std::mutex> g(lock);
        if(generation!=ticket)return false;
        auto& slot=gpu?accelerator:cpu;
        if(!slot)slot=std::move(ready);
        return true;
    }
};
// Released by the Android worker. Avoid static destructors accessing an
// already destroyed Vulkan driver during process teardown.
ModelSlots& slots(){static auto* s=new ModelSlots;return *s;}

int16_t toShort(float x) {
    return int16_t(lrintf(std::clamp(x*32768.f, -32768.f, 32767.f)));
}

#include "mobile.h"
#include "detail.h"

int64_t separate(JNIEnv* env,jobject job,AAssetManager* assets,int input,int sr,int ch,
                 int vocals,int music,int id,const std::string& file,bool small,jobject mobile,bool ultra,
                 int gpuMode,int blend,int segment,int threads,bool denoise,int start,int duration,int64_t resume,bool detail,int guideFd) {
    jmethodID progress=env->GetMethodID(env->GetObjectClass(job),"onFrames","(JJ)Z");
    jmethodID backend=env->GetMethodID(env->GetObjectClass(job),"onGpu","(Z)V");
    jmethodID mdxEvent=env->GetMethodID(env->GetObjectClass(job),"onMdxEvent","(IJ)Z");
    auto stage=[&](int event,long long millis) {
        return env->CallBooleanMethod(job,mdxEvent,jint(event),jlong(millis)) && !env->ExceptionCheck();
    };
    if(!progress || !backend || !mdxEvent || !assets) throw runtime_error("初始化失败");
    const bool hq=id==1||id>=6, residualVocal=id==1||id==6||id==8;
    const int fft=id==6?5120:id==7?7680:6144, trim=fft/2;
    const float compensation=id==1?1.022f:id==5||id==8?1.035f:id==6?1.01f:id==7?1.021f:1.03f;
    Audio audio(input,sr,ch,id==5||id==8,start,duration);
    auto notify=[&](int64_t done) {
        return env->CallBooleanMethod(job,progress,jlong(done),jlong(audio.frames)) && !env->ExceptionCheck();
    };
    if(!notify(0)) return 0;
    if(vocals>=0) wavHeader(vocals,audio.frames);
    if(music>=0) wavHeader(music,audio.frames);
    const int bins=id==6?2560:hq?3072:2048;
    const int maxSteps=small ? (hq?64:96) : segment>0 ? std::clamp(segment,64,256) : (hq?96:128);
    const int pad=mobile?0:trim;
    threads=threadCount(threads);
    bool half=useHalf(id);
    std::unique_ptr<MobileWindow> window;
    Engine model;
    if(mobile) window=std::make_unique<MobileWindow>(env,mobile,ultra);
    const Identity key(mobile?0:id,threads,file);
    auto loadCpu=[&](bool fp16) { return std::make_unique<Inference>(assets,key,fp16,false,file); };
    bool gpu=false,tested=gpuMode==0||small;
    int overlap;
    if(window) overlap=window->size()*(blend>0?blend:ultra?25:12)/100;
    else if(blend>0) overlap=((maxSteps-1)*hop-2*trim)*blend/100;
    else overlap=small ? (hq?12288:8192) : (hq?18432:10240);
    Fourier plan(fft);
    std::unique_ptr<InstrumentDetail> restore;
    std::unique_ptr<Audio> guide;
    if(detail && music>=0 && id!=5 && id!=8){
        restore=std::make_unique<InstrumentDetail>();
        if(guideFd>=0){
            guide=std::make_unique<Audio>(guideFd,rate,2,true,0,0);
            if(guide->frames!=audio.frames)throw runtime_error("参考伴奏长度不匹配");
        }
    }
    vector<float> mix,primary,tail,reference;
    vector<int16_t> v,m;
    int previousSteps=0;
    if(resume<0 || resume>=audio.frames) resume=0;
    // Replay the last checkpoint window and blend its leading overlap with
    // the durable PCM prefix. Resume offsets are in 44.1 kHz stereo frames.
    int64_t pos=resume;
    vector<int16_t> oldV,oldM;
    auto rewindTrack=[&](int fd,vector<int16_t>& prior){
        if(fd<0||resume==0)return;
        off_t at=44+4*resume;
        prior.resize(2*min<int64_t>(overlap,audio.frames-resume));
        if(pread(fd,prior.data(),prior.size()*2,at)!=ssize_t(prior.size()*2))prior.clear();
        if(lseek(fd,at,SEEK_SET)<0)throw runtime_error("无法读取分离断点");
    };
    rewindTrack(vocals,oldV);rewindTrack(music,oldM);
    while(pos<audio.frames) {
        const auto remaining=audio.frames-pos;
        int needed=int((remaining+2*trim+hop-1)/hop)+1;
        int steps=std::clamp(((needed+31)/32)*32,64,maxSteps);
        if(model && steps!=previousSteps) {
            model->blobs.clear(); model->workspace.clear();
        }
        previousSteps=steps;
        int length=window?window->size():(steps-1)*hop;
        int valid=int(min<int64_t>(remaining,length-2*pad));
        int advance=valid==remaining ? valid:valid-overlap;
        if(advance<=0 || valid<int(tail.size()/2)) throw runtime_error("分段参数异常");
        audio.readBlock(pos-pad,length,mix);
        if(window) {
            window->predict(mix,primary);
            primary.resize(2*valid);
        } else if(std::all_of(mix.begin(),mix.end(),[](float x){return x==0.f;})) {
            primary.assign(2*valid,0.f);
        } else {
            auto x=plan.analyze(mix,steps,bins);
            auto evaluate=[&](vector<float>& dest){
                auto predicted=model->run(x);
                if(denoise) {
                    auto neg=x.clone();
                    if(neg.empty()) throw std::bad_alloc();
                    for(int i=0;i<bins*steps*4;++i) ((float*)neg)[i]*=-1;
                    auto inverted=model->run(neg);
                    for(int i=0;i<bins*steps*4;++i)
                        ((float*)predicted)[i]=.5f*(((float*)predicted)[i]-((float*)inverted)[i]);
                }
                plan.synthesize(predicted,valid,compensation,dest);
                if(!std::all_of(dest.begin(),dest.end(),[](float y){return std::isfinite(y);}))
                    throw runtime_error("推理返回无效数据，请切换模型");
            };
            // A cold Vulkan driver can take seconds to compile. Do real CPU
            // work meanwhile. Only promote a candidate after comparing its
            // output and time with the CPU on exactly the same window.
            auto begin=Clock::now();
            bool first=!model;
            bool reused=false;
            Engine candidate;
            if(!tested) {
                candidate=slots().take(key,true);
                if(candidate&&candidate->verifiedMode==gpuMode&&candidate->verifiedSteps==steps
                        &&candidate->verifiedDenoise==denoise){
                    model=std::move(candidate);
                    gpu=true;tested=true;reused=true;
                    env->CallVoidMethod(job,backend,jboolean(true));
                }
            }
            if(!model) {
                model=slots().take(key,false);
                reused=bool(model);
                if(!model)model=loadCpu(half);
                half=model->half;
            }
            if(first&&!stage(reused?1:0,elapsedMs(begin)))return 0;
            auto cpuStart=Clock::now();
            try { evaluate(primary); }
            catch(const std::exception&) {
                if(!gpu&&!half)throw;
                half=false;gpu=false;tested=true;candidate.reset();
                model.reset();model=loadCpu(false);
                env->CallVoidMethod(job,backend,jboolean(false));
                evaluate(primary);
            }
            auto cpuTime=Clock::now()-cpuStart;
            if(first){
                auto compute=std::chrono::duration_cast<std::chrono::milliseconds>(cpuTime).count();
                __android_log_print(ANDROID_LOG_INFO,"UVR","MDX id=%d gpu=%d reused=%d acquire=%lldms first=%lldms",
                        id,gpu,reused,elapsedMs(begin)-(long long)compute,(long long)compute);
                if(!stage(2,compute))return 0;
            }
            if(candidate&&!tested) {
                if(!stage(3,0))return 0;
                auto probe=Clock::now();
                auto cpu=std::move(model);
                cpu->blobs.clear();cpu->workspace.clear();
                model=std::move(candidate);tested=true;
                try {
                    vector<float> test;
                    auto t=Clock::now();evaluate(test);
                    auto gpuTime=Clock::now()-t;
                    double power=1e-7,err=0;
                    for(size_t i=0;i<test.size();++i) {
                        double diff=test[i]-primary[i];
                        err+=diff*diff; power+=primary[i]*primary[i];
                    }
                    gpu=err/power<.005 && (gpuMode==2 || gpuTime<cpuTime);
                    __android_log_print(ANDROID_LOG_INFO,"UVR","Vulkan relative MSE %.7f, selected %d",err/power,gpu);
                } catch(const std::exception&) { gpu=false; }
                if(gpu) {
                    model->verifiedMode=gpuMode;model->verifiedSteps=steps;model->verifiedDenoise=denoise;
                }else model=std::move(cpu);
                env->CallVoidMethod(job,backend,jboolean(gpu));
                if(!stage(4,elapsedMs(probe)))return 0;
            }
        }
        if(restore){
            if(guide)guide->readBlock(pos,valid,reference);
            restore->apply(mix.data()+2*pad,primary,residualVocal,guide?reference.data():nullptr);
        }
        for(int i=0;i<int(tail.size()/2);++i) {
            float f=float(.5-.5*cos(pi*(i+.5)/overlap));
            for(int k=2*i;k<2*i+2;++k) primary[k]=tail[k]+f*(primary[k]-tail[k]);
        }
        tail.assign(primary.begin()+2*advance,primary.end());
        v.resize(2*advance); m.resize(2*advance);
        for(int i=0;i<advance*2;++i) {
            float p=primary[i],residual=mix[2*pad+i]-p;
            v[i]=toShort(residualVocal?residual:p);
            m[i]=toShort(residualVocal?p:residual);
        }
        if(resume>0 && pos==resume){
            auto blendPrevious=[&](vector<int16_t>& track,const vector<int16_t>& prior){
                const auto n=min(track.size(),prior.size());
                for(size_t i=0;i<n;++i){
                    const float gain=.5f-.5f*cos(pi*float(i/2+1)/float(n/2));
                    track[i]=int16_t(lroundf(prior[i]+gain*(track[i]-prior[i])));
                }
            };
            blendPrevious(v,oldV);blendPrevious(m,oldM);
        }
        if(vocals>=0) writeFull(vocals,v.data(),v.size()*2);
        if(music>=0) writeFull(music,m.data(),m.size()*2);
        pos+=advance;
        if(!notify(pos)) return 0;
    }
    if(!small&&model)slots().put(std::move(model));
    return audio.frames;
}
}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_app_uvr_mobile_SeparationService_prepareMdx(JNIEnv* env,jclass,jobject mgr,jint id,
        jstring path,jint threads,jboolean gpu,jstring dir) {
    try {
        configure();
        auto decode=[&](jstring s){
            if(!s)return std::string();
            const char* p=env->GetStringUTFChars(s,nullptr);
            if(!p)throw std::bad_alloc();
            std::string text(p);env->ReleaseStringUTFChars(s,p);
            return text;
        };
        auto* assets=AAssetManager_fromJava(env,mgr);
        if(!assets || (id!=0&&id!=1&&(id<5||id>8)))return JNI_FALSE;
        auto file=decode(path);
        return slots().prepare(assets,Identity(id,threadCount(threads),file),file,gpu,decode(dir));
    }catch(...){return JNI_FALSE;}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_app_uvr_mobile_SeparationService_hasVulkan(JNIEnv* env,jclass,jint id,jint threads,jstring path) {
    try {
        configure();
        std::string name;
        if(path) {
            const char* p=env->GetStringUTFChars(path,nullptr);
            if(!p)return JNI_FALSE;
            name=p;env->ReleaseStringUTFChars(path,p);
        }
        return slots().hasVulkan(Identity(id,threadCount(threads),name));
    }catch(...){return JNI_FALSE;}
}
extern "C" JNIEXPORT void JNICALL
Java_app_uvr_mobile_SeparationService_releaseMdx(JNIEnv*,jclass) {
    slots().clear();
}

extern "C" JNIEXPORT jlong JNICALL
Java_app_uvr_mobile_SeparationService_runNative(JNIEnv* env,jobject job,jobject mgr,
        jint input,jint sr,jint ch,jint vocals,jint music,jint id,jstring path,jboolean small,
        jobject mobile,jboolean ultra,jint gpu,jint overlap,jint segment,jint threads,
        jboolean denoise,jint start,jint duration,jlong resume,jboolean detail,jint guideFd) {
    try {
        configure();
        std::string file;
        if(path){
            const char* p=env->GetStringUTFChars(path,nullptr);
            if(!p)return -1;
            file=p;env->ReleaseStringUTFChars(path,p);
        }
        return separate(env,job,AAssetManager_fromJava(env,mgr),input,sr,ch,vocals,music,id,file,small,
            mobile,ultra,gpu,overlap,segment,threads,denoise,start,duration,resume,detail,guideFd);
    } catch (const std::bad_alloc&) {
        env->ThrowNew(env->FindClass("java/io/IOException"),"可用内存不足，请关闭其他应用并使用快速模式");
    } catch (const std::exception& e) {
        if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/io/IOException"),e.what());
    } catch (...) {
        env->ThrowNew(env->FindClass("java/io/IOException"),"分离失败，请重试");
    }
    return -1;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_app_uvr_mobile_MobileModel_compatible(JNIEnv*, jclass) {
#ifdef __aarch64__
    return (getauxval(AT_HWCAP)&HWCAP_ATOMICS)!=0;
#else
    return JNI_TRUE;
#endif
}
