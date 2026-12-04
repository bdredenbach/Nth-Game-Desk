"""Check routing with the APK source build, including recovery after a forced close."""
import json
import re
from xml.etree import ElementTree

from trial import extra


def verify(d,cfg,drive,out,reopen,report):
    def profile():
        data=json.loads(d.shell('cat',cfg))
        return {k:data.get(k) for k in ('graphicsDriver','graphicsDriverConfig','dxwrapper','dxwrapperConfig')}
    def digest():
        line=d.shell('sha256sum',d.ROOT+'/usr/lib/libGL.so.1.7.0')
        assert re.match(r'[0-9a-f]{64} ',line),line
        return line.split()[0]
    def session(key):
        root=ElementTree.fromstring(report())
        node=root.find("string[@name='"+key+"']")
        return (node.text or '') if node is not None else ''
    normal=profile()
    baseline=digest()
    d.adb('logcat','-b','crash','-c')
    reopen('candidate')
    after=session('battle-net')
    (out/'battle-session.txt').write_text(after)
    extra(d,drive,out)
    assert 'vortek / gladio · wined3d' in after,after
    assert digest()!=baseline
    assert profile()==normal
    crash=(out/'android-crashes.txt').read_text()
    assert not re.search(r'Fatal signal.*com\.nthwinpc|>>> com\.nthwinpc <<<',crash)
    d.home()
    cid=re.search(r'/xuser-(\d+)/',drive)[1]
    d.shell('am','start','-W','-n',d.DISPLAY,'--ei','container_id',cid,'--es','exec_path',drive+'/windows/system32/notepad.exe',
            '--es','nth_game_id','fixture-notepad','--ez','nth_game','true')
    assert d.wait_for(lambda: 'First Windows window' in session('fixture-notepad') or 'notepad.exe' in d.shell('ps','-A','-o','NAME').lower(),45)
    after=session('fixture-notepad')
    (out/'next-session.txt').write_text(after)
    assert 'vortek / virgl · wined3d' in after,after
    assert profile()==normal
    assert digest()==baseline
    (out/'restored.json').write_text(json.dumps({'saved_settings':normal,'original_gl_sha256':baseline,'restored_gl_sha256':digest()},indent=2))
    print('Unmodified shared settings and byte-identical VirGL driver confirmed after reopening a normal Windows app.',flush=True)
