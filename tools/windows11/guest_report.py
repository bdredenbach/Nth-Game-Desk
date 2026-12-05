"""Read the Windows test guest's own disk/Setup reports onto a temporary test USB drive."""
from pathlib import Path
import sys,subprocess as sp,socket,os,time
root=Path(os.environ['GITHUB_WORKSPACE']);out=root/'evidence'
base=Path(sys.argv[1]);home=next(p for p in [base/'data/com.nthwinpc/no_backup/windows11',base/'user/0/com.nthwinpc/no_backup/windows11'] if (p/'monitor.sock').exists())
owner=(home/'windows.raw').stat()
image=home/'qa-diagnostics.img'
with image.open('wb') as f:f.truncate(64*1024**2)
os.chown(image,owner.st_uid,owner.st_gid)
sp.run(['mkfs.fat','-n','NTHREPORT',image],check=True,stdout=sp.DEVNULL)
cmd=root/'nth.cmd'
lines=['@echo off','set dest=%~dp0',r'(echo list disk& echo list volume& echo exit)>X:\nth-list.txt',r'diskpart /s X:\nth-list.txt >"%dest%disk.txt"',r'dir X:\setupact.log /s /b >"%dest%paths.txt"',r'for /f "usebackq delims=" %%F in ("%dest%paths.txt") do type "%%F" >>"%dest%setup.txt"',r'echo done>"%dest%done.txt"']
cmd.write_bytes(('\r\n'.join(lines)+'\r\n').encode())
sp.run(['mcopy','-i',image,cmd,'::nth.cmd'],check=True)
os.chdir(home);c=socket.socket(socket.AF_UNIX);c.settimeout(4);c.connect('monitor.sock')
def recv():
    b=b''
    while len(b)<200000 and not b.endswith(b'(qemu) '):
        t=c.recv(4096)
        if not t:break
        b+=t
    return b.decode(errors='replace')
recv()
def hmp(line):
    c.sendall((line+'\n').encode());return recv()
def key(value):hmp('sendkey '+value+' 45');time.sleep(.11)
(out/'windows-devices.txt').write_text(hmp('info mice')+hmp('info block')+hmp('info usb'))
res=hmp('drive_add 0 if=none,id=diagd,format=raw,file=qa-diagnostics.img')+hmp('device_add usb-storage,bus=usb.0,port=6,drive=diagd,id=diagusb')
(out/'diagnostic-attach.txt').write_text(res)
if 'Error:' in res:raise RuntimeError(res)
key('shift-f10'); time.sleep(7)
def screenshot(name):
    data=sp.check_output(['adb','-s',os.environ['ANDROID_SERIAL'],'exec-out','screencap','-p'])
    (out/name).write_bytes(data)
screenshot('windows-command.png')
line=r'for %i in (c d e f g h i j k l m) do if exist %i:\nth.cmd call %i:\nth.cmd'
names={' ':'spc','\\':'backslash',':':'shift-semicolon','%':'shift-5','(':'shift-9',')':'shift-0','.':'dot'}
for ch in line:key(names.get(ch,ch))
key('ret');time.sleep(2);screenshot('windows-command-sent.png')
for i in range(42):
    time.sleep(2)
    v=sp.run(['mtype','-i',str(image),'::done.txt'],stdout=sp.PIPE,stderr=sp.DEVNULL)
    if v.returncode==0 and b'done' in v.stdout:break
else:
    screenshot('windows-command-final.png')
    raise RuntimeError('The guest did not finish writing the report.')
hmp('device_del diagusb');time.sleep(1)
for src,dest in [('disk.txt','windows-disk.txt'),('setup.txt','windows-setupact.txt'),('paths.txt','windows-log-paths.txt')]:
    r=sp.run(['mtype','-i',str(image),'::'+src],stdout=sp.PIPE,stderr=sp.DEVNULL)
    if r.returncode==0:(out/dest).write_bytes(r.stdout)
report=(out/'windows-disk.txt').read_bytes().replace(b'\x00',b'').lower()
print(report[:3500].decode(errors='replace'))
assert b'80 gb' in report,'80 GB virtual disk missing in Windows PE'
