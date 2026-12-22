"""Smaller choices inside the tasks: saved routes, raid bosses and their limits, the buddy tag and today's record."""
import re
import time
from case import DialogCase


class SavedRouteTests(DialogCase):
    def build(self):
        self.app.launch('map'); time.sleep(1); self.app.tap('Open route builder'); self.app.wait('Stops (0)')
        for n, (x, y) in enumerate(((300, 900), (600, 700)), 1):
            self.app.press(x, y); time.sleep(.6); self.app.tap('Add stop'); self.app.wait(f'Stops ({n})')

    def save(self, name):
        self.app.tap('GPX'); self.app.tap('Save route'); self.app.wait('2 stops will be saved.')
        self.app.type(name); self.app.shell('input keyevent KEYCODE_BACK'); time.sleep(.5)
        self.app.tap('Save'); self.app.wait_gone('Save route')

    def saved(self):
        self.app.launch('walk'); self.app.tap('Route: Nearby stops'); self.app.tap(re.compile('^Saved routes'))

    def test_empty_list_says_how(self):
        self.saved(); self.app.wait('Saved routes (0)'); self.app.wait(re.compile('^No saved routes yet'))

    def test_save_use_and_delete(self):
        self.build(); self.save(' Park')
        self.saved(); self.app.wait('Saved routes (1)'); self.app.tap(re.compile('Park\n2 stops'))
        self.app.tap('Use this route'); self.app.wait(re.compile('^Route: .*Park'))
        self.saved(); self.app.tap(re.compile('Park\n2 stops')); self.app.tap('Delete')
        self.app.wait('Delete saved route?'); self.app.tap('Cancel'); self.app.wait_gone('Delete saved route?')
        self.app.tap('Delete'); self.app.wait('Delete saved route?'); self.app.tap('Delete')
        self.app.wait('Saved routes (0)')

    def test_nothing_to_save(self):
        self.app.launch('map'); time.sleep(1); self.app.tap('Open route builder'); self.app.wait('Stops (0)')
        self.app.tap('GPX'); self.app.tap('Save route'); time.sleep(1)
        self.assertFalse(self.app.find(re.compile('will be saved')))


class RaidBossTests(DialogCase):
    def open(self):
        self.app.launch('raid'); self.app.wait('Auto-Raid')

    def test_boss_and_its_limit(self):
        self.open(); self.app.scroll_to('Raid bosses: Any'); self.assertFalse(self.app.find(re.compile('^Per-boss limits')))
        self.app.tap('Raid bosses: Any'); self.app.wait(re.compile('^Category: '))
        self.app.tap(re.compile('^Category: ')); self.app.wait('Browse by category')
        self.app.tap(self.app.scroll_to(re.compile('^All')))
        self.app.wait_gone('Browse by category'); self.app.type('150'); self.app.shell('input keyevent KEYCODE_BACK')
        self.app.tap(re.compile('^Mewtwo')); self.app.tap('Save')
        self.app.wait('Raid bosses: Mewtwo'); self.app.tap(self.app.scroll_to('Per-boss limits: None'))
        self.app.wait('How many raids of each boss.'); self.app.wait('No limit')
        self.app.tap(re.compile('^More')); self.app.tap('Save'); self.app.wait('Per-boss limits: 1 set')
        time.sleep(1); self.open(); self.app.scroll_to('Per-boss limits: 1 set')
        self.app.tap('Per-boss limits: 1 set'); self.app.tap('Clear'); self.app.wait('No limit'); self.app.tap('Save')
        self.app.wait('Per-boss limits: None')


class DailiesTests(DialogCase):
    def test_buddy_tag(self):
        self.app.launch('dailies'); row = self.app.scroll_to(re.compile('^Buddy tag: #')); before = row.text
        cycle = self.app.find(re.compile('^Cycle tagged buddies')); self.assertEqual(row.enabled, cycle.checked)
        if not cycle.checked:
            self.app.tap(cycle); time.sleep(1.2)
        row = self.app.find(before); self.assertTrue(row.enabled); self.app.tap(row); self.app.wait('Buddy tag'); self.app.type('x'); self.app.shell('input keyevent KEYCODE_BACK'); time.sleep(.5)
        self.app.tap('Save'); self.app.wait(before + 'x')
        time.sleep(1); self.app.launch('dailies'); self.assertTrue(self.app.scroll_to(before + 'x'))

    def test_max_particles_choice_is_kept(self):
        self.app.launch('dailies'); row = self.app.scroll_to('Max Particles'); before = row.checked
        self.app.find(re.compile('^Visits Power Spots within 2 km')); self.app.tap(row); time.sleep(1.2)
        self.app.launch('dailies'); self.assertNotEqual(self.app.scroll_to('Max Particles').checked, before)

    def test_reset_asks_first(self):
        self.app.launch('dailies'); self.app.tap(self.app.scroll_to("Reset today's record"))
        self.app.wait(re.compile("^Clear today's progress")); self.app.tap('Cancel'); self.app.wait_gone(re.compile("^Clear today's progress"))
        self.app.tap("Reset today's record"); self.app.tap('Reset'); self.app.wait_gone(re.compile("^Clear today's progress"))
