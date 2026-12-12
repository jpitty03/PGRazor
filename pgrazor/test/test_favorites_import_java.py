"""Run FavoritesImport (plain Java, no Android types) against its format checks on the local JVM."""
from pathlib import Path
import subprocess
import tempfile
import unittest

from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]


class FavoritesImportJavaTests(unittest.TestCase):
    def test_formats(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-favorites-import-') as directory:
            work = Path(directory)
            sources = [ROOT / 'src/dev/pgrazor/FavoritesImport.java', ROOT / 'test/FavoritesImportTest.java']
            compiled = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', str(work), *map(str, sources)],
                                      capture_output=True, text=True, timeout=60)
            self.assertEqual(compiled.returncode, 0, compiled.stdout + compiled.stderr)
            result = subprocess.run([str(runtime), '-cp', str(work), 'dev.pgrazor.FavoritesImportTest'],
                                    capture_output=True, text=True, timeout=60)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn('PASS: FavoritesImport formats', result.stdout)
            # The parser's own copy of the name limit must match Favorites.
            saved = (ROOT / 'src/dev/pgrazor/SavedPlaces.java').read_text(encoding='utf-8')
            self.assertIn('NAME_LIMIT = 40;', saved)


if __name__ == '__main__':
    unittest.main()
