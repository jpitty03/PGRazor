"""Export and import of the settings, with real files in Downloads and Android's own file picker."""
import json
import re
import time
from case import DialogCase

FOLDER = '/sdcard/Download/PGRazor'


class BackupTests(DialogCase):
    def setUp(self):
        super().setUp()
        self.before = set(self.files()); self.addCleanup(self.remove_new_files)

    def files(self):
        return self.app.shell(f'ls {FOLDER} 2>/dev/null', check=False).split()

    def remove_new_files(self):
        """Only the files of this test; other backups on the device stay."""
        for name in set(self.files()) - self.before:
            self.app.shell(f"rm '{FOLDER}/{name}'")

    def open(self):
        self.app.launch(openSettings=True); self.app.tap(self.app.scroll_to('App')); self.app.wait('Back to all settings')
        self.app.tap(self.app.scroll_to('Export / import settings')); self.app.wait('Settings backup')

    def export(self):
        self.open(); self.app.tap('Export settings'); self.app.tap('Save to Downloads/PGRazor')
        name = self.app.wait(re.compile(r'^Saved to Downloads/PGRazor/')).text.split('\n')[0].rsplit('/', 1)[1]
        return name, json.loads(self.app.shell(f"cat '{FOLDER}/{name}'"))

    def pick(self, name):
        """Chooses a file in the picker of Android, which is another app: uiautomator reads it."""
        self.app.tap('Import settings'); end = time.monotonic() + 25
        while time.monotonic() < end:
            time.sleep(1)
            self.app.shell('uiautomator dump /data/local/tmp/pgrazor-e2e.xml', check=False)
            screen = self.app.shell('cat /data/local/tmp/pgrazor-e2e.xml', check=False)
            for wanted in (name, 'PGRazor'):    # the file, or first its folder
                found = re.search(r'text="' + re.escape(wanted) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', screen)
                if found:
                    l, t, r, b = map(int, found.groups()); self.app.press((l + r) // 2, (t + b) // 2)
                    if wanted == name:
                        return
                    break
        self.fail(f'{name} is not in the file picker')

    def dark_menus(self):
        self.app.launch(openSettings=True); self.app.tap(self.app.scroll_to('App')); self.app.wait('Back to all settings')
        return self.app.switch('Dark game menus')

    def test_export_has_the_settings_and_no_secrets(self):
        self.app.tap(self.dark_menus()); time.sleep(1.2)
        _, data = self.export()
        self.assertEqual(data['format'], 'PGRazor settings'); self.assertGreater(len(data['settings']), 50)
        self.assertEqual(data['settings']['gameDark'], 'true')
        self.assertFalse([k for k in data['settings'] if re.search('token|password|latitude|longitude', k, re.I)])

    def test_import_brings_the_settings_back(self):
        self.app.tap(self.dark_menus()); time.sleep(1.2)
        name, _ = self.export()
        self.app.tap(self.dark_menus()); time.sleep(1.2); self.assertFalse(self.dark_menus().checked)
        self.open(); self.pick(name); self.app.wait(re.compile('^Settings restored'), timeout=20)
        self.assertTrue(self.dark_menus().checked)

    def test_broken_file_changes_nothing(self):
        self.app.tap(self.dark_menus()); time.sleep(1.2)
        name, data = self.export(); data['settings']['quickMenuHidden'] = '-5'
        self.app.adb('shell', f"cat > '{FOLDER}/{name}'", data=json.dumps(data).encode())
        self.open(); self.pick(name); self.app.wait(re.compile('^Backup failed: '), timeout=20)
        self.assertTrue(self.dark_menus().checked)
