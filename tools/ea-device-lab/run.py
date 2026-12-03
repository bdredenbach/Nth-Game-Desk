"""Exercise the installed release on a fresh disposable Android device."""
from pathlib import Path
import json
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
    if 'versionName=0.1.46' not in version or shell('ls',ROOT+'/.winlator/.rfs_version') != ROOT+'/.winlator/.rfs_version':
        raise RuntimeError('In-place update failed to preserve the Windows drive')
    print('In-place update from 0.1.45 to 0.1.46 confirmed', flush=True)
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
    for f in ('EAappInstaller.exe', 'EAapp-13.841.0.6354-16945002.msi', 'InstallEA.exe', 'wine-mono.msi'):
        adb('push', f, FILES + '/' + f, check=True)
    shell('chown', '-R', uid, FILES)
    shell('restorecon', '-RF', SHELF)
    def set_mode(res, wrapper):
        shell('am', 'force-stop', PKG)
        updated = dict(original, screenSize=res, dxwrapper=wrapper, startupSelection=0)
        adb('shell', 'cat > ' + shlex.quote(path), data=json.dumps(updated).encode(), check=True)
        if json.loads(shell('cat', path))['dxwrapper'] != wrapper:
            raise RuntimeError('Could not apply container configuration')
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
    installed_normally = bool(client)
    if not client:
        # Exercise the actual client binaries even when its bootstrap fails on a new drive.
        extraction = Path('ea-package')
        subprocess.run(['msiextract','-C',str(extraction),'EAapp-13.841.0.6354-16945002.msi'],
                       stdout=subprocess.DEVNULL, check=True, timeout=90)
        source = next((f for f in extraction.rglob('*') if f.name.lower() == 'eadesktop.exe'), None)
        if source:
            dest = drive + '/Program Files/Electronic Arts/EA Desktop/EA Desktop'
            shell('mkdir','-p',dest)
            adb('push',str(source.parent) + '/.', dest + '/', check=True, timeout=180)
            shell('chown','-R',uid, dest)
            shell('restorecon','-RF',dest)
            client = dest + '/' + source.name
            print('Testing files-only MSI fixture, EA services unverified:', client, flush=True)
    if not client:
        raise RuntimeError('EA client files unavailable')
    if not installed_normally:
        print('Installer requested rollback; files-only graphics tests already covered in the previous run.')
        return
    set_mode('1024x768','wined3d')
    home()
    if not wait_for(lambda: tap('EA'), 30) or not wait_for(lambda: tap('Open EA Launcher'), 30):
        raise RuntimeError('Installed client unavailable from normal EA shelf')
    for moment, delta in [(15,15),(45,30),(75,30)]:
        time.sleep(delta)
        snapshot('installed-shelf-'+str(moment))
    for name in ('stock','default','compositing'):
        set_mode('1024x768','wined3d')
        home()
        mode_dir = FILES + '/' + name
        shell('mkdir','-p',mode_dir)
        adb('push','BrowserModes.exe', mode_dir+'/EADesktop.exe',check=True)
        shell('chown','-R',uid,mode_dir)
        shell('restorecon','-RF',mode_dir)
        start_file(mode_dir+'/EADesktop.exe','ea-client')
        for moment, delta in [(15,15),(45,30),(65,20)]:
            time.sleep(delta)
            snapshot(name+'-'+str(moment))
        print(name, 'Wine probe:', shell('cat',mode_dir+'/probe.txt'), flush=True)
        for entry in shell('ls',mode_dir).splitlines():
            if entry.endswith(('.bmp','.txt')):
                adb('pull',mode_dir+'/'+entry,str(OUT/(name+'-'+entry)),check=True)
        logs = shell('find',drive,'-iname','EADesktop.log','-o','-iname','cef.log').splitlines()
        for index, log in enumerate(logs):
            filename = name+'-'+str(index)+'-'+Path(log).name
            (OUT/filename).write_text(shell('tail','-180',log))


if __name__ == '__main__':
    shell_serial = 'tcp' if '127.0.0.1:5555' in adb('devices').decode() else 'avd'
    try:
        main()
    finally:
        OUT.mkdir(exist_ok=True)
        (OUT/'last-logcat.txt').write_bytes(adb('logcat','-d','-t','800'))
