"""Exercise the shipped shelf action and prove its Box64 file is scoped to the client."""
from pathlib import Path
import importlib.util
import os
import re
import subprocess
import time
from xml.etree import ElementTree

spec=importlib.util.spec_from_file_location('ubi_setup','tools/ubisoft-setup-test/android.py')
u=importlib.util.module_from_spec(spec)
spec.loader.exec_module(u)
d=u.d
out=u.out
upgrade=os.environ['SCENARIO']=='upgrade'


def profile(names):
    processes=d.shell('ps','-A','-o','PID,NAME')
    for row in processes.splitlines():
        fields=row.split()
        if len(fields)!=2 or not fields[0].isdecimal() or fields[1].lower() not in names:
            continue
        env=d.adb('exec-out','cat','/proc/'+fields[0]+'/environ').split(b'\0')
        for field in env:
            if field.startswith(b'BOX64_RCFILE='):
                return field.partition(b'=')[2].decode()
    return None


def visible():
    data=u.screenshot('latest.png')
    text=subprocess.check_output(['tesseract','stdin','stdout','--psm','11'],input=data,stderr=subprocess.DEVNULL).decode().casefold()
    words=' '.join(text.split())
    return ('email address' in words and 'password' in words and ('log in' in words or 'sign in' in words)),words


def run():
    u.prepare()
    u.install()
    d.home()
    drive=u.drive_file.read_text()
    path=drive+u.expected_dir+'/UbisoftConnect.exe'
    previous=d.shell('sha256sum',path)
    shared_rc=d.ROOT+'/etc/config.box64rc'
    default_digest=d.shell('sha256sum',shared_rc)
    if upgrade:
        d.adb('install','-r','-g','Candidate.apk',check=True,timeout=180)
        d.home()
        assert previous==d.shell('sha256sum',path),'Installed Ubisoft file changed during app update'
    assert 'versionName=0.1.56' in d.shell('dumpsys','package',d.PKG)
    assert d.wait_for(lambda:d.tap('Ubisoft'),50)
    assert d.wait_for(lambda:d.tap('Open Ubisoft Connect'),50)
    deadline=time.monotonic()+300
    first=None
    active=None
    while time.monotonic()<deadline:
        ok,words=visible()
        selected=profile(('upc.exe','uplaywebcore.exe'))
        if selected: active=selected
        print('Account screen:',words[:280],flush=True)
        if ok:
            if first is None:
                first=time.monotonic()
                (out/'sign-in-first.png').write_bytes((out/'latest.png').read_bytes())
            if time.monotonic()-first>=60:
                (out/'sign-in.png').write_bytes((out/'latest.png').read_bytes())
                break
        else: first=None
        time.sleep(6)
    else: raise AssertionError('A stable account form was not observed')
    assert active and active.endswith('/ubisoft-connect/launcher.box64rc'),active
    xml=ElementTree.fromstring(u.report())
    session=xml.find("string[@name='ubisoft-connect']").text
    assert 'Using Ubisoft Connect’s Box64 settings' in session,session
    assert default_digest==d.shell('sha256sum',shared_rc)
    d.home()
    cid=re.search('/xuser-(\\d+)/',drive)[1]
    d.shell('am','start','-W','-n',d.DISPLAY,'--ei','container_id',cid,'--es','exec_path',drive+'/windows/system32/notepad.exe','--es','nth_game_id','ordinary-app','--ez','nth_game','true')
    assert d.wait_for(lambda:profile(('notepad.exe','explorer.exe'))==shared_rc,70), 'Original Box64 settings were not observed'
    assert default_digest==d.shell('sha256sum',shared_rc)
    (out/'outcome.txt').write_text('Ubisoft login fields visible for 60 seconds. Ubisoft used its own Box64 file. Notepad used the original Box64 file on the same drive.\n')
    print((out/'outcome.txt').read_text(),flush=True)


try:
    run()
finally:
    u.evidence()
    (out/'final-report.xml').write_text(u.report())
