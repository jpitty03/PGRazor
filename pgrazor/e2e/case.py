"""Base of the end-to-end tests: a clean app for each test, a screenshot on failure and no crash allowed."""
import os
import re
import time
from pathlib import Path
import unittest
from device import Device

OUTPUT = Path(__file__).resolve().parents[1] / 'build/e2e'


class PreviewCase(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        serial = os.environ.get('PGRAZOR_E2E_SERIAL')
        if not serial:
            raise unittest.SkipTest('Set PGRAZOR_E2E_SERIAL, or use e2e/run.py')
        cls.app = Device(serial)
        # Between two tests the app under the preview shows for a moment. A tap must never land in a running game.
        cls.app.shell('input keyevent KEYCODE_HOME'); time.sleep(1)

    def setUp(self):
        self.app.clean()

    def tearDown(self):
        if not self._outcome.success:
            self.app.screenshot(OUTPUT / (self.id() + '.png'))
        crash = self.app.crashes()
        self.assertFalse(crash, crash)


class DialogCase(PreviewCase):
    """Helpers for the dialogs that hold the options of a task."""
    def rows(self, kind):
        """All rows of one kind in the open dialog, from top to bottom: {name: node}."""
        found, last = {}, None
        for _ in range(10):
            nodes = self.app.nodes()
            for n in nodes:
                if n.kind == kind and n.enabled:
                    found[(n.text or n.desc).split('\n')[0]] = n
            seen = [(n.text, n.box) for n in nodes]
            if seen == last:
                break
            last = seen
            self.app.swipe()
        return found

    def row(self, name):
        return self.app.scroll_to(re.compile('^' + re.escape(name) + ': '))

    def boxes_are_saved(self, open_dialog, keep=(), skip=(), kind='CheckBox'):
        """Taps every box, opens the dialog again and compares. A box in `keep` stays on; one in `skip` is left alone."""
        open_dialog()
        before = {name: n.checked for name, n in self.rows(kind).items() if name not in skip}
        self.assertTrue(before)
        open_dialog()
        wanted = {}
        for name in before:
            if not self.app.scroll_to(name).enabled:    # an option that a changed one turned off
                continue
            time.sleep(.3)
            self.app.tap(self.app.find(name)); time.sleep(.2)
            wanted[name] = self.app.find(name).checked
            if name in keep:
                self.assertTrue(wanted[name])
            else:
                self.assertNotEqual(wanted[name], before[name], name)
        time.sleep(1); open_dialog()
        after = {name: n.checked for name, n in self.rows(kind).items()}
        self.assertEqual({n: after[n] for n in wanted if n in after}, {n: v for n, v in wanted.items() if n in after})
