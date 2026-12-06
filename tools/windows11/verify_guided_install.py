"""Install Windows using only the controls available to a new Android user."""
import re
import sys
import time
from verify_setup import d, dump, labels, out, vm
from verify_image_install import tap, wait

def select_iso():
    if d.tap('Windows11-arm64.iso'):
        return True
    if d.tap('Downloads'):
        return False
    for node in dump():
        if node.get('content-desc') in ('Show roots', 'Show navigation drawer'):
            x,y,right,bottom=map(int,re.findall(r'\d+',node.get('bounds')))
            d.shell('input','tap',str((x+right)//2),str((y+bottom)//2))
            break
    return False

def await_label(expected,seconds):
    end=time.monotonic()+seconds
    last=None
    while time.monotonic()<end:
        visible=labels()
        if visible!=last:
            print('Android:',visible,flush=True)
            last=visible
        if any(expected in v for v in visible):
            return
        if any('could not' in v.lower() or 'unrecognized installation' in v.lower() for v in visible):
            raise RuntimeError(visible)
        time.sleep(3)
    raise RuntimeError(('Waiting for '+expected,last))

stage=sys.argv[1]
try:
    if stage=='choose':
        d.home()
        def open_guide():
            if d.tap('Guided Windows install'):
                return True
            if 'PC games' in labels():
                d.tap('Windows 11')
            return False
        assert d.wait_for(open_guide,240,1),labels()
        assert d.wait_for(select_iso,90,1),labels()
        await_label('Windows 11 Enterprise Evaluation',700)
        tap('Back')
        tap('Choose edition')
        await_label('Windows 11 Enterprise Evaluation',30)
    elif stage=='install':
        tap('Install')
        await_label('Installing Windows. Keep Game Desk open',360)
    elif stage=='boot':
        await_label('Windows image drive · offline',4200)
        assert d.shell('run-as',d.PKG,'ls',vm+'/image-install/guided-installed').endswith('guided-installed')
        wait('guided-first-boot',['getting ready','getting devices','country or region','keyboard layout','just a moment'],1500,12)
    else:
        raise ValueError(stage)
finally:
    (out/('guided-'+stage+'.txt')).write_text(str(labels())+'\n'+d.shell('run-as',d.PKG,'cat',vm+'/image-install/last-boot.txt'))
    (out/('guided-'+stage+'.png')).write_bytes(d.adb('exec-out','screencap','-p'))
    guidelog=d.adb('exec-out','run-as',d.PKG,'cat',vm+'/image-install/guided-v1.img')
    if len(guidelog)==16*1024*1024:
        import gzip
        (out/('guided-'+stage+'-helper.gz')).write_bytes(gzip.compress(guidelog,mtime=0))
