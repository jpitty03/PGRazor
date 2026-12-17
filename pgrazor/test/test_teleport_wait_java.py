"""Pure Java rule for Auto-walk's teleport mode: when the map has loaded at a point."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools
ROOT = Path(__file__).resolve().parents[1]
class TeleportWaitJavaTests(unittest.TestCase):
    def test_teleport_wait(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix="pgrazor-teleport-wait-") as work:
            sources = [ROOT / "src/dev/pgrazor/RouteStart.java", ROOT / "src/dev/pgrazor/TeleportWait.java", ROOT / "test/TeleportWaitTest.java"]
            result = subprocess.run([str(compiler), "-encoding", "UTF-8", "-d", work, *map(str, sources)], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([str(runtime), "-cp", work, "dev.pgrazor.TeleportWaitTest"], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
if __name__ == "__main__":
    unittest.main()
