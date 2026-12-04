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

    # Exercise the other real shelf entries after Battle on this same drive. This
    # checks setup entry points and GOG's offline picker without account credentials.
    results={}
    d.home()
    try:
        assert d.wait_for(lambda:d.tap('GOG'),30)
        assert d.wait_for(lambda:d.tap('Select files'),30)
        assert d.wait_for(lambda:'documentsui' in d.shell('dumpsys','activity','activities').lower()
                          or 'documentsui' in d.shell('dumpsys','window').lower(),25)
        assert profile()==normal
        results['GOG']='offline game file picker opened'
    except (AssertionError, RuntimeError) as error:
        results['GOG']='failed '+str(error)
    for label, action, key in [('Steam','Install Steam','steam-client'),('Epic','Install Epic launcher','epic-client'),
                               ('EA','Install EA app','ea-client')]:
        d.home()
        try:
            assert d.wait_for(lambda:d.tap(label),30), 'shelf action'
            assert d.wait_for(lambda:d.tap(action),45), 'installer action'
            assert d.wait_for(lambda:'Loading the system Vulkan driver' in session(key) or
                              'Starting Wine and Box64' in session(key),300,2), 'Windows startup'
            text=session(key)
            (out/(label+'-setup-session.txt')).write_text(text)
            assert 'vortek / virgl · wined3d' in text,text
            assert digest()==baseline and profile()==normal
            results[label]='official setup started through regular renderer'
        except (AssertionError, RuntimeError) as error:
            results[label]='failed '+str(error)
        print(label,results[label],flush=True)
    (out/'other-shelf-actions.json').write_text(json.dumps(results,indent=2))
    assert all(not value.startswith('failed') for value in results.values()),results
