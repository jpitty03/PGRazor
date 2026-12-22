"""Task history and alerts, with tasks that the preview only plays (files/preview-task.json, PreviewGame.java)."""
import json
import re
import time
from case import PreviewCase
from device import PACKAGE

STATS = {'xp': 1000, 'caught': 10, 'seen': 20, 'stops': 5, 'km': 1.0, 'hatched': 0, 'dust': 500}


class HistoryTests(PreviewCase):
    def play(self, running, result='', **stats):
        self.app.write('preview-task.json', json.dumps({'running': running, 'result': result, 'stats': {**STATS, **stats}}))

    def alerts(self):
        return re.findall(r'android\.title=String \((.*?)\)', self.app.shell('dumpsys notification --noredact | grep -A60 "pkg=' + PACKAGE + '"; true'))

    def alerts_on(self):
        self.app.shell(f'pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS')
        self.app.launch(openSettings=True)
        self.app.tap(self.app.scroll_to('Automations'))
        self.app.tap(self.app.scroll_to('Alert when a task ends'))

    def test_empty(self):
        self.app.launch('history')
        self.app.wait(re.compile('^No runs yet'))
        self.assertFalse(self.app.find('Clear').enabled)

    def test_opens_from_automations(self):
        self.app.launch(openSettings=True)
        self.app.tap(self.app.scroll_to('Automations')); self.app.tap(self.app.scroll_to('Task history'))
        self.app.wait(re.compile('^No runs yet'))

    def test_run_from_start_to_clear(self):
        self.play({'Auto-Raid': 'Waiting for a raid'}); self.app.launch('history')
        self.app.wait(re.compile('^Running since .* [4-9] s$'), timeout=35)
        self.play({}, 'Finished: 3 raids', xp=13345, caught=13, dust=2500)
        self.app.wait('Finished: 3 raids'); self.app.wait('+12,345 XP · 2,000 dust · 3 caught')
        self.app.wait_gone(re.compile('^Running since'))
        self.app.tap('Auto-Raid'); self.app.wait('Copy')
        self.app.wait(re.compile(r'Finished: 3 raids\n\n\+12,345 XP'))
        self.app.tap('Close')
        # Kept over a restart, until the user clears it.
        self.app.launch('history'); self.app.wait('Finished: 3 raids')
        self.app.tap('Clear'); self.app.tap('Cancel'); self.app.wait('Finished: 3 raids')
        self.app.tap('Clear'); self.app.tap('Clear all'); self.app.wait(re.compile('^No runs yet'))
        self.app.launch('history'); self.app.wait(re.compile('^No runs yet'))

    def test_short_run_is_left_out(self):
        self.play({'Trade': 'Trading'}); self.app.launch('history'); self.app.wait(re.compile('^No runs yet'))
        time.sleep(1); self.play({}); time.sleep(5)
        self.app.wait(re.compile('^No runs yet'))

    def test_game_closed_during_a_run(self):
        self.play({'Auto Gym': 'Battle 2'}); self.app.launch('history')
        self.app.wait(re.compile('^Running since'), timeout=35); time.sleep(2)
        self.play({}); self.app.launch('history')
        self.app.wait(re.compile('^The game closed while this ran. Last: Battle 2'))

    def test_alert_at_the_end(self):
        self.play({}); self.alerts_on()
        self.play({'Auto-Raid': 'Waiting for a raid'}); self.app.launch(); time.sleep(8)
        self.play({}, 'Finished: 3 raids'); time.sleep(7)
        self.assertEqual([a for a in self.alerts() if a.startswith('Auto-Raid ended after')], self.alerts())
        self.assertEqual(len(self.alerts()), 1)

    def test_no_alert_while_the_user_is_there(self):
        self.play({}); self.alerts_on()
        self.play({'Auto-Raid': 'Waiting for a raid'}); self.app.launch('history')
        self.app.wait(re.compile('^Running since'), timeout=35)
        self.play({}, 'Finished: 3 raids'); self.app.wait('Finished: 3 raids'); time.sleep(3)
        self.assertEqual(self.alerts(), [])

    def test_alert_is_off_at_first(self):
        self.app.shell(f'pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS')
        self.play({'Auto-Raid': 'Waiting for a raid'}); self.app.launch(); time.sleep(8)
        self.play({}, 'Finished: 3 raids'); time.sleep(6)
        self.assertEqual(self.alerts(), [])
