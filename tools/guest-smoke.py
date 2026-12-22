"""Compare the same application screens, under the same emulator settings."""
from pathlib import Path
import re
import subprocess
import time
from xml.etree import ElementTree as ET
from PIL import Image, ImageChops

package = 'com.stash.app.debug'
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

for build in ('candidate',):
    apk, = Path(build).rglob('*.apk')
    adb('logcat', '-c')
    adb('install', '-g', str(apk))
    try:
        adb('shell', 'am', 'start', '-W', '-n', package + '/com.stash.app.MainActivity')
        time.sleep(15)
        ui = capture(build, 'home')
        options = [n for n in ui.iter() if any(n.get(a,'').strip().casefold() in
            {'buscar','busca','search','pesquisar','pesquisa'} for a in ('text','content-desc'))]
        assert options, 'Search tab not present'
        tap(options[-1])
        time.sleep(3)
        adb('shell', 'input', 'keyevent', 'KEYCODE_ESCAPE')
        time.sleep(1)
        ui = capture(build, 'search')
        assert any(n.get('class') == 'android.widget.EditText' for n in ui.iter()), 'No search field'
        tap(next(n for n in ui.iter() if n.get('class') == 'android.widget.EditText'))
        time.sleep(1)
        adb('shell','input','text','Monkeys%sSpinning%sMonkeys')
        adb('shell','input','keyevent','KEYCODE_ENTER')
        time.sleep(12)
        ui=capture(build,'all')
        played=[]
        for name in ('Songs','YouTube'):
            tabs=[n for n in ui.iter() if n.get('text','').lower()==name.lower()]
            if not tabs:
                print(name,'missing chip')
                continue
            tap(tabs[0])
            adb('logcat','-c')
            for delay in (8,16):
                time.sleep(delay)
                ui=capture(build,name+'-results')
                rows=[n for n in ui.iter() if 'monkeys spinning' in n.get('text','').lower() and n.get('class')!='android.widget.EditText' and int(re.findall(r'\d+',n.get('bounds'))[1]) < 910]
                if rows: break
            print(name,'matches',len(rows))
            if not rows: continue
            tap(rows[0])
            running=False
            for delay in (6,14,28):
                time.sleep(delay)
                ui=capture(build,name+'-play-'+str(delay))
                dump=adb('shell','dumpsys','media_session').decode(errors='ignore')
                states=re.findall(r'state=PlaybackState \{state=([^,]+), position=([0-9-]+)',dump)
                print(name,set(states))
                if any('PLAYING' in state and int(pos)>0 for state,pos in states): running=True
            logs=adb('logcat','-d').decode(errors='ignore')
            print(name,set(re.findall(r'ATTEMPT_[A-Z_]+|NATIVE_REASON_[A-Z_]+|LOGIN_REQUIRED|audioResponse client=\w+ http=\d+ status=\w+',logs)))
            if running: played.append(name)
        print('playing with nonzero position',played)
        assert len(played)==2, 'Playback not verified for both sources'
    finally:
        adb('shell','am','force-stop',package)
