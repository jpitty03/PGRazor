"""The quick menu (hold R): its switches, shortcuts and order, and the switch "Dark game menus"."""
import re
import time
from case import DialogCase
from e2e_buttons import R

SWITCHES = ('Autopilot', 'Walk speed', 'Auto throw', 'Map tap', 'Shinies only', 'Transfer')
SHORTCUTS = {'Map': re.compile('^World map'), 'Autowalk': 'Auto-walk', 'Routes': None, 'Feeds': None, 'Favorites': 'Favorites', 'Hotspots': None, 'Teleport': 'Go to coordinates', 'Accounts': None, 'Events': None,
             'Automations': 'Automation', 'Research': None, 'Hide buttons': 'Hide overlay?', 'Gifts': None, 'Profiles': 'Profiles'}


class QuickMenuTests(DialogCase):
    def open(self):
        self.app.launch(); self.app.press(*self.app.wait(R).centre, ms=1000); self.app.wait('Quick switches')

    def entry(self, name):
        return self.app.scroll_to(re.compile('^' + re.escape(name) + ', '))

    def entries_page(self):
        self.app.launch(openSettings=True); self.app.tap(self.app.scroll_to('App')); self.app.wait('Back to all settings')
        self.app.tap(self.app.scroll_to('Quick menu entries')); time.sleep(.5)

    def shown(self):
        """The names of all shortcuts, from left to right and from top to bottom."""
        self.app.scroll_to('All settings'); time.sleep(.5)
        names = [n for n in self.app.nodes() if n.desc in (*SHORTCUTS, 'Mini window') and not n.text]
        return [n.desc for n in sorted(names, key=lambda n: (n.box[1], n.box[0]))]

    # ---- basic
    def test_everything_is_there(self):
        self.open()
        for name in SWITCHES:
            self.assertTrue(self.entry(name), name)
        for name in (*SHORTCUTS, 'Mini window'):
            self.assertTrue(self.app.scroll_to(name), name)
        for name in ('caught', 'seen', 'PokéStops', 'walked', 'All settings'):
            self.assertTrue(self.app.scroll_to(name), name)

    def test_shortcuts_open_their_dialog(self):
        for name, title in SHORTCUTS.items():
            with self.subTest(name):
                self.open(); self.app.tap(self.app.scroll_to(name)); self.app.wait_gone('Quick switches')
                if title:
                    self.app.wait(title)
                self.assertFalse(self.app.crashes())

    def test_all_settings(self):
        self.open(); self.app.tap(self.app.scroll_to('All settings')); self.app.wait(re.compile('^Search'))

    def test_map_stays_bright_and_a_tap_outside_closes(self):
        self.app.launch(); r = self.app.wait(R); time.sleep(1); before = self.app.pixel(880, 90)
        self.app.press(*r.centre, ms=1000); self.app.wait('Quick switches'); time.sleep(.5)
        self.assertEqual(self.app.pixel(880, 90), before)
        self.app.press(880, 90); self.app.wait_gone('Quick switches')

    def test_back_closes_it(self):
        self.open(); self.app.shell('input keyevent KEYCODE_BACK'); self.app.wait_gone('Quick switches'); self.app.wait(R)

    # ---- advanced
    def test_switches_are_saved(self):
        for name in ('Auto throw', 'Shinies only', 'Transfer'):
            with self.subTest(name):
                self.open(); was = self.entry(name).desc
                self.app.tap(self.entry(name)); time.sleep(.6); now = self.entry(name).desc
                self.assertNotEqual(now, was)
                time.sleep(1); self.open(); self.assertEqual(self.entry(name).desc, now)

    def test_map_tap_goes_round(self):
        self.open(); seen = []
        for _ in range(4):
            self.app.tap(self.entry('Map tap')); time.sleep(.5); seen.append(self.entry('Map tap').desc.split(', ')[1])
        self.assertEqual(sorted(seen), ['Off', 'Teleport', 'Walk', 'Walk / jump'])

    def test_hidden_entry_stays_hidden(self):
        self.entries_page(); box = self.app.scroll_to('Profiles'); self.assertTrue(box.checked)
        self.app.tap(box); time.sleep(1.2)
        self.open(); names = self.shown()
        self.assertNotIn('Profiles', names); self.assertIn('Gifts', names)

    def test_new_order_and_reset(self):
        self.open(); first = self.shown()
        self.entries_page()
        self.app.scroll_to('Drag to move Map')
        if not self.app.find('Drag to move Feeds'):
            self.app.shell('input swipe 450 1100 450 700 800'); time.sleep(.8)
        low, high = self.app.find('Drag to move Feeds').centre, self.app.find('Drag to move Map').centre
        self.app.shell(f'input draganddrop {low[0]} {low[1]} {high[0]} {high[1] - 30} 1200'); time.sleep(1.5)
        self.open(); moved = self.shown()
        self.assertNotEqual(moved, first); self.assertEqual(sorted(moved), sorted(first)); self.assertEqual(moved[0], 'Feeds')
        self.entries_page(); self.app.tap(self.app.scroll_to('Reset order')); time.sleep(1.2)
        self.open(); self.assertEqual(self.shown(), first)

    def test_running_task_has_a_stop(self):
        self.open(); self.app.tap(self.entry('Autopilot')); time.sleep(1)
        self.app.wait('Running now'); self.app.tap('Stop'); time.sleep(1)
        self.assertEqual(self.entry('Autopilot').desc, 'Autopilot, Off')


class DarkMenuTests(DialogCase):
    def test_switch_is_off_at_first_and_saved(self):
        def show():
            self.app.launch(openSettings=True); self.app.tap(self.app.scroll_to('App')); self.app.wait('Back to all settings')
            return self.app.switch('Dark game menus')
        switch = show(); self.assertFalse(switch.checked)
        self.app.tap(switch); time.sleep(1.2)
        self.assertTrue(show().checked)
