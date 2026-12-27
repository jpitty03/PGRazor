"""Exercise the real Sniper queue and encounter callbacks with synthetic shared sightings."""
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]


class SniperControllerJavaTests(unittest.TestCase):
    def test_combined_hunt(self):
        sdk = Path(os.environ.get('ANDROID_HOME', Path(os.environ.get('LOCALAPPDATA', '')) / 'Android/Sdk'))
        android = sdk / 'platforms' / os.environ.get('PGRAZOR_ANDROID_PLATFORM', 'android-36.1') / 'android.jar'
        sources = sorted((sdk / 'sources').glob('android-*/org/json'), reverse=True)
        if not android.is_file() or not sources:
            self.skipTest('Install Android SDK platform and JSON sources for the Sniper controller test')
        compiler, runtime = java_tools()

        def run(*args):
            result = subprocess.run(list(map(str, args)), capture_output=True, text=True, timeout=120)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

        with tempfile.TemporaryDirectory(prefix='pgrazor-sniper-') as directory:
            work = Path(directory)
            version = work / 'BuildVersion.java'
            version.write_text('package dev.pgrazor; final class BuildVersion { static final String NAME="test"; }')
            run(compiler, '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-cp', android, '-d', work,
                '-sourcepath', ROOT / 'src', version, ROOT / 'src/dev/pgrazor/ShundoSniper.java')
            # Use Android's JSON implementation without its platform-only annotations.
            for original in sources[0].glob('*.java'):
                text = original.read_text(encoding='utf-8')
                text = re.sub(r'^import (?:static )?(?:android\.|libcore\.).*;\s*$', '', text, flags=re.M)
                text = re.sub(r'@(?:UnsupportedAppUsage|SystemApi|NonNull|Nullable)(?:\([^)]*\))?\s*', '', text)
                (work / original.name).write_text(text, encoding='utf-8')
            (work / 'SystemClock.java').write_text(
                'package android.os; public class SystemClock { public static long elapsedRealtime(){return 1000L;} }')
            (work / 'Looper.java').write_text(
                'package android.os; public class Looper { public static Looper myLooper(){return new Looper();}'
                ' public static Looper getMainLooper(){return null;} }')
            (work / 'Log.java').write_text(
                'package android.util; public class Log { public static int i(String tag,String message){return 0;} }')
            (work / 'Handler.java').write_text(
                'package android.os; public class Handler { public Handler(Looper ignored){} }')
            cp = os.pathsep.join([str(work), str(android)])
            run(compiler, '-encoding', 'UTF-8', '-cp', cp, '-d', work,
                *work.glob('*.java'), ROOT / 'test/SniperControllerTest.java')
            run(runtime, '-cp', cp, 'dev.pgrazor.SniperControllerTest')


if __name__ == '__main__':
    unittest.main()
