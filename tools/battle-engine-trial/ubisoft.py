"""Test only Ubisoft on a separate Android instance using the proven Battle browser profile."""
import importlib.util
import re
import time
from pathlib import Path
from trial import configure, extra

spec=importlib.util.spec_from_file_location('setup','tools/ubisoft-setup-test/android.py')
u=importlib.util.module_from_spec(spec)
spec.loader.exec_module(u)
d=u.d
u.prepare()
u.install()
drive=u.drive_file.read_text()
cfg=drive.split('/.wine/')[0]+'/.container'
d.home()
orig=configure(d,cfg,drive,'ubisoft-browser')
dest=Path('evidence/ubisoft-browser')
dest.mkdir()
try:
    shortcut=d.DATA+'/files/ubisoft-renderer.desktop'
    exe='C:/Program Files (x86)/Ubisoft/Ubisoft Game Launcher/upc.exe'
    flags='--disable-gpu-compositing --in-process-gpu --use-gl=swiftshader'
    data='[Desktop Entry]\nExec=wine '+exe+'\n[Extra Data]\nexecArgs='+flags+'\n'
    d.adb('shell','cat > '+shortcut,data=data.encode(),check=True)
    d.shell('chmod','644',shortcut)
    cid=re.search(r'/xuser-(\d+)/',drive)[1]
    d.shell('am','start','-W','-n',d.DISPLAY,'--ei','container_id',cid,'--es','shortcut_path',shortcut,'--es','nth_game_id','ubisoft-connect','--ez','nth_game','true')
    def visible():
        png=u.screenshot('ubisoft-current.png')
        words=' '.join(w['text'] for w in u.words(png)).casefold()
        print('Ubisoft screen:',words[:500],flush=True)
        (dest/(str(int(time.monotonic()))+'.png')).write_bytes(png)
        return ('email' in words or 'e-mail' in words or 'password' in words) and ('sign in' in words or 'log in' in words or 'continue' in words)
    result='visible' if d.wait_for(visible,115,5) else 'not confirmed'
    (dest/'account-form.txt').write_text(result+'\n')
finally:
    u.evidence()
    extra(d,drive,dest)
    d.adb('shell','cat > '+cfg,data=orig,check=True)
