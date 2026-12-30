"""Run the PoGoAPI stats client against Android's org.json, offline.

Uses the installed SDK sources; only Android annotation imports/annotations are
removed in a temporary copy so the same JSON implementation runs on the JVM.
No credentials, captured data, or network requests are used.
"""
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]
FIXTURES = ROOT / 'test' / 'fixtures'


class PogoApiJavaTests(unittest.TestCase):
    def test_stats_datasets(self):
        sdk = Path(os.environ.get('ANDROID_HOME', str(Path(os.environ.get('LOCALAPPDATA', str(Path.home()))) / 'Android/Sdk')))
        candidates = sorted((sdk / 'sources').glob('android-*/org/json'), reverse=True)
        if not candidates:
            self.skipTest('Install Android SDK sources to run the Android JSON parser on the JVM')
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-pogoapi-test-') as directory:
            work = Path(directory)
            sources = []
            for original in candidates[0].glob('*.java'):
                text = original.read_text(encoding='utf-8')
                text = re.sub(r'^import (?:static )?(?:android\.|libcore\.).*;\s*$', '', text, flags=re.M)
                text = re.sub(r'@(?:UnsupportedAppUsage|SystemApi|NonNull|Nullable)(?:\([^)]*\))?\s*', '', text)
                target = work / original.name
                target.write_text(text, encoding='utf-8')
                sources.append(target)
            sources += [
                ROOT / 'src/dev/pgrazor/PogoApiStats.java',
                ROOT / 'test/PogoApiStatsTest.java',
            ]
            result = subprocess.run(
                [str(compiler), '-encoding', 'UTF-8', '-d', str(work), *map(str, sources)],
                capture_output=True, text=True, timeout=60)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            runs = [
                ('dev.pgrazor.PogoApiStatsTest', [
                    str(FIXTURES / 'pogoapi_stats.json'),
                    str(FIXTURES / 'pogoapi_moves.json'),
                    str(FIXTURES / 'pogoapi_max_cp.json'),
                ]),
            ]
            for main, fixture_args in runs:
                result = subprocess.run(
                    [str(runtime), '-cp', str(work), main, *fixture_args],
                    capture_output=True, text=True, timeout=30)
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == '__main__':
    unittest.main()
