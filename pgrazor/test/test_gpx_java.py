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
 public final SharedPreferences places = new SharedPreferences();
 public Context(java.io.File files){this.files=files;}
 public Context getApplicationContext(){return this;}
 public java.io.File getFilesDir(){return files;}
}'''


# The settings backup tests also exercise the real Favorites store alongside GPX files.
PREFERENCES_STUB = '''package android.content;
public class SharedPreferences {
 private final java.util.Map<String,String> data = new java.util.HashMap<>();
 public String getString(String key,String fallback){return data.getOrDefault(key,fallback);}
 public Editor edit(){return new Editor();}
 public class Editor {
  private final java.util.Map<String,String> changes = new java.util.HashMap<>();
  public Editor putString(String key,String value){changes.put(key,value);return this;}
  public void apply(){commit();}
  public boolean commit(){data.putAll(changes);return true;}
 }
}'''

PROFILES_STUB = '''package dev.pgrazor;
final class AccountProfiles {
 static android.content.SharedPreferences preferences(android.content.Context context,String name) {
  return context.places;
 }
 static java.io.File file(android.content.Context context,String name) {
  return new java.io.File(context.getFilesDir(),name);
 }
 static java.io.File ownFile(android.content.Context context,String name) {
  String own=System.getProperty("gpx.own");return own==null?file(context,name):new java.io.File(own,name);
 }
}'''


def gpx_store_sources(work):
    """The real route, codec and store plus the Android and profile stubs."""
    stub = work / 'android/content/Context.java'
    stub.parent.mkdir(parents=True, exist_ok=True)
    stub.write_text(CONTEXT_STUB, encoding='utf-8')
    preferences = stub.with_name('SharedPreferences.java')
    preferences.write_text(PREFERENCES_STUB, encoding='utf-8')
    profiles = work / 'AccountProfiles.java'
    profiles.write_text(PROFILES_STUB, encoding='utf-8')
    return [stub, preferences, profiles, *(ROOT / 'src/dev/pgrazor' / name for name in ('GpxRoute.java', 'GpxCodec.java', 'GpxStore.java'))]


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

    def test_walk_recorder(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-recorder-') as directory:
            sources = [ROOT / 'src/dev/pgrazor' / (name + '.java') for name in
                       ('GpxRoute', 'GpxCodec', 'RouteStart', 'MotionEngine', 'AutoWalkPlanner', 'WalkRecorder')]
            sources.append(ROOT / 'test/WalkRecorderTest.java')
            subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', directory, *map(str, sources)], check=True, timeout=30)
            subprocess.run([str(runtime), '-cp', directory, 'dev.pgrazor.WalkRecorderTest'], check=True, timeout=30)

    def test_store(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-gpx-store-') as directory:
            work = Path(directory)
            data = work / 'data'
            data.mkdir()
            classes = work / 'classes'
            sources = [*gpx_store_sources(work), ROOT / 'test/GpxStoreTest.java']
            compiled = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', str(classes), *map(str, sources)],
                                      capture_output=True, text=True, timeout=30)
            self.assertEqual(compiled.returncode, 0, compiled.stdout + compiled.stderr)
            result = subprocess.run([str(runtime), '-cp', str(classes), 'GpxStoreTest', str(data)],
                                    capture_output=True, text=True, timeout=60)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn('PASS: GpxStore', result.stdout)


if __name__ == '__main__':
    unittest.main()
