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
for _ in range(600):
    path=next((p for p in files if p.exists()),None)
    if path:break
    time.sleep(0.5)
else:raise FileNotFoundError(files)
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

img=Path('nth-locale.img')
with img.open('wb') as f:f.truncate(16*1024*1024)
sp.run(['mkfs.fat','-n','NTHSETUP',str(img)],check=True)
src=Path(os.environ['GITHUB_WORKSPACE'])/'tools/windows11/Autounattend.xml'
sp.run(['mcopy','-i',str(img),str(src),'::Autounattend.xml'],check=True)
ref=os.stat('windows.raw');os.chown(img,ref.st_uid,ref.st_gid);os.chmod(img,0o400)
for cmd in ['drive_add 0 if=none,id=locale,format=raw,file=nth-locale.img,readonly=on',
            'device_add usb-storage,id=locale-usb,drive=locale,bus=usb.0,port=5,removable=on']:
    a=hmp(cmd); print(a,flush=True);assert 'Error:' not in a
print('Locale-only Windows settings media attached before WinPE.',flush=True)
