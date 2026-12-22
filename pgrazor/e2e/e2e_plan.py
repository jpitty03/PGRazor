"""Daily plan: the steps, their order and limits, a run with a refusal, Stop, and the start by the clock."""
import json
import re
import time
from case import PreviewCase

GAME = {'EZ dailies': {'seconds': 3, 'result': 'Done: 3 of 3'}, 'Gifts': {'nothing': 'No gifts today'}, 'Auto-Raid': {'refuse': 'No raid pass'}}


class PlanTests(PreviewCase):
    def open(self, **jobs):
        self.app.write('preview-task.json', json.dumps({'running': {}, 'result': ''}))
        self.app.write('preview-plan.json', json.dumps({**GAME, **jobs}))
        self.app.launch('plan'); self.app.wait('Daily plan')

    def step(self, text):
        return self.app.scroll_to(re.compile('^' + text))

    def test_first_plan(self):
        self.open()
        for text in ('1. EZ dailies\nAt most 1 h', '2. Gifts\nAt most 20 min', '3. Auto-Raid\nAt most 1 h', 'Start every day: Off'):
            self.step(re.escape(text))
        self.assertFalse(self.app.find('Stop').enabled)

    def test_run_goes_on_after_a_refusal(self):
        self.open()
        self.app.tap('Start'); self.app.wait(re.compile('^Step 1 of 3: EZ dailies'))
        self.app.wait('Done: 3 of 3 steps', timeout=30)
        for text in ('1. EZ dailies\nDone: 3 of 3', '2. Gifts\nNo gifts today', '3. Auto-Raid\nNot started: No raid pass'):
            self.step(re.escape(text))

    def test_stop_ends_the_plan(self):
        self.open(**{'EZ dailies': {'seconds': 60}})
        self.app.tap('Start'); self.app.wait(re.compile('^Step 1 of 3'))
        self.app.tap('Stop'); self.app.wait('Stopped: 0 of 3 steps')
        self.assertTrue(self.app.find('Start').enabled)

    def test_change_the_steps(self):
        self.open()
        self.app.tap(self.step(r'3\. Auto-Raid')); self.app.tap('Move up'); self.step(r'2\. Auto-Raid')
        self.app.tap(self.step(r'2\. Auto-Raid')); self.app.tap(re.compile('^Time limit')); self.app.tap('30 min'); self.step(re.escape('2. Auto-Raid\nAt most 30 min'))
        self.app.tap(self.step(r'1\. EZ dailies')); self.app.tap('Remove'); self.step(r'1\. Auto-Raid')
        self.app.tap(self.step('Add a step')); self.app.tap('Autopilot'); self.step(re.escape('3. Autopilot\nFor 1 h'))
        self.app.launch('plan')
        for text in (r'1\. Auto-Raid', r'2\. Gifts', r'3\. Autopilot'):
            self.step(text)

    def test_tour_needs_a_tour(self):
        self.open()
        self.app.tap(self.step('Add a step')); self.app.tap('PokéStop Tour')
        self.app.wait('Daily plan')
        self.assertIsNone(self.app.find(re.compile(r'^4\. ')))

    def test_daily_start(self):
        self.open()
        self.app.tap(self.step('Start every day')); self.app.tap('OK'); self.step('Start every day: 09:00')
        self.app.tap(self.step('Start every day')); self.app.tap('Turn off'); self.step('Start every day: Off')
