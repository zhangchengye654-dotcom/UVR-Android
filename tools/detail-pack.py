"""Package already downloaded weights for offline UVR Android imports.
Usage: python tools/detail-pack.py <output.zip>    (personal use only)
"""
from hashlib import sha256
import json
from pathlib import Path
import sys
import zipfile

def build(target):
    repo=Path(__file__).resolve().parents[1]
    assets=repo/'app/src/main/assets'
    manifest=json.loads((assets/'model-blocks.json').read_text(encoding='utf-8'))
    names=['nvs-p-v5.pte','hq.bin']
    tmp=target.with_suffix('.zip.part')
    if target.exists() or tmp.exists():
        raise FileExistsError(target)
    try:
        with zipfile.ZipFile(tmp,'x',compression=zipfile.ZIP_STORED) as z:
            for name in names:
                source=repo/'build/models-v1'/name
                h=sha256()
                with source.open('rb') as f,z.open(name,'w') as out:
                    while True:
                        block=f.read(1024*1024)
                        if not block:break
                        h.update(block)
                        out.write(block)
                if source.stat().st_size!=manifest[name]['size'] or h.hexdigest()!=manifest[name]['sha256']:
                    raise ValueError('Unexpected model: '+name)
            for name in ('credits.txt','nvs-p-v5-NOTICE.txt','nvs-p-v5-training-data.csv',
                         'NVS-GPL-3.0.txt','Apache-2.0.txt','llama-mit.txt'):
                z.write(assets/name,'assets/'+name)
        with zipfile.ZipFile(tmp) as z:
            if z.testzip() is not None:
                raise ValueError('Invalid ZIP')
        tmp.rename(target)
    finally:
        if tmp.exists():
            tmp.unlink()

if __name__=='__main__':build(Path(sys.argv[1]))
