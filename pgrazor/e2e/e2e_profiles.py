"""Profiles: save, compare, use, edit and delete named play settings."""
import json
import re
import time
from case import PreviewCase


class ProfilesTests(PreviewCase):
    def save(self, name):
        self.app.tap('Save current settings as a profile'); self.app.wait('Save')
        self.app.type(name); self.app.shell('input keyevent KEYCODE_ESCAPE')
        self.app.tap('Save'); self.app.wait(re.compile(f'^{name}\n.*In use now'))

    def switch(self, page, row):
        """Flips one switch on a settings page; returns its new state."""
        self.app.launch(openSettings=True)
        self.app.tap(self.app.scroll_to(page))
        node = self.app.switch(row); self.app.tap(node); time.sleep(1)
        return not node.checked

    def state(self, page, row):
        self.app.launch(openSettings=True)
        self.app.tap(self.app.scroll_to(page))
        return self.app.switch(row).checked

    def test_empty(self):
        self.app.launch('profiles'); self.app.wait(re.compile('^No profiles yet'))

    def test_opens_from_settings(self):
        self.app.launch(openSettings=True)
        self.app.tap(self.app.scroll_to('App')); self.app.tap(self.app.scroll_to('Profiles'))
        self.app.wait(re.compile('^No profiles yet'))

    def test_names(self):
        self.app.launch('profiles'); self.save('Raids')
        self.app.tap('Save current settings as a profile'); self.app.wait('Save')
        self.assertFalse(self.app.find('Save').enabled)
        self.app.type('raids'); self.app.wait('“Raids” exists already.')
        self.assertFalse(self.app.find('Save').enabled)
        self.app.type(' 2'); self.app.wait_gone('“Raids” exists already.')
        self.assertTrue(self.app.find('Save').enabled)

    def test_use_brings_the_settings_back(self):
        self.app.launch('profiles'); self.save('Quiet')
        before = not self.switch('App', 'Skip cutscenes')
        self.app.launch('profiles'); self.app.tap(re.compile('^Quiet\n.*1 setting differs'))
        self.app.wait(re.compile('Skip cutscenes: ' + ('on' if before else 'off')))
        self.app.tap('Use'); self.app.wait(re.compile('^Quiet\n.*In use now'))
        self.assertEqual(self.state('App', 'Skip cutscenes'), before)

    def test_look_is_not_part_of_a_profile(self):
        self.app.launch('profiles'); self.save('Quiet')
        self.switch('App', 'Dark theme')
        self.app.launch('profiles'); self.app.tap(re.compile('^Quiet\n.*In use now'))
        self.app.wait('Your settings are the same as this profile.')
        self.assertIsNone(self.app.find('Use'))

    def test_edit(self):
        self.app.launch('profiles'); self.save('Quiet'); self.switch('App', 'Skip cutscenes')
        self.app.launch('profiles'); self.app.tap(re.compile('^Quiet\n.*1 setting differs'))
        self.app.tap('Edit'); self.app.tap('Replace with current settings'); self.app.wait(re.compile('^Quiet\n.*In use now'))
        self.app.tap(re.compile('^Quiet\n')); self.app.tap('Edit'); self.app.tap('Rename')
        self.app.wait('Rename profile'); self.app.type(' night'); self.app.shell('input keyevent KEYCODE_ESCAPE'); self.app.tap('Save')
        self.app.wait(re.compile('^Quiet night\n'))
        self.app.tap(re.compile('^Quiet night\n')); self.app.tap('Edit'); self.app.tap('Delete')
        self.app.wait('Delete “Quiet night”?'); self.app.tap('Delete')
        self.app.wait(re.compile('^No profiles yet'))
        self.app.launch('profiles'); self.app.wait(re.compile('^No profiles yet'))

    def test_running_task_blocks_use(self):
        self.app.launch('profiles'); self.save('Quiet'); now = self.switch('App', 'Skip cutscenes')
        self.app.write('preview-task.json', json.dumps({'running': {'Auto-Raid': 'Waiting'}}))
        self.app.launch('profiles'); self.app.tap(re.compile('^Quiet\n')); self.app.tap('Use')
        self.app.wait(re.compile('^Quiet\n.*1 setting differs'))
        self.app.write('preview-task.json', json.dumps({'running': {}}))
        self.assertEqual(self.state('App', 'Skip cutscenes'), now)
