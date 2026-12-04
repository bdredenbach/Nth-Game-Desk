"""Compare installed Ubisoft clients on independent disposable Android instances."""
import importlib.util
import json
import os
import re
import shlex
import subprocess
import time
from pathlib import Path

spec = importlib.util.spec_from_file_location('ubi_setup', 'tools/ubisoft-setup-test/android.py')
setup = importlib.util.module_from_spec(spec)
spec.loader.exec_module(setup)
d = setup.d
mode = os.environ['PROFILE']
out = setup.out
log = d.DATA+'/files/ubisoft-wine.log'
names = ('upc.exe', 'ubisoftconnect.exe', 'uplaywebcore.exe', 'uplayservice.exe', 'uplaycrashreporter.exe')


def install_trace(cfg):
    # This wrapper is confined to the disposable instance. The APK uses stock Box64.
    box = d.ROOT+'/usr/local/bin/box64'
    uid = d.shell('stat','-c','%u:%g',box)
    assert re.fullmatch(r'\d+:\d+',uid)
    subprocess.run(['cc','-static','-O2','tools/ubisoft-startup/wine_output.c','-o','wine-output'],check=True)
    d.adb('shell','mv '+box+' '+box+'.original',check=True)
    d.adb('push','wine-output',box,check=True)
    d.shell('chown',uid,box)
    d.shell('chmod','755',box)
    extra = {'NTH_UBISOFT_TRACE_PATH':log,'WINEDEBUG':'-all,+timestamp,+process,err+all,warn+sync','BOX64_LOG':'1'}
    c=json.loads(d.shell('cat',cfg))
    # Keep the default entries for Wine and any unrelated process. These
    # upstream profiles apply by Windows executable name and only for this run.
    default=d.adb('exec-out','cat',d.ROOT+'/etc/config.box64rc')
    assert b'[' in default, 'Base Box64 profile is missing'
    rc=d.DATA+'/files/ubisoft-startup.box64rc'
    profile=Path('tools/ubisoft-startup/client.box64rc').read_bytes()
    if mode=='interpreter':
        profile=profile.replace(b'[upc.exe]\n',b'[upc.exe]\nBOX64_DYNAREC=0\n',1)
    d.adb('shell','cat > '+shlex.quote(rc),data=default+b'\n'+profile,check=True)
    d.shell('chmod','644',rc)
    extra['BOX64_RCFILE']=rc
    if mode=='upstream-software':
        extra['WINEDLLOVERRIDES']='libglesv2=d'
    env=dict(field.split('=',1) for field in c.get('envVars','').split() if '=' in field)
    if 'WINEDLLOVERRIDES' in extra and env.get('WINEDLLOVERRIDES'):
        extra['WINEDLLOVERRIDES']=env['WINEDLLOVERRIDES']+';'+extra['WINEDLLOVERRIDES']
    env.update(extra)
    c['envVars']=' '.join(k+'='+v for k,v in env.items())
    d.adb('shell','cat > '+shlex.quote(cfg),data=json.dumps(c).encode(),check=True)


def sample():
    listing=d.shell('ps','-A','-o','PID,NAME')
    rows=[r.split() for r in listing.splitlines() if len(r.split())==2 and r.split()[1].lower() in names]
    with (out/'thread-samples.txt').open('a') as fp:
        print(round(time.monotonic(),1),rows,file=fp)
        for pid,name in rows:
            if not pid.isdecimal(): continue
            print(name,d.shell('cat','/proc/'+pid+'/stat'),file=fp)
            if name.lower()=='upc.exe':
                print(d.adb('shell','for f in /proc/'+pid+'/task/*; do cat "$f/comm" "$f/wchan" 2>/dev/null | tr "\\n" " "; echo; done | head -70').decode(errors='replace'),file=fp)
    return rows


def collect(drive):
    (out/'runtime-report.xml').write_text(setup.report())
    (out/'android-crashes.txt').write_bytes(d.adb('logcat','-b','crash','-d'))
    (out/'wine-tail.txt').write_text(d.shell('tail','-2500',log))
    pat='unhandled|deadlock|timed out|err:|failed to load|unsupported|exception code|invalid instruction|stack overflow|waiting on|upc.exe|uplaywebcore|UplayService'
    tail=d.adb('exec-out','tail','-c','1600000',log,timeout=30).decode(errors='replace')
    (out/'wine-events.txt').write_text('\n'.join(l for l in tail.splitlines() if re.search(pat,l,re.I))[-320000:])
    first=d.adb('exec-out','head','-c','1600000',log,timeout=30).decode(errors='replace')
    (out/'cpu-profile.txt').write_text('\n'.join(l for l in (first+'\n'+tail).splitlines() if re.search(r'rcfile|rc file|Applying BOX64|upc.exe|libgles|DYNAREC_DIV0',l,re.I))[-100000:])
    patlist=['-iname','*.log','-o','-iname','settings.y*ml','-o','-iname','*.dmp']
    files=d.shell('find',drive,*patlist).splitlines()
    (out/'client-log-paths.txt').write_text('\n'.join(files))
    for i,p in enumerate(files):
        if p.startswith(drive+'/') and p.lower().endswith(('.log','.yaml','.yml')) and ('ubi' in p.lower() or 'upc' in p.lower() or 'uplay' in p.lower()):
            (out/('vendor-%d-%s'%(i,p.rsplit('/',1)[-1]))).write_text(d.shell('tail','-180',p))
    (out/'processes.txt').write_text(d.shell('ps','-A','-o','PID,NAME'))
    setup.screenshot('last.png')


def run():
    setup.prepare()
    setup.install()
    drive=setup.drive_file.read_text()
    cfg=drive.split('/.wine/')[0]+'/.container'
    d.home()
    install_trace(cfg)
    d.adb('logcat','-b','all','-c')
    try:
        assert d.wait_for(lambda:d.tap('Ubisoft'),40)
        assert d.wait_for(lambda:d.tap('Open Ubisoft Connect'),40)
        deadline=time.monotonic()+180
        first=None
        observed=False
        while time.monotonic()<deadline:
            rows=sample()
            observed |= any(r[1].lower()=='upc.exe' for r in rows)
            image=setup.screenshot('current.png')
            words=' '.join(w['text'] for w in setup.words(image)).casefold()
            textgate=(('email' in words or 'e-mail' in words or 'password' in words)
                     and any(x in words for x in ('log in','login','sign in','continue','create an account')))
            if textgate:
                first=first or time.monotonic()
                if time.monotonic()-first>=20:
                    (out/'account.png').write_bytes(image)
                    (out/'outcome.txt').write_text('Sign-in form visible twice, at least 20 seconds apart.\n')
                    return
            else:
                first=None
            print('Client',rows,'screen',words[:220],flush=True)
            time.sleep(5)
        (out/'outcome.txt').write_text('Client started: '+str(observed)+'; sign-in form was not observed.\n')
        assert observed,'Installed client did not start'
    finally:
        collect(drive)


run()
