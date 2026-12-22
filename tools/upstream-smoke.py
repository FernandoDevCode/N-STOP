"""Compare the same application screens, under the same emulator settings."""
from pathlib import Path
import re
import subprocess
import time
from xml.etree import ElementTree as ET
from PIL import Image, ImageChops

package = 'com.metrolist.music'
out = Path('screen-check')
out.mkdir(exist_ok=True)

def adb(*args):
    return subprocess.check_output(['adb', *args], timeout=130)

def screen():
    adb('shell', 'uiautomator', 'dump', '/sdcard/window.xml')
    return ET.fromstring(adb('exec-out', 'cat', '/sdcard/window.xml'))

def capture(build, page):
    assert adb('shell', 'pidof', package).strip()
    path = out / (build + '-' + page + '.png')
    path.write_bytes(adb('exec-out', 'screencap', '-p'))
    tree = screen()
    assert any(n.get('package') == package for n in tree.iter()), 'Sonora not in foreground'
    return tree

def tap(node):
    left, top, right, bottom = map(int, re.findall(r'\d+', node.get('bounds')))
    adb('shell', 'input', 'tap', str((left + right)//2), str((top + bottom)//2))


def inspect(label):
    time.sleep(4)
    (out/(label+'.png')).write_bytes(adb('exec-out','screencap','-p'))
    ui=screen()
    nodes=[(n.get('text') or n.get('content-desc') or '',n) for n in ui.iter()]
    print(label,[t[:60] for t,n in nodes if t][:22])
    return nodes
def link(url):
    adb('shell','am','start','-W','-a','android.intent.action.VIEW','-d',url,'-n',package+'/com.metrolist.android.MainActivity')
adb('install','-g','Metrolist.apk')
adb('shell','am','start','-W','-n',package+'/com.metrolist.android.MainActivity')
time.sleep(7)
for i in range(9):
    nodes=inspect('welcome'+str(i))
    opt=next((n for label in ['begin setup','no','skip','skip setup','continue without an account','not now','next','get started','continue','done','finish','start'] for t,n in nodes if t.lower()==label),None)
    if opt is None: break
    tap(opt)
link('https://music.youtube.com/search?q=Monkeys%20Spinning%20Monkeys')
time.sleep(8)
nodes=inspect('search')
if not any('monkeys spinning' in t.lower() for t,n in nodes):
    options=[n for t,n in nodes if 'search' in t.lower()]
    if options:
        tap(options[0])
        time.sleep(2)
        adb('shell','input','text','Monkeys%sSpinning%sMonkeys')
        adb('shell','input','keyevent','KEYCODE_ENTER')
        time.sleep(9)
        nodes=inspect('submitted')
tabs=[n for t,n in nodes if t.lower()=='songs']
if tabs:
    tap(tabs[0])
    time.sleep(6)
    nodes=inspect('songs')
rows=[n for t,n in nodes if 'monkeys spinning' in t.lower() and n.get('class')!='android.widget.EditText' and int(re.findall(r'\d+',n.get('bounds'))[1])>205]
assert not any('Step ' in t for t,n in nodes)
if rows: tap(rows[0])
else: link('https://music.youtube.com/watch?v=npdgUY5VkGk')
for i in range(5):
    time.sleep(9)
    inspect('play'+str(i))
    dump=adb('shell','dumpsys','media_session').decode(errors='ignore')
    print('states',set(re.findall(r'state=PlaybackState \{state=([^,]+), position=([0-9-]+)',dump)))

if not rows:
    print("No matched search item, used watch link")
