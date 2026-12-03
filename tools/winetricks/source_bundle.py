"""Gather the corresponding sources and Alpine patches for the Winetricks release asset."""
import concurrent.futures
import hashlib
import build_shell
from pathlib import Path
import re
import sys
import urllib.request
import time
from zipfile import ZipFile, ZIP_DEFLATED

HERE = Path(__file__).resolve().parent
CACHE = Path(sys.argv[1]) if len(sys.argv) > 1 else Path('.sources-cache')
CACHE.mkdir(parents=True, exist_ok=True)
RAW = 'https://raw.githubusercontent.com/alpinelinux/aports/'
PACKAGES = {
    'musl': 'ddaf59b84bc6983a37d6e24d2210c2c4791642bb/main/musl',
    'cabextract': 'dcf926d126ee921df71282780cae6c160fe30783/community/cabextract',
    'libmspack': '33283848034c9885d984c8e8697c645c57324938/community/libmspack',
}
def get(url, file):
    if file.exists():
        return file.read_bytes()
    for i in range(3):
        try:
            with urllib.request.urlopen(url, timeout=30) as r:
                data = r.read()
            file.write_bytes(data)
            return data
        except OSError:
            if i == 2: raise
            time.sleep(1+i)

def collect(item):
    name, loc = item
    target = CACHE/name
    target.mkdir(exist_ok=True)
    base = RAW + loc + '/'
    apkbuild = get(base + 'APKBUILD',target/'APKBUILD')
    files = {name+'/APKBUILD':apkbuild}
    for sha, filename in re.findall(r'^([0-9a-f]{128})\s+(\S+)$',apkbuild.decode(),re.M):
        url = ('https://distfiles.alpinelinux.org/distfiles/v3.22/' if '.tar.' in filename else base) + filename
        payload = get(url,target/filename)
        if hashlib.sha512(payload).hexdigest() != sha: raise ValueError(filename)
        files[name+'/'+filename] = payload
    return files
with ZipFile('Winetricks-sources.zip','w',ZIP_DEFLATED) as out:
    source_name = f'busybox-{build_shell.VERSION}.tar.bz2'
    shell_source = get(build_shell.SOURCE, CACHE/source_name)
    if hashlib.sha256(shell_source).hexdigest() != build_shell.SHA256:
        raise ValueError(source_name)
    out.writestr('busybox/'+source_name,shell_source)
    out.write(HERE/'build_shell.py','game-desk/build_shell.py')
    with concurrent.futures.ThreadPoolExecutor(4) as executor:
        for files in executor.map(collect, PACKAGES.items()):
            for name,data in files.items(): out.writestr(name,data)
    with ZipFile(HERE.parents[1]/'app/src/main/assets/winetricks/runtime.zip') as tools:
        for name in ('winetricks','COPYING','COPYING-GPL-2','COPYING-musl','sources.txt','wine','wineserver','start.sh','cabextract'):
            out.writestr('game-desk/'+name,tools.read(name))
    out.write(HERE/'build_bundle.py','game-desk/build_bundle.py')
