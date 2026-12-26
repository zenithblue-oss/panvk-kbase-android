#!/usr/bin/env python3
"""cleanup.py <serial> list <file>: save PanPlay's driver list and default driver. Run it before the test drivers go in.
cleanup.py <serial> delete <file>: delete kbase-wake-base, -fix and -fix2 in the Drivers screen, nothing else, then check that
they are gone and that the other entries and the default are as in <file>.
Taps only: "Not now" on the file-access prompt, the Drivers tab, the bin of those three entries, "Delete" in their dialog.
Never force-stops. Anything unexpected on the screen: stop with exit 8 and leave it as it is."""
import json, os, re, subprocess, sys, time, html
S, MODE, FILE = sys.argv[1:4]; P = 'dev.zenithblue.panvklauncher'
ALLOW = {P, 'com.android.launcher3', os.environ.get('ALLOW_FG', P)}
MINE = [f'Mesa PanVK (kbase-wake-{d})' for d in ('base', 'fix', 'fix2')]
UI = '/data/local/tmp/kw-ui.xml'

def sh(c):
    return subprocess.run(['rtk', 'proxy', 'adb', '-s', S, 'shell', c], capture_output=True, text=True, stdin=subprocess.DEVNULL).stdout

def stop(why):
    print('CLEANUP STOPPED:', why); sys.exit(8)

def dump():
    x = sh(f'rm -f {UI}; uiautomator dump {UI} >/dev/null 2>&1; cat {UI}; rm -f {UI}')
    if f'package="{P}"' not in x: stop('PanPlay is not in front or the screen cannot be read')
    out = []
    for t, c, a, b, d, e in re.findall(r'text="([^"]*)".*?content-desc="([^"]*)".*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x):
        if t or c: out.append((html.unescape(t or c), (int(a) + int(d)) // 2, (int(b) + int(e)) // 2))
    return out

def tap(e):
    sh(f'input tap {e[1]} {e[2]}'); time.sleep(1.5)

def screen():
    """The Drivers screen, or stop: any dialog hides the tab bar from the dump."""
    d = dump(); names = [e[0] for e in d]
    if 'Drivers' not in names or 'Components' not in names: stop(f'unexpected screen: {names[:6]}')
    return d

def scan():
    """All entries from top to bottom, and the one marked as the default."""
    for _ in range(12):
        sh('input swipe 600 900 600 2000 300'); time.sleep(.3)
    names, sel, last = [], set(), None
    for _ in range(40):
        d = screen(); cur = None
        for t, _, _ in d:
            if re.fullmatch(r'Mesa PanVK( \(.+\))?', t):
                cur = t
                if t not in names: names.append(t)
            if t == 'Default for games' and cur: sel.add(cur)
        if d == last: return names, sel
        last = d
        sh('input swipe 600 1900 600 1000 800'); time.sleep(.8)
    stop('the list does not end')

fg = re.search(r'u\d+ ([^/]+)', sh('dumpsys activity activities | grep -m1 topResumedActivity'))
if not fg or fg[1] not in ALLOW: stop(f'foreground app is {fg and fg[1]}')
for _ in range(18): # Wine needs some seconds to end after a run
    if not re.search(r'\.exe$|wineserver', sh('ps -A -o NAME'), re.M): break
    time.sleep(5)
else: stop('Wine is running')
sh(f'am start -f 0x10008000 -n {P}/.MainActivity') # new task: replaces the game-loop screen; time.sleep(4)
d = dump(); names = [e[0] for e in d]
if 'Allow access to all files' in names:
    b = [e for e in d if e[0] == 'Not now']
    if len(b) != 1: stop('no single "Not now" button')
    tap(b[0]); print('tapped "Not now" on the file-access prompt')
tap(max((e for e in screen() if e[0] == 'Drivers'), key=lambda e: e[2]))
for _ in range(12): sh('input swipe 600 900 600 2000 300'); time.sleep(.3)
if 'Installed drivers' not in [e[0] for e in screen()]: stop('the Drivers screen did not open')

before, sel0 = scan(); print('now:', before, 'default:', sorted(sel0))
if len(sel0) != 1 or sel0 & set(MINE): stop('default driver unclear or a test driver')
if MODE == 'list':
    if set(before) & set(MINE): stop('test drivers are already in the list')
    json.dump([before, sorted(sel0)], open(FILE, 'w')); sh('input keyevent HOME'); sys.exit(0)
names0, d0 = json.load(open(FILE))
for name in [m for m in MINE if m in before]:
    for _ in range(12):
        sh('input swipe 600 900 600 2000 300'); time.sleep(.3)
    for _ in range(40):
        b = [e for e in screen() if e[0] == f'Delete driver {name}']
        if b: break
        sh('input swipe 600 1900 600 1000 800'); time.sleep(.8)
    if len(b) != 1: stop(f'no single delete button for {name}')
    tap(b[0]); q = dump()
    body = [e[0] for e in q if 'will be removed from this device' in e[0]]; ok = [e for e in q if e[0] == 'Delete']
    if len(body) != 1 or not body[0].startswith(name + ' (') or len(ok) != 1: stop(f'dialog is not for {name}: {body}')
    tap(ok[0]); print('deleted', name)
after, sel1 = scan(); print('after: ', after, 'default:', sorted(sel1))
good = sorted(after) == sorted(names0) and sorted(sel1) == d0
sh('input keyevent HOME')
print('CLEANUP OK: three test entries gone, other entries and default unchanged' if good else 'CLEANUP CHECK FAILED, at the start it was: ' + str((names0, d0)) + '')
sys.exit(0 if good else 9)
