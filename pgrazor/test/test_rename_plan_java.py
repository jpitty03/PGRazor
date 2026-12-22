"""Run the rename and storage clean-up plans, runs and undo list against Android's org.json implementation, offline.

Uses the installed SDK sources; only Android annotation imports/annotations are
removed in a temporary copy so the same JSON implementation runs on the JVM.
"""
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]


class RenamePlanJavaTests(unittest.TestCase):
    def test_rename_plan(self):
        sdk = Path(os.environ.get('ANDROID_HOME', str(Path(os.environ.get('LOCALAPPDATA', str(Path.home()))) / 'Android/Sdk')))
        candidates = sorted((sdk / 'sources').glob('android-*/org/json'), reverse=True)
        if not candidates:
            self.skipTest('Install Android SDK sources to run the Android JSON parser on the JVM')
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-rename-plan-test-') as directory:
            work = Path(directory)
            sources = []
            for original in candidates[0].glob('*.java'):
                text = original.read_text(encoding='utf-8')
                text = re.sub(r'^import (?:static )?(?:android\.|libcore\.).*;\s*$', '', text, flags=re.M)
                text = re.sub(r'@(?:UnsupportedAppUsage|SystemApi|NonNull|Nullable)(?:\([^)]*\))?\s*', '', text)
                target = work / original.name
                target.write_text(text, encoding='utf-8')
                sources.append(target)
            sources += [*(ROOT / 'src/dev/pgrazor' / (name + '.java') for name in ('PokemonDump', 'RenamePlan', 'RenameRun', 'RenameLog', 'CleanupPlan', 'CleanupRun', 'PokemonCategories', 'DayPlan', 'MedalPlan')), ROOT / 'test/RenamePlanTest.java', ROOT / 'test/CleanupPlanTest.java', ROOT / 'test/DayPlanTest.java', ROOT / 'test/MedalPlanTest.java']
            result = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', str(work), *map(str, sources)],
                                    capture_output=True, text=True, timeout=60)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            for name in ('RenamePlan', 'CleanupPlan', 'DayPlan', 'MedalPlan'):
                result = subprocess.run([str(runtime), '-cp', str(work), f'dev.pgrazor.{name}Test'],
                                        capture_output=True, text=True, timeout=30)
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
                self.assertIn(name + ' tests passed', result.stdout)

    def test_slot_32_does_not_wait_for_another_feature(self):
        """Bool 9 (buddySamplingRequested) is on only while buddy berries, auto heal or the like run."""
        names = re.search(r'BOOL_READERS\s*=\s*\{(.*?)\};', (ROOT / 'src/dev/pgrazor/NativeRuntimeTransport.java').read_text(encoding='utf-8'), re.S).group(1)
        self.assertEqual(re.findall(r'"(\w+)"', names)[16], 'itemAccessAllowed')
        for name in ('rename_pokemon', 'trainer_progress'):
            text = (ROOT / f'native/{name}.cpp').read_text(encoding='utf-8')
            self.assertEqual(re.findall(r'get_bool\((\d+),', text), ['16'], name)


if __name__ == '__main__':
    unittest.main()
