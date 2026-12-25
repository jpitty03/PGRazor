"""Pure Java Auto Gym settings checks."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools
ROOT = Path(__file__).resolve().parents[1]
class AutoGymPreferencesJavaTests(unittest.TestCase):
    def test_preferences_contract(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix="pgrazor-auto-gym-") as work:
            sources = [ROOT / "src/dev/pgrazor/AutoGymPreferences.java", ROOT / "src/dev/pgrazor/AutoRaidPreferences.java", ROOT / "test/AutoGymPreferencesTest.java"]
            sources += [ROOT / "src/dev/pgrazor/GymItinerary.java", ROOT / "src/dev/pgrazor/CooldownState.java", ROOT / "test/GymItineraryTest.java"]
            result = subprocess.run([str(compiler), "-encoding", "UTF-8", "-d", work, *map(str, sources)], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([str(runtime), "-cp", work, "dev.pgrazor.AutoGymPreferencesTest"], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([str(runtime), "-cp", work, "dev.pgrazor.GymItineraryTest"], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
