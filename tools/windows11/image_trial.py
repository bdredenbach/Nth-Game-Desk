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
early = len(sys.argv) > 2 and sys.argv[2] == 'start'
if early:
    with img.open('wb') as f:f.truncate(32*1024*1024)
    sp.run(['mkfs.fat','-n','NTHLOGS',str(img)],check=True)
    # This private VM started with a new sparse Windows target and the evaluation ISO.
    target=Path('windows.raw')
    import struct
    with target.open('rb') as f:
        header=f.read(2*1024**2)
    kinds=[header[n+4] for n in range(446,510,16)]
    print('Disposable target bytes:',target.stat().st_size,'allocated:',target.stat().st_blocks*512,
          'MBR partition types:',kinds,'GPT header:',header[512:520].hex(),flush=True)
    if target.stat().st_size != 80*1024**3: raise RuntimeError('Unexpected target capacity')
    if any(kinds):
        if sorted(kinds) != [0,0,0,238] or header[512:520]!=b'EFI PART':
            raise RuntimeError('Refusing a disk containing a partition')
        lba=struct.unpack_from('<Q',header,512+72)[0]
        count,item=struct.unpack_from('<II',header,512+80)
        if not (1<=count<=4096 and 128<=item<=1024 and (lba*512+count*item)<=len(header)):
            raise RuntimeError('Unexpected GPT layout')
        if any(any(header[lba*512+i*item:lba*512+i*item+16]) for i in range(count)):
            raise RuntimeError('Refusing a populated GPT on the disposable runner')
    batch=out/'collect.cmd'
    src=Path(os.environ['GITHUB_WORKSPACE'])/'tools/windows11/image-test.cmd'
    batch.write_bytes(src.read_text().replace('\r\n','\n').replace('\n','\r\n').encode('ascii'))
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
last=None
for _ in range(440):
    time.sleep(7)
    lines=sp.run(['mtype','-i',str(img),'::status.txt'],capture_output=True).stdout.decode(errors='replace').strip()
    if lines and lines!=last:
        print('Windows PE:',lines,flush=True);last=lines
    if sp.run(['mdir','-i',str(img),'::done.txt'],capture_output=True).returncode==0:break
    if early and 'PARTITIONS_READY' in lines:break
snap('deployment-console')
sp.run(['mcopy','-o','-i',str(img),'::*.txt',str(out)+'/'],capture_output=True)
for name in ('names.txt','wpeinit.txt','disk-info.txt','disk-create.txt','image-info.txt','apply.txt','boot-files.txt','status.txt'):
    f=out/name
    if f.is_file():
        b=f.read_bytes();print(name,b.decode('utf-16' if b.startswith((b'\xff\xfe',b'\xfe\xff')) else 'utf-8',errors='replace')[-2500:],flush=True)
if early:
    if (out/'done.txt').exists() and 'FAILED' in (out/'done.txt').read_text():raise AssertionError('Initial guest checks failed')
    sys.exit(0)
done=out/'done.txt'
assert done.is_file() and done.read_text().strip()=='OK', 'Inspect the last stage and the retained guest logs.'
# Power down, then boot the same verified disposable disk using the public drive button.
key('alt-f4');time.sleep(1)
def tap(label):
    assert d.wait_for(lambda:d.tap(label),75,1),label
tap('Close');tap('Close')
time.sleep(4);d.home();tap('Windows 11');tap('Boot Windows drive')
end=time.monotonic()+600;last=None
while time.monotonic()<end:
    txt=snap('installed-windows')
    if txt!=last:print('Installed boot:',txt[:320],flush=True);last=txt
    if any(t in txt for t in ('country or region','getting ready','getting devices','just a moment','username','keyboard layout','why did my pc restart','license agreement','is this the right','please wait a moment','please keep your computer on','getting things ready')):
        print('Windows guest booted from the applied image:',txt[:400],flush=True);break
else:raise AssertionError('Installed Windows did not reach an identifiable first-boot screen within the observation period')
