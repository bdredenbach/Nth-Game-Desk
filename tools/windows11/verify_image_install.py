"""Exercise the image installer and first disk boot in the disposable ARM64 Android guest."""
import io
import subprocess
import sys
import time
from PIL import Image
from verify_setup import d, labels, out, vm, screen

def tap(label):
    assert d.wait_for(lambda: d.tap(label), 60, 1), (label, labels())

def capture(tag):
    data = d.adb('exec-out', 'screencap', '-p')
    (out/(tag+'.png')).write_bytes(data)
    img = Image.open(io.BytesIO(data)).convert('RGB')
    buf=io.BytesIO()
    img.resize((img.width*2,img.height*2)).save(buf,format='PNG')
    result = subprocess.run(['tesseract','stdin','stdout','--psm','6'],input=buf.getvalue(),capture_output=True)
    text=result.stdout.decode(errors='replace').lower()
    (out/(tag+'.txt')).write_text(text)
    return ' '.join(text.split())

def wait(tag, terms, seconds, every=4):
    end=time.monotonic()+seconds
    last=None
    while time.monotonic()<end:
        text=capture(tag)
        if text!=last:
            print(tag, text[-640:],flush=True)
            last=text
        if 'press any key to boot from' in text: d.tap('Space')
        if any(s in text for s in terms):return text
        if tag in ('winpe','prompt','first-boot','image-ready','copying','oobe'):
            data, words = screen()
            guest = ' '.join(w.lower() for w,_ in words)
            if any(s in guest for s in terms):
                (out/(tag+'.png')).write_bytes(data)
                (out/(tag+'.txt')).write_text(guest)
                return guest
        if any(s in text for s in ['image installation stopped','could not verify a blank','could not find a windows installation','required temporary drive letters']):
            raise AssertionError(text)
        time.sleep(every)
    raise AssertionError((tag,last))

def image_tool(label):
    tap('Image installer')
    tap(label)

def run(stage):
    if stage=='open':
        d.home()
        def enter_image_shelf():
            if d.tap('Install Windows from image'):
                return True
            if 'PC games' in labels():
                d.tap('Windows 11')
            return False
        assert d.wait_for(enter_image_shelf,240,1),labels()
        tap('Start image installer')
        assert d.wait_for(lambda:any('When Windows Setup appears' in x for x in labels()), 130, 1), labels()
        # Locate the WinPE desktop first. The Android status itself also says Windows Setup.
        wait('winpe', ['windows 11 setup','microsoft','legal','support'], 440)
        image_tool('Open command prompt')
        wait('prompt',['cmd.exe','sources>','sources >','icrosoft windows [version'],90)
        image_tool('Run installer at prompt')
        wait('editions',['image index','index [1','index [l','index [i'],180)
        return
    if stage=='apply':
        tap('Enter')
        wait('confirm',['to continue','type install and','press enter to'],130)
        image_tool('Confirm selected edition')
        tap('Install')
        wait('copying',['applying windows','applying image','windows image ready'],150)
        return
    if stage=='progress':
        time.sleep(270)
        capture('progress')
        blocks=d.shell('run-as',d.PKG,'du','-h',vm+'/image-install/windows.raw')
        (out/'progress-disk.txt').write_text(blocks)
        return
    if stage=='ready':
        wait('image-ready',['image ready','image is already installed','boot image-installed windows','close this vm and choose'],3000,15)
        return
    if stage=='boot':
        d.shell('input','keyevent','4');tap('Close')
        time.sleep(4)
        d.home();tap('Windows 11');tap('Boot image-installed Windows')
        wait('first-boot',['country or region','getting ready','getting devices','just a moment','keyboard layout',
            'why did my pc restart','is this the right','getting things ready','please keep your computer on',
            'select your region','start over','select your country'],850)
        return
    if stage=='oobe':
        wait('oobe',['country or region','keyboard layout','right country','select your region',
              'select your country','connect you to a network','license agreement','license terms',
              'right keyboard','second keyboard','let’s connect',"let's connect"],1100,12)
        return
    raise ValueError(stage)

if __name__=='__main__':
    try: run(sys.argv[1])
    finally:
        (out/('image-'+sys.argv[1]+'-boot.txt')).write_text(d.shell('run-as',d.PKG,'cat',vm+'/image-install/last-boot.txt'))
