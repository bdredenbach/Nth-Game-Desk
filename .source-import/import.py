import base64, hashlib, io, json, os, shutil, sys, zipfile, subprocess
from pathlib import Path
base=Path(sys.argv[1]);seed=Path('.source-import');plan=json.loads((seed/'plan.json').read_text())
with zipfile.ZipFile(io.BytesIO(base64.b64decode((seed/'overlay.b64').read_bytes()))) as overlay:
    script='tools/relocate_runtime.py'
    # The script in the source snapshot is the one that produced the shipped runtime.
    (base/'tools').mkdir(exist_ok=True)
    shutil.copyfile(seed/'relocate.py',base/script)
    subprocess.run([sys.executable,str(base/script)],check=True)
    for name,expected,mode in plan:
        src=base/name
        data=overlay.read(name) if name in overlay.NameToInfo else src.read_bytes()
        actual=hashlib.sha1(b'blob '+str(len(data)).encode()+b'\0'+data).hexdigest()
        if actual!=expected:raise RuntimeError(f'Unexpected content for {name}: {actual} versus {expected}')
        dest=Path(name); dest.parent.mkdir(parents=True,exist_ok=True); dest.write_bytes(data)
        dest.chmod(0o755 if mode=='100755' else 0o644)
shutil.rmtree(seed)
print(f'Verified {len(plan)} source files.')
