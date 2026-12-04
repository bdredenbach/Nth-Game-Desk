"""Compare Ubisoft's current and alternate display on one disposable drive."""
import importlib.util
from pathlib import Path
import re
import shlex
import time

from trial import configure, extra

spec=importlib.util.spec_from_file_location('ubisoft_setup','tools/ubisoft-setup-test/android.py')
u=importlib.util.module_from_spec(spec)
spec.loader.exec_module(u)
d=u.d
u.prepare()
u.install()
drive=u.drive_file.read_text()
cfg=drive.split('/.wine/')[0]+'/.container'
original=d.adb('exec-out','cat',cfg)
for mode in ('standard','gladio'):
    d.home()
    if mode=='gladio':
        configure(d,cfg,drive,mode,'ubisoft')
    dest=Path('evidence')/mode
    dest.mkdir(exist_ok=True)
    d.adb('logcat','-b','all','-c')
    try:
        u.reopen()
    finally:
        u.evidence()
        extra(d,drive,dest)
        for name in ('account-form.txt','last-run.xml','processes.txt','reopened.png','last-screen.png','client-files.txt'):
            f=u.out/name
            if f.is_file(): f.replace(dest/name)
        for p in d.shell('find',drive,'-iname','launcher_log.txt','-o','-iname','upc_log.txt','-o','-iname','debug.log','-o','-iname','cef_log.txt').splitlines():
            if p.startswith(drive+'/'): (dest/p.split('/')[-1]).write_text(d.shell('tail','-180',p))
        print(mode, (dest/'account-form.txt').read_text().strip() if (dest/'account-form.txt').is_file() else 'did not reach client',flush=True)
        d.adb('shell','cat > '+shlex.quote(cfg),data=original,check=True)
