"""Pure Java Stamp Rally model checks."""
from pathlib import Path
import os
import re
import runpy
import subprocess
import tempfile
import unittest
from test_control_java import java_tools
ROOT = Path(__file__).resolve().parents[1]
class StampRallyDataJavaTests(unittest.TestCase):
    def test_rally_model(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix="pgrazor-stamp-rally-") as work:
            sources = [ROOT / "src/dev/pgrazor/StampRallyData.java", ROOT / "src/dev/pgrazor/GpxCodec.java", ROOT / "src/dev/pgrazor/GpxRoute.java", ROOT / "test/StampRallyDataTest.java"]
            result = subprocess.run([str(compiler), "-encoding", "UTF-8", "-d", work, *map(str, sources)], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([str(runtime), "-cp", work, "dev.pgrazor.StampRallyDataTest"], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_packaged_catalog(self):
        assets = runpy.run_path(str(ROOT / "build.py"))["tour_assets"]()
        self.assertEqual(set(assets), {"rallies.json", "GO-Dex-LICENSE.txt"})
        self.assertIn("godex contributors", assets["GO-Dex-LICENSE.txt"].read_text(encoding="utf-8"))

    def test_catalog(self):
        sdk = Path(os.environ.get('ANDROID_HOME', str(Path(os.environ.get('LOCALAPPDATA', str(Path.home()))) / 'Android/Sdk')))
        candidates = sorted((sdk / 'sources').glob('android-*/org/json'), reverse=True)
        if not candidates:
            self.skipTest('Install Android SDK sources to run the Android JSON parser on the JVM')
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-rally-test-') as directory:
            work = Path(directory)
            sources = []
            for original in candidates[0].glob('*.java'):
                text = original.read_text(encoding='utf-8')
                text = re.sub(r'^import (?:static )?(?:android\.|libcore\.).*;\s*$', '', text, flags=re.M)
                text = re.sub(r'@(?:UnsupportedAppUsage|SystemApi|NonNull|Nullable)(?:\([^)]*\))?\s*', '', text)
                target = work / original.name
                target.write_text(text, encoding='utf-8')
                sources.append(target)
            sources += [ROOT / 'src/dev/pgrazor' / (name + '.java') for name in
                        ('GpxCodec', 'GpxRoute', 'StampRallyData', 'RallyCatalog')]
            sources.append(ROOT / 'test/RallyCatalogTest.java')
            result = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', str(work), *map(str, sources)], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([str(runtime), '-cp', str(work), 'dev.pgrazor.RallyCatalogTest', str(ROOT / 'assets/tours')], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            print(result.stdout.strip())
