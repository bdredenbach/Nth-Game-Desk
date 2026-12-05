"""Drive the public shelf and picker, then check a tap on Microsoft's ARM64 Setup UI."""
from pathlib import Path
import os, sys, subprocess, time, re, io
from xml.etree import ElementTree as ET
sys.path.insert(0,'tools/ea-window-test')
import android as d
from PIL import Image
out=Path('evidence');out.mkdir(exist_ok=True)
vm='/data/user/0/'+d.PKG+'/no_backup/windows11'

def dump():
    data=d.adb('exec-out','uiautomator','dump','/dev/tty',timeout=20)
    a=data.find(b'<?xml');b=data.rfind(b'</hierarchy>')
    if min(a,b)<0:return []
    return list(ET.fromstring(data[a:b+12]).iter('node'))

def labels():
    return [n.get('text','') for n in dump() if n.get('text')]

def screen():
    data=d.adb('exec-out','screencap','-p',check=True)
    result=subprocess.run(['tesseract','stdin','stdout','--psm','11','tsv'],input=data,capture_output=True,check=True)
    words=[]
    for line in result.stdout.decode().splitlines()[1:]:
        a=line.split('\t',11)
        if len(a)==12 and a[11].strip():words.append((a[11],tuple(map(int,a[6:10]))))
    return data,words

def clickword(words, wanted):
    for s,(x,y,w,h) in words:
        if s.strip('>.:').lower()==wanted:
            d.shell('input','tap',str(x+w//2),str(y+h//2));return True
    return False

def verify():
    d.adb('install','-g','GameDesk.apk',check=True,timeout=180)
    d.home()
    assert d.wait_for(lambda:d.tap('Windows 11'),240),labels()
    assert d.wait_for(lambda:d.tap('Choose ARM64 ISO'),40),labels()
    def select():
        if d.tap('Windows11-arm64.iso'):return True
        if d.tap('Downloads'):return False
        for n in dump():
            if n.get('content-desc') in ('Show roots','Show navigation drawer'):
                x,y,r,b=map(int,re.findall(r'\d+',n.get('bounds')))
                d.shell('input','tap',str((r+x)//2),str((y+b)//2));break
        return False
    assert d.wait_for(select,65,1),labels()
    smoke = os.environ.get('FIRMWARE_ONLY') == '1'
    deadline=time.monotonic()+(120 if smoke else 1000);last='';clicked=False;before=''
    while time.monotonic()<deadline:
        data,words=screen();txt=' '.join(w[0] for w in words).lower()
        (out/'latest.png').write_bytes(data)
        if txt!=last:print('Display:',txt[:400],flush=True);last=txt
        if smoke and any(term in txt for term in ('uefi shell','boot manager','edk ii','interactive shell','bdsdxe','start pxe','boot maintenance')):
            print('Guest firmware displayed inside the Android app.',flush=True);return
        if 'press any key' in txt:d.tap('Space')
        if 'windows 11' in txt and 'last boot' in txt and ('stopped' in txt or 'did not open' in txt or 'closed' in txt or 'choose another' in txt or 'exited with status' in txt):
            raise AssertionError(txt)
        if not clicked and ('language to install' in txt or 'language settings' in txt or 'time and currency' in txt):
            if not clickword(words,'next'):
                # Some Android densities make the small button text hard to OCR.
                # Use the actual framebuffer bounds only after reading Microsoft's language page.
                nodes=dump()
                views=[n for n in nodes if n.get('class','').endswith('VmScreen') or n.get('class')=='android.view.View']
                bounds=[tuple(map(int,re.findall(r'\d+',n.get('bounds')))) for n in views]
                bounds=[r for r in bounds if len(r)==4 and (r[2]-r[0])*(r[3]-r[1])>50000]
                assert bounds,'Guest framebuffer bounds missing: '+txt
                x,y,r,b=max(bounds,key=lambda z:(z[2]-z[0])*(z[3]-z[1]))
                scale=min((r-x)/800,(b-y)/600)
                d.shell('input','tap',str(int((x+r)/2+(662-400)*scale)),str(int((y+b)/2+(536-300)*scale)))
            (out/'setup-language.png').write_bytes(data);clicked=True;before=txt
        elif clicked and txt!=before and any(token in txt for token in ('keyboard settings','keyboard layout','install now','repair your','install windows','setup option','keyboar')):
            (out/'setup-after-tap.png').write_bytes(data)
            print('Windows Setup advanced after Android touchscreen input.',flush=True);return
        time.sleep(4)
    raise AssertionError('Did not verify Windows Setup and tap: '+last)

try:verify()
finally:
    (out/'ui.txt').write_text(str(labels()))
    (out/'guest-log.txt').write_text(d.shell('run-as',d.PKG,'cat',vm+'/last-boot.txt'))
    (out/'firmware-tail.txt').write_text(d.shell('run-as',d.PKG,'tail','-c','5000',vm+'/firmware.log'))
    (out/'disk.txt').write_text(d.shell('run-as',d.PKG,'ls','-lsh',vm))
    procs = d.shell('ps','-A','-o','USER,PID,NAME,ARGS')
    (out/'vm-processes.txt').write_text('\n'.join(line for line in procs.splitlines()
             if 'libwin11' in line or 'com.nthwinpc' in line))
    (out/'crashes.txt').write_bytes(d.adb('logcat','-b','crash','-d','-t','160'))
    (out/'logcat.txt').write_bytes(d.adb('logcat','-d','-t','450'))
    (out/'end.png').write_bytes(d.adb('exec-out','screencap','-p'))
