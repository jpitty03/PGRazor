"""Drives the preview APK on an emulator through adb: taps by text, reads the screen, seeds its files."""
from pathlib import Path
import base64
import json
import os
import re
import shutil
import subprocess
import time

PACKAGE = 'dev.pgrazor.preview'
ACTIVITY = PACKAGE + '/dev.pgrazor.PreviewActivity'


def adb_path():
    sdk = Path(os.environ.get('ANDROID_HOME', str(Path(os.environ.get('LOCALAPPDATA', str(Path.home()))) / 'Android/Sdk')))
    tool = sdk / 'platform-tools' / ('adb.exe' if os.name == 'nt' else 'adb')
    return str(tool) if tool.is_file() else shutil.which('adb') or 'adb'


class Node:
    def __init__(self, item):
        # A row's "new" dot is a space and an object character at the end of its name; a hint starts with an invisible mark.
        self.text, self.desc, self.kind = item.get('text', '').replace('\xa0\ufffc', '').replace('\u2063', ''), item.get('desc', ''), item['kind']
        self.checked, self.enabled, self.scrollable, self.field = (item.get(k, False) for k in ('checked', 'enabled', 'scrollable', 'field'))
        self.box = tuple(item['box'])

    @property
    def centre(self):
        l, t, r, b = self.box
        return (l + r) // 2, (t + b) // 2

    def has(self, wanted):
        """A string matches a whole text, its first line or the description; a pattern may match a part."""
        if hasattr(wanted, 'search'):
            return bool(wanted.search(self.text) or wanted.search(self.desc))
        return wanted in (self.text, self.desc, self.text.split('\n')[0])

    def __repr__(self):
        return f'{self.kind}({self.text or self.desc!r})'


class Device:
    def __init__(self, serial):
        self.serial, self.adb_tool = serial, adb_path()

    def adb(self, *args, data=None, timeout=60, check=True):
        result = subprocess.run([self.adb_tool, '-s', self.serial, *args], input=data, capture_output=True, timeout=timeout)
        if check and result.returncode:
            raise AssertionError(f'adb {args}: {(result.stdout + result.stderr).decode(errors="replace")}')
        return result.stdout

    def shell(self, command, **options):
        return self.adb('shell', command, **options).decode('utf-8', 'replace')

    # ---- app
    def clean(self):
        """A new user: no settings, tours, accounts or history."""
        self.shell(f'pm clear {PACKAGE}')

    def launch(self, screen=None, **flags):
        self.shell(f'am force-stop {PACKAGE}')
        self.adb('logcat', '-c', check=False)
        extras = f' --es screen {screen}' if screen else ''
        for name, on in flags.items():
            extras += f' --ez {name} {"true" if on else "false"}'
        self.shell(f'am start -W -n {ACTIVITY}{extras}')

    def write(self, name, text):
        self.adb('shell', f"run-as {PACKAGE} sh -c 'mkdir -p files; cat > files/{name}'", data=text.encode('utf-8'))

    def read(self, name):
        return self.adb('exec-out', 'run-as', PACKAGE, 'cat', 'files/' + name).decode('utf-8')

    def crashes(self):
        log = self.adb('logcat', '-d', '-s', 'AndroidRuntime:E').decode('utf-8', 'replace')
        return log if 'FATAL EXCEPTION' in log else ''

    # ---- screen
    def nodes(self):
        """The front window, read by the app itself (PreviewScreen.java)."""
        for _ in range(20):
            out = self.shell(f'am broadcast -a {PACKAGE}.SCREEN -p {PACKAGE}')
            found = re.search(r'result=1, data="([^"]+)"', out)
            if found:
                return [Node(item) for item in json.loads(base64.b64decode(found[1]))]
            time.sleep(.25)
        raise AssertionError('The screen could not be read: ' + out + self.crashes())

    def type(self, text):
        """Puts text at the end of the first field on screen."""
        end = time.monotonic() + 5
        while not (field := next((n for n in self.nodes() if n.field), None)):
            if time.monotonic() > end:
                raise AssertionError('No text field on the screen')
        self.press(*field.centre)
        self.shell('input keyevent KEYCODE_MOVE_END; input text ' + text.replace(' ', '%s'))

    def find(self, wanted):
        return next((n for n in self.nodes() if n.has(wanted)), None)

    def wait(self, wanted, timeout=12):
        end = time.monotonic() + timeout
        while True:
            nodes = self.nodes()
            for n in nodes:
                if n.has(wanted):
                    return n
            time.sleep(.15)
            if time.monotonic() > end:
                raise AssertionError(f'{wanted!r} is not on the screen. Seen: ' + ' | '.join(n.text or n.desc for n in nodes if n.text or n.desc))

    def wait_gone(self, wanted, timeout=8):
        end = time.monotonic() + timeout
        while self.find(wanted):
            if time.monotonic() > end:
                raise AssertionError(f'{wanted!r} is still on the screen')

    def press(self, x, y, ms=120):
        # `input tap` is shorter than a finger and hides lost clicks.
        self.shell(f'input swipe {x} {y} {x} {y} {ms}')

    def tap(self, wanted, timeout=12):
        n = wanted if isinstance(wanted, Node) else self.wait(wanted, timeout)
        # A dialog that still opens, or a list that springs back at its end, swallows a tap.
        time.sleep(.3)
        if not isinstance(wanted, Node):
            n = self.wait(wanted, timeout)
        self.press(*n.centre)
        return n

    def hold(self, wanted):
        self.press(*self.wait(wanted).centre, ms=800)

    def swipe(self, up=True, box=None):
        l, t, r, b = box or self.view()
        x, low, high = (l + r) // 2, b - (b - t) // 5, t + (b - t) // 5
        a, z = (low, high) if up else (high, low)
        self.shell(f'input swipe {x} {a} {x} {z} 350')
        time.sleep(.4)

    def view(self):
        """The largest scrolling area, or the whole screen."""
        nodes = self.nodes()
        area = lambda n: (n.box[2] - n.box[0]) * (n.box[3] - n.box[1])
        moving = [n for n in nodes if n.scrollable and n.box[3] - n.box[1] > 300]
        return max(moving or nodes[:1], key=area).box

    def scroll_to(self, wanted, tries=14):
        last = None
        for _ in range(tries):
            nodes = self.nodes()
            hit = next((n for n in nodes if n.has(wanted) and n.box[3] - n.box[1] > 8), None)
            if hit:
                # A tap on a list that still glides only stops it.
                while (now := next((n for n in self.nodes() if n.has(wanted)), hit)).box != hit.box:
                    hit = now
                return hit
            seen = [(n.text, n.box) for n in nodes]
            if seen == last:
                break
            last = seen
            self.swipe()
        raise AssertionError(f'{wanted!r} was not found by scrolling')

    def switch(self, name):
        """The switch of a settings row; its label is a view of its own."""
        self.scroll_to(name)
        return next(n for n in self.nodes() if n.kind == 'Switch' and n.desc == name)

    def screenshot(self, path):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(self.adb('exec-out', 'screencap', '-p'))

    def pixels(self):
        """A picture of the screen now, as a function (x, y) -> (red, green, blue)."""
        raw = self.adb('exec-out', 'screencap')
        width, height = int.from_bytes(raw[:4], 'little'), int.from_bytes(raw[4:8], 'little')
        start = len(raw) - width * height * 4
        return lambda x, y: tuple(raw[start + (y * width + x) * 4 + i] for i in range(3))

    def pixel(self, x, y):
        return self.pixels()(x, y)
