"""Run the owned-Pokemon formatter and export controller with Android's org.json, offline.

Uses the installed SDK sources; only Android annotation imports/annotations are
removed in a temporary copy so the same JSON implementation runs on the JVM.
"""
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]

STUBS = {
    'dev.pgrazor.AccountProfiles': 'class AccountProfiles { static String currentId(){return "test";} }',
    'dev.pgrazor.Control': 'class Control { static boolean nearbyLive(){return true;} }',
    'android.content.Context': 'public class Context { public Context getApplicationContext(){return this;} }',
    'android.app.Activity': 'public class Activity extends android.content.Context {}',
    'android.net.Uri': 'public class Uri {}',
    'android.os.Looper': 'public class Looper { public static Looper getMainLooper(){return null;} }',
    'android.os.Handler': 'public class Handler { public Handler(Looper l){} public void post(Runnable r){r.run();} }',
    'android.widget.Toast': '''public class Toast {
        public static final int LENGTH_LONG = 1;
        public static final java.util.concurrent.BlockingQueue<String> messages = new java.util.concurrent.LinkedBlockingQueue<>();
        public static Toast makeText(android.content.Context c, String message, int duration){
            messages.add(message);
            return new Toast();
        }
        public void show(){}
    }''',
}


class PokemonDumpJavaTests(unittest.TestCase):
    def test_pokemon_dump(self):
        sdk = Path(os.environ.get('ANDROID_HOME', str(Path(os.environ.get('LOCALAPPDATA', str(Path.home()))) / 'Android/Sdk')))
        candidates = sorted((sdk / 'sources').glob('android-*/org/json'), reverse=True)
        if not candidates:
            self.skipTest('Install Android SDK sources to run the Android JSON parser on the JVM')
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-pokemon-dump-test-') as directory:
            work = Path(directory)
            sources = []
            for original in candidates[0].glob('*.java'):
                text = original.read_text(encoding='utf-8')
                text = re.sub(r'^import (?:static )?(?:android\.|libcore\.).*;\s*$', '', text, flags=re.M)
                text = re.sub(r'@(?:UnsupportedAppUsage|SystemApi|NonNull|Nullable)(?:\([^)]*\))?\s*', '', text)
                target = work / original.name
                target.write_text(text, encoding='utf-8')
                sources.append(target)
            for name, body in STUBS.items():
                package, cls = name.rsplit('.', 1)
                target = work / (cls + '.java')
                target.write_text(f'package {package}; {body}', encoding='utf-8')
                sources.append(target)
            sources += [ROOT / 'src/dev/pgrazor' / name for name in
                        ('Hunt.java', 'CatchDust.java', 'NearbyData.java', 'NearbyItem.java', 'PokemonTypes.java',
                         'PokemonDump.java', 'PokemonDumpSettings.java', 'VerifiedExport.java')]
            sources += [ROOT / 'test/PokemonDumpTest.java', ROOT / 'test/PokemonDumpSettingsTest.java']
            result = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', str(work), *map(str, sources)],
                                    capture_output=True, text=True, timeout=60)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([str(runtime), '-cp', str(work), 'dev.pgrazor.PokemonDumpTest'],
                                    capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn('PokemonDump tests passed', result.stdout)
            result = subprocess.run([str(runtime), '-ea', '-cp', str(work), 'dev.pgrazor.PokemonDumpSettingsTest'],
                                    capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == '__main__':
    unittest.main()
