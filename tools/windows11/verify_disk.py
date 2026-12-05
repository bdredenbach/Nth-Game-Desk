"""Inspect the test guest's empty system disk without changing partitions or accepting setup terms."""
from pathlib import Path
import sys,time,subprocess as s
sys.path.insert(0,'tools/ea-window-test')
import android as d
out=Path('evidence')
sock='/data/user/0/'+d.PKG+'/no_backup/windows11/monitor.sock'
def send(command):
    # The monitor is private to the app ID. The Android guest is a disposable test install.
    s.run(['adb','shell','run-as',d.PKG,'nc','-w','1','-U',sock],input=(command+'\n').encode(),stdout=s.DEVNULL,stderr=s.DEVNULL,timeout=7)
def snap():
    data=d.adb('exec-out','screencap','-p')
    text=s.run(['tesseract','stdin','stdout','--psm','11'],input=data,capture_output=True).stdout.decode(errors='replace')
    return data,text.lower()
send('sendkey shift-f10')
for _ in range(25):
    time.sleep(2)
    data,txt=snap()
    if any(w in txt for w in ('command prompt','system32','administrator','microsoft corporation')):break
else:raise AssertionError('Windows command prompt did not appear')
def enter(line):
    for c in line:
        send('sendkey '+('spc' if c==' ' else c))
    send('sendkey ret')
enter('diskpart')
for _ in range(25):
    time.sleep(2)
    if 'diskpart' in snap()[1]:break
enter('list disk')
for _ in range(20):
    time.sleep(2)
    img,txt=snap()
    if '80' in txt and ('online' in txt or 'disk 0' in txt) and 'gb' in txt:
        (out/'windows-disk.png').write_bytes(img)
        (out/'windows-disk.txt').write_text(txt)
        print('Windows PE reports the 80 GB virtual disk.');break
else:raise AssertionError('Could not verify the disk in Windows PE: '+txt)
