"""Single tasks, the cooldown history, accounts, the full task list and other shapes of the screen."""
import re
import time
from case import DialogCase


class SingleTaskTests(DialogCase):
    def test_incense_needs_the_game(self):
        self.app.launch('incense'); self.app.tap('Start session'); time.sleep(1)
        self.assertFalse(self.app.find('Stop session').enabled)

    def test_incense_refuses_a_wrong_heading(self):
        self.app.launch('incense'); self.app.wait('Start session'); self.app.type('999')
        self.app.shell('input keyevent KEYCODE_ESCAPE'); self.app.tap('Start session'); time.sleep(.6)
        self.assertFalse(self.app.scroll_to('Stop session').enabled); self.assertTrue(self.app.find('0999'))

    def test_pinap_reserve_follows_its_box(self):
        self.app.launch('feeding'); box = 'Also feed surplus Pinap berries'
        field = lambda: next(n for n in self.app.nodes() if n.field and n.text == '50')
        self.assertFalse(self.app.wait(box).checked); self.assertFalse(field().enabled)
        self.app.tap(box); time.sleep(.4); self.assertTrue(field().enabled)
        self.app.tap(box); time.sleep(.4); self.assertFalse(field().enabled)

    def test_buddy_options_open_with_the_engine(self):
        def show():
            self.app.launch('buddy'); self.app.wait('Buddy Emotion Engine')
        show(); more = 'Reserve per berry'
        self.assertFalse(self.app.find('More: ' + more).enabled)
        self.app.tap('Run the Buddy Emotion Engine'); time.sleep(.6)
        self.assertTrue(self.app.find('More: ' + more).enabled)
        self.app.tap('More: ' + more); time.sleep(1.2); before = [n.text for n in self.app.nodes() if n.text.isdigit()]
        self.assertNotEqual(before, ['50']); show()
        self.assertEqual([n.text for n in self.app.nodes() if n.text.isdigit()], before)

    def test_training_battles(self):
        name = 'Number of battles'
        self.app.launch('training'); self.app.tap('More: ' + name); self.app.wait('6'); time.sleep(1.2)
        self.app.tap('Start'); time.sleep(1); self.assertFalse(self.app.find('Stop').enabled)    # needs the game
        self.app.launch('training'); self.app.wait('6')

    def test_catch_options_wait_for_autopilot(self):
        self.app.launch('catch')
        self.assertFalse(self.app.wait(re.compile('^Standard ball')).enabled)


class CooldownTests(DialogCase):
    def test_add_an_action(self):
        self.app.launch('cooldown'); self.app.wait('No recorded actions yet')
        self.app.tap('Add action at current location'); self.app.wait('Record action here')
        choices = [n for n in self.app.nodes() if n.kind == 'TextView' and n.text and n.text != 'Record action here']
        name = choices[0].text; self.app.tap(choices[0])
        self.app.wait_gone('Record action here'); self.app.wait_gone('No recorded actions yet')
        time.sleep(1); self.app.launch('cooldown'); self.app.wait('Cooldown history')
        self.app.scroll_to(re.compile(re.escape(name)))
        self.assertIsNone(self.app.find('No recorded actions yet'))

    def test_cancel_adds_nothing(self):
        self.app.launch('cooldown'); self.app.tap('Add action at current location'); self.app.tap('Cancel')
        self.app.wait('No recorded actions yet')


class AccountsTests(DialogCase):
    def test_one_account_before_the_first_sign_in(self):
        self.app.launch('accounts'); self.app.wait('Not signed in yet')
        for name in ('Add account', 'Reset sign-in choices'):
            self.assertFalse(self.app.scroll_to(name).enabled, name)


class TaskListTests(DialogCase):
    def names(self):
        return [n.split('. ')[0] for n in self.rows('LinearLayout') if '. ' in n]

    def test_every_task_opens(self):
        self.app.launch('tasks'); self.app.wait('Automation'); names = self.names()
        self.assertGreaterEqual(len(names), 17)
        for name in names:
            with self.subTest(task=name):
                self.app.launch('tasks'); self.app.wait('Automation')
                self.app.tap(self.app.scroll_to(re.compile('^' + re.escape(name) + r'\. ')))
                self.app.wait_gone('Automation'); self.app.wait('Close')
                self.assertFalse(self.app.crashes())


class ShapeTests(DialogCase):
    """Every dialog in landscape and with large text: its close button stays reachable."""
    SCREENS = ('raid', 'gym', 'max', 'rocket', 'dailies', 'tour', 'walk', 'rename', 'cleanup', 'medals', 'hunter', 'plan', 'history',
               'profiles', 'friends', 'gifts', 'training', 'gymplan', 'sniper', 'scanner', 'research', 'buddy', 'catch', 'events', 'cooldown', 'tasks')

    def inside(self):
        for screen in self.SCREENS:
            with self.subTest(screen=screen):
                self.app.launch(screen); close = self.app.wait('Close'); time.sleep(.5); close = self.app.find('Close')
                width, height = self.size
                self.assertTrue(close.enabled); self.assertGreater(close.box[3] - close.box[1], 40)
                self.assertLessEqual(close.box[3], height); self.assertLessEqual(close.box[2], width)
                self.app.tap('Close'); self.app.wait_gone('Close')
                self.assertFalse(self.app.crashes())

    def test_landscape(self):
        sensor = self.app.shell('settings get system accelerometer_rotation').strip()
        # Upright first: with the sensor on, an emulator keeps the last direction.
        self.addCleanup(self.app.shell, f'settings put system user_rotation 0; sleep 2; settings put system accelerometer_rotation {sensor}')
        self.app.shell('settings put system accelerometer_rotation 0; settings put system user_rotation 1')
        time.sleep(2); self.size = (1600, 900); self.app.launch('raid'); self.inside()

    def test_large_text(self):
        old = self.app.shell('settings get system font_scale').strip()
        self.addCleanup(self.app.shell, 'settings put system font_scale ' + (old if old != 'null' else '1.0'))
        self.app.shell('settings put system font_scale 1.5'); time.sleep(1); self.size = (900, 1600); self.app.launch('raid'); self.inside()
