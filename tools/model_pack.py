"""Create independently downloadable, byte-identical model assets and repair hashes."""
import hashlib, json, re, sys, zipfile
from pathlib import Path
src=Path('app/src/main/java/app/uvr/mobile/Catalog.java').read_text(encoding='utf8')
out=Path('build/models-v1')
out.mkdir(parents=True,exist_ok=True)
index={}
with zipfile.ZipFile(sys.argv[1]) as z:
    for name,n,expected in re.findall(r'new Asset\(\d+L,"([^"]+)",(\d+),"([a-f0-9]{64})"\)',src):
        size=int(n)
        block=(8 if size>64*1024*1024 else 4 if size>16*1024*1024 else 2)*1024*1024
        h=hashlib.sha256()
        parts=[]
        with z.open('assets/'+name) as f,(out/name).open('wb') as w:
            while data:=f.read(block):
                parts.append(hashlib.sha256(data).hexdigest())
                h.update(data); w.write(data)
        if h.hexdigest()!=expected or (out/name).stat().st_size!=size:
            raise ValueError('Model identity mismatch: '+name)
        index[name]=dict(size=size,sha256=expected,block=block,parts=parts)
if len(index)!=8:
    raise ValueError("Expected eight model assets")
(out/'models-v1.json').write_text(json.dumps(index,indent=2)+'\n',encoding='utf8')
Path('app/src/main/assets/model-blocks.json').write_bytes((out/'models-v1.json').read_bytes())
print("Validated",len(index),"assets,",sum(v['size'] for v in index.values()),"bytes")
