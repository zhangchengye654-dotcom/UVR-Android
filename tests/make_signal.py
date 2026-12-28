"""Make a 30 s stereo engineering fixture with known isolated speech and nonmusical test signals."""
import numpy as np
import wave
import sys
from pathlib import Path

rate=44100
base=Path(sys.argv[1]).resolve().parent
with wave.open(sys.argv[1],'rb') as w:
    assert w.getnchannels()==1 and w.getframerate()==rate and w.getsampwidth()==2
    mono=np.frombuffer(w.readframes(w.getnframes()),'<i2').astype(np.float64)/32768

n=30*rate
voice=np.resize(mono,n)*.58/max(abs(mono))
t=np.arange(n)/rate
# Continuous sine tests at deliberately unrelated frequencies in the two channels.
side=.061*np.sin(2*np.pi*983*t)+.03*np.sin(2*np.pi*211*t)
noise=np.random.default_rng(1).normal(0,.008,n)
st=np.stack([voice+side+noise,voice-side-noise],axis=1)
st[:rate//3]=0
st[-rate//2:]=0
with wave.open(str(base/'UVR-Test.wav'),'wb') as w:
    w.setparams((2,2,rate,0,'NONE',''))
    w.writeframes(np.round(st*32768).astype('<i2').tobytes())
