"""The automation dialogs: every option is saved, choices and number limits work, and nothing starts without the game."""
import re
import time
from case import DialogCase

TASKS = {'raid': 'Auto-Raid', 'gym': 'Auto Gym', 'max': 'Auto Max', 'rocket': 'Auto Rocket', 'dailies': 'EZ Button Dailies'}
# screen: {row: (choice, what the row shows then)}
CHOICES = {
    'raid': {'Travel to raids': ('Walk', 'Walk'), 'Stay within': ('5 km', '5 km')},
    'gym': {'Travel to gyms': ('Teleport', 'Teleport'), 'Area': ('2 km', '2 km')},
    'max': {'Travel to Power Spots': ('Teleport', 'Teleport'), 'Stay within': ('No limit', 'No limit')},
    'rocket': {'Battle': ('Grunts and leaders', 'Grunts and leaders'), 'Travel to stops': ('Teleport', 'Teleport'), 'Stay within': ('5 km', '5 km'),
               'Caught Pokémon': ('Use my transfer rules', 'Use my transfer rules')},
}
PASS = 'Use the free daily raid pass'
NUMBERS = {
    'raid': {'Maximum raids': '6', 'Minimum players in lobby': '2'},
    'gym': {'Gyms to take down': '1'},
    'max': {'Maximum battles': '11', 'Minimum trainers': '2'},
    'rocket': {'Maximum battles': '21'},
}


class TaskDialogTests(DialogCase):
    def open(self, screen):
        self.app.launch(screen); self.app.wait(TASKS[screen])


def checks_test(screen):
    def test(self):
        self.boxes_are_saved(lambda: self.open(screen), keep=(PASS,))
    return test


def choices_test(screen):
    def test(self):
        self.open(screen)
        for name, (choice, shown) in CHOICES[screen].items():
            self.app.tap(self.row(name)); self.app.tap(choice)
            self.app.wait(f'{name}: {shown}')
        time.sleep(1); self.open(screen)
        for name, (choice, shown) in CHOICES[screen].items():
            self.assertEqual(self.row(name).text, f'{name}: {shown}')
    return test


def numbers_test(screen):
    def test(self):
        self.open(screen)
        for name, value in NUMBERS[screen].items():
            self.app.scroll_to(name); self.app.tap(f'More: {name}'); self.app.wait(re.compile(f'^{name}, {value}'))
        time.sleep(1); self.open(screen)
        for name, value in NUMBERS[screen].items():
            self.app.scroll_to(name); self.app.wait(re.compile(f'^{name}, {value}'))
    return test


def start_test(screen):
    def test(self):
        self.open(screen)
        self.assertIsNone(self.app.find('Stop'))
        self.app.tap('Start'); time.sleep(1)
        self.app.wait('Not running')
        self.assertIsNone(self.app.find('Stop'))
    return test


def header_test(screen):
    """Start sits to the right of the title, and stays there while the options scroll."""
    def test(self):
        self.open(screen); title, start = self.app.find(TASKS[screen]), self.app.find('Start')
        self.assertGreater(start.centre[0], title.centre[0]); self.assertLess(abs(start.centre[1] - title.centre[1]), 60)
        self.app.swipe(); self.assertEqual(self.app.find('Start').centre, start.centre)
    return test


def accounts_test(screen):
    def test(self):
        self.open(screen)
        self.assertFalse(self.app.scroll_to('Pick accounts').enabled)
        self.app.tap(next(n for n in self.app.nodes() if n.kind == 'Switch' and n.desc == 'Multi-account')); time.sleep(.5)
        self.assertTrue(self.app.scroll_to('Pick accounts').enabled)
    return test


for _screen in TASKS:
    if _screen != 'rocket':                      # it has no boxes
        setattr(TaskDialogTests, f'test_{_screen}_options_are_saved', checks_test(_screen))
    setattr(TaskDialogTests, f'test_{_screen}_does_not_start_without_the_game', start_test(_screen))
    setattr(TaskDialogTests, f'test_{_screen}_start_is_in_the_header', header_test(_screen))
    setattr(TaskDialogTests, f'test_{_screen}_accounts_wait_for_the_switch', accounts_test(_screen))
for _screen in CHOICES:
    setattr(TaskDialogTests, f'test_{_screen}_choices_are_saved', choices_test(_screen))
    setattr(TaskDialogTests, f'test_{_screen}_numbers_are_saved', numbers_test(_screen))


class TaskDetailTests(TaskDialogTests):
    """What only one task has."""
    def test_type_a_number_with_limits(self):
        self.open('raid')
        self.app.tap(re.compile('^Maximum raids, 5')); self.app.wait('Save')
        low, high = re.search(r'From (\d+) to (\d+)', self.app.wait(re.compile('^From ')).text).groups()
        self.app.shell('input keyevent KEYCODE_DEL'); self.app.type(str(int(high) + 1)); self.app.shell('input keyevent KEYCODE_ESCAPE')
        self.app.tap('Save'); time.sleep(.5)
        self.assertTrue(self.app.find(re.compile('^From ')), 'a number above the limit must not close the question')
        self.app.tap('Cancel'); self.app.wait(re.compile('^Maximum raids, 5'))

    def test_raid_tiers(self):
        self.open('raid')
        self.app.tap(self.row('Raid tiers')); self.app.wait('Raid tiers')
        first = next(n for n in self.app.nodes() if n.kind == 'CheckBox' or n.kind == 'CheckedTextView')
        self.app.tap(first); self.app.tap('Save')
        shown = self.row('Raid tiers').text
        self.assertNotEqual(shown, 'Raid tiers: Any tier')
        time.sleep(1); self.open('raid')
        self.assertEqual(self.row('Raid tiers').text, shown)

    def test_max_needs_one_kind_of_battle(self):
        self.open('max')
        self.app.tap(self.row('Battles')); self.app.wait('Save')
        for n in [n for n in self.app.nodes() if n.checked]:
            self.app.tap(n)
        self.app.tap('Save'); time.sleep(.8)
        if self.app.find('Save'):
            self.app.tap('Cancel')
        self.assertEqual(self.row('Battles').text, 'Battles: 1-star, 2-star, 3-star')


for _name in [n for n in dir(TaskDialogTests) if n.startswith('test_')]:
    setattr(TaskDetailTests, _name, None)        # inherited; they run once, above
