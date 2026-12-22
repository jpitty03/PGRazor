"""PokéStop Tour: the tour list, its options and the stop list."""
import json
import re
from case import PreviewCase

FILE = 'pgrazor-stamp-rallies.json'


def tour(states, name='Sample tour', **options):
    points = [v for i in range(len(states)) for v in (40.758 + i * .001, -73.9855)]
    return json.dumps({'version': 1, 'rallies': [{'id': 't1', 'name': name, 'points': points, 'states': states, 'completedAt': 0}], **options})


class TourTests(PreviewCase):
    def open(self, states='01234'):
        self.app.write(FILE, tour(states))
        self.app.launch('tour')
        self.app.wait('PokéStop Tour')

    def saved(self):
        return json.loads(self.app.read(FILE))

    def stops(self):
        self.app.tap('Sample tour')
        self.app.tap('Show stops')
        self.app.wait(re.compile('^All '))

    def test_empty_list(self):
        self.app.launch('tour')
        self.app.wait('No tours yet.')
        self.assertIsNone(self.app.find('Stop'))

    def test_list_shows_progress(self):
        self.open()
        self.app.wait(re.compile(r'4 / 5 visited · 2 stamped · 1 spun · 1 missed'))

    def test_list_shows_the_time(self):
        self.open('000')
        self.app.wait(re.compile(r'0 / 3 visited · (under 1 min|about \d+ min)$'))
        self.app.tap(re.compile('^Travel: ')); self.app.tap('Walk')
        self.app.wait(re.compile(r'0 / 3 visited · about \d+ (min|h|days)'))

    def test_finished_tour_shows_no_time(self):
        self.open('124')
        self.app.wait(re.compile(r'3 / 3 visited .*Complete$'))

    def test_check_stamps_needs_the_game(self):
        self.open('000')
        self.app.tap('Sample tour'); self.app.tap('Check stamps')
        self.app.wait(re.compile('0 / 3 visited')); self.assertEqual(self.saved()['rallies'][0]['states'], '000')

    def test_options_are_saved(self):
        self.open()
        self.app.tap('Spin PokéStops (waits for cooldown)')
        self.app.tap('Visit only')
        self.assertFalse(self.app.wait('Stamp PokéStops').enabled)
        self.app.launch('tour')
        self.assertTrue(self.app.wait('Visit only').checked)
        self.assertTrue(self.saved()['spinStops'])

    def test_rename_and_delete(self):
        self.open()
        self.app.tap('Sample tour'); self.app.tap('Rename')
        self.app.wait('Save'); self.app.type('X'); self.app.tap('Save')
        self.app.wait('Sample tourX')
        self.app.tap('Sample tourX'); self.app.tap('Delete'); self.app.wait('Delete tour?'); self.app.tap('Delete')
        self.app.wait('No tours yet.')

    def test_missed_stops_show_first(self):
        self.open(); self.stops()
        self.app.wait('#4 · Missed')
        self.assertIsNone(self.app.find('#1 · Pending'))

    def test_filters(self):
        self.open(); self.stops()
        for tab, shown, hidden in (('Pending 1', '#1 · Pending', '#4 · Missed'), ('Stamped 2', '#3 · Already stamped', '#1 · Pending'),
                                   ('Spun 1', '#5 · Spun, no stamp', '#2 · Stamped'), ('All 5', '#1 · Pending', None)):
            with self.subTest(tab):
                self.app.tap(tab); self.app.wait(shown)
                if hidden:
                    self.assertIsNone(self.app.find(hidden))

    def test_empty_filter(self):
        self.open('0000'); self.stops()
        self.app.wait('#1 · Pending')  # nothing missed: everything shows
        self.app.tap('Missed 0'); self.app.wait('No stops with this result.')

    def test_mark_missed_stop_pending(self):
        self.open(); self.stops()
        self.app.tap('#4 · Missed'); self.app.tap('Mark as pending')
        self.app.wait('Missed 0')
        self.assertEqual(self.saved()['rallies'][0]['states'], '01204')

    def test_long_tour_scrolls(self):
        self.open('0' * 300); self.stops()
        self.app.wait('#1 · Pending')
        for _ in range(4):
            self.app.swipe()
        self.assertIsNone(self.app.find('#1 · Pending'))
