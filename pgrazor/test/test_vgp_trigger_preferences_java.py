"""Pure Java VGP+ auto off/on trigger settings and decision checks."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools
ROOT = Path(__file__).resolve().parents[1]
class VgpTriggerPreferencesJavaTests(unittest.TestCase):
    def test_trigger_contract(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix="pgrazor-vgp-trigger-") as work:
            sources = [ROOT / "src/dev/pgrazor/VgpTriggerPreferences.java", ROOT / "src/dev/pgrazor/SessionStatsHistory.java", ROOT / "test/VgpTriggerPreferencesTest.java"]
            result = subprocess.run([str(compiler), "-encoding", "UTF-8", "-d", work, *map(str, sources)], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([str(runtime), "-cp", work, "dev.pgrazor.VgpTriggerPreferencesTest"], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
