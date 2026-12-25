import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


class PtcCsvJavaTest(unittest.TestCase):
    def test_accounts_file_parsing(self):
        javac, java = shutil.which('javac'), shutil.which('java')
        if not javac or not java:
            self.skipTest('JDK not available')
        with tempfile.TemporaryDirectory() as tmp:
            classes = Path(tmp) / 'classes'
            classes.mkdir()
            built = subprocess.run([javac, '-encoding', 'UTF-8', '-d', str(classes), str(ROOT / 'src/dev/pgrazor/PtcCsv.java'), str(ROOT / 'test/PtcCsvTest.java')], capture_output=True, text=True, timeout=60)
            self.assertEqual(built.returncode, 0, built.stdout + built.stderr)
            ran = subprocess.run([java, '-cp', str(classes), 'dev.pgrazor.PtcCsvTest'], capture_output=True, text=True, timeout=30)
            self.assertEqual(ran.returncode, 0, ran.stdout + ran.stderr)
            self.assertIn('PtcCsvTest ok', ran.stdout)


if __name__ == '__main__':
    unittest.main()
