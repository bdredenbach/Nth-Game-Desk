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


def record_launcher_launch(account, action_label):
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
        action = d.wait_for(lambda: button(action_label), 25, 1)
        assert action, action_label + ' action did not appear'
        time.sleep(1.0)
        tap_visible(action_label, action)
        trace = 'Wine launch target · C:\\Program Files (x86)\\Battle.net\\Battle.net Launcher.exe'
        assert d.wait_for(lambda: trace in report('battle-net'), 90, 2), report('battle-net')
        (out/'launcher-session.txt').write_text(report('battle-net'))
        assert d.wait_for(account, 180, 2), 'Blizzard account form did not appear'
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


def test_mesa(drive):
    assert d.wait_for(lambda: d.tap('Battle'), 45)
    assert d.wait_for(lambda: d.tap('Mesa sign-in'), 45), 'Mesa sign-in shelf action'
    assert d.wait_for(lambda: 'Mesa sign-in requested.' in report('battle-net'), 120, 3), report('battle-net')
    def form():
        words = ' '.join(w['text'] for w in u.screen('mesa-account')).casefold()
        return ('email' in words or 'phone' in words) and ('continue' in words or 'log in' in words)
    visible = bool(d.wait_for(form, 180, 4))
    captured = report('battle-net')
    (out/'mesa-session.txt').write_text(captured)
    for system in ('syswow64', 'system32'):
        assert 'BattleMesa' in d.shell('readlink', drive + '/windows/' + system + '/libgallium_wgl.dll'), 'Missing Battle Mesa link'
    print('Mesa account form visible:', visible, flush=True)
    print('Mesa run:', captured, flush=True)
    d.home()
    assert d.wait_for(lambda: d.tap('Battle'), 45) and d.wait_for(lambda: d.tap('Open Battle.net'), 45)
    mesa_start = captured.splitlines()[0]
    def normal_started():
        current = report('battle-net')
        return (current and current.splitlines()[0] != mesa_start and 'Mesa sign-in requested' not in current
                and 'Opening Battle.net sign-in on its private Windows drive' in current)
    assert d.wait_for(normal_started, 150), 'New normal session did not start'
    for system in ('syswow64', 'system32'):
        assert 'BattleMesa' not in d.shell('readlink', drive + '/windows/' + system + '/libgallium_wgl.dll'), 'Mesa links remained in normal mode'
    assert visible, 'No visible email field with Continue or Log In in Mesa sign-in'


def run():
    d.adb('root'); d.adb('connect','127.0.0.1:5555'); d.adb('wait-for-device',check=True)
    d.shell('settings','put','secure','immersive_mode_confirmations','confirmed');d.shell('input','keyevent','82')
    d.adb('install','-g','Previous.apk' if legacy else 'GameDesk.apk',check=True,timeout=180)
    d.home()
    assert d.wait_for(lambda:'Windows runtimes installed on the Nth Games drive.' in u.report(),600,6)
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
    test = os.environ.get('BATTLE_SIGN_IN_TEST')
    if test in ('launcher', 'launcher-mesa'):
        def launcher_form():
            words = ' '.join(w['text'] for w in u.screen('launcher-account')).casefold()
            return ('email' in words or 'phone' in words) and ('continue' in words or 'log in' in words)
        logs = u.drive + '/users/xuser/AppData/Local/Battle.net/Logs'
        def primary_paths():
            return {p for p in d.shell('find', logs, '-type', 'f', '-iname', 'battle.net-*.log').splitlines()
                    if p.startswith(logs + '/')}
        existing = primary_paths()
        try:
            record_launcher_launch(launcher_form, 'Mesa sign-in' if test == 'launcher-mesa' else 'Open Battle.net')
            if test == 'launcher-mesa':
                def browser_loaded_mesa():
                    session = report('battle-net')
                    return ('browser GPU process loaded the Mesa driver' in session
                            or 'loaded the Mesa driver in a process hosting its embedded browser' in session)
                assert d.wait_for(browser_loaded_mesa, 65, 3), 'Could not verify Mesa inside a browser process'
        finally:
            findings = []
            for path in sorted(primary_paths() - existing):
                lines = d.shell('cat', path).splitlines()
                if any('Leaving because another instance' in line for line in lines):
                    continue
                milestones = ('AgentClient failed to connect, CURL error=7', 'Reporting process: TrackingInfo(uid=battle.net',
                              'UAuth: begin loading:', 'UAuth: finished loading. statusCode=200 state=Login')
                findings.append({marker: next((i for i, line in enumerate(lines, 1) if marker in line), None)
                                 for marker in milestones})
            (out/'launcher-agent-milestones.json').write_text(json.dumps(findings, indent=2))
            (out/'launcher-session.txt').write_text(report('battle-net'))
        return
    if os.environ.get('BATTLE_SIGN_IN_TEST') == 'mesa' or os.environ.get('MESA_SIGN_IN_TEST') == '1':
        test_mesa(u.drive)
        return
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
    assert d.wait_for(account,360,5),'Verified account form did not appear'
    time.sleep(60)
    assert account(),'The account form disappeared'
    (out/'account-form.txt').write_text('visible for at least 60 seconds\n')
    if scenario in ('fresh', 'upgrade-private'):
        d.shell('am', 'force-stop', d.PKG)
        d.home()
        assert d.wait_for(lambda: d.tap('Battle'), 45)
        host_file = d.ROOT + '/etc/hosts'
        if scenario == 'upgrade-private':
            stale = out/'previous-hosts.txt'
            stale.write_text('192.0.2.99\tlocalhost\n192.0.2.99\taccount.battle.net\n')
            d.adb('push', str(stale), host_file, check=True)
            assert d.shell('cat', host_file).strip() == stale.read_text().strip()
        logs = u.drive + '/users/xuser/AppData/Local/Battle.net/Logs'
        def files(pattern):
            return {f for f in d.shell('find', logs, '-type', 'f', '-iname', pattern).splitlines() if f.startswith(logs + '/')}
        clients_before = files('battle.net-*.log')
        browsers_before = files('libcef-*.log')
        assert d.wait_for(lambda: d.tap('Software sign-in'), 45), 'Software sign-in shelf action'
        assert d.wait_for(lambda: 'Requested software drawing for Battle.net' in report('battle-net'), 120, 3)
        assert d.wait_for(account, 360, 5), 'No account form in software mode'
        time.sleep(60)
        assert account(), 'Software sign-in form disappeared'
        (out/'software-account.png').write_bytes(d.adb('exec-out', 'screencap', '-p'))
        software_session = report('battle-net')
        (out/'software-session.txt').write_text(software_session)
        assert 'Wine localhost uses loopback for the Battle.net update agent' in software_session
        assert '2/2 Battle.net login and catalog hostnames' in software_session
        assert 'Android HTTPS · account.battle.net · HTTP ' in software_session
        hosts = d.shell('cat', host_file)
        (out/'battle-hosts.txt').write_text(hosts)
        entries = [line.split() for line in hosts.splitlines() if line.strip()]
        assert {row[0] for row in entries if row[1:] == ['localhost']} == {'127.0.0.1', '::1'}
        assert {row[1] for row in entries} >= {'account.battle.net', 'distribution.version.battle.net'}
        assert '192.0.2.99' not in hosts
        client_logs = [d.shell('cat', f) for f in sorted(files('battle.net-*.log') - clients_before)]
        assert any('--disable-software-rasterizer' in line and '--use-gl=disabled' in line
                   for log in client_logs for line in log.splitlines() if 'Command line arguments' in line), 'Client did not receive the new graphics switches'
        browser_logs = [d.shell('cat', f) for f in sorted(files('libcef-*.log') - browsers_before)]
        assert browser_logs, 'No new browser log to inspect'
        errors = [line for log in browser_logs for line in log.splitlines()
                  if 'Internal Vulkan error' in line or 'eglInitialize SwANGLE failed' in line]
        (out/'software-graphics.txt').write_text('New browser logs: ' + str(len(browser_logs)) + '\n'
            + 'Matching graphics initialization errors: ' + str(len(errors)) + '\n' + '\n'.join(errors))
        assert not errors, errors[:4]
        d.shell('input', 'keyevent', '4')
        from PIL import Image
        with Image.open(out/'software-account.png') as screenshot:
            width, height = screenshot.size
        def exit_from_drawer():
            if d.tap('Exit'):
                return True
            # The drawer extends below the landscape viewport.
            x = str(width // 6)
            d.shell('input', 'swipe', x, str(height * 4 // 5), x, str(height // 4), '350')
            return False
        assert d.wait_for(exit_from_drawer, 35, 1), 'Exit through the Game Desk display menu'

        assert d.wait_for(lambda: d.tap('Battle'), 45) and d.wait_for(lambda: d.tap('Last run'), 45)
        def summary():
            d.shell('uiautomator', 'dump', '/sdcard/battle-report.xml')
            return d.shell('cat', '/sdcard/battle-report.xml')
        assert d.wait_for(lambda: 'sign-in page loaded (HTTP 200)' in summary(), 45, 2), 'Last run has no login milestone'
        (out/'software-last-run.xml').write_text(summary())
    assert len(drives(True)) == 1
    verify_runtimes(drives(True)[0])
    if scenario == 'retry-mono':
        setup = report('nth-battle-windows-runtimes')
        assert 'Restoring Wine Mono Runtime on the Battle.net drive' in setup, setup
        (out/'repaired-mono.txt').write_text(setup)
    assert 'private Windows drive' in report('battle-net')
    (out/'battle-session.txt').write_text(report('battle-net'))
    d.home()
    d.shell('am','start','-W','-n',d.DISPLAY,'--ei','container_id',identifier,'--es','exec_path',normal+'/windows/system32/notepad.exe','--es','nth_game_id','fixture-notepad','--ez','nth_game','true')
    assert d.wait_for(lambda:'First Windows window' in report('fixture-notepad') or 'notepad.exe' in d.shell('ps','-A','-o','NAME').lower(),60)
    assert default_gl==d.shell('sha256sum',lib)
    assert 'vortek / virgl · wined3d' in report('fixture-notepad')
    assert 'account.battle.net' not in d.shell('cat', d.ROOT + '/etc/hosts')
    saved=next(c for p,c in configs().items() if normal.startswith(p.rsplit('/',1)[0]+'/'))
    for k in ['graphicsDriver','dxwrapper','envVars']:
        assert main_profile.get(k)==saved.get(k), k
    if previous: assert d.shell('sha256sum',previous)==original_digest
    print('Shared Windows drive and ordinary launch verified.',flush=True)
    if not legacy:
        import sys
        import importlib.util
        sys.path.insert(0,'tools/storefront-graphics')
        spec=importlib.util.spec_from_file_location('shelfchecks','tools/storefront-graphics/verify.py')
        checks=importlib.util.module_from_spec(spec)
        checks_path={k:main_profile.get(k) for k in ('graphicsDriver','graphicsDriverConfig','dxwrapper','dxwrapperConfig')}
        def saved_profile():
            data=next(c for p,c in configs().items() if normal.startswith(p.rsplit('/',1)[0]+'/'))
            return {k:data.get(k) for k in checks_path}
        spec.loader.exec_module(checks)
        checks.other_shelves(d,saved_profile,lambda:d.shell('sha256sum',lib),default_gl,checks_path,report,out)


try:
    run()
finally:
    u.logs()
    (out/'drive-settings.json').write_text(json.dumps(configs(),indent=2))
    (out/'last.png').write_bytes(d.adb('exec-out','screencap','-p'))
