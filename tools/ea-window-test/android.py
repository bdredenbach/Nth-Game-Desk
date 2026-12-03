"""Exercise the installed release on a fresh disposable Android device."""
from pathlib import Path
import json
import os
import re
import shlex
import subprocess
import time
from xml.etree import ElementTree

PKG = 'com.nthwinpc'
DATA = '/data/user/0/' + PKG
ROOT = DATA + '/files/rootfs'
SHELF = DATA + '/files/game-library'
FILES = SHELF + '/ea-lab'
OUT = Path('evidence')
MAIN = PKG + '/com.winlator.MainActivity'
DISPLAY = PKG + '/com.winlator.XServerDisplayActivity'


def adb(*args, check=False, data=None, timeout=30):
    return subprocess.run(['adb', *args], input=data, stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE, timeout=timeout, check=check).stdout


def shell(*args):
    return adb('shell', shlex.join(args)).decode(errors='replace').strip()


def wait_for(fn, seconds, interval=3):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        value = fn()
        if value:
            return value
        time.sleep(interval)
    return None


def tap(*labels):
    data = adb('exec-out', 'uiautomator', 'dump', '/dev/tty', timeout=15)
    start, end = data.find(b'<?xml'), data.rfind(b'</hierarchy>')
    if start < 0 or end < start:
        return False
    try:
        root = ElementTree.fromstring(data[start:end + len(b'</hierarchy>')])
    except ElementTree.ParseError:
        return False
    for node in root.iter('node'):
        if node.get('text', '').casefold() in {s.casefold() for s in labels}:
            x1, y1, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds')))
            shell('input', 'tap', str((x1 + x2)//2), str((y1 + y2)//2))
            return True
    return False


def home():
    shell('am', 'force-stop', PKG)
    shell('am', 'start', '-W', '-n', MAIN)
    # Game Desk may offer the last session report after the harness ends a previous run.
    for _ in range(3):
        if not tap('Done', 'OK', 'Continue', 'Got it', 'Allow'): break
        time.sleep(0.5)


def snapshot(name):
    png = adb('exec-out', 'screencap', '-p')
    if png.startswith(b'\x89PNG'):
        (OUT / (name + '.png')).write_bytes(png)
    if name.endswith(('worker', 'owner', '95')):
        (OUT/(name+'-draw.txt')).write_bytes(adb('logcat','-d','-s','NthFrames:D','*:S'))
        info = shell('ps','-A','-o','PID,NAME')
        details = []
        for line in info.splitlines():
            cols=line.strip().split(None,1)
            if len(cols)==2 and cols[0].isdigit() and cols[1] in ('EADesktop.exe','EACefSubProcess.exe','EABackgroundService.exe'):
                proc='/proc/'+cols[0]
                cmd=adb('exec-out','cat',proc+'/cmdline').split(b'\0')
                opts=[arg.decode(errors='replace') for arg in cmd if arg.startswith((b'--type=',b'--use-angle=',b'--use-gl=',b'--disable-gpu',b'--disable-direct-composition',b'--in-process-gpu'))]
                details.append(cols[1]+' '+shell('cat',proc+'/comm')+' '+repr(opts))
        (OUT/(name+'-process-flags.txt')).write_text('\n'.join(details))
    report = shell('cat', DATA + '/shared_prefs/last-runs.xml')
    (OUT / (name + '-report.xml')).write_text(report)
    print(name, 'app PID', shell('pidof', PKG) or '(closed)', 'EA window detected', 'EA launcher window detected' in report, flush=True)
    if name.endswith('failed'):
        print('Visible UI:', adb('exec-out','uiautomator','dump','/dev/tty').decode(errors='replace')[:1800])
        print('Root install details:', shell('du','-sh',ROOT), shell('df','-h','/data'))

    (OUT / (name + '-memory.txt')).write_text(shell('dumpsys', 'meminfo', PKG))
    (OUT / (name + '-processes.txt')).write_text(shell('ps', '-A', '-o', 'PID,PPID,RSS,NAME'))


def start_file(path, key):
    print('Starting', path, flush=True)
    print(shell('am', 'start', '-W', '-n', DISPLAY, '--ei', 'container_id', container_id,
                '--es', 'exec_path', path, '--es', 'nth_game_id', key, '--ez', 'nth_game', 'true'))


def main():
    global container_id
    OUT.mkdir(exist_ok=True)
    # These emulators expose root on the disposable guest for evidence and fixture setup.
    print(adb('root').decode().strip(), flush=True)
    if '127.0.0.1:5555' in adb('devices').decode() or shell_serial == 'tcp':
        adb('connect', '127.0.0.1:5555')
    adb('wait-for-device', timeout=45, check=True)
    if 'uid=0' not in shell('id'):
        raise RuntimeError('Guest root unavailable for collecting app-private test evidence')
    shell('setprop','log.tag.NthFrames','DEBUG')
    shell('settings', 'put', 'secure', 'immersive_mode_confirmations', 'confirmed')
    shell('input', 'keyevent', '82')
    info = {x: shell('getprop', x) for x in ('ro.build.version.release', 'ro.build.version.sdk',
            'ro.product.cpu.abilist', 'ro.dalvik.vm.native.bridge', 'ro.product.model')}
    info['page size'] = shell('getconf', 'PAGESIZE')
    print(info, flush=True)
    (OUT / 'device.json').write_text(json.dumps(info, indent=2))
    print(adb('install', '-r', '-g', 'GameDesk.apk', check=True, timeout=120).decode())
    home()
    if not wait_for(lambda: shell('ls', ROOT + '/.winlator/.rfs_version') == ROOT+'/.winlator/.rfs_version', 220):
        snapshot('rootfs-failed')
        raise RuntimeError('Game Desk did not finish its first-run system install')
    print(adb('install', '-r', 'GameDeskUpdate.apk', check=True, timeout=120).decode())
    version = shell('dumpsys','package',PKG)
    if 'versionName=0.1.47' not in version or shell('ls',ROOT+'/.winlator/.rfs_version') != ROOT+'/.winlator/.rfs_version':
        raise RuntimeError('In-place update failed to preserve the Windows drive')
    print('In-place update from 0.1.46 to 0.1.47 confirmed', flush=True)
    home()
    if not wait_for(lambda: tap('EA'), 45):
        snapshot('shelf-failed')
        raise RuntimeError('EA shelf button unavailable')
    def config():
        found = shell('find', ROOT + '/home', '-maxdepth', '2', '-name', '.container').splitlines()
        return next((s for s in found if re.search(r'/xuser-\d+/\.container$', s)), None)
    path = wait_for(config, 150)
    if not path:
        snapshot('container-failed')
        raise RuntimeError('Game Desk did not create the Nth Games drive')
    container_id = re.search(r'xuser-(\d+)', path).group(1)
    drive = path.rsplit('/', 1)[0] + '/.wine/drive_c'
    original = json.loads(shell('cat', path))
    uid = shell('stat', '-c', '%u:%g', SHELF)
    if not re.fullmatch(r'\d+:\d+', uid):
        shell('mkdir', '-p', SHELF)
        uid = shell('stat', '-c', '%u:%g', DATA)
        shell('chown', uid, SHELF)
    shell('mkdir', '-p', FILES)
    presentation_only = os.environ.get('PRESENTATION_ONLY') == 'true'
    files = ('FrameOwnership.exe',) if presentation_only else (
        'EAappInstaller.exe', 'EAapp-13.841.0.6354-16945002.msi', 'InstallEA.exe',
        'wine-mono.msi', 'LoginModes.exe')
    for f in files:
        adb('push', f, FILES + '/' + f, check=True)
    shell('chown', '-R', uid, FILES)
    shell('restorecon', '-RF', SHELF)
    def set_mode(res, wrapper):
        shell('am', 'force-stop', PKG)
        updated = dict(original, screenSize=res, dxwrapper=wrapper, startupSelection=0)
        adb('shell', 'cat > ' + shlex.quote(path), data=json.dumps(updated).encode(), check=True)
        if json.loads(shell('cat', path))['dxwrapper'] != wrapper:
            raise RuntimeError('Could not apply container configuration')
    if presentation_only:
        labels = ('gdi-owner', 'gdi-worker', 'd3d-owner', 'd3d-worker')
        relay = os.environ.get('FRAME_RELAY') == 'true'
        if relay:
            adb('shell', 'touch ' + shlex.quote(FILES + '/relay-frames.txt'), check=True)
        for wrapper in ('wined3d', 'dxvk'):
            for index, label in enumerate(labels):
                if wrapper == 'dxvk' and label.startswith('d3d-'): continue
                if relay and (index % 2 == 0 or (wrapper == 'dxvk' and label == 'd3d-worker')):
                    continue
                adb('logcat','-c')
                set_mode('1024x768', wrapper)
                status_path = FILES + '/' + label + '.txt'
                shell('rm', '-f', status_path)
                adb('shell', 'cat > ' + shlex.quote(FILES + '/only-panel.txt'),
                    data=str(index).encode(), check=True)
                key = wrapper + '-' + label
                start_file(FILES + '/FrameOwnership.exe', 'test-' + key)
                def attempted():
                    log = shell('cat', status_path)
                    return any(word in log for word in ('FillRect=', 'present=')) or bool(
                        re.search(r'create=(?!00000000)[0-9a-f]{8}', log))
                wait_for(attempted, 42, 2)
                time.sleep(6)
                snapshot(key)
                raw = shell('cat', status_path)
                print(key, raw, flush=True)
                (OUT / (key + '.txt')).write_text(raw)
        return
    set_mode('1024x768', 'wined3d')
    start_file(FILES + '/InstallEA.exe', 'ea-test-setup')
    setup_status = FILES + '/installer-status.txt'
    def setup_finished():
        s = shell('cat', setup_status)
        if 'exit' in s or 'error' in s or 'wait failed' in s: return True
        return not shell('pidof', PKG)
    wait_for(setup_finished, 340, 6)
    snapshot('setup')
    print('Installer status:', shell('cat', setup_status), flush=True)
    (OUT/'setup-status.txt').write_text(shell('cat', setup_status))
    adb('pull', FILES+'/setup.log', str(OUT/'setup.log'))
    adb('pull', FILES+'/mono.log', str(OUT/'mono.log'))
    installed = shell('find', drive, '-iname', 'EADesktop.exe').splitlines()
    client = next((p for p in installed if '/EA Desktop/' in p), None)
    print('Installed launcher:', client, flush=True)
    if not client or 'Installer exit 0x00000000' not in shell('cat',setup_status):
        print('EA MSI did not finish installing in this test.', flush=True)
        return
    if os.environ.get('EA_DRAW_MODE'):
        lab_mode=os.environ['EA_DRAW_MODE']
        set_mode('1024x768','wined3d')
        mode_dir=FILES+'/'+lab_mode
        shell('mkdir','-p',mode_dir)
        shell('cp',FILES+'/LoginModes.exe',mode_dir+'/LoginModes.exe')
        if lab_mode == 'mesa':
            # Use our bundled Windows llvmpipe in this disposable drive only.
            import zipfile
            with zipfile.ZipFile('GameDeskUpdate.apk') as apk:
                for name in ('opengl32.dll','libgallium_wgl.dll'):
                    Path(name).write_bytes(apk.read('assets/epic-mesa/'+name))
                    dest=client.rsplit('/',1)[0]+'/'+name
                    adb('push',name,dest,check=True)
                    shell('chown',uid,dest)
            current=json.loads(shell('cat',path))
            current['envVars']=(current.get('envVars','')+' WINEDLLOVERRIDES=opengl32=n,b').strip()
            adb('shell','cat > '+shlex.quote(path),data=json.dumps(current).encode(),check=True)
        shell('chown','-R',uid,mode_dir)
        start_file(mode_dir+'/LoginModes.exe','test-ea-'+lab_mode)
        for sec,delta in [(20,20),(50,30),(95,45)]:
            time.sleep(delta);snapshot(lab_mode+'-'+str(sec))
        adb('pull',mode_dir+'/windows.txt',str(OUT/'windows.txt'))
    else:
        set_mode('1024x768','wined3d')
        home()
        if not wait_for(lambda: tap('EA'), 30) or not wait_for(lambda: tap('Open EA Launcher'), 30):
            raise RuntimeError('Installed client unavailable from the shelf')
        for moment, delta in [(15,15),(45,30),(95,50)]:
            time.sleep(delta)
            snapshot('installed-shelf-'+str(moment))
    for filename in ('cef.log','EADesktop.log'):
        entries=shell('find',drive,'-iname',filename).splitlines()
        for ix,entry in enumerate(entries):
            if entry.startswith(drive+'/'):
                print('Log path', entry, flush=True)
                (OUT/('installed-'+str(ix)+'-'+filename)).write_text(shell('tail','-150',entry))
    (OUT/'native-exit.txt').write_text(shell('dumpsys','activity','exit-info',PKG))


if __name__ == '__main__':
    shell_serial = 'tcp' if '127.0.0.1:5555' in adb('devices').decode() else 'avd'
    try:
        main()
    finally:
        OUT.mkdir(exist_ok=True)
        (OUT/'last-logcat.txt').write_bytes(adb('logcat','-d','-t','800'))
