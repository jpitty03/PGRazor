"""Pure Java Stamp Rally model checks."""
from pathlib import Path
import os
import re
import subprocess
import tempfile
import unittest
from test_control_java import java_tools
from test_gpx_java import CONTEXT_STUB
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
                        ('GpxCodec', 'GpxRoute', 'StampRallyData', 'RallyCatalog', 'SharedRoutes')]
            sources.extend([ROOT / 'test/RallyCatalogTest.java', ROOT / 'test/TourStopsTest.java',
                            ROOT / 'src/dev/pgrazor/TourStops.java', ROOT / 'src/dev/pgrazor/StampRallyStore.java'])
            for name, body in {
                'Context': CONTEXT_STUB,
                'AccountProfiles': 'package dev.pgrazor; class AccountProfiles { static java.io.File file(android.content.Context c,String name){return new java.io.File(c.getFilesDir(),name);} }',
                'Control': 'package dev.pgrazor; class Control { static void event(String tag,String message){} }'
            }.items():
                stub = work / (name + '.java')
                stub.write_text(body, encoding='utf-8')
                sources.append(stub)
            result = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', str(work), *map(str, sources)], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([str(runtime), '-cp', str(work), 'dev.pgrazor.RallyCatalogTest', str(ROOT / 'assets/tours')], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            print(result.stdout.strip())
            subprocess.run([str(runtime), '-cp', str(work), 'dev.pgrazor.TourStopsTest', str(work),
                            str(ROOT / 'assets/tours/community.gpx')], check=True, timeout=30)
