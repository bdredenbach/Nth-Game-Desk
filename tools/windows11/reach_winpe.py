import time
from verify_setup import d, labels, out, screen, vm
d.home()
def enter_setup():
    if d.tap('Start Setup with English (US)'): return True
    if 'PC games' in labels(): d.tap('Windows 11')
    return False
assert d.wait_for(enter_setup,240,1),labels()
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
        if 'microsoft' in text and ('lega' in text or 'windows 11 setup' in text):
            print('Windows PE Setup is open.',flush=True)
            break
        time.sleep(3)
    else:raise AssertionError(last)
finally:
    for name in ('last-boot.txt','firmware.log'):
        (out/(name+'.txt')).write_text(d.shell('run-as',d.PKG,'cat',vm+'/'+name))
