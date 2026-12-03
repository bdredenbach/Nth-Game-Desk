"""Build Game Desk's pinned ARM64 Winetricks toolset. Argument: optional download cache."""
import hashlib
import io
from pathlib import Path
import sys
import subprocess
import tarfile
import urllib.request
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

HERE = Path(__file__).resolve().parent
CACHE = Path(sys.argv[1]) if len(sys.argv) == 2 else HERE / '.cache'
CACHE.mkdir(parents=True, exist_ok=True)
ASSET = HERE.parents[1] / 'app/src/main/assets/winetricks/runtime.zip'
ALPINE = 'https://dl-cdn.alpinelinux.org/alpine/v3.22/'
REV = 'f3890f670867b5ffbc3938726db45c0f7d16c8ba'
PACKAGES = [
    ('main', 'musl-1.2.5-r13', 'd616c430bcbe0bf452b7f6ea2669f2cad14e85644a7599f4f495115d021742ef', 'lib/ld-musl-aarch64.so.1', 'musl'),
    ('community', 'libmspack-0.11_alpha-r1', '607b0567a90e710edc264911b9736cb32676ae3ae713aa0dcd261ded3ccba37c', 'usr/lib/libmspack.so.0.1.0', 'libmspack.so.0'),
    ('community', 'cabextract-1.11-r1', '8934a63192070eecf163df6b86f4d7e500b51cdb7dc7ceccb1b4ebac292f6fc7', 'usr/bin/cabextract', 'cabextract.bin'),
]

def download(url, filename, digest):
    path = CACHE / filename
    if not path.exists():
        with urllib.request.urlopen(url, timeout=60) as response:
            path.write_bytes(response.read())
    data = path.read_bytes()
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError(f'Unexpected checksum for {filename}')
    return data

files = {name: (HERE / name).read_bytes() for name in ['start.sh', 'cabextract', 'wine', 'wineserver', 'sources.txt', 'COPYING-GPL-2', 'COPYING-musl']}
shell = CACHE / 'winetricks-busybox'
if not shell.is_file():
    subprocess.run([sys.executable, str(HERE/'build_shell.py'), str(shell)], check=True)
files['busybox'] = shell.read_bytes()
for repo, package, sha, entry, target in PACKAGES:
    filename = package + '.apk'
    data = download(f'{ALPINE}{repo}/aarch64/{filename}', filename, sha)
    with tarfile.open(fileobj=io.BytesIO(data)) as tar:
        files[target] = tar.extractfile(entry).read()
for upstream, local, sha in [('src/winetricks','winetricks','672a1ff4442e8691a3ffc0e6860137e201a1d1227e9b3044245f1731e9e9837e'), ('COPYING','COPYING','dc626520dcd53a22f727af3ee42c770e56c97a64fe3adb063799d8ab032fe551')]:
    files[local] = download(f'https://raw.githubusercontent.com/Winetricks/winetricks/{REV}/{upstream}', local, sha)
ASSET.parent.mkdir(parents=True, exist_ok=True)
with ZipFile(ASSET, 'w') as archive:
    for name, value in sorted(files.items()):
        archive.writestr(ZipInfo(name, (2026, 1, 1, 0, 0, 0)), value, compress_type=ZIP_DEFLATED, compresslevel=9)
