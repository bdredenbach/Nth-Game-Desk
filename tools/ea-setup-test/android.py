"""Exercise the same shelf buttons used on the Pixel, including an update over a populated drive."""
import importlib.util
import os
import re
import sys
from pathlib import Path

spec = importlib.util.spec_from_file_location('device', 'tools/ea-window-test/android.py')
d = importlib.util.module_from_spec(spec)
spec.loader.exec_module(d)
out = Path('evidence')
out.mkdir(exist_ok=True)
prior = os.environ['EA_TEST'] == 'previous'
cfg = None

def winetricks():
    assert d.wait_for(lambda: d.tap('Winetricks'), 60)
    assert d.wait_for(lambda: d.tap('Install or repair'), 60)
    assert d.wait_for(lambda: 'Winetricks completed Visual C++ setup.' in report(), 360)
    print('Visual C++ setup completed via shelf', flush=True)

def report():
    return d.shell('cat', d.DATA+'/shared_prefs/last-runs.xml')

def evidence():
    (out/'last-run.xml').write_text(report())
    (out/'screen.png').write_bytes(d.adb('exec-out','screencap','-p'))
    (out/'ui.xml').write_bytes(d.adb('exec-out','uiautomator','dump','/dev/tty'))
    d.adb('pull', d.DATA+'/files/winetricks-last.log', str(out/'winetricks.log'))
    if cfg:
        drive=cfg.rsplit('/',1)[0]+'/.wine/drive_c'
        folder=drive+'/windows/temp'
        for name in d.shell('ls',folder).splitlines():
            if re.fullmatch(r'EA_app_setup[A-Za-z0-9_.-]*\.log',name,re.I):
                d.adb('pull',folder+'/'+name,str(out/name))
    (out/'device.txt').write_text(d.shell('getprop','ro.build.version.release')+' '+d.shell('getprop','ro.product.cpu.abi'))
    (out/'logcat.txt').write_bytes(d.adb('logcat','-d','-t','300'))
    print('Last run:',report()[-3600:], flush=True)

def run():
    global cfg
    d.adb('root'); d.adb('connect','127.0.0.1:5555'); d.adb('wait-for-device',check=True)
    d.shell('settings','put','secure','immersive_mode_confirmations','confirmed')
    d.shell('input','keyevent','82')
    d.adb('install','-g', 'GameDesk.apk' if prior else 'Update.apk',check=True,timeout=180)
    d.home()
    assert d.wait_for(lambda:d.shell('ls',d.ROOT+'/.winlator/.rfs_version')==d.ROOT+'/.winlator/.rfs_version',240)
    if prior:
        winetricks()
        d.adb('install','-r','-g','Update.apk',check=True,timeout=180)
        d.home()
    else:
        winetricks()
    assert 'versionName=0.1.50' in d.shell('dumpsys','package',d.PKG)
    cfg = next(p for p in d.shell('find',d.ROOT+'/home','-name','.container').splitlines()
               if re.search(r'/xuser-\d+/\.container$',p))
    assert d.wait_for(lambda:d.tap('EA'),60)
    assert d.wait_for(lambda:d.tap('Install EA app'),90)
    print('EA install selected from shelf', flush=True)
    def completed():
        r=report()
        if 'EA setup did not finish' in r: raise RuntimeError(r[-1300:])
        return 'EA setup finished. Open EA Launcher from the shelf.' in r
    assert d.wait_for(completed,520,4), 'EA installer timed out'
    drive=cfg.rsplit('/',1)[0]+'/.wine/drive_c'
    assert d.shell('find',drive+'/Program Files','-name','EADesktop.exe').endswith('/EADesktop.exe')
    installer_log=d.shell('cat',drive+'/windows/temp/EA_app_setup.log')
    assert re.search(r'Apply complete, result: 0x0\b',installer_log)
    print('Official EA bootstrapper confirmed a successful install.',flush=True)
    assert d.wait_for(lambda:d.tap('EA'),60)
    assert d.wait_for(lambda:d.tap('Open EA Launcher'),60)
    def signin():
        import subprocess
        png=out/'signin.png'
        png.write_bytes(d.adb('exec-out','screencap','-p'))
        text=subprocess.check_output(['tesseract',str(png),'stdout','--psm','11'],stderr=subprocess.DEVNULL,text=True).lower()
        return 'email or ea id' in text and 'phone number' in text
    assert d.wait_for(signin,160,6), 'EA sign-in controls did not render'
    print('EA email and phone sign-in controls rendered.',flush=True)

try:
    run()
finally:
    evidence()
