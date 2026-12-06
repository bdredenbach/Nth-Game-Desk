"""Open the legacy Microsoft Setup UI on the same Windows PE desktop without changing the disk."""
import time
from verify_setup import d, labels, out, screen, clickword

def tap(label):
    assert d.wait_for(lambda:d.tap(label),60,1), labels()

def read(tag):
    pixels,words=screen()
    (out/(tag+'.png')).write_bytes(pixels)
    content=' '.join(w for w,_ in words).lower()
    (out/(tag+'.txt')).write_text(content)
    return words,content

def wait(tag,cues,seconds):
    end=time.monotonic()+seconds
    last=None
    while time.monotonic()<end:
        words,line=read(tag)
        if line!=last: print(tag,line[:600],flush=True);last=line
        if any(s in line for s in cues):return words,line
        time.sleep(4)
    raise AssertionError((tag,last))
tap('Setup tools');tap('Open command prompt')
wait('legacy-prompt',['cmd.exe','sources>','sources >','icrosoft windows [version'],85)
# The diagnostic sends a fixed command to the app's QEMU keyboard on the disposable runner.
import socket,os,sys
from pathlib import Path
base=Path(sys.argv[1]);home=next(p for p in [base/'data'/d.PKG/'no_backup/windows11',base/'user/0'/d.PKG/'no_backup/windows11'] if (p/'monitor.sock').exists())
directory=os.getcwd()
os.chdir(home)
client=socket.socket(socket.AF_UNIX)
client.settimeout(5);client.connect('monitor.sock')
os.chdir(directory)
def reply():
    data=b''
    while not data.endswith(b'(qemu) '):
        chunk=client.recv(4096)
        if not chunk:raise IOError('closed monitor')
        data+=chunk
reply()
names={' ':'spc',':':'shift-semicolon','.':'dot','/':'slash','\\':'backslash'}
for key in [names.get(c,c) for c in r'x:\setup.exe /legacy']+['ret']:
    client.sendall(('sendkey '+key+' 40\n').encode());reply();time.sleep(.12)
words,line=wait('legacy-setup',['language to install','install now','time and currency','language and other preferences','select the operating system'],150)
if 'next' in line and clickword(words,'next'):
    wait('legacy-next',['install now','repair your computer','license terms','activate windows','select the operating system'],90)
print('Microsoft legacy Setup responded from the stalled desktop.',flush=True)
