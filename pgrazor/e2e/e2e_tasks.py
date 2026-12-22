"""The automation dialogs: every option is saved, choices and number limits work, and nothing starts without the game."""
import re
import time
from case import PreviewCase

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


class TaskDialogTests(PreviewCase):
    def open(self, screen):
        self.app.launch(screen); self.app.wait(TASKS[screen])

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


def checks_test(screen):
    def test(self):
        self.open(screen)
        before = {name: n.checked for name, n in self.rows('CheckBox').items()}
        self.assertTrue(before)
        self.open(screen)
        wanted = {}
        for name in before:
            box = self.app.scroll_to(name)
            if not box.enabled:                  # an option that a changed one turned off
                continue
            time.sleep(.3)
            self.app.tap(self.app.find(name)); time.sleep(.2)
            wanted[name] = self.app.find(name).checked
            if name == PASS:                     # one kind of pass must stay on
                self.assertTrue(wanted[name])
            else:
                self.assertNotEqual(wanted[name], before[name], name)
        time.sleep(1); self.open(screen)
        after = {name: n.checked for name, n in self.rows('CheckBox').items()}
        self.assertEqual({n: after[n] for n in wanted if n in after}, {n: v for n, v in wanted.items() if n in after})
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
        self.assertFalse(self.app.find('Stop').enabled)
        self.app.tap('Start'); time.sleep(1)
        self.app.wait('Not running')
        self.assertFalse(self.app.find('Stop').enabled)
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
