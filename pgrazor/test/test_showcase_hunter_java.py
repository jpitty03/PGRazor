"""Exercise the real ShowcaseHunter session against narrow boundary shells.

The Android handler/looper/clock shells come from ``auto_raid_stubs/android``; ``showcase_stubs/`` holds
the Control shell, the sibling automations and a flat org.json parser. The real ShowcaseHunter,
StampRallyData (distance) and MotionEngine are compiled unmodified. The native side is covered by
native/showcase_policy_test.cpp; game behavior needs a device.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]
HERE = Path(__file__).resolve().parent


class ShowcaseHunterJavaTests(unittest.TestCase):
    def test_session_lifecycle(self):
        compiler, runtime = java_tools()
        stubs = [*sorted((HERE / "showcase_stubs").rglob("*.java")), *sorted((HERE / "auto_raid_stubs/android").rglob("*.java"))]
        real = [ROOT / "src/dev/pgrazor/ShowcaseHunter.java", ROOT / "src/dev/pgrazor/StampRallyData.java",
                ROOT / "src/dev/pgrazor/GpxCodec.java", ROOT / "src/dev/pgrazor/GpxRoute.java",
                ROOT / "src/dev/pgrazor/MotionEngine.java", HERE / "ShowcaseHunterTest.java"]
        with tempfile.TemporaryDirectory(prefix="pgrazor-showcase-") as work:
            compiled = subprocess.run([str(compiler), "-encoding", "UTF-8", "-d", work, *map(str, [*stubs, *real])],
                                      capture_output=True, text=True, timeout=60)
            self.assertEqual(compiled.returncode, 0, compiled.stdout + compiled.stderr)
            tested = subprocess.run([str(runtime), "-ea", "-cp", work, "dev.pgrazor.ShowcaseHunterTest"],
                                    capture_output=True, text=True, timeout=30)
            self.assertEqual(tested.returncode, 0, tested.stdout + tested.stderr)
            self.assertIn("PASS ShowcaseHunter:", tested.stdout)


if __name__ == "__main__":
    unittest.main()
