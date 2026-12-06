import time
from verify_setup import d, labels, out, screen, vm
d.home()
assert d.wait_for(lambda:d.tap('Windows 11'),120,1),labels()
assert d.wait_for(lambda:d.tap('Start Setup with English (US)'),90,1),labels()
assert d.wait_for(lambda:'Windows Setup · English (US) · offline' in labels(),120,1),labels()
last=None
end=time.monotonic()+420
try:
    while time.monotonic()<end:
        data,words=screen()
        text=' '.join(w for w,_ in words).lower()
        if text!=last:print(text[:380],flush=True);last=text
        (out/'retained-iso.png').write_bytes(data)
        if 'press any key' in text:d.tap('Space')
        if 'license terms' in text or 'applicable notices' in text:
            print('The retained ISO reached the Windows license terms.',flush=True)
            break
        time.sleep(3)
    else:raise AssertionError(last)
finally:
    for name in ('last-boot.txt','firmware.log'):
        (out/(name+'.txt')).write_text(d.shell('run-as',d.PKG,'cat',vm+'/'+name))
