#include <jni.h>
#include <android/asset_manager_jni.h>
#include <android/log.h>
#include <unistd.h>
#include <sys/stat.h>
#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <cstdint>
#include <cstring>
#include <memory>
#include <stdexcept>
#include <vector>
#include "net.h"
#include "cpu.h"
#include "kissfft/kiss_fftr.h"

namespace {
using std::vector;
using std::min;
using std::max;
using std::runtime_error;
constexpr int rate = 44100, fft = 6144, trim = fft / 2, hop = 1024;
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
    int64_t sourceFrames;
    vector<float> filter;
    vector<int16_t> pcm;

public:
    int64_t frames;
    Audio(int file, int hz, int ch) : fd(file), sr(hz), channels(ch) {
        struct stat st{};
        if ((ch != 1 && ch != 2) || sr < 4000 || sr > 384000 ||
            fstat(fd, &st) || st.st_size < 2*ch)
            throw runtime_error("无法读取解码后的音频");
        sourceFrames = st.st_size / (2*ch);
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
        off_t offset = first*channels*2;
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
    using Plan = std::unique_ptr<kiss_fftr_state, decltype(&free)>;
    Plan forward{kiss_fftr_alloc(fft,0,nullptr,nullptr),free};
    Plan inverse{kiss_fftr_alloc(fft,1,nullptr,nullptr),free};
    vector<float> window, time;
    vector<kiss_fft_cpx> freq;
public:
    Fourier() : window(fft), time(fft), freq(trim+1) {
        if (!forward || !inverse) throw std::bad_alloc();
        for (int i=0; i<fft; ++i) window[i] = float(.5-.5*cos(2*pi*i/fft));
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
        // The retained samples have all six Hann overlaps. Sum of squared
        // periodic Hann windows is 6 * 3/8; KISS's inverse is unnormalised.
        const float scale = compensate/(fft*2.25f);
        for (int c=0; c<2; ++c) {
            for (int t=0; t<x.h; ++t) {
                const float* re = x.channel(2*c).row(t);
                const float* im = x.channel(2*c+1).row(t);
                for (int j=0;j<x.w;++j) freq[j]={re[j],im[j]};
                kiss_fftri(inverse.get(),freq.data(),time.data());
                const int offset = t*hop-fft;
                for (int j=max(0,-offset); j<min(fft,valid-offset); ++j)
                    out[(j+offset)*2+c] += time[j]*window[j]*scale;
            }
        }
    }
};

struct Inference {
    ncnn::UnlockedPoolAllocator blobs;
    ncnn::PoolAllocator workspace;
    ncnn::Net net;
    Inference(AAssetManager* assets, bool hq, bool half, int threads) {
        auto& opt = net.opt;
        opt.num_threads = threads;
        opt.openmp_blocktime = 0;
        opt.use_fp16_packed = opt.use_fp16_storage = opt.use_fp16_arithmetic = half;
        opt.use_bf16_storage = false;
        opt.use_winograd63_convolution = false;
        opt.blob_allocator = &blobs;
        opt.workspace_allocator = &workspace;
        // Reuse downsampling scratch buffers for later stages instead of keeping
        // separate allocations for every feature-map size.
        blobs.set_size_compare_ratio(0.f);
        workspace.set_size_compare_ratio(0.f);
        if (net.load_param(assets,hq ? "hq.param":"quick.param") ||
            net.load_model(assets,hq ? "hq.bin":"quick.bin"))
            throw runtime_error("模型加载失败，请检查安装包或可用内存");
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

int16_t toShort(float x) {
    return int16_t(lrintf(std::clamp(x*32768.f, -32768.f, 32767.f)));
}

int64_t separate(JNIEnv* env, jobject job, AAssetManager* assets, int input, int sr,
                 int ch, int vocals, int music, bool hq, bool small) {
    jmethodID progress = env->GetMethodID(env->GetObjectClass(job),"onFrames","(JJ)Z");
    if (!progress || !assets) throw runtime_error("初始化失败");
    Audio audio(input,sr,ch);
    auto notify = [&](int64_t done) {
        jboolean result=env->CallBooleanMethod(job,progress,jlong(done),jlong(audio.frames));
        return !env->ExceptionCheck() && result;
    };
    if (!notify(0)) return 0;
    wavHeader(vocals,audio.frames);
    wavHeader(music,audio.frames);
    const int bins = hq ? 3072:2048;
    const int maxSteps = small ? (hq ? 64:96) : (hq ? 96:128);
    const int overlap = small ? (hq ? 12288:8192) : (hq ? 18432:10240);
    const int threads = std::clamp(ncnn::get_big_cpu_count(), 2, 4);
    bool half = false;
#ifdef __aarch64__
    half = !hq && ncnn::cpu_support_arm_asimdhp();
#endif
    auto model = std::make_unique<Inference>(assets,hq,half,threads);
    Fourier fftPlan;
    vector<float> mix, primary, tail;
    vector<int16_t> v, m;
    int previousSteps=0;
    int64_t pos=0;
    __android_log_print(ANDROID_LOG_INFO,"UVR","%s threads=%d half=%d maxSteps=%d",
                        hq?"hq":"quick",threads,half,maxSteps);
    while (pos<audio.frames) {
        const auto remaining=audio.frames-pos;
        int needed=int((remaining+2*trim+hop-1)/hop)+1;
        int steps=std::clamp(((needed+31)/32)*32,64,maxSteps);
        if (previousSteps && steps!=previousSteps) {
            model->blobs.clear();
            model->workspace.clear();
        }
        previousSteps=steps;
        int length=(steps-1)*hop;
        int valid=int(min<int64_t>(remaining,length-2*trim));
        int advance=valid==remaining ? valid:valid-overlap;
        audio.readBlock(pos-trim,length,mix);
        if (std::all_of(mix.begin(),mix.end(),[](float x){return x==0.f;})) {
            primary.assign(2*valid,0.f);
        } else {
            auto x=fftPlan.analyze(mix,steps,bins);
            for (;;) {
                fftPlan.synthesize(model->run(x),valid,hq?1.022f:1.03f,primary);
                if (std::all_of(primary.begin(),primary.end(),[](float y){return std::isfinite(y);})) break;
                if (!half) throw runtime_error("推理返回无效数据，请检查音源");
                half=false;
                model.reset();
                model=std::make_unique<Inference>(assets,hq,false,threads);
            }
        }
        if (!tail.empty()) {
            for (int i=0;i<overlap;++i) {
                float f=float(.5-.5*cos(pi*(i+.5)/overlap));
                for (int k=2*i;k<2*i+2;++k) primary[k]=tail[k]+f*(primary[k]-tail[k]);
            }
        }
        tail.assign(primary.begin()+2*advance,primary.end());
        v.resize(2*advance);
        m.resize(2*advance);
        for (int i=0;i<advance*2;++i) {
            float p=primary[i], residual=mix[2*trim+i]-p;
            v[i]=toShort(hq?residual:p);
            m[i]=toShort(hq?p:residual);
        }
        writeFull(vocals,v.data(),v.size()*2);
        writeFull(music,m.data(),m.size()*2);
        pos+=advance;
        if (!notify(pos)) return 0;
    }
    return audio.frames;
}
}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_app_uvr_mobile_SeparationService_runNative(JNIEnv* env, jobject job, jobject mgr,
        jint input, jint sr, jint ch, jint vocals, jint music, jboolean hq, jboolean small) {
    try {
        // Android manages core scheduling; do not pin the OpenMP team.
        static const int configured = setenv("KMP_AFFINITY","disabled",1);
        (void)configured;
        return separate(env,job,AAssetManager_fromJava(env,mgr),input,sr,ch,vocals,music,hq,small);
    } catch (const std::bad_alloc&) {
        env->ThrowNew(env->FindClass("java/io/IOException"),"可用内存不足，请关闭其他应用并使用快速模式");
    } catch (const std::exception& e) {
        if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/io/IOException"),e.what());
    } catch (...) {
        env->ThrowNew(env->FindClass("java/io/IOException"),"分离失败，请重试");
    }
    return -1;
}
