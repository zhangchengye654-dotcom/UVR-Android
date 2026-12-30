"""Reproducible non-song engineering fixtures: dry speech or vowel sweeps over
known resonances, decaying partials and noise transients. No recordings included.
Usage: python tests/detail_signal.py mono-speech-44100.wav out
"""
from pathlib import Path
import sys
import wave

import numpy as np

SR = 44100
L = 343980
T = np.arange(L)/SR

def read(path):
    with wave.open(str(path), "rb") as f:
        assert f.getframerate()==SR and f.getsampwidth()==2
        return np.frombuffer(f.readframes(f.getnframes()), '<i2').astype('f').reshape(-1, f.getnchannels())/32768

def write(path,samples):
    with wave.open(str(path),'wb') as w:
        w.setparams((samples.shape[1],2,SR,0,'NONE',''))
        w.writeframes(np.rint(np.clip(samples,-1,.99995)*32768).astype('<i2').tobytes())

def norm(x):
    return x/(1.e-10+np.mean(x*x)**.5)

def sweep(rng):
    # Aperiodic formant sweeps, with slow vibrato and unvoiced transitions.
    out=np.zeros(L)
    t0=.41
    while t0<7.36:
        d=rng.uniform(.31,1.13)
        i=int(t0*SR)
        t=T[:min(L-i,int(d*SR))]
        hz=rng.uniform(121,331)*(1+.043*np.tanh((t-.07)*24)+.009*np.sin(33*t)+rng.uniform(-.13,.13)*t/d)
        phase=2*np.pi*np.cumsum(hz)/SR
        formants=rng.choice([[800,1200,2700],[320,2350,3080],[475,840,2440],[600,1740,2580],[405,1850,2800]])
        x=np.zeros_like(t)
        for k in range(1,40):
            part=.13+sum(w/(1+((hz*k-f)/b)**2) for w,f,b in zip((1.,1.4,.97),formants,(85,136,172)))
            x+=np.sin(k*phase)*part/(k**1.12)
        x=norm(x)*(1-np.exp(-50*t))*np.minimum(1,(d-t)*17)
        if rng.random()<.78:
            x+=.11*np.diff(rng.normal(size=len(t)+1))*np.exp(-((t-.032)/.016)**2)
        out[i:i+len(t)]+=x*rng.uniform(.65,1)
        t0+=d+rng.uniform(.025,.29)
    return out

def bed(rng,i):
    pad=np.zeros((L,2))
    hits=np.zeros((L,2))
    for k in range(9):
        hz=rng.uniform(85,905)
        shift=rng.random()*6.28
        t0=0 if k<4 else rng.uniform(.4,5.2)
        t=T[:L-int(t0*SR)]
        signal=np.zeros_like(t)
        for h in range(1, min(20,int(19900/hz))):
            p=2*np.pi*t*hz*h*(1+h*h*.000017)+shift*h
            signal+=np.sin(p)*np.exp(-t*h*(.019 if k<4 else .21))/h**rng.uniform(.69,1.6)
        signal*=(1-np.exp(-t*(6 if k%2 else 350)))*(.87+.13*np.sin(t*2.39+k))
        pan=rng.uniform(.12,1.45)
        pad[-len(t):]+=signal[:,None]*[np.sin(pan),np.cos(pan)]
    # A low resonance and an unpitched series of bass/noise impulses.
    pad+=.65*np.sin(2*np.pi*rng.uniform(48,82)*T[:,None])
    for onset in np.sort(rng.uniform(.02,7.77,42)):
        at=int(onset*SR)
        t=T[:min(SR,L-at)]
        noise=rng.normal(size=len(t)+1)
        c=rng.integers(3)
        if c==0: burst=np.diff(noise)*np.exp(-t*rng.uniform(8,35))*.19
        elif c==1: burst=(noise[1:]*.39+np.sin(1130*t)*.37)*np.exp(-t*21)
        else: burst=np.sin(331*t+17*(1-np.exp(-39*t)))*np.exp(-t*18)
        hits[at:at+len(t)]+=burst[:,None]*rng.uniform(.44,1,size=(1,2))
    return norm(pad)*(0 if i%5==1 else .84)+norm(hits)*(0 if i%5==2 else .61)

def fixtures(speech,seed=5147,count=10):
    for i in range(count):
        rng=np.random.default_rng(seed+i)
        b=bed(rng,i)
        v=np.roll(np.resize(speech,L),int(rng.integers(L))) if i%3!=2 else sweep(rng)
        v=np.column_stack((v,v))
        if i%4==1:
            for k in range(13):
                d=int(SR*rng.uniform(.017,.155))
                v[d:]+=v[:-d]*rng.uniform(-.08,.08,(1,2))
        v[:int(.55*SR)]=0
        v[-int(.4*SR):]=0
        if i in [3,8]: b[:int(2.6*SR)]=0
        if i==4: v*=0
        if i==9: b*=0
        if i==6: b[:]=b.mean(axis=1,keepdims=True)
        v=norm(v)*10**((0,3,6,-4,0,7,-3,8,0,0)[i%10]/20)
        envelope=np.minimum(1,np.minimum(T,T[::-1])*18)[:,None]
        b*=envelope;v*=envelope
        gain=.85/np.max(np.abs(b+v))
        yield (v*gain).astype('f'), (b*gain).astype('f')

def make(speech,out,seed):
    out=Path(out);out.mkdir(parents=True,exist_ok=True)
    v,b=map(np.concatenate,zip(*fixtures(read(speech)[:,0],seed)))
    write(out/'mix.wav',b+v);write(out/'bed.wav',b);write(out/'voice.wav',v)
    write(out/'detail.wav',(b+v)[:L*2])
    print("Wrote",out,len(b)/SR,"seconds")

if __name__=='__main__': make(sys.argv[1],sys.argv[2],int(sys.argv[3]) if len(sys.argv)>3 else 5147)
