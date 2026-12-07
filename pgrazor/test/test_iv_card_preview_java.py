"""Test the sample-only Java card formatter without an Android device."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]


class IvCardPreviewTests(unittest.TestCase):
    def test_curated_presets_and_fallback(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-preview-test-') as output:
            compiled = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', output,
                                       str(ROOT / 'src/dev/pgrazor/IvCardPreview.java'),
                                       str(ROOT / 'test/IvCardPreviewTest.java')],
                                      capture_output=True, text=True, timeout=30)
            self.assertEqual(compiled.returncode, 0, compiled.stdout + compiled.stderr)
            result = subprocess.run([str(runtime), '-cp', output, 'dev.pgrazor.IvCardPreviewTest'],
                                    capture_output=True, text=True, timeout=15)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
