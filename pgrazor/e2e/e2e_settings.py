"""The settings panel: every page, search, Back, saved values, themes and the dim layer over game menus."""
import re
import time
from case import PreviewCase

SEARCH = re.compile('^Search settings')
PAGES = ['Move & map', 'Catch', 'Keep & transfer', 'Explore & items', 'Battle', 'Buddy, eggs & friends', 'Autopilot', 'Automations', 'App']
BACK = 'Back to all settings'
CLOSE = 'Close PGRazor settings'


class SettingsTests(PreviewCase):
    def open(self, page=None, **flags):
        self.app.launch(openSettings=True, **flags)
        self.app.wait(SEARCH)
        if page:
            self.page(page)

    def page(self, name):
        self.app.tap(self.app.scroll_to(name))
        self.app.wait(BACK)

    def home(self):
        self.app.tap(BACK)
        self.app.wait(SEARCH)

    def search(self, words):
        self.app.tap(SEARCH)
        self.app.shell("input text '" + words.replace(' ', '%s') + "'")

    def switches(self):
        """Every switch of the open page by name, from top to bottom."""
        found, last = {}, None
        for _ in range(20):
            nodes = [n for n in self.app.nodes() if n.kind == 'Switch' and n.desc and n.enabled and n.box[3] - n.box[1] > 20]
            for n in nodes:
                found[n.desc] = n.checked
            seen = [(n.desc, n.box) for n in nodes]
            text = [(n.text, n.box) for n in self.app.nodes()]
            if text == last:
                return found
            last = text
            self.app.swipe()
        return found

    # ---- basic
    def test_every_page_opens(self):
        self.open()
        for name in PAGES:
            with self.subTest(name):
                self.page(name)
                self.assertTrue(self.app.find(re.compile(r'^\d+ settings?$')) or self.app.find(name))
                self.home()

    def test_close(self):
        self.open()
        self.app.tap(CLOSE)
        self.app.wait_gone(SEARCH)

    def test_android_back_goes_up_then_closes(self):
        self.open('Catch')
        self.app.shell('input keyevent KEYCODE_BACK')
        self.app.wait(SEARCH)
        self.app.shell('input keyevent KEYCODE_BACK')
        self.app.wait_gone(SEARCH)
        self.assertTrue(self.app.find('Control preview') or self.app.find('Open settings panel'), 'Back must not leave the app')

    def test_pages_that_need_the_game_say_so(self):
        for name in ('Catch', 'Explore & items'):
            with self.subTest(name):
                self.open(name)
                self.app.wait(re.compile('^Some settings here are not available yet'))

    # ---- search
    def test_search_finds_and_opens_a_setting(self):
        self.open()
        self.search('dim menus')
        self.app.wait('1 setting')
        self.app.tap('Dim game menus')
        self.app.wait('More: Dim game menus')

    def test_search_without_a_match_and_clear(self):
        self.open()
        self.search('qqzzxx')
        self.app.wait(re.compile('^No '))
        self.app.tap('Clear search')
        self.app.wait('Move & map')

    def test_search_finds_options_inside_tasks(self):
        self.open()
        self.search('nickname')
        self.app.wait('Rename Pokémon')

    def test_search_opens_a_feed(self):
        self.open()
        self.search('nearby')
        self.app.tap('Nearby')
        self.app.wait(re.compile('^Filters'))

    # ---- saved values
    def test_theme_is_saved(self):
        self.open()
        dark = sum(self.app.pixel(450, 1590))
        self.app.tap('Switch to light theme')
        self.app.wait('Switch to dark theme')
        time.sleep(.5)
        self.assertGreater(sum(self.app.pixel(450, 1590)), dark + 300)
        time.sleep(1)
        self.open()
        self.app.wait('Switch to dark theme')

    def test_number_buttons_and_limits(self):
        self.open('App')
        for _ in range(9):
            self.app.tap('More: Dim game menus')
        self.app.wait('70%')
        self.app.tap('Less: Dim game menus')
        self.app.wait('60%')

    # ---- advanced
    def test_dim_layer_only_in_game_menus(self):
        self.open('App', covered=True)
        for _ in range(5):
            self.app.tap('More: Dim game menus')
        self.app.wait('50%')
        self.app.tap(CLOSE); self.app.wait_gone(CLOSE)
        time.sleep(1.2)
        _, top, right, bottom = self.app.wait('Open settings panel').box
        self.app.press(right - 60, (top + bottom) // 2)     # the layer lets touches through; the joystick covers the middle
        self.app.wait(CLOSE)
        self.app.launch(covered=False); time.sleep(2)
        bright = self.white()
        self.app.launch(covered=True); time.sleep(2)
        dim = self.white()
        self.assertGreater(bright, 150)
        self.assertAlmostEqual(dim / bright, .5, delta=.08)

    def white(self):
        """The brightest point on the title line of the preview page."""
        title = self.app.wait('Control preview').box
        raw = self.app.pixels()
        return max(raw(x, y)[0] for x in range(title[0], min(title[2], title[0] + 200), 2) for y in range(title[1], title[3], 2))

    def test_hidden_map_button_stays_hidden(self):
        self.open('App')
        self.app.tap(self.app.scroll_to('Map buttons'))
        box = self.app.scroll_to('Favorites')
        self.assertTrue(box.checked)
        self.app.tap(box); time.sleep(1.2)
        self.open('App')
        self.app.tap(self.app.scroll_to('Map buttons'))
        self.assertFalse(self.app.scroll_to('Favorites').checked)


def switches_test(page):
    def test(self):
        self.open(page)
        before = self.switches()
        self.assertTrue(before, 'no switches found')
        self.open(page)
        flipped = {}
        for name in before:
            node = self.app.scroll_to(re.compile('^' + re.escape(name) + '$'))
            node = next((n for n in self.app.nodes() if n.kind == 'Switch' and n.desc == name), node)
            self.app.tap(node); time.sleep(.3)
            now = next((n for n in self.app.nodes() if n.kind == 'Switch' and n.desc == name), None)
            if now is None:                       # a question first: say no and leave the switch as it was
                self.app.shell('input keyevent KEYCODE_BACK'); time.sleep(.4)
                now = next(n for n in self.app.nodes() if n.kind == 'Switch' and n.desc == name)
            flipped[name] = now.checked
        self.assertTrue(any(flipped[n] != before[n] for n in before), 'no switch changed')
        time.sleep(1.2)
        self.open(page)
        after = self.switches()
        self.assertEqual({n: after[n] for n in flipped if n in after}, {n: v for n, v in flipped.items() if n in after})
    return test


for _page in ['Move & map', 'Keep & transfer', 'App']:
    setattr(SettingsTests, 'test_switches_are_saved_' + re.sub(r'\W+', '_', _page.lower()), switches_test(_page))
