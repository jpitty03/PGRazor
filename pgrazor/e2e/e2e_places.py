"""Teleport, favorites, the world map with its route builder, and auto-walk."""
import re
import time
from case import PreviewCase

HERE = '37.774900, -122.419400'


class PlacesTests(PreviewCase):
    def hide_keyboard(self):
        self.app.shell('input keyevent KEYCODE_ESCAPE')

    def favorite(self, name):
        self.app.launch('teleport'); self.app.tap('Favorite'); self.app.wait('Add to Favorites')
        self.app.type(name); self.hide_keyboard(); self.app.tap('Save'); self.app.wait('Go to coordinates')

    def favorites(self):
        self.app.launch(); self.app.tap(re.compile(r'^Favorites\. Tap to use'))
        end = time.monotonic() + 5
        while not any(n.kind == 'DialogTitle' and n.text.startswith('Favorites') for n in self.app.nodes()):
            self.assertLess(time.monotonic(), end)

    # ---- teleport
    def test_wrong_coordinates_are_refused(self):
        for text in ('95, 10', '10, 190', 'hello'):
            with self.subTest(text):
                self.app.launch('teleport'); self.app.wait('Go to coordinates'); self.app.type(text); self.hide_keyboard()
                self.app.tap('Teleport'); time.sleep(.8)
                self.assertTrue(self.app.find('Go to coordinates'))

    def test_teleport_asks_first(self):
        self.app.launch('teleport'); self.app.wait('Go to coordinates')
        # The app puts coordinates of the clipboard in the field, and an emulator can share the clipboard of the computer.
        self.app.type('0'); self.app.shell('input keyevent ' + 'KEYCODE_DEL ' * 40); self.app.type('40.7, -74.0'); self.hide_keyboard()
        self.app.tap('Teleport'); self.app.wait(re.compile('^Destination: 40.700000, -74.000000'))
        self.app.tap('Cancel'); self.app.wait_gone(re.compile('^Destination'))

    # ---- favorites
    def test_favorite_from_start_to_delete(self):
        self.favorite('Home'); self.favorites(); self.app.wait(re.compile('^Home\n' + re.escape(HERE)))
        self.app.tap(re.compile('^Home\n')); self.app.tap(re.compile('^Rename')); self.app.wait('Rename place')
        self.app.type(' two'); self.hide_keyboard(); self.app.tap('Save')
        self.favorites(); self.app.tap(re.compile('^Home two\n')); self.app.tap(re.compile('^Delete\n'))
        self.app.wait('Delete favorite?'); self.app.tap('Cancel')
        self.favorites(); self.app.tap(re.compile('^Home two\n')); self.app.tap(re.compile('^Delete\n'))
        self.app.wait('Delete favorite?'); self.app.tap('Delete')
        self.favorites(); self.app.wait(re.compile('^No favorites yet'))

    def test_favorite_is_on_the_map_too(self):
        self.favorite('Home'); self.app.launch('map'); self.app.tap('Favorites')
        self.app.wait('Favorites (1/50)'); self.app.wait(re.compile('^Home\n'))

    # ---- world map
    def test_tap_picks_a_place(self):
        self.app.launch('map'); before = self.app.wait(re.compile(r'^[\d.]+, -[\d.]+$')).text
        time.sleep(1); self.app.press(300, 900); time.sleep(.8)
        self.assertNotEqual(self.app.wait(re.compile(r'^[\d.]+, -[\d.]+$')).text, before)

    def test_route_builder(self):
        self.app.launch('map'); time.sleep(1); self.app.tap('Open route builder'); self.app.wait('Stops (0)')
        self.assertFalse(self.app.find('Start route').enabled)
        self.app.press(300, 900); time.sleep(.6); self.app.tap('Add stop'); self.app.wait('Stops (1)')
        self.assertFalse(self.app.find('Start route').enabled)
        self.app.press(600, 700); time.sleep(.6); self.app.tap('Add stop'); self.app.wait('Stops (2)')
        self.assertTrue(self.app.find('Start route').enabled)
        self.app.tap('Undo'); self.app.wait('Stops (1)'); self.app.tap('Clear route'); self.app.wait('Stops (0)')

    def test_search_takes_coordinates(self):
        self.app.launch('map'); self.app.tap(re.compile('^Search places')); self.app.wait('Find a place')
        self.app.type('48.85, 2.35'); self.hide_keyboard(); self.app.tap('Search')
        self.app.wait(re.compile(r'48\.85\d*, 2\.35'))

    def test_close(self):
        self.app.launch('map'); self.app.tap('Close the map'); self.app.wait_gone('Close the map')

    # ---- walks
    def test_auto_walk_waits_for_the_game(self):
        self.app.launch('walk'); self.app.wait('Auto-walk')
        self.assertFalse(self.app.find('Start').enabled); self.assertIsNone(self.app.find('Stop'))
        self.app.tap('Route: Nearby stops'); self.app.wait(re.compile('^Saved routes')); self.app.wait(re.compile('^Import GPX'))

    def test_routes_wait_for_the_game(self):
        self.app.launch('routes'); self.app.wait(re.compile('^No Routes loaded yet'))
        self.assertFalse(self.app.find('Start').enabled)

    def test_nearby_tap_teleports_until_changed(self):
        self.app.launch('nearby'); self.app.tap(re.compile('^Filters'))
        self.app.scroll_to(re.compile('^Tap on an item: Teleport')); self.app.tap(re.compile('^Tap on an item: Teleport'))
        self.app.wait(re.compile('^Tap on an item: Walk')); time.sleep(1)    # the choice is saved in the background
        self.app.launch('nearby'); self.app.tap(re.compile('^Filters'))
        self.app.scroll_to(re.compile('^Tap on an item: Walk'))

    def test_nearby_without_the_game(self):
        self.app.launch('nearby'); self.app.wait('Nothing to list yet.')
        self.app.tap(re.compile('^Filters')); self.app.wait(re.compile('^Pokémon'))
