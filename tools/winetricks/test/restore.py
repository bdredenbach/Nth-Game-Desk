"""Reassemble the signed test APK from the previous release and the checked-in assets."""
from pathlib import Path
import hashlib
import json
import subprocess
import tempfile
base = Path('GameDesk.apk')
meta = json.loads(Path('tools/winetricks/test/package.json').read_text())
if hashlib.sha256(base.read_bytes()).hexdigest() != '3111397be479d47419f0306b275af484a40d2122caf7b434a92fd4e7ae5643f5':
    raise ValueError('Unexpected base APK')
with tempfile.TemporaryDirectory() as d:
    thin = Path(d) / 'update.bin'
    subprocess.run(['xdelta3','-d','-s',str(base),'tools/winetricks/test/candidate.vcdiff',str(thin)],check=True)
    body = thin.read_bytes()
    off = meta['offset']
    asset = Path('app/src/main/assets/winetricks/runtime.zip').read_bytes()
    apk = body[:off] + asset + body[off:]
    if hashlib.sha256(apk).hexdigest() != meta['sha256']:
        raise ValueError('Candidate APK checksum mismatch')
    Path('GameDeskUpdate.apk').write_bytes(apk)
