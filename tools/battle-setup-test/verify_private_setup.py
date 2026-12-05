"""Use the public shelf to prepare Battle.net's runtime and check the other drive."""
from pathlib import Path
import json
import os
import re
import time
from xml.etree import ElementTree
import engine_trial as u

d=u.d
out=u.out
scenario = os.environ['SCENARIO']
legacy = scenario != 'fresh'
previous_private = scenario in ('upgrade-private', 'retry-mono')


def configs():
    return {p:json.loads(d.shell('cat',p)) for p in d.shell('find',d.ROOT+'/home','-name','.container').splitlines()
            if re.search('/xuser-[0-9]+/.container$',p)}


def drives(private):
    return [p.rsplit('/',1)[0]+'/.wine/drive_c' for p,c in configs().items() if bool(c.get('extraData',{}).get('nthBattleOwner'))==private]


def installation(private, auto_open=False):
    assert d.wait_for(lambda:d.tap('Battle'),40)
    assert d.wait_for(lambda:d.tap('Install Battle.net'),60),'Install button'
    assert d.wait_for(lambda:drives(private),90),'Windows drive was not created'
    drive=drives(private)[0]
    u.drive=drive
    target=drive+'/Program Files (x86)/Battle.net/Battle.net Launcher.exe'
    def complete():
        if auto_open:
            setup = report('battle-net')
            if 'before Blizzard confirmed that the client was ready' in setup:
                raise AssertionError(setup)
        if d.shell('ls',target)==target:
            for f in d.shell('find',drive+'/ProgramData/Battle.net/Agent','-iname','Operations-*.log').splitlines():
                if "OP_UPDATE for 'battle.net' completed" in d.shell('tail','-65',f):
                    return True
        words=u.screen('wizard-private' if private else 'wizard-original')
        for word in reversed(words):
            if word['text'].casefold().strip('>:.') in ('continue','next','install','ok'):
                u.click(word)
                break
        return False
    assert d.wait_for(complete,850,5),'Blizzard setup on '+drive
    print('Installed Blizzard desktop on',drive,flush=True)
    if not auto_open:
        time.sleep(10)
        d.home()
    return target


def report(key):
    el=ElementTree.fromstring(u.report()).find("string[@name='"+key+"']")
    return el.text if el is not None else ''


def verify_runtimes(drive):
    windows = drive + '/windows/'
    paths = [
        'syswow64/gecko/2.47.4/wine_gecko/xul.dll',
        'system32/gecko/2.47.4/wine_gecko/xul.dll',
        'mono/mono-2.0/bin/libmono-2.0-x86.dll',
        'syswow64/msvcr100.dll',
    ]
    for system in ('syswow64', 'system32'):
        paths += [system + '/' + dll for dll in ('msvcp140.dll', 'msvcp140_2.dll', 'vcruntime140.dll')]
    for name in paths:
        assert d.shell('ls',windows + name) == windows + name, name
    registry = d.shell('cat',drive.rsplit('/',1)[0]+'/system.reg')
    labels = [line for line in registry.splitlines() if line.startswith('"DisplayName"=') and
              any(term in line.lower() for term in ('visual c++', 'wine mono', 'wine gecko'))]
    (out/'installed-programs.txt').write_text('\n'.join(labels + paths) + '\n')
    joined = '\n'.join(labels).lower()
    for name in ('wine gecko (32-bit)', 'wine gecko (64-bit)', 'wine mono runtime', 'wine mono windows support', 'visual c++ 2010'):
        assert name in joined, (name,labels)
    for bits in ('x86','x64'):
        assert any('visual c++' in line.lower() and bits in line.lower() and ('2022' in line or '14.' in line) for line in labels), (bits,labels)
    assert d.shell('ls', drive + '/Program Files/Electronic Arts/EA Desktop/EA Desktop/EADesktop.exe') != drive + '/Program Files/Electronic Arts/EA Desktop/EA Desktop/EADesktop.exe'
    assert 'Windows runtimes installed on the Battle.net drive.' in report('nth-battle-windows-runtimes')


def reproduce_missing_mono(drive):
    """Leave the 0.1.57 private drive's files intact while removing its program names."""
    prefix = drive.rsplit('/', 1)[0]
    marker = drive + '/windows/mono/mono-2.0/bin/libmono-2.0-x86.dll'
    assert d.shell('ls', marker) == marker
    d.shell('am', 'force-stop', d.PKG)
    names = (b'wine mono runtime', b'wine mono windows support')
    removed = []
    for hive in ('system.reg', 'user.reg'):
        path = prefix + '/' + hive
        data = d.adb('exec-out', 'cat', path, check=True)
        assert data.startswith(b'WINE REGISTRY'), hive
        lines = data.splitlines(keepends=True)
        omitted = [line for line in lines if any(name in line.lower() for name in names)]
        if omitted:
            removed.extend(omitted)
            # Overwrite the disposable test hive in place to retain its app UID and SELinux label.
            d.adb('shell', '-T', 'cat > ' + path, data=b''.join(line for line in lines if line not in omitted), check=True)
    for name in names:
        assert any(b'"displayname"=' in line.lower() and name in line.lower() for line in removed), name
    d.adb('shell', 'rm', prefix + '/.nth-windows-runtimes-v1', check=True)
    d.home()
    assert d.wait_for(lambda: d.tap('Battle'), 45) and d.wait_for(lambda: d.tap('Open Battle.net'), 45)
    reason = 'Windows could not verify the saved registration for Wine Mono Runtime.'
    assert d.wait_for(lambda: reason in report('nth-battle-windows-runtimes'), 600, 4), report('nth-battle-windows-runtimes')
    (out/'old-mono-failure.txt').write_text(report('nth-battle-windows-runtimes'))
    assert d.shell('ls', marker) == marker
    print('0.1.57 reproduced the Pixel registration failure with the Mono DLL present.', flush=True)


def record_software_launch(account):
    from threading import Event, Thread

    frames = out/'live-capture'
    frames.mkdir()
    stopped = Event()
    first_frame = Event()
    origin = time.monotonic()
    manifest = []
    events = {}

    def capture():
        last = None
        errors = 0
        while not stopped.is_set():
            before = time.monotonic()
            try:
                png = d.adb('exec-out', 'screencap', '-p', check=True, timeout=8)
                if not png.startswith(b'\x89PNG') or png[-8:-4] != b'IEND':
                    raise ValueError('Incomplete screen capture')
            except Exception as exc:
                print('Screen capture:', type(exc).__name__, flush=True)
                errors += 1
                if errors >= 4:
                    return
                continue
            after = time.monotonic()
            # Stop icon and idle desktops can be identical for many successive captures.
            # Store each distinct consecutive frame once while retaining wall-clock timing.
            if last != png:
                name = f'{len(manifest):06d}.png'
                (frames/name).write_bytes(png)
                manifest.append({'t': (before + after)/2 - origin, 'name': name})
                last = png
            first_frame.set()
            errors = 0
            stopped.wait(max(0.0, 1/12 - (after-before)))

    def button(label):
        data = d.adb('exec-out', 'uiautomator', 'dump', '/dev/tty', timeout=15)
        left, right = data.find(b'<?xml'), data.rfind(b'</hierarchy>')
        if left < 0 or right < 0:
            return None
        for n in ElementTree.fromstring(data[left:right + len(b'</hierarchy>')]).iter('node'):
            if n.get('text', '').casefold() == label.casefold():
                x1, y1, x2, y2 = map(int,re.findall(r'\d+', n.get('bounds')))
                return ((x1+x2)//2, (y1+y2)//2)
        return None

    def tap_visible(label, point):
        x,y = map(str,point)
        events[label] = time.monotonic() - origin
        d.shell('input', 'swipe', x, y, x, y, '160')

    battle = d.wait_for(lambda: button('Battle'), 45, 1)
    assert battle, 'Battle shelf did not appear'
    d.shell('settings', 'put', 'system', 'show_touches', '1')
    origin = time.monotonic()
    worker = Thread(target=capture, daemon=True)
    worker.start()
    try:
        assert first_frame.wait(12), 'Could not start live display capture'
        time.sleep(1.3)
        tap_visible('Battle', battle)
        action = d.wait_for(lambda: button('Software sign-in'), 25, 1)
        assert action, 'Software sign-in action did not appear'
        time.sleep(1.0)
        tap_visible('Software sign-in', action)
        assert d.wait_for(account, 280, 1), 'Blizzard account form did not appear'
        events['Form verified'] = time.monotonic() - origin
        time.sleep(3)
        assert account(), 'Form disappeared before recording ended'
        assert worker.is_alive(), 'Display capture stopped early'
    finally:
        stopped.set()
        worker.join(10)
        (frames/'timeline.json').write_text(json.dumps({
            'frames': manifest, 'events': events, 'duration': time.monotonic() - origin
        }))
        print('Live capture:', len(manifest), 'screen changes', events, flush=True)
        d.shell('settings', 'put', 'system', 'show_touches', '0')


def run():
    d.adb('root'); d.adb('wait-for-device',check=True)
    d.shell('settings','put','secure','immersive_mode_confirmations','confirmed');d.shell('input','keyevent','82')
    candidate = 'Previous.apk' if legacy else 'GameDesk.apk'
    installed = d.adb('install','-r','-g',candidate,timeout=180).decode(errors='replace')
    print('Initial installation:', installed, flush=True)
    if 'Success' not in installed:
        print('0.1.62 install:', d.adb('install','-g','GameDesk.apk',timeout=180).decode(errors='replace'), flush=True)
        raise RuntimeError('APK installation unavailable on this guest')
    d.home()
    def prerequisites():
        text = u.report()
        if any(term in text for term in ('Windows setup stopped.', 'FATAL EXCEPTION', 'Bad system call')):
            raise RuntimeError('Windows drive preparation failed: ' + text[-2500:])
        return 'Windows runtimes installed on the Nth Games drive.' in text
    assert d.wait_for(prerequisites,420,6), 'Timed out preparing the initial drive: ' + u.report()[-2500:]
    normal=drives(False)[0]
    identifier=re.search(r'/xuser-(\d+)/',normal)[1]
    previous=None
    if legacy:
        previous=installation(previous_private)
        if scenario == 'retry-mono':
            reproduce_missing_mono(drives(True)[0])
        original_digest=d.shell('sha256sum',previous)
        d.adb('install','-r','-g','GameDesk.apk',check=True,timeout=180)
        d.home()
        assert d.shell('sha256sum',previous)==original_digest
    assert 'versionName=' + os.environ['GAME_DESK_VERSION'] in d.shell('dumpsys', 'package', d.PKG)
    if not previous_private:
        assert not drives(True)
    main_profile=next(c for p,c in configs().items() if normal.startswith(p.rsplit('/',1)[0]+'/'))
    lib=d.ROOT+'/usr/lib/libGL.so.1.7.0'
    default_gl=d.shell('sha256sum',lib)
    target = previous if previous_private else installation(True, auto_open=True)
    u.drive = target.split('/Program Files')[0]
    assert not target.startswith(normal+'/')
    if previous_private:
        assert d.wait_for(lambda:d.tap('Battle'),45) and d.wait_for(lambda:d.tap('Open Battle.net'),45)
    else:
        # Keep the install session untouched. The app must open the private client itself.
        assert d.wait_for(lambda: 'Opening Battle.net sign-in on its private Windows drive' in report('battle-net'), 200, 3), report('battle-net')
        (out/'automatic-handoff.txt').write_text('Private sign-in started without closing setup or tapping Open Battle.net.\n')
    def account():
        words=' '.join(w['text'] for w in u.screen('account')).casefold()
        if words: print('Screen:',words[:280],flush=True)
        return ('email' in words or 'phone' in words) and ('continue' in words or 'log in' in words)
    regular_ready = d.wait_for(account, 100, 5)
    print('Regular launch reached the form:', bool(regular_ready), flush=True)
    if regular_ready:
        time.sleep(60)
    print('Proceeding to a cold Software sign-in independently of regular mode.', flush=True)
    (out/'account-form.txt').write_text('regular form seen: ' + str(bool(regular_ready)))
    d.home()
    record_software_launch(account)


try:
    run()
finally:
    u.logs()
    (out/'drive-settings.json').write_text(json.dumps(configs(),indent=2))
    (out/'last.png').write_bytes(d.adb('exec-out','screencap','-p'))
