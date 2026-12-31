"""Create one patch only against the immediately preceding release by comparing raw ZIP data.
Run: python tools/delta.py build/UVR-Android-2.2.0-universal.apk [previous APK]"""
import hashlib
import mmap
import json
import re
import struct
import sys
import zipfile
from pathlib import Path

def version(p):
    return re.fullmatch(r'UVR-Android-([0-9.]+)-universal\.apk', p.name).group(1)

def number(p):
    return tuple(map(int,version(p).split('.')))

def index(p):
    result={}
    with zipfile.ZipFile(p) as z, p.open('rb') as f, mmap.mmap(f.fileno(),0,access=mmap.ACCESS_READ) as mm:
        for e in z.infolist():
            if e.compress_size<32768 or not e.filename.startswith(('assets/','lib/')):
                continue
            start=e.header_offset+30+sum(struct.unpack_from('<HH',mm,e.header_offset+26))
            n=e.compress_size
            result[(e.filename,n,hashlib.sha256(memoryview(mm)[start:start+n]).digest())]=start
    return result

def create(target,bases):
    relevant=index(target)
    total=sum(k[1] for k in relevant)
    tables={}
    # Prefer the prior published manifest over arbitrary APKs in build/. A
    # missing previous APK must not silently select a different generation.
    candidates=[p for p in bases if number(p)<number(target)]
    published=Path('update.json')
    if published.exists():
        prior=json.loads(published.read_text(encoding='utf-8'))
        prior_version=prior['version']
        if tuple(map(int,prior_version.split('.'))) < number(target):
            candidates=[p for p in candidates if version(p)==prior_version]
            if candidates and hashlib.sha256(candidates[0].read_bytes()).hexdigest()!=prior['sha256']:
                raise SystemExit('Previous APK does not match the published manifest')
    for base in sorted(candidates,key=number,reverse=True)[:1]:
        # Older clients cannot apply updates. Avoid enlarging future deltas for them.
        if number(target)>(2,2,0) and number(base)<(2,2,0):continue
        prev=index(base)
        shared={k:off for k,off in relevant.items() if k in prev}
        if sum(k[1] for k in shared)<0.55*total:continue
        tables[version(base)]=prev
        relevant=shared
    if not tables:raise SystemExit("Previous APK unavailable or incompatible. Publish only the full APK.")
    filename=target.with_name(target.name.replace('-universal.apk','-delta.zip'))
    with zipfile.ZipFile(filename,'w',zipfile.ZIP_DEFLATED,compresslevel=8) as z,target.open('rb') as new,z.open('uvr1','w') as out:
        out.write(b'UVR1'+struct.pack('>iB',target.stat().st_size,len(tables)))
        for v in tables:
            out.write(struct.pack('>H',len(v))+v.encode('ascii'))
        def literal(until):
            n=until-new.tell()
            if n==0:return
            assert n>0
            out.write(struct.pack('>i',-n))
            while n:
                buf=new.read(min(n,262144))
                assert buf
                out.write(buf)
                n-=len(buf)
        for key,off in sorted(relevant.items(),key=lambda it:it[1]):
            literal(off)
            out.write(struct.pack('>i',key[1]))
            for row in tables.values():out.write(struct.pack('>i',row[key]))
            new.seek(off+key[1])
        literal(target.stat().st_size)
        out.write(struct.pack('>i',0))
    filename.with_suffix('.bases').write_text(','.join(tables),encoding='ascii')
    print(filename,filename.stat().st_size,'bytes for',','.join(tables))
if __name__=='__main__':
    apk=Path(sys.argv[1])
    if len(sys.argv)>3:raise SystemExit("Specify only the previous release APK")
    if len(sys.argv)==2 and not Path("update.json").exists():
        raise SystemExit("No previous manifest. Provide the previous official APK explicitly.")
    create(apk,list(map(Path,sys.argv[2:])) or list(apk.parent.glob('UVR-Android-*-universal.apk')))
