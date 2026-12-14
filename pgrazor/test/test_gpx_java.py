"""Exercise the real GPX codec and store on a JVM, offline and without Android or a device.

The codec (GpxRoute/GpxCodec) is plain Java and runs on the standard SAX parser bundled with the
JDK, so it needs no stubs. The store (GpxStore) touches only android.content.Context, so it compiles
against a minimal shell that just supplies getApplicationContext()/getFilesDir(); no Android
behaviour is simulated. No captured account data, credentials, or network requests are used.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]
SAMPLE = ROOT.parent / '14-barcelona-spain.gpx'

CONTEXT_STUB = '''package android.content;
public class Context {
 private final java.io.File files;
 public Context(java.io.File files){this.files=files;}
 public Context getApplicationContext(){return this;}
 public java.io.File getFilesDir(){return files;}
}'''


class GpxJavaTests(unittest.TestCase):
    def test_codec_and_route(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-gpx-codec-') as directory:
            work = Path(directory)
            sources = [ROOT / 'src/dev/pgrazor/GpxRoute.java', ROOT / 'src/dev/pgrazor/GpxCodec.java',
                       ROOT / 'src/dev/pgrazor/DiscordGpx.java', ROOT / 'test/DiscordGpxTest.java',
                       ROOT / 'test/GpxRouteTest.java', ROOT / 'test/GpxCodecTest.java']
            compiled = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', str(work), *map(str, sources)],
                                      capture_output=True, text=True, timeout=30)
            self.assertEqual(compiled.returncode, 0, compiled.stdout + compiled.stderr)
            result = subprocess.run([str(runtime), '-cp', str(work), 'GpxRouteTest'],
                                    capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn('PASS: GpxRoute', result.stdout)
            result = subprocess.run([str(runtime), '-cp', str(work), 'dev.pgrazor.DiscordGpxTest'],
                                    capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            # Pass the user's real sample; GpxCodecTest treats a missing file as a skip.
            result = subprocess.run([str(runtime), '-cp', str(work), 'GpxCodecTest', str(SAMPLE)],
                                    capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn('PASS: GpxCodec parsing', result.stdout)

    def test_route_draft(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-draft-') as directory:
            sources = [ROOT / 'src/dev/pgrazor' / (name + '.java') for name in
                       ('GpxRoute', 'GpxCodec', 'RouteStart', 'RouteDraft', 'RouteDraftStore', 'MotionEngine', 'AutoWalkPlanner',
                        'RouteBounds', 'RouteComparison', 'MapProjection', 'WalkItinerary', 'WalkRecorder')]
            sources.append(ROOT / 'test/RouteDraftTest.java')
            sources.append(ROOT / 'test/WalkItineraryTest.java')
            sources.append(ROOT / 'test/WalkRecorderTest.java')
            subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', directory, *map(str, sources)], check=True, timeout=30)
            subprocess.run([str(runtime), '-cp', directory, 'dev.pgrazor.RouteDraftTest', directory], check=True, timeout=30)
            subprocess.run([str(runtime), '-cp', directory, 'dev.pgrazor.WalkItineraryTest'], check=True, timeout=30)
            subprocess.run([str(runtime), '-cp', directory, 'dev.pgrazor.WalkRecorderTest'], check=True, timeout=30)

    def test_store(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-gpx-store-') as directory:
            work = Path(directory)
            stub = work / 'android/content/Context.java'
            stub.parent.mkdir(parents=True, exist_ok=True)
            stub.write_text(CONTEXT_STUB, encoding='utf-8')
            profiles = work / 'AccountProfiles.java'
            profiles.write_text('''package dev.pgrazor;
final class AccountProfiles {
 static java.io.File file(android.content.Context context,String name) {
  return new java.io.File(context.getFilesDir(),name);
 }
}''', encoding='utf-8')
            data = work / 'data'
            data.mkdir()
            classes = work / 'classes'
            sources = [stub, profiles, ROOT / 'src/dev/pgrazor/GpxRoute.java', ROOT / 'src/dev/pgrazor/GpxCodec.java',
                       ROOT / 'src/dev/pgrazor/GpxStore.java', ROOT / 'test/GpxStoreTest.java']
            compiled = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', str(classes), *map(str, sources)],
                                      capture_output=True, text=True, timeout=30)
            self.assertEqual(compiled.returncode, 0, compiled.stdout + compiled.stderr)
            result = subprocess.run([str(runtime), '-cp', str(classes), 'GpxStoreTest', str(data)],
                                    capture_output=True, text=True, timeout=60)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn('PASS: GpxStore', result.stdout)


if __name__ == '__main__':
    unittest.main()
