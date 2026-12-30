"""Private confirmed-encounter history: dedupe, retention, storage roundtrip."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]

class EncounterHistoryJavaTests(unittest.TestCase):
    def test_encounter_history(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-encounter-history-') as work:
            sources = [ROOT / 'src/dev/pgrazor/EncounterHistory.java', ROOT / 'test/EncounterHistoryTest.java']
            result = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', work, *map(str, sources)], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([str(runtime), '-cp', work, 'dev.pgrazor.EncounterHistoryTest'], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
