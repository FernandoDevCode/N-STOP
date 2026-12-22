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

for build in ('baseline', 'candidate'):
    apk, = Path(build).rglob('*.apk')
    adb('logcat', '-c')
    adb('install','-r','-g',str(apk))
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
        print(build, 'home and search ready')
        tap(next(n for n in ui.iter() if n.get('class') == 'android.widget.EditText'))
        time.sleep(1)
        adb('shell','input','text','Monkeys%sSpinning%sMonkeys')
        adb('shell','input','keyevent','KEYCODE_ENTER')
        time.sleep(8)
        ui = capture(build,'results')
        tabs = [n for n in ui.iter() if n.get('text','').lower() in ('songs','músicas')]
        if tabs: tap(tabs[0])
        time.sleep(7)
        ui = capture(build,'songs')
        results = [n for n in ui.iter() if 'monkeys spinning monkeys' in n.get('text','').lower() and n.get('class') != 'android.widget.EditText']
        print(build,'results',len(results))
        if results:
            tap(results[0])
            time.sleep(35)
            capture(build,'after-tap')
            services = adb('shell','dumpsys','activity','services',package).decode(errors='ignore')
            print(build,'native music service', 'com.metrolist.android.playback.MusicService' in services)
            print(build,sorted(set(re.findall(r'(?:NATIVE_REASON|ATTEMPT)_[A-Z_]+',adb('logcat','-d','-s','GuestAudio:I').decode(errors='ignore')))))
        adb('shell','am','force-stop',package)
    except Exception:
        for line in adb('logcat', '-b', 'crash', '-d').decode(errors='replace').splitlines():
            match = re.search(r'(?:Caused by: |E AndroidRuntime: )([\w.]+(?:Exception|Error))', line)
            if match:
                print(match.group(1))
            elif 'at com.stash.' in line or 'at com.metrolist.' in line:
                print(line[:180])
        raise
