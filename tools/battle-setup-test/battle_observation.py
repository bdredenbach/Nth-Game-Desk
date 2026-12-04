from pathlib import Path
import json
import re
import threading
import time
from xml.etree import ElementTree

ANSI = re.compile(r'\x1b\[[0-9;]*m')
GRAPHICS = re.compile(r'libegl|eglinitialize|eglcreatecontext|error initializing native|render process was terminated|no available renderers|X connection to :0 broken|runtime exited|segmentation|SIG(SEGV|ILL|KILL|BUS)|uncaught exception', re.I)
MEMORY = re.compile(r'\blmkd\b|lowmemorykiller|out of memory|oom.kill|killed process|memory limit', re.I)


def configure_trace(d, cfg):
    data = json.loads(d.shell('cat', cfg))
    opts = data.get('envVars','')
    directory = d.DATA+'/files/battle-box64-trace'
    d.shell('mkdir','-p',directory)
    uid = d.shell('stat','-c','%u:%g',d.DATA)
    assert re.fullmatch(r'\d+:\d+',uid)
    d.shell('chown',uid,directory)
    data['envVars'] = opts+' BOX64_LOG=1 BOX64_TRACE_FILE='+directory+'/box64-%pid.txt'
    # Keep existing permissions and SELinux label of the emulator's own drive config.
    d.adb('shell','cat > '+cfg,data=json.dumps(data).encode(),check=True)


def extra_files(d, dest, trace):
    prefix=d.ROOT
    items=[]
    for folder in (prefix+'/usr/lib', prefix+'/lib', '/system/lib64','/vendor/lib64','/system/lib','/vendor/lib'):
        paths = d.shell('find',folder,'-iname','libEGL*.so*').splitlines()
        for path in paths:
            if not path.startswith(folder+'/'): continue
            hdr=d.adb('exec-out','head','-c','20',path)
            if hdr.startswith(b'\x7fELF'):
                items.append([path,d.shell('readlink','-f',path),int.from_bytes(hdr[18:20],'little')])
    (dest/'egl-libraries.json').write_text(json.dumps(items,indent=2))
    if trace:
        directory=d.DATA+'/files/battle-box64-trace'
        paths=[p for p in d.shell('ls',directory).splitlines() if re.fullmatch(r'box64-\d+\.txt',p)]
        print('Box64 trace files:', len(paths),flush=True)
        extracts=[]
        for name in paths:
            source=directory+'/'+name
            # Only graphics, signals and executable names from the disposable test.
            lines=d.shell('grep','-iE','libegl|error initializing native|sigsegv|sigill|argv\\[0\\]|Error loading needed lib',source).splitlines()
            extracts.extend(name+' '+ANSI.sub('',line)[:550] for line in lines[:80])
        (dest/'box64-events.txt').write_text('\n'.join(extracts))
        (dest/'trace-inventory.txt').write_text(d.shell('ls','-l',directory))


class Observation:
    def __init__(self,d,name):
        self.d=d
        self.dir=Path('evidence')/name
        self.dir.mkdir(exist_ok=True)
        self.stop=threading.Event()
        self.samples=[]

    def start(self):
        d=self.d
        self.exit_before=d.shell('dumpsys','activity','exit-info',d.PKG)
        (self.dir/'exit-before.txt').write_text(self.exit_before)
        (self.dir/'cgroup-before.txt').write_text(d.shell('cat','/sys/fs/cgroup/memory.events'))
        d.adb('logcat','-b','all','-c')
        (self.dir/'start-clock.txt').write_text(d.shell('date','+%s'))
        self.thread=threading.Thread(target=self.sample,daemon=True)
        self.thread.start()

    def sample(self):
        d=self.d
        while not self.stop.is_set():
            mem=d.shell('cat','/proc/meminfo')
            ps=d.shell('ps','-A','-o','PID,NAME')
            names=[x.strip() for x in ps.splitlines() if re.search(r'com\.nthwinpc|battle\.net|agent\.exe|wineserver',x,re.I)]
            self.samples.append({'time':d.shell('date','+%s'),'available_kib':int(re.search(r'MemAvailable:\s+(\d+)',mem)[1]),'processes':names})
            self.stop.wait(4)

    def finish(self,trace):
        d=self.d
        self.stop.set()
        self.thread.join(20)
        (self.dir/'samples.json').write_text(json.dumps(self.samples,indent=2))
        after=d.shell('dumpsys','activity','exit-info',d.PKG)
        (self.dir/'exit-after.txt').write_text(after)
        (self.dir/'cgroup-after.txt').write_text(d.shell('cat','/sys/fs/cgroup/memory.events'))
        android=d.adb('logcat','-b','all','-d','-v','threadtime').decode(errors='replace')
        selected=[l[:1200] for l in android.splitlines() if GRAPHICS.search(l) or MEMORY.search(l) or ('com.nthwinpc' in l and re.search(r'kill|death|died|fatal',l,re.I))]
        (self.dir/'android-events.log').write_text('\n'.join(selected))
        raw=d.shell('cat',d.DATA+'/shared_prefs/last-runs.xml')
        root=ElementTree.fromstring(re.sub(r'[\x00-\x08\x0b\x0c\x0e-\x1f]', '', raw))
        record=root.find("string[@name='battle-net']")
        (self.dir/'session.txt').write_text(ANSI.sub('',record.text or '') if record is not None else '')
        (self.dir/'processes-after.txt').write_text(d.shell('ps','-A','-o','NAME,PID,PPID'))
        (self.dir/'device.txt').write_text('Android '+d.shell('getprop','ro.build.version.release')+' '+d.shell('getprop','ro.product.cpu.abi')+' pages='+d.shell('getconf','PAGESIZE'))
        extra_files(d,self.dir,trace)
        if self.samples:
            print(self.dir,'memory available KiB range',min(s['available_kib'] for s in self.samples),max(s['available_kib'] for s in self.samples),'samples',len(self.samples),flush=True)
        print(self.dir,'Android exit history identical before/after:',self.exit_before==after,flush=True)
