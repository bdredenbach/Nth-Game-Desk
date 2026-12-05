"""Observe each guest response to an Android press on the Windows Next button."""
from verify_setup import d,out,screen,dump
from PIL import Image
import io,time,subprocess as sp
from pathlib import Path
def sample(tag):
    data,words=screen();text=' '.join(s for s,b in words).lower()
    (out/('touch-'+tag+'.png')).write_bytes(data)
    (out/('touch-'+tag+'.txt')).write_text(text)
    print(tag,text[:400],flush=True)
    return data,text
def keyboard(text):return ('keyboard' in text and 'language settings' not in text and ('layout' in text or 'input method' in text or 'settings' in text))
data,txt=sample('before')
assert 'language settings' in txt or 'language to install' in txt
im=Image.open(io.BytesIO(data)).convert('RGB')
# Take outer edges of the Windows installer desktop, then map Microsoft's 800x600 page.
down=im.resize((im.width//4,im.height//4),Image.Resampling.NEAREST);pixels=down.load()
dots=[(x,y) for y in range(down.height) for x in range(down.width) if pixels[x,y]==(24,0,82)]
xx=[x for x,y in dots];yy=[y for x,y in dots]
x=round((min(xx)+(max(xx)+1-min(xx))*662/800)*4)
y=round((min(yy)+(max(yy)+1-min(yy))*536/600)*4)
(out/'touch-bounds.txt').write_text(str((x,y))+str([(n.get('class'),n.get('bounds')) for n in dump()]))
for tag,gesture in [('tap',['tap',x,y]),('press',['swipe',x,y,x,y,225])]:
    d.shell('input',*[str(v) for v in gesture]);time.sleep(3)
    for i in range(3):
        data,txt=sample(tag+str(i))
        if keyboard(txt):
            print('Windows advanced from an Android '+tag,flush=True)
            (out/'setup-after-tap.png').write_bytes(data)
            raise SystemExit(0)
        time.sleep(3)
d.tap('Enter');time.sleep(4)
sample('toolbar-enter')
raise AssertionError('Guest did not advance from two Android touch gestures')
