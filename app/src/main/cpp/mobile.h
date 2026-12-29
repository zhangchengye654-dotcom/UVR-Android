// Input contract of nvs-m-v1 and nvs-p-v5. Each window contains stereo samples,
// normalized to 0.1 RMS. The network uses [1,4,bins,time] in LR real, LR imaginary order.
// Use our existing KISS FFT engine, with a per-sample overlap envelope for hop 441.
class MobileWindow {
    using Plan = std::unique_ptr<kiss_fftr_state,decltype(&free)>;
    int bins, n, stride, steps, count;
    Plan forward, inverse;
    vector<float> hann, time, scale, local;
    float *in=nullptr, *out=nullptr;
    vector<kiss_fft_cpx> freq;
    JNIEnv* env;
    jobject engine, input, output;
    jmethodID run;
public:
    MobileWindow(JNIEnv* e,jobject network,bool ultra) :
        bins(ultra?1024:2048), n(2*bins), stride(ultra?441:1024),
        steps(ultra?768:256), count((steps-1)*stride),
        forward(kiss_fftr_alloc(n,0,nullptr,nullptr),free),
        inverse(kiss_fftr_alloc(n,1,nullptr,nullptr),free),
        hann(n), time(n), scale(count,0.f), freq(bins+1),
        env(e), engine(network) {
        if (!forward || !inverse) throw std::bad_alloc();
        for (int i=0;i<n;++i) hann[i]=float(0.5-0.5*cos(2*pi*i/n));
        for (int t=0;t<steps;++t) {
            int at=t*stride-bins;
            for(int k=max(0,-at);k<min(n,count-at);++k) scale[at+k]+=hann[k]*hann[k];
        }
        for(float& w:scale) w=1.f/(n*w);
        run=e->GetMethodID(e->GetObjectClass(network),"predict","(Ljava/nio/ByteBuffer;Ljava/nio/ByteBuffer;)V");
        if(!run) throw runtime_error("无法初始化移动模型");
        // Hexagon accepts a shared direct buffer. Write the spectrum straight
        // into its first half and read the result from the second half.
        const size_t size=4*bins*steps;
        auto shared=e->GetMethodID(e->GetObjectClass(network),"shared","()Ljava/nio/ByteBuffer;");
        if(!shared)throw runtime_error("无法初始化共享缓冲区");
        jobject buf=e->CallObjectMethod(network,shared);
        if(e->ExceptionCheck())throw runtime_error("无法分配共享缓冲区");
        if(buf){
            if(e->GetDirectBufferCapacity(buf)!=jlong(2*size*sizeof(float)))throw runtime_error("共享缓冲区大小不匹配");
            in=static_cast<float*>(e->GetDirectBufferAddress(buf));
        }else{
            local.resize(2*size);
            in=local.data();
        }
        if(!in)throw std::bad_alloc();
        out=in+size;
        input=e->NewDirectByteBuffer(in,size*sizeof(float));
        output=e->NewDirectByteBuffer(out,size*sizeof(float));
        if(!input || !output) throw std::bad_alloc();
    }
    int size() const { return count; }
    void predict(const vector<float>& signal,vector<float>& voice){
        double sum=0;
        for(float s:signal) sum+=s*s;
        voice.assign(2*count,0);
        if(sum==0) return;
        float gain=.1f/max(.001f,float(sqrt(sum/signal.size())));
        const int plane=bins*steps;
        for(int c=0;c<2;++c) {
            for(int t=0;t<steps;++t) {
                int at=t*stride-bins;
                for(int i=0;i<n;++i) {
                    int p=std::abs(at+i);
                    if(p>=count) p=2*(count-1)-p;
                    time[i]=signal[2*p+c]*hann[i]*gain;
                }
                kiss_fftr(forward.get(),time.data(),freq.data());
                for(int b=0;b<bins;++b) {
                    int k=c*plane+b*steps+t;
                    in[k]=freq[b].r; in[k+2*plane]=freq[b].i;
                }
            }
        }
        env->CallVoidMethod(engine,run,input,output);
        if(env->ExceptionCheck()) throw runtime_error("移动模型运行失败");
        freq[bins]={};
        for(int c=0;c<2;++c) {
            for(int t=0;t<steps;++t) {
                for(int b=0;b<bins;++b) {
                    int k=c*plane+b*steps+t;
                    freq[b]={out[k],out[k+2*plane]};
                }
                kiss_fftri(inverse.get(),freq.data(),time.data());
                int at=t*stride-bins;
                for(int k=max(0,-at);k<min(n,count-at);++k)
                    voice[(at+k)*2+c]+=time[k]*hann[k];
            }
        }
        for(int i=0;i<2*count;++i) {
            voice[i]*=scale[i/2]/gain;
            if(!std::isfinite(voice[i])) throw runtime_error("移动模型返回异常，请切换模型");
        }
    }
};
