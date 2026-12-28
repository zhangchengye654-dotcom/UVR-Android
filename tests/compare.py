"""Numerical check against the original ONNX graphs at their native window length."""
from pathlib import Path
import sys
import time
import numpy as np
import ncnn
import onnxruntime as ort

sys.path.append(str(Path(__file__).resolve().parents[1] / 'tools'))
from export import ASSETS, get_model, os

directory = Path(os.environ.get('MDX', 'build/onnx'))
for tag, bins in [('quick', 2048), ('hq', 3072), ('kara', 2048), ('hq5', 2560), ('vocft', 3072), ('reverb', 3072)]:
    weights = get_model(tag, directory)
    opts = ort.SessionOptions()
    opts.intra_op_num_threads = 4
    runtime = ort.InferenceSession(str(weights), opts)
    steps = 512 if tag == "reverb" else 256
    x = np.random.default_rng(9).normal(0, 1, (1, 4, bins, steps)).astype(np.float32)
    x[:, :, :3, :] = 0
    ref = runtime.run(None, {'input': x})[0][0].transpose(0, 2, 1)
    model = ncnn.Net()
    model.opt.num_threads = 4
    assert model.load_param(str(ASSETS / (tag+'.param'))) == 0
    binary = ASSETS if tag in ('quick','hq') else ASSETS.parents[3] / 'build/offline'
    assert model.load_model(str(binary / (tag+'.bin'))) == 0
    for frames in (steps, 128, 64):
        data = x[0, :, :, :frames].transpose(0, 2, 1).copy()
        with model.create_extractor() as ex:
            start = time.perf_counter()
            assert ex.input('input', ncnn.Mat(data)) == 0
            code, mat = ex.extract('output')
            y = mat.numpy().copy()
            print(tag, frames, round(time.perf_counter()-start, 3), 's', y.shape, flush=True)
            assert code == 0 and np.isfinite(y).all() and y.shape == data.shape
            if frames == steps:
                diff = np.linalg.norm(y - ref) / np.linalg.norm(ref)
                print('relative RMS error', float(diff), flush=True)
                assert diff < 0.02, diff
