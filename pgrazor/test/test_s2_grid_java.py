"""Exercise the dependency-free S2 grid without requiring an Android runtime."""
from pathlib import Path
import os, shutil, subprocess, tempfile, unittest

ROOT = Path(__file__).resolve().parents[1]


class S2GridTests(unittest.TestCase):
    def test_s2_cell_grid(self):
        home = Path(os.environ.get('JAVA_HOME', '')) / 'bin'
        suffix = '.exe' if os.name == 'nt' else ''
        javac = str(home / ('javac' + suffix)) if (home / ('javac' + suffix)).is_file() else shutil.which('javac')
        java = str(home / ('java' + suffix)) if (home / ('java' + suffix)).is_file() else shutil.which('java')
        if not javac or not java:
            self.skipTest('JDK required')
        with tempfile.TemporaryDirectory(prefix='pgrazor-s2-grid-') as work:
            subprocess.run(
                [javac, '-encoding', 'UTF-8', '-d', work,
                 str(ROOT / 'src/dev/pgrazor/S2CellGrid.java'),
                 str(ROOT / 'test/S2CellGridTest.java')],
                check=True, timeout=45)
            result = subprocess.run([java, '-cp', work, 'dev.pgrazor.S2CellGridTest'],
                                    capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn('PASS: S2', result.stdout)
            print(result.stdout.strip())
