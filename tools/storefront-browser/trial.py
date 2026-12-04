"""Try one renderer on a disposable emulator with a fresh Blizzard install."""
import json
import os
import re
import shlex
import struct
import subprocess
import time
from pathlib import Path


def configure(d, cfg, drive, mode, store='battle'):
    raw = d.adb('exec-out', 'cat', cfg)
    settings = json.loads(raw)
    settings['graphicsDriver'] = 'vortek,gladio'
    settings['dxwrapper'] = 'dxvk' if mode == 'dxvk' else 'wined3d'
    settings.pop('dxwrapperConfig', None)
    base = drive + ('/Program Files (x86)/Battle.net' if store=='battle' else '/Program Files (x86)/Ubisoft/Ubisoft Game Launcher')
    files = d.shell('find','-L',base,'-type','f').splitlines()
    print('Client files',len(files),files[:2],flush=True)
    images = {}
    for f in files:
        if not (f.lower().endswith('.exe') or f.lower().endswith('/libcef.dll')): continue
        head = d.adb('shell','-T','head -c 2048 '+shlex.quote(f))
        if head[:2] != b'MZ': continue
        pe = struct.unpack_from('<I',head,60)[0]
        if len(head)<pe+6 or head[pe:pe+4]!=b'PE\0\0': continue
        machine = struct.unpack_from('<H',head,pe+4)[0]
        arch = {0x8664:'x64',0x14c:'x86'}.get(machine)
        print('PE',f[len(base):],arch,flush=True)
        if arch: images.setdefault(f.rsplit('/',1)[0],set()).add(arch)
    if mode == 'angle-d3d11':
        config=drive+'/users/xuser/AppData/Roaming/Battle.net/Battle.net.config'
        data=json.loads(d.shell('cat',config))
        data.setdefault('Client',{})['HardwareAcceleration']='true'
        d.adb('shell','cat > '+shlex.quote(config),data=json.dumps(data).encode(),check=True)
    if mode == 'mesa-local':
        assert images, 'No verified client PE architectures'
        linked=0
        subprocess.run(['curl','-fsSL','--retry','3','https://github.com/pal1000/mesa-dist-win/releases/download/26.3.1/mesa3d-26.3.1-release-msvc.7z','-o','mesa.7z'],check=True)
        subprocess.run(['sha256sum','-c','-'],input=b'64e84cf13d67dd354640bf443ed0445e6a83afd06a5729f0750b3744d633b3f1  mesa.7z\n',check=True)
        subprocess.run(['7z','x','-y','-omesa','mesa.7z','x*/opengl32.dll','x*/libgallium_wgl.dll'],check=True)
        for folder,archs in images.items():
            if len(archs)!=1: continue
            arch=next(iter(archs))
            for name in ('opengl32.dll','libgallium_wgl.dll'):
                path=folder+'/'+name
                if path in files: continue
                d.adb('push','mesa/'+arch+'/'+name,path,check=True,timeout=90)
                linked+=1
        assert linked, 'Mesa was not installed for any client executables'
        settings['envVars'] = (settings.get('envVars','')+' GALLIUM_DRIVER=llvmpipe LIBGL_ALWAYS_SOFTWARE=1 LP_NUM_THREADS=2 WINEDLLOVERRIDES=opengl32=n,b QT_OPENGL=desktop QSG_RENDER_LOOP=basic').strip()
    # Capture guest stderr on the disposable fixture, including the child browser's exit reason.
    binary=d.ROOT+'/usr/local/bin/box64'
    diagnostic=d.DATA+'/files/battle-wine.log'
    assert d.shell('test','-x',binary)=='' and d.shell('ls',binary)==binary
    uid=d.shell('stat','-c','%u:%g',binary)
    assert re.fullmatch(r'\d+:\d+',uid)
    d.shell('mv',binary,binary+'.original')
    subprocess.run(['cc','-static','-O2','-Wall','-Wextra','tools/storefront-browser/wine_output.c','-o','wine-output'],check=True)
    d.adb('push','wine-output',binary,check=True)
    d.shell('chown',uid,binary)
    d.shell('chmod','755',binary)
    options=' NTH_BATTLE_TRACE_PATH='+diagnostic+' WINEDEBUG=-all,+process,+seh,err+module BOX64_LOG=1'
    if mode=='conservative':
        options+=' BOX64_DYNAREC_STRONGMEM=2 BOX64_DYNAREC_BIGBLOCK=0 BOX64_DYNAREC_CALLRET=0 WINEESYNC=0'
    settings['envVars']=(settings.get('envVars','')+options).strip()
    d.adb('shell','cat > '+shlex.quote(cfg),data=json.dumps(settings).encode(),check=True)
    return raw


def extra(d, drive, out):
    path=d.DATA+'/files/battle-wine.log'
    # Windows programs use exceptions for ordinary control flow. Keep events about
    # terminating processes and missing modules as well as the end of the session.
    excerpt=d.shell('grep','-Ei','unhandled|fatal|unimplemented|terminate.process|exit_process|c000001d|c0000135|assertion failed|failed to (load|initialize)|illegal instruction|SIGSEGV|SIGILL|browser subprocess',path)
    (out/'wine-exit-events.log').write_text(excerpt[-380000:])
    (out/'wine-tail.log').write_text(d.shell('tail','-2000',path))
    (out/'wine-log-size.txt').write_text(d.shell('ls','-l',path))
    log=d.adb('logcat','-b','crash','-d').decode(errors='replace')
    (out/'android-crashes.txt').write_text(log)
    base=drive+'/users/xuser/AppData/Local/Battle.net/Logs'
    for folder in [base,drive+'/Program Files (x86)/Ubisoft/Ubisoft Game Launcher/logs']:
        for f in d.shell('find',folder,'-iname','*.log','-o','-iname','*.txt').splitlines():
            if not f.startswith(folder+'/'): continue
            (out/f.rsplit('/',1)[-1]).write_text(d.shell('tail','-180',f))
    (out/'exit-history.txt').write_text(d.shell('dumpsys','activity','exit-info',d.PKG))
    (out/'window.txt').write_text(d.shell('dumpsys','window','windows'))
    print('Native crash during trial:',bool(re.search('Fatal signal|signal 11',log)),flush=True)
