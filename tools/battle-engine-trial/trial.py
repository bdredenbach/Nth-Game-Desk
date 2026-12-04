"""Probe a separate Wine build on a copy of the disposable Battle.net prefix."""
import hashlib
import json
import re
import shlex
import subprocess
import shutil
from pathlib import Path


def configure(d,cfg,drive,mode):
    original=d.adb('exec-out','cat',cfg)
    data=json.loads(original)
    src=drive.rsplit('/drive_c',1)[0]
    base=d.DATA+'/files/battle-engine-test'
    prefix=base+'/prefix'
    engine=base+'/wine-proton-10.0-4-amd64-wow64'
    if mode=='bundled-browser':
        data.update(graphicsDriver='vortek,gladio',dxwrapper='wined3d',dxwrapperConfig='renderer=gl')
        native=base+'/native'
        d.shell('mkdir','-p',native)
        d.adb('push',str(Path('/usr/lib/aarch64-linux-gnu/libgmp.so.10').resolve(strict=True)),native+'/libgmp.so.10',check=True)
        d.shell('chmod','755',native+'/libgmp.so.10')
        data['envVars']=(data.get('envVars','')+' LD_LIBRARY_PATH='+native+':'+d.ROOT+'/usr/lib').strip()
        d.adb('shell','cat > '+shlex.quote(cfg),data=json.dumps(data).encode(),check=True)
        return original
    archive='wine-proton-10.0-4-amd64-wow64.tar.xz'
    subprocess.run(['curl','-fsSL','--retry','3','https://github.com/Kron4ek/Wine-Builds/releases/download/proton-10.0-4/'+archive,'-o',archive],check=True)
    assert hashlib.sha256(Path(archive).read_bytes()).hexdigest()=='aa841c5041b3818e11ef8fa69b0199e42329c1dc6def5f82e8193bed67e147f0'
    subprocess.run(['tar','-xJf',archive],check=True)
    local=Path(engine.split('/')[-1])
    for component,target in [('wineserver',local/'bin/wineserver'),('ntdll.so',local/'lib/wine/x86_64-unix/ntdll.so')]:
        shutil.copyfile(Path('runtime-components')/component,target)
        target.chmod(0o755)
    with open('engine.tar.gz','wb') as out:
        subprocess.run(['tar','czf','-',engine.split('/')[-1]],stdout=out,check=True)
    d.shell('mkdir','-p',base)
    d.adb('push','engine.tar.gz','/data/local/tmp/battle-engine.tar.gz',check=True,timeout=150)
    d.adb('shell','tar -xzf /data/local/tmp/battle-engine.tar.gz -C '+base,check=True,timeout=180)
    d.adb('shell','cp -a '+shlex.quote(src)+' '+shlex.quote(prefix),check=True,timeout=180)
    uid=d.shell('stat','-c','%u:%g',src)
    assert re.fullmatch(r'\d+:\d+',uid)
    d.adb('shell','chown -R '+uid+' '+base,check=True,timeout=120)
    # Proton creates its profile under steamuser. Reuse the isolated copy of
    # Blizzard's settings and collect logs from the Windows user Proton selects.
    users=prefix+'/drive_c/users'
    if d.shell('test','-e',users+'/steamuser')=='' and d.shell('ls','-d',users+'/steamuser')!=users+'/steamuser':
        d.adb('shell','ln -s xuser '+users+'/steamuser',check=True)
    native=base+'/native'
    d.shell('mkdir','-p',native)
    gmp=Path('/usr/lib/aarch64-linux-gnu/libgmp.so.10').resolve(strict=True)
    d.adb('push',str(gmp),native+'/libgmp.so.10',check=True)
    d.shell('chmod','755',native+'/libgmp.so.10')
    binary=engine+'/bin/wine'
    assert d.shell('ls',binary)==binary
    data['graphicsDriver']='vortek,gladio'
    data['dxwrapper']='wined3d'
    data['dxwrapperConfig']='renderer=gl'
    log=base+'/engine-output.txt'
    box=d.ROOT+'/usr/local/bin/box64'
    d.adb('shell','mv '+box+' '+box+'.original',check=True)
    subprocess.run(['cc','-static','-O2','tools/storefront-browser/wine_output.c','-o','engine-output'],check=True)
    d.adb('push','engine-output',box,check=True)
    d.shell('chown',uid,box)
    d.shell('chmod','755',box)
    options=dict(NTH_BATTLE_TRACE_PATH=log,BOX64_LOG='1',LD_LIBRARY_PATH=native+':'+d.ROOT+'/usr/lib',WINEPREFIX=prefix,WINELOADER=binary,WINESERVER=engine+'/bin/wineserver',
                 PATH=engine+'/bin:'+d.ROOT+'/usr/local/bin:'+d.ROOT+'/usr/bin',
                 BOX64_PATH=engine+'/bin:'+d.ROOT+'/usr/local/bin:'+d.ROOT+'/usr/bin',
                 WINE_SIMULATE_WRITECOPY='1', WINEFSYNC='0',WINEESYNC='0',WINEDEBUG='-all,err+module')
    data['envVars']=(data.get('envVars','')+' '+' '.join(k+'='+v for k,v in options.items())).strip()
    d.adb('shell','cat > '+shlex.quote(cfg),data=json.dumps(data).encode(),check=True)
    print('Prepared a separate runtime and private prefix. Original drive:',src,flush=True)
    return original


def extra(d,drive,dest):
    base=d.DATA+'/files/battle-engine-test'
    (dest/'engine-tail.txt').write_text(d.shell('tail','-1600',base+'/engine-output.txt'))
    (dest/'engine-errors.txt').write_text(d.shell('grep','-Ei','could not|unhandled|not found|cannot|error|failed|unsupported',base+'/engine-output.txt')[-100000:])
    users=base+'/prefix/drive_c/users'
    for user in ('steamuser','xuser'):
        logdir=users+'/'+user+'/AppData/Local/Battle.net/Logs'
        for f in d.shell('find',logdir,'-type','f','-name','*.log').splitlines():
            if f.startswith(logdir+'/'): (dest/(user+'-'+f.rsplit('/',1)[-1])).write_text(d.shell('tail','-180',f))
    (dest/'report-files.txt').write_text(d.shell('find',base+'/prefix/drive_c','-iname','*.txt','-o','-iname','*.dmp')[-55000:])
    (dest/'app-exit.txt').write_text(d.shell('dumpsys','activity','exit-info',d.PKG))
    (dest/'crashes.txt').write_bytes(d.adb('logcat','-b','crash','-d'))
