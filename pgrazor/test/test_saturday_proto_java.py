"""SaturdayProto (postcard link) compiled and run on a desktop JDK; no Android stubs needed."""
from pathlib import Path
import os, shutil, subprocess, tempfile, unittest

ROOT = Path(__file__).resolve().parents[1]


class SaturdayProtoTests(unittest.TestCase):
    def test_protocol(self):
        home = Path(os.environ.get('JAVA_HOME', '')) / 'bin'
        suffix = '.exe' if os.name == 'nt' else ''
        javac = str(home / ('javac' + suffix)) if (home / ('javac' + suffix)).is_file() else shutil.which('javac')
        java = str(home / ('java' + suffix)) if (home / ('javac' + suffix)).is_file() else shutil.which('java')
        if not javac or not java:
            self.skipTest('JDK required')
        with tempfile.TemporaryDirectory(prefix='pgrazor-saturday-') as work:
            out = Path(work) / 'classes'
            subprocess.run([javac, '-encoding', 'UTF-8', '-d', str(out),
                            str(ROOT / 'src/dev/pgrazor/SaturdayProto.java'),
                            str(ROOT / 'test/SaturdayProtoTest.java')],
                           check=True, timeout=60)
            result = subprocess.run([java, '-cp', str(out), 'dev.pgrazor.SaturdayProtoTest'],
                                    capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn('SaturdayProto OK', result.stdout)


if __name__ == '__main__':
    unittest.main()
