"""Check the two 30s fixture exports. Usage: verify.py input.wav vocal.wav music.wav"""
import sys
import wave
import numpy as np


def load(file):
    with wave.open(file, 'rb') as w:
        assert (w.getframerate(), w.getnchannels(), w.getsampwidth()) == (44100, 2, 2)
        data = np.frombuffer(w.readframes(w.getnframes()), dtype='<i2')
        assert len(data) == w.getnframes()*2
        return data.astype(np.float64).reshape((-1, 2))


mix, vocals, backing = (load(p) for p in sys.argv[1:4])
assert mix.shape == vocals.shape == backing.shape
residual = mix-vocals-backing
peak = np.max(abs(residual))
print('samples per channel:', len(mix), 'max reconstruction error (PCM16 units):', peak)
assert peak <= 1


def projection(x, ref):
    return np.sum(x*ref) / np.sum(ref*ref)


def mid(z):
    return (z[:, 0] + z[:, 1]) / 2


def side(z):
    return (z[:, 0] - z[:, 1]) / 2


# This specific fixture contains identical speech in both channels, with the
# non-speech sine/noise probes in opposite phase. This is NOT a music SDR test.
for name, z in [('vocal', vocals), ('backing', backing)]:
    print(name, 'mid and side projection coefficients:',
          round(float(projection(mid(z), mid(mix))), 5),
          round(float(projection(side(z), side(mix))), 5))
assert projection(mid(vocals), mid(mix)) > .85
assert projection(side(backing), side(mix)) > .85
