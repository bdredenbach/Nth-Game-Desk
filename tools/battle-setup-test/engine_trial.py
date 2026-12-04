"""Install the signed update over a prepared drive and exercise Battle.net from the shelf."""
import sys, os
sys.path.insert(0, "tools/battle-engine-trial")
from trial import configure, extra
import csv
import importlib.util
import io
from pathlib import Path
import re
import subprocess
import time
from PIL import Image

spec = importlib.util.spec_from_file_location('device', 'tools/ea-window-test/android.py')
d = importlib.util.module_from_spec(spec)
spec.loader.exec_module(d)
out = Path('evidence')
out.mkdir(exist_ok=True)
expected = 'f4643a2086c0cecb1ab68cc601bf38c1a0a6f7ef5914ad03375cc9449385bec6'
drive = None


def screen(name):
    png = d.adb('exec-out', 'screencap', '-p')
    (out/(name+'.png')).write_bytes(png)
    def words(data):
        tsv = subprocess.check_output(['tesseract','stdin','stdout','--psm','11','tsv'],
                                      input=data, stderr=subprocess.DEVNULL).decode()
        return [w for w in csv.DictReader(io.StringIO(tsv), delimiter='\t') if w['text'].strip()]

    labels = words(png)
    # Blizzard draws white lettering on bright blue. Isolate the lettering so the
    # language and install buttons are recognized along with the surrounding dialog.
    img = Image.open(io.BytesIO(png)).convert('L').point(lambda p: 0 if p > 150 else 255)
    upscaled = img.resize((img.width*2, img.height*2))
    encoded = io.BytesIO()
    upscaled.save(encoded, 'PNG')
    for word in words(encoded.getvalue()):
        if word['text'].casefold().strip('>:.') in ('continue','next','install','ok'):
            for key in ('left','top','width','height'):
                word[key] = int(word[key])//2
            labels.append(word)
    return labels


def click(word):
    x = int(word['left']) + int(word['width'])//2
    y = int(word['top']) + int(word['height'])//2
    d.shell('input', 'mouse', 'swipe', str(x-8), str(y), str(x), str(y), '200')
    d.shell('input','touchscreen','tap',str(x),str(y))


def report():
    return d.shell('cat',d.DATA+'/shared_prefs/last-runs.xml')


def logs():
    (out/'last-runs.xml').write_text(report())
    (out/'processes.txt').write_text(d.shell('ps','-A','-o','NAME,PID,PPID'))
    (out/'android.log').write_bytes(d.adb('logcat','-d','-t','350'))
    if drive:
        listing=d.shell('find',drive,'-iname','*battle*','-o','-iname','*agent*','-o','-iname','*.log')
        (out/'windows-files.txt').write_text(listing)
        paths=[p for p in listing.splitlines() if p.lower().endswith('.log') and ('battle' in p.lower() or 'agent' in p.lower())]
        for i,path in enumerate(sorted(paths)[-15:]):
            contents=d.shell('tail','-100',path)
            (out/('blizzard-%d.log'%i)).write_text(contents)


def run():
    global drive
    d.adb('root'); d.adb('connect','127.0.0.1:5555'); d.adb('wait-for-device',check=True)
    d.shell('settings','put','secure','immersive_mode_confirmations','confirmed')
    d.shell('input','keyevent','82')
    d.adb('install','-g','GameDesk.apk',check=True,timeout=180)
    d.home()
    assert d.wait_for(lambda:'Windows runtimes installed on the Nth Games drive.' in report(),600,6)
    cfg=next(p for p in d.shell('find',d.ROOT+'/home','-name','.container').splitlines() if re.search('/xuser-[0-9]+/.container$',p))
    drive=cfg.rsplit('/',1)[0]+'/.wine/drive_c'
    expected_version=os.getenv('GAME_DESK_VERSION','0.1.54')
    assert 'versionName='+expected_version in d.shell('dumpsys','package',d.PKG)
    screen('shelf')
    assert d.tap('Battle') and d.wait_for(lambda:d.tap('Install Battle.net'),40)
    copy=d.SHELF+'/Battle.net Setup/Battle.net-Setup.exe'
    assert d.wait_for(lambda:d.shell('sha256sum',copy).split()[0:1]==[expected],80), 'Installer checksum on the device'
    print('The Battle button prepared the exact Blizzard installer supplied for this build.',flush=True)
    path=drive+'/Program Files (x86)/Battle.net/Battle.net Launcher.exe'
    last_text=''
    seen=set()
    def installed():
        nonlocal last_text
        words=screen('setup-current')
        text=' '.join(w['text'] for w in words)
        if text != last_text:
            print('Setup screen:',text,flush=True)
            if len(seen)<24 and text not in seen:
                (out/('setup-%02d.png'%len(seen))).write_bytes((out/'setup-current.png').read_bytes())
                seen.add(text)
            last_text=text
        if d.shell('ls',path) == path:
            files = d.shell('find', drive+'/ProgramData/Battle.net/Agent', '-iname', 'Operations-*.log').splitlines()
            return any("OP_UPDATE for 'battle.net' completed" in d.shell('tail','-50',log) for log in files)
        label=text.lower()
        if re.search(r'blzbnt[a-z]*[0-9]{5,}|whoops!|something went wrong',label):
            raise RuntimeError('Blizzard installer reported '+text)
        for w in reversed(words):
            if w['text'].lower().strip('>:.') in ('continue','next','install','ok') and 'account' not in label:
                click(w)
                break
        return False
    assert d.wait_for(installed,360,5),'Blizzard setup did not install the desktop client in time'
    print('Blizzard installed its launcher and versioned desktop client.',flush=True)
    time.sleep(8)
    d.home()
    name = os.environ['PROFILE']
    (out/name).mkdir(exist_ok=True)
    if name=='candidate':
        from verify import verify
        verify(d,cfg,drive,out/name,reopen,report)
        return
    original=configure(d,cfg,drive,name)
    d.adb('logcat','-b','all','-c')
    try:
        reopen(name)
    finally:
        extra(d,drive,out/name)
        d.adb('shell','cat > '+cfg,data=original,check=True)


def reopen(name):
    if name in ('browser-cpu','in-process','private-browser','bundled-browser'):
        path=d.DATA+'/files/battle-probe.desktop'
        flag={'browser-cpu':'--disable-gpu','in-process':'--in-process-gpu','bundled-browser':'--from-launcher --disable-gpu-compositing --in-process-gpu --use-gl=swiftshader','private-browser':'--from-launcher --disable-gpu-compositing --in-process-gpu --use-gl=swiftshader'}[name]
        entry='[Desktop Entry]\nExec=wine C:/Program Files (x86)/Battle.net/Battle.net.exe\n[Extra Data]\nexecArgs='+flag+'\n'
        d.adb('shell','cat > '+path,data=entry.encode(),check=True)
        d.shell('chmod','644',path)
        cid=re.search(r'/xuser-(\d+)/',drive)[1]
        print(d.shell('am','start','-W','-n',d.DISPLAY,'--ei','container_id',cid,'--es','shortcut_path',path,'--es','nth_game_id','battle-net','--ez','nth_game','true'),flush=True)
    else:
        assert d.wait_for(lambda:d.tap('Battle'),30)
        assert d.wait_for(lambda:d.tap('Open Battle.net'),35),'Shelf did not recognize installed Battle.net'
    def desktop_started():
        if name not in ('browser-cpu','in-process','private-browser','bundled-browser') and 'Requested Battle.net Launcher.exe' not in report():
            return False
        names = d.shell('ps','-A','-o','NAME').splitlines()
        return any(name.strip().lower() == 'battle.net.exe' for name in names)
    started = bool(d.wait_for(desktop_started,40,1))
    print('Desktop process observed:', started, flush=True)
    if not started:
        print('Wine launch report:',report()[-1800:],flush=True)
        raise RuntimeError('The private runtime did not start the installed desktop client')

    def reopened():
        focus = d.shell('dumpsys', 'window')
        if not re.search(r'mCurrentFocus=.*XServerDisplayActivity', focus):
            return False
        procs=d.shell('ps','-A','-o','PID,NAME')
        flags=[]
        for line in procs.splitlines():
            cols=line.split()
            if len(cols)==2 and cols[1].lower()=='battle.net.exe' and cols[0].isdigit():
                args=d.adb('exec-out','cat','/proc/'+cols[0]+'/cmdline').split(b'\0')
                flags.append((cols[0],[x.decode(errors='replace')[:400] for x in args if x.startswith(b'--')]))
        with (out/name/'process-options.txt').open('a') as stream: print(flags,file=stream)
        with (out/name/'engines.txt').open('a') as stream:
            for row in procs.splitlines():
                cols=row.split()
                if len(cols)==2 and cols[0].isdigit() and cols[1].lower() in ('battle.net.exe','wineserver','explorer.exe','services.exe'):
                    selected=[line.split()[-1] for line in d.shell('cat','/proc/'+cols[0]+'/maps').splitlines() if line.endswith('/ntdll.so')]
                    print(cols,sorted(set(selected)),file=stream)
        words=screen(name+'/reopened')
        stamp=int(time.monotonic())
        (out/name/(str(stamp)+'.png')).write_bytes((out/name/'reopened.png').read_bytes())
        text=' '.join(w['text'] for w in words).casefold()
        print('Client screen:',text, flush=True)
        fields = ('password' in text or 'email' in text or 'phone' in text)
        action = any(word in text for word in ('log in','login','sign in','continue','create a free','create account'))
        return fields and action
    # The installer feature must finish and reopen the actual desktop process. Record
    # account-form compatibility separately, without entering any account details.
    result = 'visible' if d.wait_for(reopened,115,5) else 'not confirmed'
    if result=='visible':
        first=(out/name/'reopened.png').read_bytes()
        (out/name/'sign-in-initial.png').write_bytes(first)
        time.sleep(60)
        result='visible' if reopened() else 'disappeared'
    (out/name/'account-form.txt').write_text(result+'\n')
    print('Battle.net account form:',result,flush=True)


if __name__ == "__main__":
    try:
        run()
    finally:
        logs()
