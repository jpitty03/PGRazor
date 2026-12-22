"""Storage clean-up: what counts as spare, the choice by kind, the tag, and taking it off, against the preview's small storage."""
import json
import re
from case import PreviewCase

STORAGE = 'preview-storage.json'


def mon(id, dex, iv, cp=100, **more):
    return {'id': str(id), 'dex': dex, 'nickname': '', 'atk': iv, 'def': iv, 'hp': iv, 'cp': cp, 'levelHalf': 40, 'fast': '', 'charged': ['', ''],
            'shadow': False, 'shiny': False, 'lucky': False, 'purified': False, 'form': None, 'costume': None, 'gender': 'MALE', 'size': 'M', 'caughtAt': 1,
            'tradedAt': None, 'favorite': False, 'deployed': False, 'max': None, 'background': None, 'tags': [], 'originEvents': [], 'inContest': False, 'strong': False, **more}


# Pidgey: 1 and 2 are the best, 3 to 6 are spare, 5 is good for PvP. Rattata: 9 is spare. The others are special.
BAG = [mon(1, 16, 15, 300), mon(2, 16, 14), mon(3, 16, 3), mon(4, 16, 2), mon(5, 16, 1), mon(6, 16, 0),
       mon(7, 19, 15, 300), mon(8, 19, 14), mon(9, 19, 5), mon(10, 19, 1, shiny=True), mon(11, 19, 1, favorite=True), mon(12, 19, 1, tags=['71'])]
RANKS = {'5': [12, 0]}


class CleanupTests(PreviewCase):
    def open(self, bag=BAG, **more):
        self.app.write(STORAGE, json.dumps({'pokemon': bag, 'tags': [{'id': '71', 'name': 'IVs'}], 'ranks': RANKS, **more}))
        self.app.launch('cleanup')
        self.app.wait('Storage clean-up')

    def tagged(self):
        storage = json.loads(self.app.read(STORAGE))
        ours = [t['id'] for t in storage['tags'] if t['name'] == 'PGRcleanup']
        return [int(p['id']) for p in storage['pokemon'] if ours and ours[0] in p['tags']]

    def find_spare(self, text='^4 spare Pokémon of 2 kinds'):
        self.app.tap('Find'); self.app.wait(re.compile(text))

    def tag(self, n):
        self.app.tap('Add tag'); self.app.wait(f'Tag {n} Pokémon?'); self.app.tap('Tag')

    def pick(self, row, choice):
        self.app.tap(self.app.scroll_to(re.compile('^' + row))); self.app.tap(choice)

    def test_nothing_before_find(self):
        self.open()
        self.assertFalse(self.app.find('Add tag').enabled)
        self.assertFalse(self.app.scroll_to(re.compile('^Take the tag off')).enabled)

    def test_finds_spare_and_explains_the_rest(self):
        self.open(); self.find_spare()
        self.app.scroll_to(re.compile(r'3 · IV 0–20% · CP up to 100'))
        self.app.scroll_to(re.compile(r'1 · IV 33% · CP up to 100'))
        line = self.app.scroll_to(re.compile('^Stay: ')).text
        for part in ('4 best of their kind', '1 shiny', '1 favorite', '1 with a tag', '1 good for PvP'):
            self.assertIn(part, line)
        self.assertEqual(self.tagged(), [])

    def test_tag_and_take_off(self):
        self.open(); self.find_spare(); self.tag(4)
        self.app.wait('Done: 4 of 4 tagged.')
        self.assertEqual(self.tagged(), [3, 4, 6, 9])
        self.app.launch('cleanup')
        self.app.tap(self.app.scroll_to(re.compile('^Take the tag off\n4 Pokémon'))); self.app.tap('Take off')
        self.app.wait('Done: 4 of 4 untagged.')
        self.assertEqual(self.tagged(), [])
        self.assertIn('71', json.loads(self.app.read(STORAGE))['pokemon'][11]['tags'])
        self.assertFalse(self.app.scroll_to(re.compile('^Take the tag off')).enabled)

    def test_leave_one_kind_alone(self):
        self.open(); self.find_spare()
        self.app.tap(self.app.scroll_to('Pidgey')); self.tag(1)
        self.app.wait('Done: 1 of 1 tagged.')
        self.assertEqual(self.tagged(), [9])

    def test_choices(self):
        self.open()
        self.pick('Keep the best: ', '1 of each kind'); self.find_spare('^4 spare')
        self.pick('IV at most: ', '100%'); self.assertFalse(self.app.find('Add tag').enabled)
        self.find_spare('^6 spare')
        self.pick('Keep PvP ranks: ', 'Off'); self.find_spare('^7 spare')
        self.pick('Keep the best: ', '10 of each kind'); self.find_spare('^No spare Pokémon')

    def test_unknown_details_stay(self):
        bag = [dict(p) for p in BAG]
        for p in bag:
            del p['costume']
        self.open(bag); self.find_spare('^No spare Pokémon')

    def test_refused_tag(self):
        self.open(refuseTag='You have no free tag. Delete one in storage first'); self.find_spare(); self.tag(4)
        self.app.wait('Stopped: 0 of 4 tagged. You have no free tag. Delete one in storage first')

    def test_many_go_in_parts_and_stop(self):
        bag = [mon(1, 16, 15, 300)] + [mon(i, 16, 1) for i in range(2, 102)]
        self.open(bag, slow=1500, ranks={}); self.find_spare('^99 spare'); self.tag(99)
        self.app.wait(re.compile('^Tagging: 40 of 99')); self.app.tap('Stop')
        self.app.wait(re.compile('^Stopped: (40|80) of 99 tagged'), timeout=20)
        self.assertIn(len(self.tagged()), (40, 80))
