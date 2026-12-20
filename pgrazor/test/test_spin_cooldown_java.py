from pathlib import Path
import subprocess
import tempfile
import unittest

from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]


class SpinCooldownJavaTests(unittest.TestCase):
    def test_spin_cooldown_prefs_and_state(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-spin-cd-') as directory:
            compiled = subprocess.run([
                str(compiler), '-encoding', 'UTF-8', '-d', directory,
                str(ROOT / 'src/dev/pgrazor/SessionStatsHistory.java'),
                str(ROOT / 'src/dev/pgrazor/VgpTriggerPreferences.java'),
                str(ROOT / 'src/dev/pgrazor/SpinCooldownPreferences.java'),
                str(ROOT / 'src/dev/pgrazor/SpinCooldownState.java'),
                str(ROOT / 'src/dev/pgrazor/DefenderGoal.java'),
                str(ROOT / 'test/DefenderGoalTest.java'),
                str(ROOT / 'src/dev/pgrazor/AodBoosts.java'),
                str(ROOT / 'test/AodBoostsTest.java'),
                str(ROOT / 'test/SpinCooldownTest.java'),
            ], capture_output=True, text=True, timeout=30)
            self.assertEqual(compiled.returncode, 0, compiled.stdout + compiled.stderr)
            ran = subprocess.run([str(runtime), '-cp', directory, 'dev.pgrazor.SpinCooldownTest'],
                                 capture_output=True, text=True, timeout=15)
            self.assertEqual(ran.returncode, 0, ran.stdout + ran.stderr)
            self.assertIn('SpinCooldown:', ran.stdout)
            subprocess.run([str(runtime), '-ea', '-cp', directory, 'dev.pgrazor.AodBoostsTest'],
                           check=True, timeout=15)
            subprocess.run([str(runtime), '-ea', '-cp', directory, 'dev.pgrazor.DefenderGoalTest'],
                           check=True, timeout=15)

    def test_coordinator_waits_and_maintenance_handoff(self):
        """Compile the real scheduler against deterministic game-service boundaries."""
        compiler, runtime = java_tools()
        stub_root = ROOT / 'test/spin_coordinator_stubs'
        stubs = sorted(stub_root.rglob('*.java'))
        self.assertTrue(stubs)
        with tempfile.TemporaryDirectory(prefix='pgrazor-coordinator-') as directory:
            real = [ROOT / 'src/dev/pgrazor' / (name + '.java') for name in (
                'SpinCooldownCoordinator', 'SpinCooldownPreferences', 'SpinCooldownState',
                'SessionStatsHistory', 'VgpTriggerPreferences', 'DefenderGoal',
            )]
            compiled = subprocess.run([
                str(compiler), '-encoding', 'UTF-8', '-d', directory,
                *map(str, stubs), *map(str, real),
                str(ROOT / 'test/SpinCooldownCoordinatorTest.java'),
            ], capture_output=True, text=True, timeout=30)
            self.assertEqual(compiled.returncode, 0, compiled.stdout + compiled.stderr)
            ran = subprocess.run([str(runtime), '-ea', '-cp', directory, 'dev.pgrazor.SpinCooldownCoordinatorTest'],
                                 capture_output=True, text=True, timeout=15)
            self.assertEqual(ran.returncode, 0, ran.stdout + ran.stderr)
            self.assertIn('Coordinator integration:', ran.stdout)


if __name__ == '__main__':
    unittest.main()
