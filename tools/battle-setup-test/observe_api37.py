"""Record stock candidate startup, then try a second ARM translator for the CAB helper."""
import json
import re
import shlex
import shutil
import subprocess
import time
from pathlib import Path
from xml.etree import ElementTree
import engine_trial as engine

d = engine.d
out = engine.out
def widgets():
    data=d.adb("exec-out","uiautomator","dump","/dev/tty",timeout=25)
    begin,end=data.find(b"<?xml"),data.rfind(b"</hierarchy>")
    if begin<0 or end<0:
        return []
    root=ElementTree.fromstring(data[begin:end+len(b"</hierarchy>")])
    return [n.get("text") for n in root.iter("node") if n.get("text")]

def snapshot(stage):
    (out/(stage+".png")).write_bytes(d.adb("exec-out","screencap","-p"))
    (out/(stage+"-ui.json")).write_text(json.dumps(widgets(), indent=2))
    (out/(stage+"-report.xml")).write_text(engine.report())
    (out/(stage+"-crashes.txt")).write_bytes(d.adb("logcat","-b","crash","-d","-t","1600"))

def preparation(timeout):
    end=time.monotonic()+timeout
    last=None
    while time.monotonic()<end:
        labels=widgets()
        report=engine.report()
        if (labels,report) != last:
            print("Visible:",str(labels)[:500],report[-600:],flush=True)
            last=(labels,report)
        if "Windows runtimes installed on the Nth Games drive." in report:
            return "ready"
        if "Could not extract the Visual C++ 2010 installer." in " ".join(labels):
            return "cab"
        if any(s in report for s in ["Bad system call","runtime exited with status","setup stopped.","failed to start"]):
            return "runtime"
        if any("version of Android" in l or "full screen" in l.lower() for l in labels):
            d.tap("OK","Got it")
        time.sleep(5)
    return "timeout"

def run():
    d.adb("root")
    d.adb("wait-for-device",check=True)
    d.adb("install","-g","GameDesk.apk",check=True,timeout=180)
    assert "versionName=0.1.62" in d.shell("dumpsys","package",d.PKG)
    d.shell("settings","put","secure","immersive_mode_confirmations","confirmed")
    d.home()
    result=preparation(420)
    snapshot("stock")
    print("Stock candidate result:",result,flush=True)
    if result=="cab":
        paths=d.shell("find",d.DATA+"/files/winetricks","-name","musl").splitlines()
        assert len(paths)==1 and re.fullmatch(r"/data/user/0/com\.nthwinpc/files/winetricks/[\w.-]+/musl",paths[0])
        folder=paths[0].rsplit("/",1)[0]
        qemu=shutil.which("qemu-aarch64-static")
        assert qemu
        d.adb("push",qemu,"/data/local/tmp/battle-qemu",check=True,timeout=90)
        prefix="cd "+shlex.quote(folder)+" && "
        wrapper='#!/system/bin/sh\nexec "'+folder+'/qemu-x86-helper" "'+folder+'/musl-arm64" "$@"\n'
        command=prefix+"cp /data/local/tmp/battle-qemu qemu-x86-helper && chmod 755 qemu-x86-helper && mv musl musl-arm64 && cat > musl && chmod 755 musl"
        d.adb("shell","run-as "+d.PKG+" sh -c "+shlex.quote(command),data=wrapper.encode(),check=True)
        d.tap("OK")
        d.home()
        d.tap("Finish Windows setup")
        result=preparation(420)
        snapshot("helper-retry")
        print("Result with CAB helper translated separately:",result,flush=True)
    if result=="ready":
        import os,runpy
        os.environ['SCENARIO']='fresh'
        runpy.run_path("tools/battle-setup-test/verify_private_setup.py",run_name="__main__")
    else:
        raise RuntimeError("The emulator could not prepare the Windows runtime: "+result)
try:
    run()
finally:
    snapshot("end")
    engine.logs()
