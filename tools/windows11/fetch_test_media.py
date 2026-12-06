"""Fetch and verify Microsoft's public ARM64 evaluation ISO for the device test."""
from concurrent.futures import ThreadPoolExecutor
from http.client import IncompleteRead
import hashlib, os, sys, time
from urllib.request import Request, urlopen
from pathlib import Path
url='https://software-static.download.prss.microsoft.com/dbazure/888969d5-f34g-4e03-ac9d-1f9786c66749/26100.1.240331-1435.ge_release_CLIENTENTERPRISEEVAL_OEMRET_A64FRE_en-us.iso'
size=4295096320
digest='dad633276073f14f3e0373ef7e787569e216d54942ce522b39451c8f2d38ad43'
out=Path(sys.argv[1])
temp=out.with_suffix('.partial')
chunk=16*1024*1024
with open(temp,'w+b') as f:
    f.truncate(size)
    def part(pos):
        end=min(size,pos+chunk)-1
        for attempt in range(3):
            try:
                req=Request(url,headers={'Range':f'bytes={pos}-{end}','Accept-Encoding':'identity'})
                with urlopen(req,timeout=65) as resp:
                    if resp.status!=206 or resp.getheader('Content-Range')!=f'bytes {pos}-{end}/{size}':
                        raise ValueError('Unexpected Microsoft ISO range response')
                    data=resp.read()
                if len(data)!=end-pos+1 or os.pwrite(f.fileno(),data,pos)!=len(data):raise IOError('Incomplete range')
                return
            except (OSError, IncompleteRead):
                if attempt==2:raise
                time.sleep(2+2*attempt)
    with ThreadPoolExecutor(8) as pool:
        for i,_ in enumerate(pool.map(part,range(0,size,chunk))):
            if i%32==0:print('Verified range headers through',i*16,'MiB',flush=True)
    f.seek(0)
    h=hashlib.sha256()
    while data:=f.read(4*1024*1024):h.update(data)
    if h.hexdigest()!=digest:raise ValueError('Microsoft image checksum mismatch')
os.replace(temp,out)
