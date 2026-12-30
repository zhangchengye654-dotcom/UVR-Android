// Correction in mid/side coordinates on the current inference window. The
// optional reference is another model's *accompaniment*, in the same timeline.
// No learned weights are modified, and no samples outside this window are read.
class InstrumentDetail {
    static constexpr int size=2048, stride=size/4, bins=size/2+1;
    static constexpr float eps=1.e-10f;
    using C=kiss_fft_cpx;
    using Plan=std::unique_ptr<kiss_fftr_state,decltype(&free)>;
    Plan forward{kiss_fftr_alloc(size,0,nullptr,nullptr),free};
    Plan inverse{kiss_fftr_alloc(size,1,nullptr,nullptr),free};
    struct Spectrum { C mid[bins],side[bins]; };
    Spectrum input,base,guide;
    float hann[size],time[size],weight[bins];
    vector<float> correction;
    static C sub(C a,C b){return {a.r-b.r,a.i-b.i};}
    static C plus(C a,C b,float f){return {a.r+f*b.r,a.i+f*b.i};}
    static float power(C a){return a.r*a.r+a.i*a.i;}
    static float energy(const Spectrum& s,int k){return power(s.mid[k])+power(s.side[k]);}

    void analyze(Spectrum& s,const float* audio,int at,int low,int high) {
        for(int side=0;side<2;++side){
            std::fill(time,time+low,0.f);
            std::fill(time+high,time+size,0.f);
            for(int i=low;i<high;++i){
                const float* p=audio+2*(at+i);
                time[i]=hann[i]*(side?p[0]-p[1]:p[0]+p[1]);
            }
            kiss_fftr(forward.get(),time,side?s.side:s.mid);
        }
    }
    void estimate(bool dual,bool primaryMusic) {
        float vocal=0.f,music=0.f;
        for(int k=0;k<bins;++k){
            if(!primaryMusic){
                base.mid[k]=sub(input.mid[k],base.mid[k]);
                base.side[k]=sub(input.side[k],base.side[k]);
            }
            if(dual){
                music+=energy(base,k);
                vocal+=power(sub(input.mid[k],base.mid[k]))+power(sub(input.side[k],base.side[k]));
            }
        }
        // Ignore the guide in instrumental passages and taper it out above
        // the vocal presence band. This protects cymbals and room tails.
        const float trust=dual?.46f*vocal/(vocal+.00018f*music+eps):0.f;
        float center=0.f,width=0.f;
        for(int k=0;k<bins;++k){
            if(dual){
                const float w=trust*weight[k];
                guide.mid[k]=sub(guide.mid[k],base.mid[k]);
                guide.side[k]=sub(guide.side[k],base.side[k]);
                base.mid[k]=plus(base.mid[k],guide.mid[k],w);
                base.side[k]=plus(base.side[k],guide.side[k],w);
            }
            center+=power(sub(input.mid[k],base.mid[k]));
            width+=power(sub(input.side[k],base.side[k]));
        }
        // A wide vocal (e.g. double-tracking or reverb) closes the side gate.
        const float spatial=.90f*.009f/(.009f+width/(width+center+eps));
        for(int k=0;k<bins;++k){
            C mid=base.mid[k],side=base.side[k];
            C vm=sub(input.mid[k],mid),vs=sub(input.side[k],side);
            float a=energy(base,k),v=power(vm)+power(vs);
            float certainty=a/(a+5.f*v+eps);
            float recover=(dual?.52f:.46f)*certainty*certainty;
            float ambient=spatial*a/(a+power(vs)+eps);
            // Limit gain where a vocal dominates or the estimates disagree.
            float diff=dual?energy(guide,k):0.f;
            float lift=(dual?.16f:.11f)*v/(v+3.f*a+eps)*a/(a+.015f*v+.7f*diff+eps);
            C dm=plus(plus({},vm,recover),mid,lift);
            C ds=plus(plus({},vs,recover+(1.f-recover)*ambient),side,lift);
            if(dual){
                dm=plus(dm,guide.mid[k],trust*weight[k]);
                ds=plus(ds,guide.side[k],trust*weight[k]);
            }
            // Synthesize only the change. Mid/side -> left/right needs 1/2.
            base.mid[k]=plus(dm,ds,1.f);
            base.side[k]=sub(dm,ds);
        }
    }
public:
    InstrumentDetail(){
        if(!forward||!inverse)throw std::bad_alloc();
        for(int i=0;i<size;++i)hann[i]=float(.5-.5*cos(2*pi*i/size));
        for(int k=0;k<bins;++k)weight[k]=std::clamp((6400.f-k*float(rate)/size)/2600.f,0.f,1.f);
    }
    void apply(const float* mix,vector<float>& primary,bool primaryMusic,const float* reference){
        int count=int(primary.size()/2);
        correction.assign(2*count,0.f);
        // Four Hann windows overlap at every sample, including partial first
        // and last windows. Their squared sum is 1.5; KISS inverse scales by N.
        const float scale=(primaryMusic?1.f:-1.f)/(3.f*size);
        for(int t=stride-size;t<count;t+=stride){
            const int lo=max(0,-t),hi=min(size,count-t);
            analyze(input,mix,t,lo,hi);
            analyze(base,primary.data(),t,lo,hi);
            if(reference)analyze(guide,reference,t,lo,hi);
            estimate(reference!=nullptr,primaryMusic);
            for(int c=0;c<2;++c){
                kiss_fftri(inverse.get(),c?base.side:base.mid,time);
                for(int i=lo;i<hi;++i)correction[2*(t+i)+c]+=time[i]*hann[i];
            }
        }
        for(size_t i=0;i<primary.size();++i){
            primary[i]+=correction[i]*scale;
            if(!std::isfinite(primary[i]))throw runtime_error("伴奏细节处理异常");
        }
    }
};
