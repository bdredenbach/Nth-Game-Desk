"""Exercise the same shelf buttons used on the Pixel, including an update over a populated drive."""
import importlib.util
import os
import re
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
    def finished():
        saved = report()
        if 'Winetricks exited with status' in saved and 'Open Winetricks' in saved:
            raise RuntimeError(saved[-1500:])
        return 'Winetricks completed Visual C++ setup.' in saved
    assert d.wait_for(finished, 360)
    print('Visual C++ setup completed via shelf', flush=True)

def report():
    return d.shell('cat', d.DATA+'/shared_prefs/last-runs.xml')

def test_retry():
    # Exercise the APK's actual wrapper in Android mksh, including the close-on-exec
    # behaviour of progress descriptors. Only the read-only Wine probe is substituted.
    import zipfile, io
    from tempfile import TemporaryDirectory
    with zipfile.ZipFile('Update.apk') as apk, zipfile.ZipFile(io.BytesIO(apk.read('assets/winetricks/runtime.zip'))) as package, TemporaryDirectory() as temp:
        path=Path(temp)
        (path/'start.sh').write_bytes(package.read('start.sh'))
        root='/data/local/tmp/test-wt-pipe'
        d.shell('mkdir','-p',root+'/prefix/drive_c')
        d.shell('touch',root+'/prefix/system.reg')
        d.adb('push',str(path/'start.sh'),root+'/start.sh',check=True)
        for second in (7,141):
            (path/'wine').write_text('#!/system/bin/sh\n'
                'if [ -f '+root+'/first ]; then exit '+str(second)+'; fi\n'
                'touch '+root+'/first\nexit 141\n')
            d.adb('push',str(path/'wine'),root+'/wine',check=True)
            d.shell('chmod','755',root+'/wine')
            d.shell('rm','-f',root+'/first')
            args=['/system/bin/sh',root+'/start.sh',root,root,root,root+'/prefix',root,root+'/log']
            import shlex
            response=d.adb('shell',shlex.join(args)+'; echo exit=$?').decode()
            assert 'exit='+str(second) in response and response.count('Retrying once')==1,response
            assert response.count('Checking the registered Microsoft x86 runtime')==2,response
    print('Android shell preserved progress and retried status 141 exactly once.',flush=True)

def evidence():
    (out/'last-run.xml').write_text(report())
    (out/'screen.png').write_bytes(d.adb('exec-out','screencap','-p'))
    (out/'ui.xml').write_bytes(d.adb('exec-out','uiautomator','dump','/dev/tty'))
    d.adb('pull', d.DATA+'/files/winetricks-last.log', str(out/'winetricks.log'))
    state = cfg or next((path for path in d.shell('find',d.ROOT+'/home','-name','.container').splitlines()
                          if re.search(r'/xuser-\d+/\.container$',path)), None)
    if state:
        drive=state.rsplit('/',1)[0]+'/.wine/drive_c'
        (out/'runtime-cache.txt').write_text(d.shell('ls','-l',drive+'/windows/temp/nth-runtimes'))
        folder=drive+'/windows/temp'
        for name in d.shell('ls',folder).splitlines():
            if name == 'nth-vc2010.log' or re.fullmatch(r'EA_app_setup[A-Za-z0-9_.-]*\.log',name,re.I):
                d.adb('pull',folder+'/'+name,str(out/name))
        for name in ('EADesktop.log','cef.log'):
            for i, path in enumerate(d.shell('find',drive,'-name',name).splitlines()):
                if path.startswith(drive+'/'):
                    (out/(str(i)+'-'+name)).write_text(d.shell('tail','-180',path))
    (out/'device.txt').write_text(d.shell('getprop','ro.build.version.release')+' '+d.shell('getprop','ro.product.cpu.abi'))
    (out/'logcat.txt').write_bytes(d.adb('logcat','-d','-t','300'))
    print('Visible UI:',(out/'ui.xml').read_text(errors='replace')[-3200:],flush=True)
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
        def provisioned():
            saved = report()
            if 'Windows setup stopped.' in saved: raise RuntimeError(saved[-2200:])
            if 'Windows runtimes installed on the Nth Games drive.' in saved: return True
            return False
        assert d.wait_for(provisioned, 600, 8), 'Initial runtime setup timed out'
    assert 'versionName=0.1.51' in d.shell('dumpsys','package',d.PKG)
    cfg = next(p for p in d.shell('find',d.ROOT+'/home','-name','.container').splitlines()
               if re.search(r'/xuser-\d+/\.container$',p))
    drive=cfg.rsplit('/',1)[0]+'/.wine/drive_c'
    assert 'EADesktop.exe' not in d.shell('find',drive+'/Program Files','-name','EADesktop.exe')
    assert 'EAappInstaller.exe' not in d.shell('find',d.SHELF,'-name','EAappInstaller.exe')
    if prior:
        assert 'nth-windows-runtimes' not in report(), 'Existing drive unexpectedly reprovisioned'
    else:
        prefix=cfg.rsplit('/',1)[0]+'/.wine'
        reg='\n'.join(d.shell('cat',prefix+'/'+hive) for hive in ('system.reg','user.reg','userdef.reg'))
        names=[line for line in reg.splitlines() if re.match(r'"(?:DisplayName|ProductName)"=',line,re.I)]
        print('Registered products:', sorted(set(names)),flush=True)
        # Wine records user-scope MSI installs under the current user's registry hive.
        reg='\n'.join(names)
        for name in ('Wine Gecko (32-bit)', 'Wine Gecko (64-bit)', 'Wine Mono Runtime',
                     'Wine Mono Windows Support', 'Microsoft Visual C++ 2010  x86 Redistributable'):
            assert name.lower() in reg.lower(), 'Missing registration: '+name
        for path in ('syswow64/msvcp140.dll','system32/msvcp140.dll','syswow64/msvcr100.dll'):
            assert int(d.shell('stat','-c','%s',drive+'/windows/'+path)) > 0,path
        checks=d.shell('cat',d.DATA+'/files/winetricks-last.log')
        assert checks.count(': OK') >= 6, checks[-900:]
        print('Fresh drive has VC++ 2010 x86, both VC++ 2015–2022 DLL sets, both Geckos and both Mono registrations; EA is absent.',flush=True)
        (out/'first-run-report.xml').write_text(report())
        before=report()
        d.home()
        assert report()==before, 'First-run setup was repeated'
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
    (out/'installer-report.xml').write_text(report())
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
    (out/'first-signin.png').write_bytes((out/'signin.png').read_bytes())
    (out/'first-launch.xml').write_text(report())
    d.home()
    assert d.wait_for(lambda:d.tap('EA'),60)
    assert d.wait_for(lambda:d.tap('Open EA Launcher'),60)
    assert d.wait_for(signin,160,6), 'EA sign-in did not render on reopen'
    print('EA sign-in also rendered after closing and reopening.',flush=True)

try:
    run()
finally:
    evidence()
