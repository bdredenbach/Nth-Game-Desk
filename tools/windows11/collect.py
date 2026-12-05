"""Read disk capacity from an actual Windows PE session on the disposable Android test runner."""
from pathlib import Path
import sys,time,subprocess as sp,socket,os,re
from PIL import Image
import io
sys.path.insert(0,'tools/ea-window-test')
import android as d
out=Path('evidence')
base=Path(sys.argv[1]);pkg=d.PKG
files=[base/'data'/pkg/'no_backup/windows11/monitor.sock',base/'user/0'/pkg/'no_backup/windows11/monitor.sock']
path=next((p for p in files if p.exists()),None)
if path is None:raise FileNotFoundError(files)
client=socket.socket(socket.AF_UNIX);client.settimeout(4)
# A relative path also respects the Unix-domain limit when RUNNER_TEMP is long.
os.chdir(path.parent)
client.connect('monitor.sock')
def read():
    b=b''
    while len(b)<200000 and not b.endswith(b'(qemu) '):
        a=client.recv(4096)
        if not a:break
        b+=a
    return b.decode(errors='replace')
read()
def hmp(cmd):
    client.sendall((cmd+'\n').encode());return read()
out=(Path(os.environ['GITHUB_WORKSPACE'])/'evidence')
(out/'devices.txt').write_text(hmp('info mice')+'\n'+hmp('info usb')+'\n'+hmp('info block'))
def key(ch):hmp('sendkey '+ch+' 40');time.sleep(.12)
def enter(line):
    names={' ':'spc','\\':'backslash',':':'shift-semicolon','/':'slash','.':'dot'}
    names.update({'%':'shift-5','(':'shift-9',')':'shift-0','@':'shift-2','*':'shift-8','-':'minus','=':'equal','&':'shift-7','>':'shift-dot'})
    for c in line:key(names.get(c,c))
    key('ret')
def snap(label):
    data=sp.check_output(['adb','-s',os.environ['ANDROID_SERIAL'],'exec-out','screencap','-p'])
    im=Image.open(io.BytesIO(data));im=im.resize((im.width*2,im.height*2))
    buf=io.BytesIO();im.save(buf,'PNG')
    txt=sp.run(['tesseract','stdin','stdout','--psm','6'],input=buf.getvalue(),capture_output=True).stdout.decode(errors='replace').lower()
    (out/(label+'.png')).write_bytes(data);(out/(label+'.txt')).write_text(txt)
    return txt

# Diagnostic-only removable media on this disposable runner, never the system disk.
import shutil
img=Path.cwd()/'nth-diagnostics.img'
with img.open('wb') as f:f.truncate(32*1024*1024)
sp.run(['mkfs.fat','-n','NTHLOGS',str(img)],check=True)
batch=out/'collect.cmd'
batch.write_bytes(('\r\n'.join([
 '@echo off', 'cd /d %~dp0',
 'echo Starting capture >capture.txt', 'tasklist >>capture.txt',
 'dir x:\\setup.exe >>capture.txt', 'dir d:\\sources\\install.* >>capture.txt',
 'dir d:\\sources\\setup*.exe >>capture.txt',
 'dir /a /s /b x:\\setupact*.log >paths.txt', 'dir /a /s /b x:\\setuperr*.log >>paths.txt',
 'setlocal enabledelayedexpansion', 'set n=0',
 'for /f "usebackq delims=" %%p in ("paths.txt") do (',
 ' if exist "%%p" (', '  set /a n+=1', '  copy /y "%%p" "log!n!.txt"', ' )', ')',
 'echo Captured>done.txt',
 'type paths.txt', '']) ).encode('ascii'))
sp.run(['mcopy','-i',str(img),str(batch),'::collect.cmd'],check=True)
ref=os.stat('windows.raw')
os.chown(img,ref.st_uid,ref.st_gid);os.chmod(img,0o600)
print(hmp('drive_add 0 if=none,id=probe,file=nth-diagnostics.img,format=raw,cache=writethrough'),flush=True)
print(hmp('device_add usb-storage,id=probeusb,drive=probe,bus=usb.0,port=6,removable=on'),flush=True)
time.sleep(8)
current=snap('before-collector')
if 'notepad' in current and (' - notepad' in current or 'file edit' in current or 'setupact -' in current or 'setupact.log -' in current):
    key('alt-f4');time.sleep(4)
current=snap('before-collector-prompt')
if 'cmd.exe' not in current and 'sources>' not in current:
    key('shift-f10');time.sleep(6)
enter(r'for %d in (c d e f g h i) do @if exist %d:\collect.cmd call %d:\collect.cmd')
for _ in range(35):
    time.sleep(2)
    if sp.run(['mdir','-i',str(img),'::done.txt'],capture_output=True).returncode==0:break
snap('probe-console')
for dest in ('paths.txt','capture.txt','log*.txt','done.txt'):
    sp.run(['mcopy','-o','-i',str(img),'::'+dest,str(out)+'/'],capture_output=True)
for p in sorted(out.glob('log*.txt')):
    if not re.fullmatch(r'log\d+\.txt',p.name):continue
    b=p.read_bytes()
    txt=b.decode('utf-16' if b.startswith((b'\xff\xfe',b'\xfe\xff')) else 'utf-8-sig',errors='replace')
    print(p.name,txt[-1600:],flush=True)
print('Guest log paths:',(out/'paths.txt').read_text(errors='replace') if (out/'paths.txt').exists() else '(unavailable)',flush=True)
# Try the installer on the DVD with the Windows image picked explicitly. The
# default command prompt on these media normally starts on X:\Sources.
enter(r'd:')
enter(r'cd \sources')
enter(r'setup.exe /installfrom d:\sources\install.wim')
for i in range(12):
    time.sleep(5)
    txt=snap('explicit-installer')
    if 'input method' in txt or 'install now' in txt or 'language to install' in txt:
        print('Explicit installer:',txt[:1000],flush=True);break
if 'input method' not in txt and 'install now' not in txt and 'language to install' not in txt:
    key('alt-tab');time.sleep(3);print('Other guest window:',snap('explicit-other-window')[:1000],flush=True)
assert (out/'done.txt').exists(), 'Windows did not finish copying its diagnostic logs'
