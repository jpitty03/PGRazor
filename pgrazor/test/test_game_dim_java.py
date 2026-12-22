"""Run the rules of "Dim game menus" on the JVM, with a one-line Control stub."""
from pathlib import Path
import subprocess
import tempfile
import unittest

from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]


class GameDimJavaTests(unittest.TestCase):
    def test_game_dim(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-game-dim-test-') as directory:
            stub = Path(directory) / 'Control.java'
            stub.write_text('package dev.pgrazor; final class Control { static void saveSettings() {} }', encoding='utf-8')
            sources = [stub, ROOT / 'src/dev/pgrazor/GameDim.java', ROOT / 'test/GameDimTest.java']
            result = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-Xlint:-options', '-d', directory, *map(str, sources)],
                                    capture_output=True, text=True, timeout=60)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([str(runtime), '-cp', directory, 'dev.pgrazor.GameDimTest'], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
