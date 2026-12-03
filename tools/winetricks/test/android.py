from pathlib import Path
import importlib.util
import re
import os
p=Path('tools/ea-window-test/android.py')
spec=importlib.util.spec_from_file_location('device',p)
d=importlib.util.module_from_spec(spec); spec.loader.exec_module(d)
d.OUT.mkdir(exist_ok=True)
def save():
    d.adb('pull',d.DATA+'/files/winetricks-last.log','evidence/winetricks.log')
    d.adb('pull',d.DATA+'/shared_prefs/last-runs.xml','evidence/last-runs.xml')
    for folder in d.shell('find',d.ROOT+'/home','-type','d','-iname','temp').splitlines():
        if re.search(r'/xuser-\d+/\.wine/drive_c/windows/temp$',folder,re.I):
            for name in d.shell('ls',folder).splitlines():
                if re.fullmatch(r'nth-vc-[A-Za-z0-9-]+\.log',name):
                    d.adb('pull',folder+'/'+name,'evidence/'+name)
    Path('evidence/ui.xml').write_bytes(d.adb('exec-out','uiautomator','dump','/dev/tty'))
    Path('evidence/device-log.txt').write_bytes(d.adb('logcat','-d','-t','600'))
    Path('evidence/result.png').write_bytes(d.adb('exec-out','screencap','-p'))
def start():
    d.adb('root'); d.adb('connect','127.0.0.1:5555'); d.adb('wait-for-device',check=True,timeout=45)
    d.shell('settings','put','secure','immersive_mode_confirmations','confirmed')
    d.shell('input','keyevent','82')
    d.adb('install','-r','-g','GameDesk.apk',check=True,timeout=120)
    d.home()
    assert d.wait_for(lambda:d.shell('ls',d.ROOT+'/.winlator/.rfs_version')==d.ROOT+'/.winlator/.rfs_version',200)
    if os.environ.get('WT_PREFIX_TEST') == 'previous':
        assert d.wait_for(lambda:d.tap('EA'),50)
        def previous_config():
            return next((item for item in d.shell('find',d.ROOT+'/home','-name','.container').splitlines()
                         if re.search(r'/xuser-\d+/\.container$',item)),None)
        cfg=d.wait_for(previous_config,150)
        assert cfg
        d.container_id=re.search(r'xuser-(\d+)',cfg).group(1)
        uid=d.shell('stat','-c','%u:%g',d.DATA)
        d.shell('mkdir','-p',d.FILES)
        for name in ['prime.exe','Minimum','Additional']:
            d.adb('push','previous/'+name,d.FILES+'/',check=True)
        d.shell('chown','-R',uid,d.SHELF); d.shell('restorecon','-RF',d.SHELF)
        d.start_file(d.FILES+'/prime.exe','previous-vc')
        def registered():
            return '14.36.32532' in d.shell('cat',d.FILES+'/previous.txt')
        ok=d.wait_for(registered,150)
        prev=d.shell('cat',d.FILES+'/previous.txt')
        Path('evidence/previous.txt').write_text(prev)
        assert ok,prev
        print('Verified existing Microsoft x86 runtime:',prev,flush=True)
        cache = d.DATA+'/files/winetricks-cache/vcrun2022'
        d.shell('mkdir','-p',cache)
        for arch in ('x86','x64'):
            d.adb('push',arch+'.exe',cache+'/vc_redist.'+arch+'.exe',check=True)
        d.shell('chown','-R',uid,cache.rsplit('/',1)[0])
        d.shell('restorecon','-RF',cache.rsplit('/',1)[0])
        def cache_ids():
            return [d.shell('stat','-c','%i:%Y',cache+'/vc_redist.'+arch+'.exe') for arch in ('x86','x64')]
        cached_before=cache_ids()
        assert all(re.fullmatch(r'\d+:\d+',s) for s in cached_before)
        d.home()
    d.adb('install','-r','GameDeskUpdate.apk',check=True,timeout=120)
    d.home()
    assert 'versionName=0.1.49' in d.shell('dumpsys','package',d.PKG)
    print('Signed in-place update from 0.1.48 to 0.1.49',flush=True)
    assert d.wait_for(lambda:d.tap('Winetricks'),50)
    assert d.wait_for(lambda:d.tap('Install or repair'),90)
    print('Started Winetricks through the shelf.',flush=True)
    def finished():
        report = d.shell('cat',d.DATA+'/shared_prefs/last-runs.xml')
        return 'Winetricks completed Visual C++ setup' in report or 'Winetricks exited with status' in report or 'Android stopped a Winetricks' in report
    if not d.wait_for(finished,180,3): raise RuntimeError('Winetricks did not report completing')
    save()
    report=Path('evidence/last-runs.xml').read_text()
    assert 'Checking the registered Microsoft x86 runtime' in report and 'Checking the registered Microsoft x64 runtime' in report
    if 'Winetricks completed Visual C++ setup' not in report: raise RuntimeError('Winetricks failed')
    if os.environ.get('WT_PREFIX_TEST') == 'previous':
        assert cache_ids() == cached_before, 'The update replaced an already verified installer'
        print('Both previously cached Microsoft downloads were reused.',flush=True)
    path=next(s for s in d.shell('find',d.ROOT+'/home','-name','.container').splitlines() if re.search(r'/xuser-\d+/.container$',s))
    d.container_id=re.search(r'xuser-(\d+)',path).group(1)
    drive=path.rsplit('/',1)[0]+'/.wine/drive_c'
    uid=d.shell('stat','-c','%u:%g',d.DATA);d.shell('mkdir','-p',d.FILES)
    d.shell('chown','-R',uid,d.SHELF);d.shell('restorecon','-RF',d.SHELF)
    for arch,folder in [('x86','syswow64'),('x64','system32')]:
        for dll in ['msvcp140','msvcp140_2','vcruntime140']:
            out=d.shell('sha256sum',drive+'/windows/'+folder+'/'+dll+'.dll')
            expected=Path(arch+'-'+dll+'.sha256').read_text().strip()
            assert out.split()[0]==expected,(arch,dll,out)
        name='probe-'+arch
        d.adb('push',name+'.exe',d.FILES+'/'+name+'.exe',check=True)
        d.shell('chown',uid,d.FILES+'/'+name+'.exe'); d.shell('restorecon','-RF',d.FILES)
        d.home(); d.start_file(d.FILES+'/'+name+'.exe','probe-'+arch)
        def loaded():
            return 'PASS' in d.shell('cat',d.FILES+'/'+name+'.txt')
        if not d.wait_for(loaded,45): raise RuntimeError('Runtime load test failed: '+arch)
        print(arch,d.shell('cat',d.FILES+'/'+name+'.txt'),flush=True)
        Path('evidence/'+name+'.txt').write_text(d.shell('cat',d.FILES+'/'+name+'.txt'))
try: start()
finally: save()
