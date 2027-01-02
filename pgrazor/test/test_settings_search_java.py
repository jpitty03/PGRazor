"""Exercise the production settings-search catalogue without requiring an Android runtime."""
from pathlib import Path
import os, re, shutil, subprocess, tempfile, unittest

ROOT = Path(__file__).resolve().parents[1]


class SettingsSearchTests(unittest.TestCase):
    def test_every_automation_is_in_settings(self):
        """Settings search only finds what the settings panel lists; Trade was in the quick menu only."""
        source = {name: (ROOT / f'src/dev/pgrazor/{name}.java').read_text(encoding='utf-8')
                  for name in ('AutomationPanel', 'SettingsPanel', 'SettingsSearch')}
        names = re.findall(r'new Task\("[^"]+","[^"]+",(?:true|false),(?:true|false),"([^"]+)"',
                           source['AutomationPanel'])
        menu = set(names)
        self.assertEqual(len(names), len(menu))
        page = source['SettingsPanel'].split('private void buildAutomationPage()')[1].split('private void ')[0]
        listed = {t.replace(' (Experimental)', ''): t for t in re.findall(r'(?:travel|launch)\(tasks, "([^"]+)"', page)}
        self.assertGreater(len(menu), 12)
        self.assertTrue({'EZ Button Dailies', 'Daily Incense Session'}.issubset(menu))
        self.assertEqual(menu, set(listed))
        for title in listed.values():
            self.assertIn(f'put(DESCRIPTIONS, "{title}"', source['SettingsSearch'])

    def test_search_catalogue(self):
        home = Path(os.environ.get('JAVA_HOME', '')) / 'bin'
        suffix = '.exe' if os.name == 'nt' else ''
        javac = str(home / ('javac' + suffix)) if (home / ('javac' + suffix)).is_file() else shutil.which('javac')
        java = str(home / ('java' + suffix)) if (home / ('java' + suffix)).is_file() else shutil.which('java')
        if not javac or not java:
            self.skipTest('JDK required')
        with tempfile.TemporaryDirectory(prefix='pgrazor-settings-search-') as work:
            subprocess.run(
                [javac, '-encoding', 'UTF-8', '-d', work,
                 str(ROOT / 'src/dev/pgrazor/DiscordState.java'),
                 str(ROOT / 'src/dev/pgrazor/SettingsSearch.java'),
                 str(ROOT / 'test/SettingsSearchTest.java')],
                check=True, timeout=45)
            result = subprocess.run([java, '-cp', work, 'dev.pgrazor.SettingsSearchTest'],
                                    capture_output=True, text=True, timeout=20)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn('SettingsSearch', result.stdout)
            print(result.stdout.strip())
