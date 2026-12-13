from pathlib import Path
import subprocess
import tempfile
import unittest

from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]


class QuickMenuCategoryTests(unittest.TestCase):
    def test_group_assignment_and_saved_order(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-quick-menu-categories-') as directory:
            output = Path(directory)
            sources = [
                ROOT / 'src/dev/pgrazor/QuickMenuCategories.java',
                ROOT / 'test/QuickMenuCategoriesTest.java',
            ]
            compiled = subprocess.run(
                [str(compiler), '-encoding', 'UTF-8', '-d', directory, *map(str, sources)],
                capture_output=True, text=True, timeout=30,
            )
            self.assertEqual(compiled.returncode, 0, compiled.stdout + compiled.stderr)
            result = subprocess.run(
                [str(runtime), '-cp', directory, 'dev.pgrazor.QuickMenuCategoriesTest'],
                capture_output=True, text=True, timeout=15,
            )
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn('PASS quick-menu category grouping', result.stdout)
