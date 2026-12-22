"""Check the default route through the actual Sonora interface."""
from pathlib import Path
import re
import subprocess
import time
from xml.etree import ElementTree as ET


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
        adb('shell', 'input', 'text', 'Monkeys%sSpinning%sMonkeys')
        adb('shell', 'input', 'keyevent', 'KEYCODE_ENTER')
        time.sleep(5)
        ui = capture(build,'results')
        songs = [n for n in ui.iter() if any(n.get(a,'').strip().casefold() in {'songs','músicas'}
                 for a in ('text','content-desc'))]
        assert songs, 'Missing music filter'
        tap(songs[0])
        for attempt in range(6):
            time.sleep(3)
            ui = capture(build,'songs')
            hits = [n for n in ui.iter() if 'monkeys spinning monkeys' in n.get('text','').lower()
                    and n.get('class') != 'android.widget.EditText']
            if hits:
                break
        assert hits, 'No matching public result in Songs'
        tap(hits[0])
        print('Selected result on the Songs tab')
        playing = 0
        native = False
        for attempt in range(24):
            time.sleep(4)
            services = adb('shell','dumpsys','activity','services',package).decode(errors='replace')
            native = native or 'com.metrolist.android.playback.MusicService' in services
            sessions = adb('shell','dumpsys','media_session').decode(errors='replace')
            active = package in sessions and re.search(r'PlaybackState\s*\{state=(?:PLAYING|3\b)', sessions)
            playing = playing + 1 if active else 0
            if playing >= 3:
                break
        capture(build,'playing')
        print('Metrolist service present:', native, 'playing samples:', playing)
        assert native, 'Native music service not started'
        assert playing >= 3, 'No sustained playback in the Sonora media session'
    finally:
        events = adb('logcat','-d','-s','GuestAudio:I').decode(errors='replace')
        for event in sorted(set(re.findall(r'(?:NATIVE_REASON|ATTEMPT)_[A-Z_]+',events))):
            print(event,events.count(event))
        adb('uninstall',package)
