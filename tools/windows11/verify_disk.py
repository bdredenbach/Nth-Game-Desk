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
def key(ch):hmp('sendkey '+ch+' 60');time.sleep(.12)
def enter(line):
    names={' ':'spc','\\':'backslash',':':'shift-semicolon','/':'slash','.':'dot'}
    for c in line:key(names.get(c,c))
    key('ret')
def snap(label):
    data=sp.check_output(['adb','-s',os.environ['ANDROID_SERIAL'],'exec-out','screencap','-p'])
    im=Image.open(io.BytesIO(data));im=im.resize((im.width*2,im.height*2))
    buf=io.BytesIO();im.save(buf,'PNG')
    txt=sp.run(['tesseract','stdin','stdout','--psm','6'],input=buf.getvalue(),capture_output=True).stdout.decode(errors='replace').lower()
    (out/(label+'.png')).write_bytes(data);(out/(label+'.txt')).write_text(txt)
    return txt
key('shift-f10')
time.sleep(7);snap('guest-shell')
enter(r'type x:\windows\panther\setuperr.log');time.sleep(2);snap('panther-errors')
enter('diskpart');time.sleep(12);enter('list disk')
ok=False
for i in range(12):
    time.sleep(3)
    txt=snap('windows-disk')
    if 'online' in txt and re.search(r'8[0o]\s*g[b8]',txt):
        ok=True;break
    if i in (3,7):enter('list disk')
enter('list volume');time.sleep(4);snap('windows-volumes')
enter('exit')
print('DiskPart output:',txt[:2500],flush=True)
assert ok,'Inspect the saved DiskPart screenshot for the hardware capacity.'
