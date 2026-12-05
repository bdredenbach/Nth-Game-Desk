"""Exercise the packaged ARM64 machine and firmware combinations before the UI test."""
from pathlib import Path
import os, subprocess as sp, shutil, time, concurrent.futures as futures, zipfile
root=Path.cwd();out=root/'evidence';out.mkdir(exist_ok=True)
with zipfile.ZipFile('GameDesk.apk') as z:
    for e in ('musl','qemu','tpm'):
        p=root/('libwin11'+e+'.so');p.write_bytes(z.read('lib/arm64-v8a/'+p.name));p.chmod(0o755)
    (root/'runtime.zip').write_bytes(z.read('assets/windows11/runtime.zip'))
with zipfile.ZipFile('runtime.zip') as z:z.extractall('engine')
sp.run(['dpkg-deb','-x','book.deb','book'],check=True)
shutil.copyfile('book/usr/share/AAVMF/AAVMF_CODE.fd','engine/uefi.fd')
sp.run(['dpkg-deb','-x','seabios.deb','bios'],check=True)
shutil.copyfile('bios/usr/share/seabios/vgabios-ramfb.bin','engine/share/vgabios-ramfb.bin')
def probe(cfg):
    name,cpu,extra,with_tpm=cfg
    d=out/name;d.mkdir();shutil.copyfile('engine/vars-template.fd',d/'vars');(d/'tpm').mkdir()
    pre=[str(root/'libwin11musl.so'),'--library-path',str(root/'engine/lib')]
    sec=None
    try:
        if with_tpm:
            sec=sp.Popen(pre+[root/'libwin11tpm.so','socket','--tpm2','--tpmstate','dir=tpm','--ctrl','type=unixio,path=tpm.sock','--terminate','--seccomp','action=none'],cwd=d,stderr=open(d/'tpm-log','w'))
            for n in range(100):
                if (d/'tpm.sock').exists():break
                time.sleep(.05)
        args=pre+[root/'libwin11qemu.so','-no-user-config','-nodefaults','-machine','virt,acpi=on,gic-version=3'+extra,'-accel','tcg,thread=multi,split-wx=on,tb-size=128','-cpu',cpu,'-smp','4','-m','4096','-L',root/'engine/share','-drive','if=pflash,format=raw,unit=0,readonly=on,file='+str(root/'engine/uefi.fd'),'-drive','if=pflash,format=raw,unit=1,file=vars','-device','ramfb','-device','qemu-xhci,id=usb','-device','usb-kbd,bus=usb.0','-device','usb-tablet,bus=usb.0','-netdev','user,id=net','-device','usb-net,netdev=net,bus=usb.0','-display','none','-monitor','stdio','-serial','file:serial','-d','guest_errors,int','-D','trace']
        if with_tpm:args+=['-chardev','socket,id=tpm,path=tpm.sock','-tpmdev','emulator,id=tpm0,chardev=tpm','-device','tpm-tis-device,tpmdev=tpm0']
        guest=sp.Popen(args,cwd=d,stdin=sp.PIPE,stdout=open(d/'info','w'),stderr=open(d/'err','w'))
        try:
            time.sleep(12)
            if guest.poll() is None:
                guest.stdin.write(b'info registers\nscreendump guest.ppm\nquit\n');guest.stdin.flush()
                guest.wait(timeout=4)
        finally:
            if guest.poll() is None:guest.kill();guest.wait()
        for n in ('trace','serial'):
            p=d/n
            if p.exists():
                raw=p.read_bytes()[:180000];p.write_bytes(raw)
        msg=(d/'serial').read_text(errors='replace') if (d/'serial').exists() else (d/'err').read_text()
        print(name,msg[-350:],flush=True)
    finally:
        if sec and sec.poll() is None:sec.kill();sec.wait()
        for n in ('vars','guest.ppm','tpm.sock'):(d/n).unlink(missing_ok=True)
        shutil.rmtree(d/'tpm')
configs = [('with-tpm','neoverse-n1','',True),('without-tpm','neoverse-n1','',False)]
with futures.ThreadPoolExecutor(2) as pool:list(pool.map(probe,configs))
good=(out/'with-tpm/serial').read_text()
assert 'BdsDxe' in good and 'Synchronous Exception' not in good, good
