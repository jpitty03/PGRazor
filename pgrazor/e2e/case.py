"""Base of the end-to-end tests: a clean app for each test, a screenshot on failure and no crash allowed."""
import os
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

    def setUp(self):
        self.app.clean()

    def tearDown(self):
        if not self._outcome.success:
            self.app.screenshot(OUTPUT / (self.id() + '.png'))
        crash = self.app.crashes()
        self.assertFalse(crash, crash)
