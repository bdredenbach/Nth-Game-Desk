"""Exercise the Ubisoft shelf entry on a disposable signed Android upgrade."""
import csv
import importlib.util
import io
import re
import subprocess
import time
from pathlib import Path

from PIL import Image, ImageFilter, ImageOps

spec = importlib.util.spec_from_file_location('device', 'tools/ea-window-test/android.py')
d = importlib.util.module_from_spec(spec)
spec.loader.exec_module(d)
out = Path('evidence')
out.mkdir(exist_ok=True)
drive_file = out/'drive.txt'
package = d.DATA + '/files/game-library/Ubisoft Setup/UbisoftConnectInstaller.exe'
expected_dir = '/Program Files (x86)/Ubisoft/Ubisoft Game Launcher'


def report():
    return d.shell('cat', d.DATA+'/shared_prefs/last-runs.xml')


def screenshot(name):
    png = d.adb('exec-out','screencap','-p')
    (out/name).write_bytes(png)
    return png


def words(png):
    image = Image.open(io.BytesIO(png)).convert('L')
    image = ImageOps.autocontrast(image).resize((image.width*2, image.height*2))
    data = io.BytesIO()
    image.save(data, format='PNG')
    raw = subprocess.check_output(['tesseract','stdin','stdout','--psm','11','tsv'],
                                 input=data.getvalue(), stderr=subprocess.DEVNULL).decode()
    return [w for w in csv.DictReader(io.StringIO(raw), delimiter='\t') if w['text'].strip()]


def click(x, y):
    d.shell('input','mouse','swipe',str(x-8),str(y),str(x),str(y),'200')
    d.shell('input','touchscreen','tap',str(x),str(y))


def prepare():
    d.adb('root'); d.adb('connect','127.0.0.1:5555'); d.adb('wait-for-device',check=True)
    d.shell('settings','put','secure','immersive_mode_confirmations','confirmed')
    d.shell('input','keyevent','82')
    d.adb('install','-g','GameDesk.apk',check=True,timeout=180)
    d.home()
    assert d.wait_for(lambda:'Windows runtimes installed on the Nth Games drive.' in report(),600,6)
    before = report()
    cfg = next(p for p in d.shell('find',d.ROOT+'/home','-name','.container').splitlines() if re.search('/xuser-[0-9]+/.container$',p))
    drive = cfg.rsplit('/',1)[0]+'/.wine/drive_c'
    drive_file.write_text(drive)
    d.adb('install','-r','-g','Update.apk',check=True,timeout=180)
    d.home()
    assert report()==before and 'versionName=0.1.54' in d.shell('dumpsys','package',d.PKG)
    tree = d.adb('exec-out','uiautomator','dump','/dev/tty').decode()
    for label in ('Import game','Steam','GOG','Epic','EA','Battle','Ubisoft'):
        assert 'text="'+label+'"' in tree,label
    screenshot('shelf.png')
    assert d.tap('Ubisoft') and d.wait_for(lambda:d.tap('Install Ubisoft Connect'),40)
    assert d.wait_for(lambda:d.shell('ls',package)==package,180,2), 'Ubisoft download did not finish'
    checksum = d.shell('sha256sum',package).split()[0]
    assert re.fullmatch(r'[0-9a-f]{64}',checksum)
    assert checksum in d.shell('cat',d.DATA+'/shared_prefs/ubisoft-connect.xml')
    print('On-device installer SHA256:', checksum, flush=True)


def install():
    folder = drive_file.read_text()+expected_dir
    seen = set()
    finished = False
    def step():
        nonlocal finished
        png = screenshot('wizard-current.png')
        labels = words(png)
        text = ' '.join(w['text'] for w in labels)
        simple = text.casefold()
        if text and text not in seen:
            print('Wizard:',text[:650], flush=True)
            if len(seen)<15:
                (out/('wizard-%02d.png' % len(seen))).write_bytes(png)
            seen.add(text)
        processes = d.shell('ps','-A','-o','ARGS').lower()
        exists = d.shell('ls',folder+'/UbisoftConnect.exe') == folder+'/UbisoftConnect.exe'
        if exists and (finished or ('ubisoftconnectinstaller.exe' not in processes and
                                    d.shell('ls',folder+'/upc.exe') == folder+'/upc.exe')):
            return True
        # The main NSIS pages share a bottom action row. Text such as "I Accept"
        # also appears inside the agreement, where clicking it does nothing.
        im = Image.open(io.BytesIO(png)).convert('L')
        box = im.point(lambda p: 255 if p>110 else 0).filter(ImageFilter.MinFilter(9)).getbbox()
        if box:
            left, top, right, bottom = box
            footer = [w for w in labels if int(w['top'])//2 > bottom - (right-left)*.075]
            for w in reversed(footer):
                label = w['text'].casefold().strip('<>«»:._|[]() ')
                if label in {'next','agree','accept','install','finish','ok','close'}:
                    click((int(w['left'])+int(w['width'])//2)//2,
                          (int(w['top'])+int(w['height'])//2)//2)
                    finished = label=='finish' and exists
                    return False
            # Standard MUI page with a primary action immediately to the left of Cancel.
            if any(s in simple for s in ('license agreement','install location','destination folder','completing','installation complete')):
                click(round(right - .277*(right-left)), round(bottom - .046*(right-left)))
            elif 'anguage' in simple:
                d.shell('input','keyevent','KEYCODE_ENTER')
        return False
    assert d.wait_for(step,275,3), 'Ubisoft wizard did not finish installing its client'
    time.sleep(4)
    assert d.shell('ls',folder+'/upc.exe')==folder+'/upc.exe'
    assert d.shell('ls',folder+'/UbisoftConnect.exe')==folder+'/UbisoftConnect.exe'
    print('Ubisoft Windows launcher and desktop client were installed.',flush=True)


def reopen():
    d.home()
    assert d.wait_for(lambda:d.tap('Ubisoft'),35)
    assert d.wait_for(lambda:d.tap('Open Ubisoft Connect'),35)
    def launched():
        focus=d.shell('dumpsys','window')
        if 'Requested UbisoftConnect.exe' not in report() or not re.search(r'mCurrentFocus=.*XServerDisplayActivity',focus):
            return False
        procs=d.shell('ps','-A','-o','NAME').lower().splitlines()
        return any(p.strip() in ('ubisoftconnect.exe','upc.exe','ubisoftconnect.ex','ubisoftgamelauncher.exe') for p in procs)
    assert d.wait_for(launched,95,1), 'Installed Ubisoft Connect process was not observed on reopen'
    print('Open Ubisoft Connect started the installed Windows client.', flush=True)
    last = None
    def account():
        nonlocal last
        labels = words(screenshot('reopened.png'))
        text=' '.join(w['text'] for w in labels).casefold()
        if text != last:
            print('Client:', text[:650],flush=True)
            last=text
        return 'password' in text and ('email' in text or 'e-mail' in text) and ('log in' in text or 'sign in' in text or 'login' in text)
    result='visible' if d.wait_for(account,90,4) else 'not confirmed'
    (out/'account-form.txt').write_text(result+'\n')
    print('Ubisoft account form:',result,flush=True)


def evidence():
    (out/'last-run.xml').write_text(report())
    (out/'processes.txt').write_text(d.shell('ps','-A','-o','NAME,PID,PPID'))
    screenshot('last-screen.png')
    if drive_file.exists():
        folder=drive_file.read_text()+expected_dir
        (out/'client-files.txt').write_text(d.shell('ls','-l',folder))
        logdir=folder+'/logs'
        for name in ('launcher_log.txt','upc_log.txt','cef_log.txt','service_log.txt'):
            if d.shell('ls',logdir+'/'+name)==logdir+'/'+name:
                (out/name).write_text(d.shell('tail','-90',logdir+'/'+name))


if __name__=='__main__':
    import sys
    {'prepare':prepare,'install':install,'reopen':reopen,'evidence':evidence}[sys.argv[1]]()
