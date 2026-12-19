"""Daily Zygarde Cell confirmations: goal, day separation, codec, retention."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]

class DailyCellsJavaTests(unittest.TestCase):
    def test_daily_cells(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-daily-cells-') as work:
            sources = [ROOT / 'src/dev/pgrazor/DailyCells.java',
                       ROOT / 'test/DailyCellsTest.java']
            result = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', work, *map(str, sources)], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([str(runtime), '-cp', work, 'dev.pgrazor.DailyCellsTest'], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
