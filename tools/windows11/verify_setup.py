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
    im=Image.open(io.BytesIO(data)).convert("RGB")
    # Windows PE uses a purple guest desktop. Restrict OCR to the guest when it is
    # present so Android's Keyboard button cannot be mistaken for the next page.
    thumb=im.resize((im.width//4,im.height//4),Image.Resampling.NEAREST)
    pix=thumb.load()
    points=[(x,y) for y in range(thumb.height) for x in range(thumb.width)
            if pix[x,y]==(24,0,82)]
    ox=oy=0
    if len(points)>400:
        ox=min(x for x,y in points)*4; oy=min(y for x,y in points)*4
        right=min(im.width,4*(1+max(x for x,y in points)))
        bottom=min(im.height,4*(1+max(y for x,y in points)))
        im=im.crop((ox,oy,right,bottom))
    scale=2
    ocr=io.BytesIO()
    im.resize((im.width*scale,im.height*scale),Image.Resampling.LANCZOS).save(ocr,format="PNG")
    result=subprocess.run(['tesseract','stdin','stdout','--psm','11','tsv'],input=ocr.getvalue(),capture_output=True,check=True)
    words=[]
    for line in result.stdout.decode().splitlines()[1:]:
        a=line.split('\t',11)
        if len(a)==12 and a[11].strip():
            x,y,w,h=map(int,a[6:10]); words.append((a[11],(ox+x//scale,oy+y//scale,w//scale,h//scale)))
    return data,words

def clickword(words, wanted):
    for s,(x,y,w,h) in words:
        if s.strip('>.:').lower()==wanted:
            d.shell('input','tap',str(x+w//2),str(y+h//2));return True
    return False

def verify():
    d.adb('install','-r','-g','GameDesk.apk',check=True,timeout=180)
    d.home()
    def open_picker():
        if d.tap('Choose ARM64 ISO'):return True
        d.tap('Windows 11')
        return False
    assert d.wait_for(open_picker,240,1),labels()
    def select():
        if d.tap('Windows11-arm64.iso'):return True
        if d.tap('Downloads'):return False
        for n in dump():
            if n.get('content-desc') in ('Show roots','Show navigation drawer'):
                x,y,r,b=map(int,re.findall(r'\d+',n.get('bounds')))
                d.shell('input','tap',str((r+x)//2),str((y+b)//2));break
        return False
    assert d.wait_for(select,65,1),labels()
    use_defaults = os.environ.get('SETUP_US') == '1'
    if use_defaults:
        assert d.wait_for(lambda: any('offline' in v for v in labels()), 150, 1), labels()
        for label in ('Close', 'Close'):
            assert d.tap(label), labels()
        time.sleep(3)
        d.home()
        assert d.wait_for(lambda: d.tap('Windows 11'), 120, 1), labels()
        assert d.wait_for(lambda: d.tap('Start Setup with English (US)'), 60, 1), labels()
        assert d.wait_for(lambda: 'Windows Setup · English (US) · offline' in labels(), 150, 1), labels()
    smoke = os.environ.get('FIRMWARE_ONLY') == '1'
    deadline=time.monotonic()+(120 if smoke else 540 if use_defaults else 1000);last='';clicked=False;before=''
    while time.monotonic()<deadline:
        data,words=screen();txt=' '.join(w[0] for w in words).lower()
        (out/'latest.png').write_bytes(data)
        if txt!=last:print('Display:',txt[:400],flush=True);last=txt
        if smoke and any(term in txt for term in ('uefi shell','boot manager','edk ii','interactive shell','bdsdxe','start pxe','boot maintenance')):
            print('Guest firmware displayed inside the Android app.',flush=True);return
        if 'press any key' in txt:d.tap('Space')
        if 'windows 11' in txt and 'last boot' in txt and ('stopped' in txt or 'did not open' in txt or 'closed' in txt or 'choose another' in txt or 'exited with status' in txt):
            raise AssertionError(txt)
        if use_defaults:
            if 'license terms' in txt or 'applicable notices' in txt:
                (out/'english-setup-license.png').write_bytes(data)
                print('English (US) shelf option reached the license page with the adapter offline.', flush=True)
                return
            time.sleep(3)
            continue
        language=any(t in txt for t in ('language to install','language settings','time and currency'))
        if language and os.getenv('STOP_AT_LANGUAGE'):
            (out/'setup-language.png').write_bytes(data)
            return
        if language and (not clicked or time.monotonic()-clicked>8):
            if not clickword(words,'next'):
                # The outline and desktop edges are guest pixels. Map Microsoft's
                # 800x600 language-page button to the displayed framebuffer.
                dev=Image.open(io.BytesIO(data)).convert('RGB')
                mask=dev.convert('P',palette=Image.Palette.ADAPTIVE,colors=48).convert('RGB')
                import PIL.ImageChops as chops
                red,green,blue=mask.split()
                bg=chops.multiply(red.point(lambda p:255 if 15<p<40 else 0),
                       chops.multiply(green.point(lambda p:255 if p<8 else 0),blue.point(lambda p:255 if 60<p<100 else 0)))
                bounds=bg.getbbox()
                assert bounds,'Windows desktop edges unavailable: '+txt
                x,y,r,b=bounds
                d.shell('input','tap',str(round(x+(r-x)*662/800)),str(round(y+(b-y)*536/600)))
            (out/'setup-language.png').write_bytes(data);clicked=time.monotonic()
        elif clicked and not language and any(term in txt for term in ('keyboard settings','keyboard layout','keyboard or input','install now','select setup option','repair your')):
            (out/'setup-after-tap.png').write_bytes(data)
            print('Windows Setup advanced after Android touchscreen input.',flush=True);return
        time.sleep(4)
    raise AssertionError('Did not verify Windows Setup and tap: '+last)

if __name__=='__main__':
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
