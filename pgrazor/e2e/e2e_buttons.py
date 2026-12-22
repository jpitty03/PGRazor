"""The map buttons: tap, hold menus, the dock, the status at the top, and the start guide."""
import re
import time
from case import PreviewCase

LEFT = ('Catch', 'Teleport', 'Speed', 'Favorites', 'Auto walk', 'Autopilot', 'Auto battle', 'Hide')
RIGHT = ('Auto-Raid', 'Auto Rocket', 'Auto Max', 'Auto Gym', 'Shiny Sniper', 'EZ dailies')
R = re.compile('^(Hide|Show) PGRazor buttons')


def button(name):
    return re.compile('^' + re.escape(name) + r'[.,].*Tap to use')


class ButtonTests(PreviewCase):
    def open(self):
        self.app.launch(); self.app.wait(button('Catch'))

    def test_all_buttons_are_there(self):
        self.open()
        for name in LEFT + RIGHT:
            self.assertTrue(self.app.find(button(name)), name)

    def test_buttons_do_not_overlap(self):
        self.open()
        boxes = {n: self.app.find(button(n)).box for n in LEFT + RIGHT}
        for a in boxes:
            for b in boxes:
                if a < b:
                    p, q = boxes[a], boxes[b]
                    self.assertFalse(p[0] < q[2] and q[0] < p[2] and p[1] < q[3] and q[1] < p[3], f'{a} covers {b}')

    def test_r_hides_and_shows_the_buttons(self):
        self.open()
        self.app.tap(R); self.app.wait_gone(button('Catch'))
        time.sleep(1); self.app.launch(); self.app.wait(R)
        self.app.tap(R) if not self.app.find(button('Catch')) else None
        self.app.wait(button('Catch'))

    def test_switch_buttons(self):
        for name in ('Catch', 'Auto battle'):
            with self.subTest(name):
                self.open()
                was = ', on.' in self.app.find(button(name)).desc
                self.app.tap(button(name)); self.app.wait(re.compile('^' + name + (r'\.' if was else ', on')))
                time.sleep(1); self.open()
                self.assertNotEqual(', on.' in self.app.find(button(name)).desc, was, 'not saved')

    def test_speed_steps_through_the_presets(self):
        self.open(); seen = []
        for _ in range(4):
            self.app.tap(button('Speed')); time.sleep(.4)
            seen.append(re.search(r'([\d.]+) km/h', self.app.find(button('Speed')).desc)[1])
        self.assertEqual(sorted(map(float, seen)), [0, 9.3, 16, 30])

    def test_autopilot_shows_a_card_with_stop(self):
        self.open(); self.app.tap(button('Autopilot'))
        self.app.wait(re.compile('^Standing still, 1 running'))
        self.app.tap('Stop'); self.app.wait(re.compile(r'^Standing still\. Tap'))
        self.assertIsNone(self.app.find('Stop'))

    def test_tap_opens_the_dialog(self):
        for name, title in (('Teleport', 'Go to coordinates'), ('Favorites', 'Favorites'), ('Auto walk', 'Auto-walk'), ('Hide', 'Hide overlay?'), ('Auto-Raid', 'Auto-Raid'),
                            ('Auto Rocket', 'Auto Rocket'), ('Auto Max', 'Auto Max'), ('Auto Gym', 'Auto Gym'), ('EZ dailies', 'EZ Button Dailies')):
            with self.subTest(name):
                self.open(); self.app.tap(button(name))
                end = time.monotonic() + 5
                while not any(n.kind == 'DialogTitle' and n.text == title for n in self.app.nodes()):
                    self.assertLess(time.monotonic(), end, title)

    def test_hold_menus(self):
        for name, entry in (('Catch', 'Catch settings'), ('Teleport', 'World map'), ('Speed', 'Idle steps'), ('Favorites', 'Feeds'), ('Auto walk', 'Plan a walk'), ('Autopilot', 'Autopilot settings'),
                            ('Auto battle', 'Battle settings'), ('Hide', 'Mini window'), ('Auto-Raid', 'Set up and start'), ('Shiny Sniper', 'Shiny Sniper settings'), ('EZ dailies', 'Daily plan')):
            with self.subTest(name):
                self.open(); self.app.hold(button(name)); self.app.wait(entry)
                self.app.shell('input keyevent KEYCODE_BACK'); self.app.wait_gone(entry)

    def test_hold_menu_switch(self):
        self.open(); self.app.hold(button('Catch'))
        self.app.tap(re.compile('^Shinies only, off')); self.app.wait(re.compile('^Shinies only, on'))
        time.sleep(1); self.open(); self.app.hold(button('Catch')); self.app.wait(re.compile('^Shinies only, on'))

    def test_dock(self):
        self.open(); self.app.hold(R); self.app.wait('Quick switches')
        self.app.tap(re.compile('^Auto throw, ')); time.sleep(.5)
        state = self.app.wait(re.compile('^Auto throw, ')).desc
        time.sleep(1); self.open(); self.app.hold(R)
        self.assertEqual(self.app.wait(re.compile('^Auto throw, ')).desc, state)
        for name in ('Map', 'Autowalk', 'Routes', 'Feeds', 'Favorites', 'Hotspots', 'Teleport', 'Accounts', 'Events', 'Automations', 'Research'):
            self.assertTrue(self.app.find(name), name)
        self.app.tap('Automations'); self.app.wait('Automation')

    def test_dock_opens_settings_and_closes_with_back(self):
        self.open(); self.app.hold(R); self.app.wait('Quick switches')
        self.app.shell('input keyevent KEYCODE_BACK'); self.app.wait_gone('Quick switches')
        self.app.hold(R); self.app.wait('Quick switches'); self.app.tap('Search settings'); self.app.wait(re.compile('^Search settings'))

    def test_covered_map_hides_the_buttons(self):
        self.app.launch(covered=True); self.app.wait(re.compile('PGRazor'))
        time.sleep(1.5)
        self.assertIsNone(self.app.find(button('Catch')))


class GuideTests(PreviewCase):
    def test_choices_are_saved(self):
        self.app.launch('welcome')
        self.app.tap('Next'); self.app.wait('What should it do for you?')
        node = next(n for n in self.app.nodes() if n.kind == 'Switch' and n.desc == 'Auto battle'); self.app.tap(node); time.sleep(.3)
        self.app.tap('Next'); self.app.wait('Choose your buttons')
        self.app.tap('Favorites, shown'); self.app.wait('Favorites, hidden')
        self.app.tap('Done'); self.app.wait_gone('Choose your buttons'); time.sleep(1)
        self.app.launch(); self.app.wait(button('Catch'))
        self.assertIsNone(self.app.find(button('Favorites')))
        self.assertEqual(', on.' in self.app.find(button('Auto battle')).desc, not node.checked)

    def test_back_and_skip(self):
        self.app.launch('welcome'); self.app.tap('Next'); self.app.tap('Back'); self.app.wait('Meet the R button')
        self.app.tap('Skip'); self.app.wait_gone('Meet the R button')
