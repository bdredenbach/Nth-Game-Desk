"""Verify exported records after process death, using a disposable Android device."""
from pathlib import Path
import os
import socket
import subprocess
import sys
import tempfile
import time
import zipfile
from verify_setup import d, labels, out, vm
from verify_image_install import tap

image = vm + '/image-install'
def private_file(name, data):
    d.adb('shell', "run-as " + d.PKG + " sh -c 'cat > " + name + "'", data=data, check=True, timeout=90)

def seed():
    d.shell('run-as',d.PKG,'mkdir','-p',image)
    private_file(image+'/last-boot.txt',b'legacy guided QEMU output\n')
    private_file(vm+'/last-boot.txt',b'legacy standard QEMU output\n')
    with tempfile.TemporaryDirectory() as tmp, zipfile.ZipFile('GameDesk.apk') as apk:
        usb = Path(tmp)/'helper.img'
        usb.write_bytes(apk.read('assets/windows11/image-install.img'))
        stages = Path(tmp)/'stages'
        stages.write_bytes(b'@START\r\n@PICK\r\n@CHECK\r\n@APPLY\r\n')
        subprocess.run(['mcopy','-i',str(usb),str(stages),'::NTHLOG.TXT'],check=True)
        private_file(image+'/guided-v1.img',usb.read_bytes())

def checksum():
    return d.shell('run-as',d.PKG,'sha256sum',image+'/guided-v1.img')
def exported():
    paths=d.adb('shell', "find /sdcard/Download /sdcard/Documents -name 'Nth-Game-Desk-Windows-*.txt' 2>/dev/null").decode().splitlines()
    for path in sorted(paths,reverse=True):
        text=d.shell('cat',path.strip())
        if '=== Standard Windows Setup drive ===' in text:
            return path.strip(),text
    return None
def save(stage):
    before=checksum()
    d.home()
    tap('Windows 11')
    tap('Windows diagnostics')
    tap('Save log file')
    assert d.wait_for(lambda: d.tap('Save'),45,1),labels()
    value=d.wait_for(lambda: exported(),45,1)
    assert value,labels()
    path,text=value
    assert before==checksum()
    assert 'legacy guided QEMU output' in text and 'legacy standard QEMU output' in text
    assert '@APPLY' in text and 'Recent Android process exits' in text
    if stage=='legacy':
        assert 'No detailed DISM log found on this helper' in text
    else:
        assert 'Archived session before last start' in text
        assert '@ERROR Read selected edition 999 returned ' in text
        assert 'Windows DISM log (tail)' in text and 'error' in text.lower()
    (out/('export-'+stage+'.txt')).write_text(text)
    print('Read saved Android document after relaunch:',path,flush=True)
    d.shell('rm',path)

def enter_bad_edition(directory):
    # The test types an unlisted edition in this disposable guest, before any target-disk write.
    homes=[Path(directory)/part/d.PKG/'no_backup/windows11/image-install' for part in ('data','user/0')]
    monitor=next(p for p in homes if (p/'monitor.sock').exists())
    os.chdir(monitor)
    with socket.socket(socket.AF_UNIX) as s:
        s.settimeout(5)
        s.connect('monitor.sock')
        def prompt():
            buf=b''
            while not buf.endswith(b'(qemu) '):
                block=s.recv(4096)
                if not block: raise EOFError()
                buf+=block
            return buf
        prompt()
        for key in [*'nthinstall999','ret']:
            s.sendall(('sendkey '+key+' 50\n').encode())
            prompt()
            time.sleep(.18)

if __name__=='__main__':
    stage=sys.argv[1]
    if stage=='legacy':
        seed()
        save(stage)
    elif stage=='open':
        d.home()
        tap('Windows 11')
        tap('Guided Windows install')
        assert d.wait_for(lambda: 'Windows 11 Enterprise Evaluation' in labels(),700,3),labels()
    elif stage=='inject':
        enter_bad_edition(sys.argv[2])
    elif stage=='error':
        assert d.wait_for(lambda: any('Read selected edition 999 returned' in v for v in labels()),150,2),labels()
        save(stage)
    else:
        raise ValueError(stage)
