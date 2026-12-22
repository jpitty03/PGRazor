"""The smaller dialogs: gifts, friends, trade, evolving, gyms, berries, incense, research, buddy, sniper, scanner, places and events."""
import re
import time
from case import DialogCase


class SavedBoxesTests(DialogCase):
    """Each box of a dialog is saved."""
    def check(self, screen, **options):
        def show():
            self.app.launch(screen); time.sleep(1.2)
        self.boxes_are_saved(show, **options)

    def test_gifts(self):
        self.check('gifts')

    def test_gym_slotter(self):
        self.check('gymplan', skip=('Run Gym Slotter & Berry Feeder',))    # needs the game

    def test_shiny_scanner(self):
        self.app.shell('pm grant dev.pgrazor.preview android.permission.POST_NOTIFICATIONS')
        self.check('scanner')

    def test_research(self):
        self.check('research')

    def test_shiny_sniper(self):
        self.check('sniper')

    def test_evolve(self):
        self.app.launch('evolve'); box = 'Remove this tag after each confirmed evolution'
        self.assertFalse(self.app.wait(box).checked); self.app.tap(box); time.sleep(.3); self.assertTrue(self.app.find(box).checked)
        self.assertFalse(self.app.find('Start batch').enabled)    # needs a preview of the batch first


class FriendsTests(DialogCase):
    def test_gifts_wait_for_the_game(self):
        self.app.launch('gifts'); self.app.tap('Start'); time.sleep(1)
        self.assertFalse(self.app.find('Stop').enabled)

    def test_old_friend_rules_are_saved(self):
        self.app.launch('friends')
        for name, choice in (('Inactive', '8+ days'), ('Level', 'Below Great')):
            self.app.tap(self.row(name)); self.app.tap(choice); self.app.wait(f'{name}: {choice}')
        time.sleep(1); self.app.launch('friends')
        self.assertEqual(self.row('Inactive').text, 'Inactive: 8+ days'); self.assertEqual(self.row('Level').text, 'Level: Below Great')

    def test_pool_needs_a_sign_in(self):
        self.app.launch('friends'); self.app.wait('Discord: not signed in')
        self.assertFalse(self.app.find('Share my friend code').enabled)
        self.assertFalse(self.app.scroll_to('Add from pool').enabled)

    def test_text_without_codes_stays(self):
        self.app.launch('friends'); self.app.wait('Discord: not signed in'); self.app.type('hello')
        self.app.shell('input keyevent KEYCODE_ESCAPE'); self.app.tap(self.app.scroll_to('Add')); time.sleep(.5)
        self.assertTrue(self.app.scroll_to('hello'))

    def test_trade_needs_a_second_account(self):
        self.app.launch('trade'); self.app.wait('No other account')
        self.assertFalse(self.app.find('Start').enabled); self.assertFalse(self.app.find('Stop').enabled)


class PlacesListTests(DialogCase):
    def hotspot(self):
        """Opens the first place of the list and returns its name."""
        self.app.launch('hotspots'); self.app.wait('Hotspots'); time.sleep(.5)
        first = next(n for n in self.app.nodes() if n.text.count('\n') == 2)
        self.app.tap(first); self.app.wait('Walk')
        return first.text.split('\n')[0]

    def test_hotspot_asks_before_the_jump(self):
        name = self.hotspot(); self.app.wait(name)
        self.app.tap('Teleport'); self.app.wait(re.compile('^Destination'))
        self.app.tap('Cancel'); self.app.wait_gone(re.compile('^Destination'))

    def test_walk_to_a_hotspot(self):
        self.hotspot(); self.app.tap('Walk'); self.app.wait_gone('Walk')

    def test_feeds_list(self):
        self.app.launch('feeds')
        for name in ('Nearby', 'LivePokeMap', 'PoGoCoordinates', 'Hot raids'):
            self.app.wait(re.compile('^' + name + '\n'))
        self.app.tap(re.compile('^Nearby\n')); self.app.wait('Nothing to list yet.')


class ChoiceTests(DialogCase):
    """Choices of the scanner and the sniper."""
    def choose(self, screen, choices):
        self.app.launch(screen); shown = {}
        for name, choice in choices.items():
            before = self.row(name).text
            self.app.tap(self.row(name)); self.app.tap(re.compile('^' + re.escape(choice))); time.sleep(.6)
            shown[name] = self.row(name).text
            self.assertNotEqual(shown[name], before)
        time.sleep(1); self.app.launch(screen)
        self.assertEqual({name: self.row(name).text for name in choices}, shown)

    def test_scanner(self):
        self.choose('scanner', {'Speed': 'Fast', 'Encounter limit': 'No limit'})

    def test_sniper_does_not_start_without_a_sign_in(self):
        self.app.launch('sniper'); self.app.wait('Sign in'); self.app.tap('Start Shiny Sniper'); time.sleep(1)
        self.assertTrue(self.app.find('Start Shiny Sniper'))


class EventTests(DialogCase):
    def test_every_event_opens(self):
        for name in ('Halloween 2026', 'Go Wild November 2026'):
            self.app.launch('events'); self.app.tap(name); self.app.wait_gone('Events'); self.app.wait(name)

    def test_safari_balls_are_saved(self):
        def show():
            self.app.launch('events'); self.app.tap('Go Wild November 2026'); self.app.wait_gone('Events'); time.sleep(.6)
        self.boxes_are_saved(show, kind='Switch')
