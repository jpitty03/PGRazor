"""Offline parser tests against the Android JSON implementation."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools
from test_game_routes_java import android_json_sources

ROOT = Path(__file__).resolve().parents[1]


class NestLiveTests(unittest.TestCase):
    def test_public_first_page(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-nest-live-') as directory:
            work = Path(directory)
            sources = android_json_sources(work)
            sources += [ROOT / 'src/dev/pgrazor' / name for name in
                        ('PoGoNest.java',)]
            sources.append(ROOT / 'test/PoGoNestTest.java')
            subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', directory, *map(str, sources)],
                           check=True, timeout=45)
            subprocess.run([str(runtime), '-cp', directory, 'dev.pgrazor.PoGoNestTest'],
                           check=True, timeout=15)
