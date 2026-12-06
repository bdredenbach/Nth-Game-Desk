"""Collect bounded, read-only first-boot diagnostics from the disposable disk."""
from pathlib import Path
import os
import re
import subprocess
import time

base=Path(os.environ['RUNNER_TEMP'])/'redroid-data'
paths=[base/part/'com.nthwinpc/no_backup/windows11/image-install' for part in ('data','user/0')]
home=next((p for p in paths if (p/'windows.raw').is_file()),None)
if home is None:raise SystemExit('No disposable Windows disk was created')
run=lambda args, **kw: subprocess.run(args,capture_output=True,**kw)
result=[]
loop=run(['losetup','--read-only','--find','--show','--partscan',home/'windows.raw'],check=True).stdout.decode().strip()
try:
    run(['udevadm','settle'])
    for name in ('GameDeskLab/signed-in.txt','Windows/Panther/UnattendGC/setuperr.log','Windows/Panther/UnattendGC/setupact.log','Windows/Panther/setuperr.log','Windows/Panther/setupact.log'):
        proc=run(['ntfscat','-f',loop+'p3','/'+name],timeout=50)
        if proc.returncode:continue
        raw=proc.stdout
        codec='utf-16-le' if raw[:2]==b'\xff\xfe' or b'\x00' in raw[:60] else 'utf-8'
        result.append(name+' ('+str(len(raw))+' bytes)')
        for line in raw.decode(codec,errors='replace').splitlines()[-30:]:
            if not re.search('passw|credential|token|autologon|<|commandline',line,re.I):result.append(line[:420])
finally:
    run(['losetup','-d',loop])
Path('evidence/installed-windows-progress.txt').write_text('\n'.join(result))
print('Available logs:',[s for s in result if s.endswith(' bytes)')],flush=True)
