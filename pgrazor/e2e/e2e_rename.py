"""Rename Pokémon: names, choice, preview, run, stop and undo, against the preview's small storage (PreviewGame.java)."""
import json
import re
import time
from case import PreviewCase

STORAGE = 'preview-storage.json'
TAGS = [{'id': '71', 'name': 'IVs'}, {'id': '72', 'name': 'Empty'}]


def mon(id, dex, nickname='', ivs=(15, 14, 13), days=30, tags=('71',)):
    caught = int((time.time() - days * 86400) * 1000)
    return {'id': str(id), 'dex': dex, 'nickname': nickname, 'atk': ivs[0], 'def': ivs[1], 'hp': ivs[2], 'cp': 500, 'levelHalf': 40,
            'caughtAt': caught, 'tags': list(tags), 'fast': '', 'charged': ['', '']}


BAG = [mon(1, 6), mon(2, 25, 'Sparky'), mon(3, 740, ivs=(0, 1, 2), days=0), mon(4, 133, days=3, tags=())]


class RenameTests(PreviewCase):
    def open(self, bag=BAG, tags=TAGS, **more):
        self.app.write(STORAGE, json.dumps({'pokemon': bag, 'tags': tags, **more}))
        self.app.launch('rename')
        self.app.wait('Rename Pokémon')

    def names(self):
        return {p['id']: p['nickname'] for p in json.loads(self.app.read(STORAGE))['pokemon']}

    def pick(self, row, choice):
        self.app.tap(re.compile('^' + row)); self.app.tap(choice)

    def preview(self, tag='IVs'):
        if tag:
            self.app.type(tag); self.app.shell('input keyevent KEYCODE_ESCAPE')
        self.app.tap('Preview')

    def start(self):
        self.app.tap('Start'); self.app.wait(re.compile('^Rename 2 ')); self.app.tap('Rename')

    def test_needs_a_tag(self):
        self.open()
        self.assertFalse(self.app.find('Start').enabled)
        self.app.tap('Preview')
        self.app.wait('Enter a tag name, or choose other Pokémon.')

    def test_unknown_tag(self):
        self.open(); self.preview('Nope')
        self.app.wait(re.compile('There is no tag “Nope”'))

    def test_tag_without_pokemon(self):
        self.open(); self.preview('Empty')
        self.app.wait('No Pokémon match this choice.')
        self.assertFalse(self.app.find('Start').enabled)

    def test_preview_keeps_own_names(self):
        self.open(); self.preview()
        self.app.wait(re.compile('^2 new names'))
        self.app.scroll_to(re.compile('Charizard  →  Charizard⑮⑭⑬\nCrabominable  →  Crabomina⓪①②'))
        self.assertEqual(self.names()['1'], '')

    def test_rename_and_undo(self):
        self.open(); self.preview(); self.app.wait(re.compile('^2 new names')); self.start()
        self.app.wait('Done: 2 of 2 renamed.', timeout=20)
        self.assertEqual(self.names(), {'1': 'Charizard⑮⑭⑬', '2': 'Sparky', '3': 'Crabomina⓪①②', '4': ''})
        self.app.launch('rename')
        self.app.tap(self.app.scroll_to(re.compile('^Put old names back\n2 Pokémon'))); self.app.wait('Put back 2 old names?'); self.app.tap('Put back')
        self.app.wait('Done: 2 of 2 renamed.', timeout=20)
        self.assertEqual(self.names(), {'1': '', '2': 'Sparky', '3': '', '4': ''})
        self.assertFalse(self.app.scroll_to(re.compile('^Put old names back')).enabled)

    def test_own_names_can_be_replaced(self):
        self.open(); self.app.tap('Keep names I gave'); self.preview()
        self.app.wait(re.compile('^3 new names'))
        self.app.scroll_to(re.compile('Sparky  →  Pikachu⑮⑭⑬'))

    def test_recent_catches(self):
        self.open()
        self.pick('Pokémon: ', 'Caught in the last 24 hours'); self.preview(None)
        self.app.wait('1 new name.')
        self.pick('Pokémon: ', 'Caught in the last 7 days'); self.preview(None)
        self.app.wait('2 new names.')

    def test_ready_template(self):
        self.open(); self.pick('Name: ', '93 Charizard'); self.preview()
        self.app.scroll_to(re.compile('Charizard  →  93 Charizard'))

    def test_own_template(self):
        self.open(); self.app.tap(re.compile('^Name: ')); self.app.tap(self.app.scroll_to('Your own template'))
        self.app.wait('Use'); self.app.type('{')
        self.app.wait('A { has no matching }.'); self.assertFalse(self.app.find('Use').enabled)
        self.app.type('hex}'); self.app.wait(re.compile('^Example: '))
        self.app.tap('Use'); self.app.wait(re.compile(r'^Name: \{name\}\{iv\}\{hex\}'))

    def test_league_ranks(self):
        self.open(ranks={'1': [7, 0]}); self.pick('Name: ', 'G27 Charizar'); self.preview()
        self.app.wait(re.compile('^1 new name. 1 stay as they are'))
        self.app.scroll_to(re.compile('Charizard  →  G7 Charizard'))

    def test_refused_name_stops_the_run(self):
        self.open(refuse='Charizard⑮⑭⑬'); self.preview(); self.app.wait(re.compile('^2 new names')); self.start()
        self.app.wait(re.compile(r'^Stopped: 0 of 2 renamed. The game refused the name'))
        self.assertEqual(self.names()['3'], '')

    def test_stop_lets_the_sent_one_finish(self):
        self.open(slow=2500); self.preview(); self.app.wait(re.compile('^2 new names')); self.start()
        self.app.wait(re.compile('^Renaming: 0 of 2')); self.app.tap('Stop')
        self.app.wait('Stopped: 1 of 2 renamed.')
        self.assertEqual([self.names()[i] for i in '13'], ['Charizard⑮⑭⑬', ''])

    def test_change_makes_preview_old(self):
        self.open(); self.preview(); self.app.wait(re.compile('^2 new names'))
        self.app.tap('Keep names I gave')
        self.app.wait('Choose the names, then look at the preview.')
        self.assertFalse(self.app.find('Start').enabled)

    def test_no_tag_list(self):
        self.app.write(STORAGE, json.dumps({'pokemon': BAG})); self.app.launch('rename'); self.app.wait('Preview'); self.preview()
        self.app.wait(re.compile('The game did not send your tags'))
