"""Build the Android ARM64 VM payload from byte-pinned distribution packages."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path, PurePosixPath
import struct
import tarfile
import zipfile
from concurrent.futures import ThreadPoolExecutor
from urllib.request import urlopen
import time

HERE = Path(__file__).resolve().parent
EFI = dict(name='aavmf', url='https://deb.debian.org/debian/pool/main/e/edk2/qemu-efi-aarch64_2026.11+ds-1_all.deb',
           sha256='b14bbd94b16a1be67e7ac127be5507a5937a5416f8d1a263ab14d04034cdab02')

# This ARM virt firmware maps the platform bus during PEI, including QEMU's TPM.
# The enrolled variable template below also trusts the newer Microsoft boot certificate.
EFI_CODE = dict(name='aavmf-code', url='https://deb.debian.org/debian/pool/main/e/edk2/qemu-efi-aarch64_2022.11-6+deb12u2_all.deb',
                sha256='9a55c7b94fdf13a28928359a77d42e5364aa3ae2e558bd1fd5361955bf479d81')
VIDEO = dict(name='seabios', url='https://deb.debian.org/debian/pool/main/s/seabios/seabios_1.17.0-1_all.deb',
             sha256='3b957cbc305adaeafec78db2575bd122107647c653ba8eaa4f4348f9153295d0')

def fetch(pkg, cache):
    path = cache / pkg['sha256']
    if path.is_file() and hashlib.sha256(path.read_bytes()).hexdigest() == pkg['sha256']:
        return path
    for attempt in range(3):
        try:
            with urlopen(pkg['url'], timeout=90) as stream:
                blob = stream.read()
            if hashlib.sha256(blob).hexdigest() != pkg['sha256']:
                raise ValueError('Digest mismatch: ' + pkg['name'])
            temp = path.with_suffix('.part')
            temp.write_bytes(blob)
            os.replace(temp, path)
            return path
        except OSError:
            if attempt == 2:
                raise
            time.sleep(attempt + 1)

def deb_payload(path):
    data = path.read_bytes()
    if not data.startswith(b'!<arch>\n'):
        raise ValueError('Invalid firmware package')
    pos = 8
    while pos+60 <= len(data):
        name = data[pos:pos+16].decode().strip().rstrip('/')
        size = int(data[pos+48:pos+58])
        pos += 60
        if name.startswith('data.tar'):
            return tarfile.open(fileobj=io.BytesIO(data[pos:pos+size]))
        pos += size + size%2
    raise ValueError('Missing firmware')

def android_qemu(packages, archives, native, entries):
    """Install the two Android executables and their private Bionic libraries."""
    prefix = './data/data/com.termux/files/usr/'
    programs = {'qemu-system-aarch64': 'libwin11qemu.so', 'swtpm': 'libwin11tpm.so'}
    bundle = io.BytesIO()
    with zipfile.ZipFile(bundle, 'w', zipfile.ZIP_STORED) as libs:
        for pkg, path in zip(packages, archives):
            with deb_payload(path) as deb:
                for name, source in pkg['files'].items():
                    blob = deb.extractfile(prefix + source).read()
                    if name in programs:
                        (native / programs.pop(name)).write_bytes(blob)
                        continue
                    # Android's linker maps uncompressed ZIP members at page boundaries.
                    info = zipfile.ZipInfo('lib/' + name)
                    padding = -(bundle.tell() + 30 + len(info.filename) + 4) % 16384
                    info.extra = struct.pack('<HH', 0xFFFF, padding) + bytes(padding)
                    libs.writestr(info, blob)
                for member in deb:
                    if member.isfile() and '/share/doc/' in member.name and any(
                            marker in PurePosixPath(member.name).name.lower()
                            for marker in ('license', 'copyright', 'copying', 'notice')):
                        name = member.name.split('/share/doc/', 1)[1]
                        entries['licenses/termux/' + name] = deb.extractfile(member).read()
    if programs:
        raise ValueError('Missing Android executables: ' + ', '.join(programs))
    entries['android-qemu-libs.zip'] = bundle.getvalue()
    entries['android-qemu-sources.json'] = (HERE/'android-qemu-lock.json').read_bytes()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('output', type=Path)
    ap.add_argument('cache', type=Path)
    args = ap.parse_args()
    args.cache.mkdir(exist_ok=True, parents=True)
    pkgs = json.loads((HERE/'runtime-lock.json').read_text())
    android_pkgs = json.loads((HERE/'android-qemu-lock.json').read_text())
    with ThreadPoolExecutor(6) as pool:
        archives = list(pool.map(lambda p: fetch(p,args.cache), [*pkgs, EFI_CODE, EFI, VIDEO]))
        android_archives = list(pool.map(lambda p: fetch(p,args.cache), android_pkgs))
    entries = {}
    native = args.output/'jni/arm64-v8a'
    assets = args.output/'assets/windows11'
    native.mkdir(parents=True, exist_ok=True)
    assets.mkdir(parents=True, exist_ok=True)
    android_qemu(android_pkgs, android_archives, native, entries)
    for path in archives[:-3]:
        with tarfile.open(path, ignore_zeros=True) as tar:
            for member in tar:
                path = PurePosixPath(member.name)
                if member.isfile() and str(path).startswith('usr/share/qemu/keymaps/'):
                    entries['share/' + str(path.relative_to('usr/share/qemu'))] = tar.extractfile(member).read()
    with deb_payload(archives[-3]) as code:
        entries['uefi.fd'] = code.extractfile('./usr/share/AAVMF/AAVMF_CODE.fd').read()
        entries['licenses/firmware-code-copyright.txt'] = code.extractfile('./usr/share/doc/qemu-efi-aarch64/copyright').read()
    with deb_payload(archives[-2]) as deb:
        for path,dest in [('usr/share/AAVMF/AAVMF_VARS.ms.fd','vars-template.fd'),
                          ('usr/share/doc/qemu-efi-aarch64/copyright','firmware-copyright.txt')]:
            entries[dest] = deb.extractfile('./'+path).read()
    with deb_payload(archives[-1]) as video:
        entries['share/vgabios-ramfb.bin'] = video.extractfile('./usr/share/seabios/vgabios-ramfb.bin').read()
        entries['licenses/seabios-copyright.txt'] = video.extractfile('./usr/share/doc/seabios/copyright').read()
    for notice in sorted((HERE/'licenses').iterdir()):
        entries['licenses/'+notice.name] = notice.read_bytes()
    entries['licenses/LGPL-2.1'] = (HERE.parent.parent/'LICENSE').read_bytes()
    entries['sources.json'] = json.dumps([*pkgs, EFI_CODE, EFI, VIDEO],indent=2).encode()
    # Keep distribution notices and matching upstream package recipes with the payload.
    entries['SOURCES.txt'] = (HERE/'SOURCES.txt').read_bytes()
    with zipfile.ZipFile(assets/'runtime.zip','w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
        for name,value in sorted(entries.items()): z.writestr(name,value)

if __name__ == '__main__':
    main()
