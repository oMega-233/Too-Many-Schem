"""Android input and observation helpers for the disposable TMS34 AVD."""
from pathlib import Path
from dataclasses import dataclass
import subprocess as sp
import time
import os
import re

ROOT = Path(__file__).resolve().parents[2]
WORK = ROOT / '.gradle/android-test'
ADB = [str(WORK / 'sdk/platform-tools/adb'), '-s', 'emulator-5586']
GAME = 'io.anuke.mindustry'
DATA = '/sdcard/Android/data/' + GAME + '/files'
OUT = WORK / 'results'
OUT.mkdir(exist_ok=True)


def adb(*args, raw=False):
    result = sp.check_output([*ADB, *map(str, args)], timeout=24, env=dict(os.environ, HOME=str(WORK / "home")))
    return result if raw else result.decode().strip()


def shell(cmd):
    return adb('shell', cmd)


def check(condition, label):
    if not condition:
        raise AssertionError(label)
    print('PASS', label, flush=True)


def shot(name):
    png = adb('exec-out', 'screencap', '-p', raw=True)
    assert png.startswith(b'\x89PNG')
    (OUT / (name + '.png')).write_bytes(png)


@dataclass
class Node:
    kind: str
    key: str
    x: int
    y: int
    w: int
    h: int
    hit: str
    state: str
    text: str


class Screen:
    def __init__(self):
        self.read()

    def read(self):
        data = shell(f'cd {DATA} && touch scene.request || exit 1; '
                     'for i in $(seq 1 90); do [ -e scene.request ] || { cat scene.tsv; exit; }; sleep .04; done; exit 1')
        (OUT / 'last.tsv').write_text(data)
        head, *lines = data.splitlines()
        self.title, w, h, scale = head.split('\t')
        self.w, self.h, self.scale = int(w), int(h), float(scale)
        self.nodes = []
        for line in lines:
            kind, key, x, y, w, h, hit, state, text = (line+'\t').split('\t')[:9]
            self.nodes.append(Node(kind, key, int(x), int(y), int(w), int(h), hit, state, text))
        return self

    def matches(self, key):
        return [n for n in self.nodes if key in (n.key, n.kind, n.text)]

    def get(self, key, *, touch=False):
        nodes = self.matches(key)
        if touch:
            nodes = [n for n in nodes if n.hit == 'hit' and n.state != 'disabled']
            nodes.sort(key=lambda node: node.kind == "Label")
        if not nodes:
            raise AssertionError(f'{self.title}: missing {"touchable " if touch else ""}{key}')
        return nodes[0]

    def act(self, command, delay=.37):
        shell(command)
        time.sleep(delay)
        self.read()

    def held_drag(self, x, y, x2, y2):
        # Android's default draganddrop hold can end before the game's long press.
        commands = [f'input motionevent DOWN {x} {y}', 'sleep .7']
        commands.extend(f'input motionevent MOVE {x + (x2-x)*i//6} {y + (y2-y)*i//6}' for i in range(1, 7))
        commands.append(f'input motionevent UP {x2} {y2}')
        self.act('; '.join(commands))

    def tap(self, key, delay=.37):
        n = self.get(key, touch=True)
        self.act(f'input tap {n.x} {n.y}', delay)

    def hold(self, key):
        n = self.get(key, touch=True)
        self.act(f'input swipe {n.x} {n.y} {n.x} {n.y} 760')

    def back(self):
        self.act('input keyevent BACK', .6)

    def snap(self, name):
        shot(name)
        (OUT / (name + '.tsv')).write_bytes((OUT / 'last.tsv').read_bytes())

    def rotate(self, landscape):
        self.act('wm user-rotation lock ' + ('1' if landscape else '0'), 1.3)
        check((self.w > self.h) == landscape, f'rotation {self.w}x{self.h}')

    def count(self):
        return next(int(n.text.split()[0]) for n in self.nodes
                    if re.fullmatch(r'\d+ / \d+(?: \[orange\]! \d+)?', n.text))

    def pinch(self, x, y):
        result = shell(f'am instrument -w -e x {x} -e y {y} tms.test/.Gestures')
        assert 'INSTRUMENTATION_CODE: 0' in result, result
        time.sleep(.45)
        self.read()


def filters(s):
    count = s.count()
    if not s.matches('block-sidebar'):
        s.tap('toggle-block-filter')
    s.snap('filter-portrait')
    key = 'choice-titanium-conveyor'
    s.tap(key)
    included = s.count()
    check(0 < included < count, f'include {included}/{count}')
    s.tap(key)
    check(s.count() == count-included, 'exclude')
    s.tap(key)
    check(s.count() == count, 'neutral')
    s.hold(key)
    n = s.get('range-slider', touch=True)
    x = n.x + n.w//2 - int(10*s.scale)
    s.act(f'input swipe {x} {n.y} {n.x} {n.y} 480')
    check(s.get('range-max').text.isdigit(), 'finite upper limit')
    s.act(f'input swipe {2*n.x-x} {n.y} {n.x-n.w//3} {n.y} 460')
    check(int(s.get('range-min').text) > 0, 'lower limit')
    s.snap('range')
    s.tap('range-exact')
    check(s.get('range-min').text == s.get('range-max').text, 'exact count')
    s.tap('range-hide')
    check(s.get('range-hide').state == 'on', 'default block exclusion')
    s.tap('range-hide')
    s.tap('range-back')
    s.tap('planet-erekir')
    check(s.get('planet-erekir').state == 'on', 'Erekir')
    s.tap('planet-serpulo')
    s.tap('toggle-block-filter')
    check(not s.matches('block-sidebar') and s.count() == count, 'collapse and clear')
    for expected in [2, count-2, count]:
        s.tap('tag-Power')
        check(s.count() == expected, f'tag results {expected}')
    s.hold('tag-Power')
    check(s.count() == count-2, 'hide tag')
    s.hold('tag-Power')
    check(s.count() == count, 'restore tag')
    s.tap('edit-tags')
    s.snap('tags')
    s.back()


def contents():
    return set(shell(f"find {DATA}/schematics -type f -name '*.msch' -print0 | xargs -0 sha256sum").splitlines())


def toolbar(s, index):
    anchor = s.get('preview-clipboard', touch=True)
    buttons = [n for n in s.matches('ImageButton') if n.y == anchor.y and n.x > anchor.x and not n.key]
    button = buttons[index]
    s.act(f'input tap {button.x} {button.y}', 1)


def batch(s):
    s.tap('batch-toggle')
    s.snap('batch')
    a,b = s.get('schematic-card-0'), s.get('schematic-card-2')
    s.held_drag(a.x, a.y, b.x, b.y)
    check(s.get('batch-count').text.endswith('10/13'), 'hold and sweep 3 cards')
    s.tap('batch-select-all')
    check(s.get('batch-count').text.endswith('13/13'), 'select all')
    before = contents()
    s.tap('batch-tags', .85)
    s.snap('batch-tags')
    s.tap('draft-remove-tag')
    s.tap('batch-preview', .85)
    s.snap('tag-preview')
    affected = s.count()
    s.tap('batch-before')
    s.tap('batch-after')
    s.tap('batch-accept')
    check(contents() == before and s.matches('OK'), 'preview has no disk effects')
    s.tap('OK', 1.4)
    s.snap('batch-applied')
    check(len(contents()-before) == affected > 0, f'updated {affected} files')
    toolbar(s, 1)
    check(contents() == before, 'undo restores every path and byte')
    s.tap('batch-toggle')
    for key in ('rotate','rename','erase'):
        s.tap('batch-'+key, .8)
        s.snap('batch-'+key)
        check(s.title == 'BatchDialog' and s.get('batch-preview').hit == 'hit', 'configure '+key)
        if key == 'rotate':
            s.tap('corner-TOP_LEFT')
            s.tap('side-VERTICAL')
        if key == 'erase':
            s.tap('choice-titanium-conveyor')
        s.tap('batch-preview', .9)
        s.snap(key+'-preview')
        check(s.matches('batch-accept') and s.count() > 0, 'preview '+key)
        s.tap('batch-back')
        s.back()
    s.tap('batch-toggle')
    check(contents() == before, 'cancelled batch has no disk effects')


def draft(s):
    def canvas():
        values = s.get('DetailCanvas').text.split()
        return int(values[0]), values[1] == 'true', *map(float, values[2:])

    toolbar(s, 0)
    s.snap('empty')
    s.tap('block-conveyor')
    s.act('input tap 640 530')
    check(canvas()[:2] == (0, True), 'tap queues without committing')
    s.tap('confirmplace')
    check(canvas()[:2] == (1, False), 'confirm placement')
    s.held_drag(740, 530, 970, 530)
    s.snap('line')
    check(canvas()[:2] == (1, True), 'line is staged')
    outputs = ('save-schematic', 'copy-schematic', 'export-schematic')
    check(all(s.get(k).state == 'disabled' for k in outputs), 'no stale output during placement')
    s.tap('confirmplace')
    count, pending, zoom, *_ = canvas()
    check(count > 3 and not pending, 'commit line')
    check(all(s.get(k).state != 'disabled' for k in outputs), 'committed layout can be shared')
    s.pinch(785,530)
    check(canvas()[2] > zoom * 2 and canvas()[:2] == (count,False), 'pinch while building')
    s.snap('zoom')
    s.tap('cancel-plans')
    save = s.get('save-schematic')
    s.act(f'input tap {save.x-2*save.w} {save.y}')
    check(canvas()[0] == 1, 'one-step line undo')
    s.act(f'input tap {save.x-save.w} {save.y}')
    check(canvas()[0] == count, 'redo line')
    previous = canvas()[3:]
    s.act('input swipe 680 380 801 480 350')
    check(canvas()[3:] != previous and canvas()[0] == count, 'pan')
    s.tap('toggle-build-palette')
    s.rotate(False)
    s.snap('detail-portrait')
    s.tap('Back')
    s.tap('Discard', .85)
    s.snap('returned-portrait')
    first = s.get('schematic-card-0')
    s.act(f'input tap {first.x-first.w*2//5} {first.y-first.h*2//5}', .7)
    check(s.title == 'Details' and not s.matches('block-conveyor'), 'remember folded palette')
    s.tap('toggle-build-palette')
    s.snap('existing')
    s.tap('Back')


def android_tap(text):
    import xml.etree.ElementTree as xml
    tree = xml.fromstring(shell('uiautomator dump /data/local/tmp/tms-screen.xml >/dev/null && cat /data/local/tmp/tms-screen.xml'))
    for node in tree.iter('node'):
        if text in (node.get('text'), node.get('content-desc')):
            x1,y1,x2,y2 = map(int,re.findall(r'\d+',node.get('bounds')))
            shell(f'input tap {(x1+x2)//2} {(y1+y2)//2}')
            time.sleep(.7)
            return True
    return False


def keyboard(s):
    field = s.get('TextField')
    shell(f'input tap {field.x} {field.y}')
    time.sleep(1.2)
    check('mInputShown=true' in shell('dumpsys input_method'), 'Android keyboard shown')
    shell('input text Press')
    time.sleep(.6)
    shot('keyboard-text')
    check(android_tap('OK'), 'native text dialog')
    s.read()
    check(s.count() == 2, 'search Press')
    s.snap('searched')
    clip = s.get('preview-clipboard')
    s.act(f'input tap {clip.x-clip.w} {clip.y}')
    check(s.count() == 13, 'clear search')


def review(s):
    s.tap('Schematics')
    s.tap('Find duplicates', 1.8)
    check(s.w > s.h and len(s.matches('ReviewCanvas')) == 2, 'landscape review')
    s.snap('small-review' if s.h == 800 else 'review')
    if s.matches('review-rules'):
        for page in ['rules', 'results', 'library']:
            s.tap('review-'+page)
            s.snap('small-'+page)
            if page == 'library':
                for key in ('archive-folder', 'archive-suffix'):
                    button = s.get(key, touch=True)
                    label = next(n for n in s.matches(button.text) if n.kind == 'Label')
                    # Flat buttons stretch the label to fill the cell vertically.
                    check(label.w >= 100 * s.scale, 'archive option width '+key)
        s.tap('review-library')
    s.tap('review-diff')
    a = s.get('ReviewCanvas')
    s.pinch(a.x,a.y)
    s.act(f'input swipe {a.x} {a.y} {a.x+70} {a.y+40} 360')
    left,right = s.matches('ReviewCanvas')
    zoom, shift = map(float, left.text.split())
    check(zoom > 2 and shift != 0 and left.text == right.text, 'synchronous review zoom and pan')
    s.snap('small-review-zoom' if s.h == 800 else 'review-zoom')
    s.tap('review-back', 1.6)


def merge(s):
    before = contents()
    s.tap('Schematics')
    n = s.get('Merge libraries',touch=True)
    shell(f'input tap {n.x} {n.y}')
    time.sleep(1.8)
    check('documentsui' in shell('dumpsys window | grep mCurrentFocus'), 'Android document provider')
    if not android_tap('incoming.zip'):
        shell('input tap 56 97')
        time.sleep(.6)
        check(android_tap('Downloads'), 'open Downloads')
        check(android_tap('incoming.zip'), 'pick ZIP')
    time.sleep(1.8)
    s.read()
    s.snap('merge')
    s.tap('preview-merge', .8)
    s.snap('merge-preview')
    check(s.get('preview-ADD').text.endswith(' 1') and s.get('preview-IDENTICAL').text.endswith(' 1'),
          'one addition and one identical file')
    s.tap('preview-IDENTICAL')
    check(s.count() == 1, 'browse identical entry')
    s.tap('preview-ADD')
    s.tap('commit-merge')
    check(contents() == before, 'merge awaits confirmation')
    s.tap('OK', 1.8)
    check(len(contents()-before)==1, 'commit adds one file')
    s.rotate(False)
    s.tap('Schematics')
    s.tap('Operation history', .75)
    s.snap('history')
    s.tap('Undo', 1.2)
    check(contents()==before, 'undo restores complete library')
    s.tap('Permanent log')
    s.snap('log')
    s.tap('Back')


def compact_review(s):
    # Restart after the density change so the game recomputes its UI scale.
    shell(f'am force-stop {GAME}; wm size 800x1600; wm density 340; wm user-rotation lock 1')
    try:
        shell(f'am start -n {GAME}/mindustry.android.AndroidLauncher')
        time.sleep(10)
        s.read()
        check(s.title == 'Menu' and s.h == 800, 'compact screen')
        review(s)
    finally:
        shell('wm size reset; wm density reset; wm user-rotation lock 0')


def main():
    check(adb('emu','avd','name').splitlines()[0]=='TMS34','test AVD')
    s = Screen()
    assert s.title == 'Menu' and s.w < s.h
    s.tap('Schematics')
    s.tap('Schematics', .9)
    check(s.count()==13 and len(contents())==13, 'isolated fixtures')
    portrait = s.get('TextField').w
    s.snap('portrait')
    filters(s)
    s.rotate(True)
    batch(s)
    draft(s)
    returned = s.get('TextField').w
    keyboard(s)
    s.back()
    review(s)
    merge(s)
    compact_review(s)
    check(returned >= portrait*.8, f'portrait search full width after rotation ({returned} vs {portrait})')


if __name__ == '__main__':
    main()
