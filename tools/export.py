"""Export known UVR MDX-Net MDX networks to ncnn, with dynamic time."""
from pathlib import Path
import argparse
import hashlib
import io
import os
import struct
import urllib.request

import numpy as np
import onnx
from onnx import numpy_helper

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / 'app/src/main/assets'
URL = 'https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/'
MODELS = {
    'hq5': ('UVR-MDX-NET-Inst_HQ_5.onnx', '811cb24095d865763752310848b7ec86aeede0626cb05749ab35350e46897000'),
    'vocft': ('UVR-MDX-NET-Voc_FT.onnx', '534b2070fcc7df514b13ef660dc8cbb328679c2374d04354a5c42bb14ecce111'),
    'reverb': ('Reverb_HQ_By_FoxJoy.onnx', '233bb5c6aaa365e568659a0a81211746fa881f8f47f82d9e864fce1f7692db80'),
    'quick': ('UVR_MDXNET_1_9703.onnx', '229ad3bb96a037e89d8ed86732d6d3675856e6a07c3e3f02896eac01ec7ee4be'),
    'kara': ('UVR_MDXNET_KARA.onnx', 'e3167c87333a48548413e972a286bf40bf5694001d2853861eb1435953f02d63'),
    'hq': ('UVR-MDX-NET-Inst_HQ_3.onnx', '317554b07fe1ea5279a77f2b1520a41ea4b93432560c4ffd08792c30fddf9adc')
}


def get_model(mode, directory):
    name, digest = MODELS[mode]
    path = directory / name
    if not path.exists():
        cache = ROOT / 'build/onnx'
        cache.mkdir(parents=True, exist_ok=True)
        path = cache / name
        if not path.exists():
            print('Downloading', name, flush=True)
            with urllib.request.urlopen(URL + name, timeout=120) as r:
                payload = r.read()
                if hashlib.sha256(payload).hexdigest() != digest:
                    raise ValueError('Unexpected download for ' + name)
                path.write_bytes(payload)
    if hashlib.sha256(path.read_bytes()).hexdigest() != digest:
        raise ValueError('Unexpected weights for ' + name)
    return path


def export(mode, path):
    graph = onnx.load(str(path)).graph
    weights = {x.name: numpy_helper.to_array(x) for x in graph.initializer}
    nodes = list(graph.node)
    buf = io.BytesIO()
    layers, uses = [], {}

    def emit(op, inputs, outputs, attrs=''):
        layers.append(' '.join([op, 'op' + str(len(layers)), str(len(inputs)), str(len(outputs)),
                                *inputs, *outputs, attrs]).strip())

    def raw(*arrs):
        for arr in arrs:
            buf.write(np.asarray(arr, dtype='<f4').tobytes())

    def weight(x):
        # Keep biases and normalisation in float32. Kernel weights are stored as binary16.
        assert x.size % 2 == 0
        buf.write(struct.pack('<I', 0x01306B47))
        buf.write(x.astype('<f2').tobytes())

    def publish(tensor, blob):
        count = sum(tensor in n.input for n in nodes)
        if count > 1:
            copies = [blob + '_' + str(i) for i in range(count)]
            emit('Split', [blob], copies)
            uses[tensor] = copies
        else:
            uses[tensor] = [blob]

    def bn_params(n):
        gamma, bias, mean, var = [weights[x] for x in n.input[1:5]]
        eps = next(a.f for a in n.attribute if a.name == 'epsilon')
        return gamma, bias, mean, var, eps

    # Tensors already enter as [4, time, frequency]. Moving the two transposes outside
    # the pointwise convolutions saves two copies per block. Time is a multiple of 32.
    emit('Input', [], ['input'])
    uses['input'] = ['input']
    i = 0
    while i < len(nodes):
        n = nodes[i]
        op = n.op_type
        inputs = [uses[x].pop(0) for x in n.input if x in uses]
        name = 'x' + str(i)
        if op == 'Transpose':
            assert list(n.attribute[0].ints) == [0, 1, 3, 2]
            name = inputs[0]
        elif op in ('Conv', 'ConvTranspose'):
            w = weights[n.input[1]]
            attr = {a.name: list(a.ints) for a in n.attribute}
            if op == 'ConvTranspose':
                w = w.swapaxes(0, 1)
            ch = w.shape[0]
            b = weights[n.input[2]] if len(n.input) > 2 else np.zeros(ch, dtype=np.float32)
            if i+1 < len(nodes) and nodes[i+1].op_type == 'BatchNormalization':
                i += 1
                gamma, bias, mean, var, eps = bn_params(nodes[i])
                scale = gamma / np.sqrt(var + eps)
                w = w * scale[:, None, None, None]
                b = (b-mean) * scale + bias
            relu = i+1 < len(nodes) and nodes[i+1].op_type == 'Relu'
            if relu:
                i += 1
            else:
                name = 'output'
            stride, pad = attr['strides'][0], attr['pads'][0]
            emit('Deconvolution' if op == 'ConvTranspose' else 'Convolution', inputs, [name],
                 f'0={ch} 1={w.shape[2]} 3={stride} 4={pad} 5=1 6={w.size} 9={int(relu)}')
            weight(w)
            raw(b)
        elif op == 'MatMul':
            # The same frequency projection applies to every (channel, time) row.
            w = weights[n.input[1]]
            k, out = w.shape
            gamma, bias, mean, var, eps = bn_params(nodes[i+1])
            emit('Reshape', inputs, [name+'a'], f'0={k} 1=-1')
            emit('Gemm', [name+'a'], [name+'b'], f'5=1 6=1 8={out} 9={k} 10=-1')
            weight(w)
            emit('Reshape', [name+'b'], [name], f'0={out} 1=-1 2={gamma.size}')
        elif op == 'BatchNormalization':
            gamma, bias, mean, var, eps = bn_params(n)
            emit('BatchNorm', inputs, [name], f'0={gamma.size} 1={eps:.10e}')
            raw(gamma, mean, var, bias)
        elif op == 'Relu':
            emit('ReLU', inputs, [name])
        elif op in ('Add', 'Mul'):
            emit('BinaryOp', inputs, [name], '0=0' if op == 'Add' else '0=2')
        else:
            raise ValueError(op)
        publish(nodes[i].output[0], name)
        i += 1

    assert name == 'output'
    blobs = sum(int(layer.split()[3]) for layer in layers)
    ASSETS.mkdir(parents=True, exist_ok=True)
    param = f'7767517\n{len(layers)} {blobs}\n' + '\n'.join(layers) + '\n'
    (ASSETS / (mode+'.param')).write_bytes(param.encode('ascii'))
    dest = ASSETS if mode in ('quick','hq') else ROOT / 'build/offline'
    dest.mkdir(parents=True, exist_ok=True)
    (dest / (mode+'.bin')).write_bytes(buf.getvalue())
    print(mode, len(layers), 'layers,', len(buf.getvalue()), 'bytes')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--models', type=Path, default=Path(os.environ.get('LOCALAPPDATA', '.')) /
                        'Programs/Ultimate Vocal Remover/models/MDX_Net_Models')
    opts = parser.parse_args()
    for mode in MODELS:
        export(mode, get_model(mode, opts.models))
