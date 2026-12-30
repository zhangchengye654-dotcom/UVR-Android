"""Compare an instrumental WAV against the known test components, per case.
These diagnostics are NOT official dataset scores or a perceptual rating.
Usage: python tests/detail_metrics.py reference_folder output1.wav output2.wav
"""
from detail_signal import L, SR, read
from pathlib import Path
import sys
import numpy as np

def power(x):
    return np.mean(x*x,dtype='d')

def rel_db(ref, residual):
    return 10*np.log10((power(residual)+1.e-12)/(power(ref)+1.e-12))

def bands(x):
    # 8192/2048 STFT. Energy summed in 192 log bands over both channels.
    n=8192
    f=np.lib.stride_tricks.sliding_window_view(x.T,n,axis=-1)[:,::2048]
    w=np.hanning(n+1)[:-1].astype('f')
    peak=(abs(np.fft.rfft(f*w,axis=-1))**2).sum(axis=0)
    starts=np.unique(np.rint(np.geomspace(55,17000,193)*n/SR).astype(int))
    energy=np.add.reduceat(peak,starts,axis=1)[:,:-1]
    return energy, (starts[:-1]+starts[1:])*SR/(2*n)

def frame_projection(voice, err):
    # Energy in the error aligned to the reference speech, over 100 ms windows.
    v=voice.reshape(-1,4410*2).astype('d')
    e=err.reshape(v.shape)
    p=(v*v).sum(axis=1)
    return 10*np.log10(1e-12+np.sum(np.sum(v*e,axis=1)**2/(p+1e-12))/(p.sum()+1e-12))

def measure(b,v,y):
    e=y-b
    bd,f=bands(b)
    vd,_=bands(v)
    yd,_=bands(y)
    loss=10*np.log10((bd+1.e-11)/(yd+1.e-11))
    vactive=vd.sum(axis=1,keepdims=True)>vd.sum(axis=1).max()*1.e-4
    valid=(bd>bd.max()*1.e-4)&vactive
    def avg(z,m):return float(z[m].mean()) if m.any() else np.nan
    drop=np.maximum(0,loss)
    return [-rel_db(b,e),avg(drop,valid),avg(-np.minimum(0,loss),valid),
            avg(drop,valid&(f>6000)),avg((loss>3)*100.,valid),frame_projection(v,e)]

def metrics(folder):
    d=Path(folder)
    b,v=[read(d/x) for x in ('bed.wav','voice.wav')]
    assert len(b)==len(v)==10*L
    def score(y,verbose=False):
        assert len(y)==len(v) and y.shape==b.shape and np.isfinite(y).all()
        sections=[np.s_[i*L:(i+1)*L] for i in range(10)]
        rows=np.array([measure(b[s],v[s],y[s]) for i,s in enumerate(sections) if i not in (4,9)])
        if verbose:print(rows.round(2))
        only_b,only_v=sections[4],sections[9]
        return [*np.nanmean(rows,axis=0),rel_db(b[only_b],y[only_b]-b[only_b]),rel_db(v[only_v],y[only_v])]
    return score

def report(label,row):
    print('%-19s'%label,' '.join('%7.2f'%x for x in row),flush=True)

HEADER=' name                 SDR+  miss-  extra-    HF-  >3dB%-   vox-  inst-  solo-'
if __name__=='__main__':
    print(HEADER)
    score=metrics(sys.argv[1])
    for file in sys.argv[2:]:
        report(Path(file).stem,score(read(file)))
