"""Medal planner and Pokédex Hunter, against an answer of the game from a file."""
import json
import re
from case import PreviewCase

FILE = 'preview-progress.json'
GOALS = [10, 100, 1000, 10000]


def medal(name, rank, goals=GOALS):
    return {'id': 1, 'name': 'Badge' + name, 'rank': rank, 'goals': goals}


def dex(caught=(), seen=()):
    return ''.join('3' if n in caught else '1' if n in seen else '0' for n in range(1, 1026))


ANSWER = {'stats': {'KmWalked': 950.5, 'NumPokemonCaptured': 12000, 'NumRaidBattleWon': 15},
          'medals': [medal('RaidBattleWon', 1), medal('CaptureTotal', 4), medal('GreatLeague', 0), medal('TravelKm', 2)],
          'dex': dex(caught=set(range(1, 150)) - {4, 5}, seen={4})}


class Progress(PreviewCase):
    def open(self, screen, title, answer=ANSWER):
        self.app.write(FILE, json.dumps(answer))
        self.app.launch(screen)
        self.app.wait(title)


class MedalTests(Progress):
    def open(self, answer=ANSWER):
        super().open('medals', 'Medal planner', answer)

    def test_nearest_goal_first(self):
        self.open(); self.app.wait('1 of 4 medals finished')
        tops = [self.app.wait(re.compile('^' + name)).box[1] for name in ('Jogger: Silver', 'Champion: Bronze', 'Great League: No medal', 'Collector: Platinum')]
        self.assertEqual(tops, sorted(tops))
        self.app.wait(re.compile(r'950 of 1,000 km walked · 50 to Gold'))
        self.app.wait(re.compile(r'Bronze at 10 battles won'))

    def test_details_open_the_task_that_helps(self):
        self.open(); self.app.tap(re.compile('^Champion'))
        text = self.app.wait(re.compile('This helps: Auto-Raid')).text
        for part in ('Bronze: 10 ✓', 'Silver: 100\n', 'Platinum: 10,000'):
            self.assertIn(part, text)
        self.app.tap('Open Auto-Raid'); self.app.wait(re.compile('^Raid tiers'))

    def test_medal_without_a_task(self):
        self.open(); self.app.tap(re.compile('^Great League'))
        self.app.wait(re.compile('PGRazor has no task for this medal'))

    def test_problem_is_shown_and_can_be_retried(self):
        self.open({'error': 'The player is not ready yet'})
        self.app.wait('Could not read it: The player is not ready yet')
        self.app.write(FILE, json.dumps(ANSWER)); self.app.tap('Read again')
        self.app.wait('1 of 4 medals finished')


class HunterTests(Progress):
    def open(self, answer=ANSWER):
        super().open('hunter', 'Pokédex Hunter', answer)

    def test_counts_and_groups(self):
        self.open(); self.app.wait('147 of 1025 species caught')
        self.app.scroll_to(re.compile('^Wild\n.*missing')); self.app.scroll_to(re.compile('^Evolved\n.*missing'))
        self.app.scroll_to(re.compile('^Kanto\n147 of 151 caught')); self.app.scroll_to(re.compile('^Paldea\n0 of 120 caught'))

    def test_missing_species_of_a_region(self):
        self.open(); self.app.wait('147 of 1025 species caught')
        self.app.tap(self.app.scroll_to(re.compile('^Kanto')))
        self.app.wait('Missing in Kanto')
        text = self.app.wait(re.compile('^Wild:')).text
        self.assertIn('Charmander (seen)', text); self.assertIn('Charmeleon', text); self.assertIn('Mewtwo, Mew', text)
        self.assertNotIn('Bulbasaur', text)

    def test_complete_region(self):
        self.open({**ANSWER, 'dex': dex(caught=set(range(1, 152)))}); self.app.wait('151 of 1025 species caught')
        self.app.tap(self.app.scroll_to(re.compile('^Kanto'))); self.app.wait('Nothing. This region is complete.')

    def test_start_needs_the_same_conditions_as_the_sniper(self):
        """The preview has no spoofing and no sign-in, so a tap on Start must not begin a hunt."""
        self.open(); self.app.wait('147 of 1025 species caught')
        self.app.tap('Start'); self.app.wait('147 of 1025 species caught')
        self.assertFalse(self.app.find('Stop').enabled)
