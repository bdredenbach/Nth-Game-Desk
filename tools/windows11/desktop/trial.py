"""Prove a Windows desktop with visible guest output and a real shell interaction."""
import io
import os
from pathlib import Path
import socket
import subprocess
import sys
import time
from PIL import Image
sys.path.insert(0,'tools/windows11')
from verify_setup import d, labels, out
from verify_image_install import tap

base=Path(os.environ['RUNNER_TEMP'])/'redroid-data'
home=next(p for p in (base/x/d.PKG/'no_backup/windows11/image-install' for x in ('data','user/0')) if p.is_dir())

def monitor(command):
    directory=os.open(home,os.O_RDONLY)
    try:
        with socket.socket(socket.AF_UNIX) as client:
            client.settimeout(20)
            client.connect('/proc/self/fd/'+str(directory)+'/monitor.sock')
            def reply():
                result=b''
                while not result.endswith(b'(qemu) '):
                    block=client.recv(4096)
                    if not block: raise EOFError('monitor closed')
                    result+=block
                return result.decode(errors='replace')
            reply()
            client.sendall((command+'\n').encode())
            return reply()
    finally:
        os.close(directory)

def key(name):
    monitor('sendkey '+name+' 65')
    time.sleep(.15)

def capture(tag):
    source=home/'desktop-probe.ppm'
    monitor('screendump desktop-probe.ppm')
    with Image.open(source) as img:
        img.save(out/(tag+'.png'))
        small=img.convert('L')
        small.thumbnail((200,150))
        spread=small.getextrema()
        if spread[1]-spread[0]<8: return '[uniform screen]'
        memory=io.BytesIO()
        img.save(memory,format='PNG')
    result=subprocess.run(['tesseract','stdin','stdout','--psm','11'],input=memory.getvalue(),stdout=subprocess.PIPE,stderr=subprocess.DEVNULL)
    return ' '.join(result.stdout.decode(errors='replace').lower().split())

def visible(tag,words,seconds):
    until=time.monotonic()+seconds
    while time.monotonic()<until:
        try: text=capture(tag)
        except (OSError,EOFError):
            time.sleep(4)
            continue
        if 'press any key to boot from' in text:
            key('spc')
        if any(w in text for w in words):
            return True
        time.sleep(6)
    return False

def shelf():
    d.home()
    def ready():
        current=labels()
        if 'Guided Windows install' in current or 'Start Windows' in current: return True
        if 'PC games' in current: d.tap('Windows 11')
        return False
    assert d.wait_for(ready,200,1),labels()

def efi():
    shelf()
    tap('Install Windows from image')
    tap('Start image installer')
    assert visible('winpe',['windows 11 setup','select language','language settings','keyboard settings'],600),labels()
    tap('Image installer');tap('Open command prompt')
    assert visible('winpe-prompt',['cmd.exe','sources>','sources >','microsoft windows [version'],150)
    tap('Image installer');tap('Run installer at prompt')
    helper=home/'image-tools-v3.img'
    def result():
        p=subprocess.run(['mtype','-i',helper,'::EFILOG.TXT'],capture_output=True)
        log=p.stdout.decode(errors='replace')
        if 'FAILED' in log:raise RuntimeError(log)
        return log if 'READY' in log else None
    log=d.wait_for(result,240,2)
    assert log,'The Windows EFI boot-file preparation did not finish'
    (out/'efi.txt').write_text(log)
    assert d.wait_for(lambda: not live(),120,2),'Waiting for WinPE shutdown'

def live():
    try:
        return 'VM status:' in monitor('info status')
    except (OSError,EOFError):
        return False

def boot():
    # Match the normal shelf registration after BCDBoot succeeds on a new drive.
    assert 'READY' in (out/'efi.txt').read_text()
    d.adb('shell','run-as',d.PKG,'touch','no_backup/windows11/image-install/guided-installed',check=True)
    shelf()
    tap('Start Windows')
    assert d.wait_for(live,120,2)
    assert 'setup.iso' not in monitor('info block'), 'Desktop test must boot the installed disk alone'

def shell_test():
    # Win+R is handled by Explorer. Seeing the Run dialog and opening winver proves
    # that the shell can accept input, independently of the Android toolbar or wallpaper.
    key('meta_l-r')
    if not visible('run-dialog',['type the name','type the nam','program, folder','open:'],28):
        return False
    for c in 'winver':key(c)
    key('ret')
    if not visible('windows-version',['about windows','operating system and its user interface','os build','microsoft software license terms'],80):
        return False
    android=d.adb('exec-out','screencap','-p',check=True)
    (out/'windows-version-android.png').write_bytes(android)
    key('alt-f4')
    time.sleep(5)
    capture('windows-desktop')
    (out/'windows-desktop-android.png').write_bytes(d.adb('exec-out','screencap','-p',check=True))
    (out/'desktop-verified.txt').write_text('Windows Explorer opened Run and winver via guest keyboard input on the installed NVMe drive.\n')
    return True

def observe(seconds):
    if (out/'desktop-verified.txt').exists():return
    end=time.monotonic()+seconds
    last=None
    while time.monotonic()<end:
        text=capture('current')
        with (out/'timeline.txt').open('a') as log:
            log.write(time.strftime('%H:%M:%SZ',time.gmtime())+' '+text[:500]+'\n')
        if text!=last: print('Display:',text[:300],flush=True);last=text
        # Positive UI clues or a blank frame can both accompany a finished sign-in.
        if not any(x in text for x in ('tianocore','boot manager','starting services','getting ready','getting devices','working on updates','just a moment','please wait','preparing windows','welcome')):
            if shell_test():return
        time.sleep(25)

if sys.argv[1]=='efi':efi()
elif sys.argv[1]=='boot':boot()
elif sys.argv[1]=='observe':observe(int(sys.argv[2]))
else:raise ValueError(sys.argv[1])
