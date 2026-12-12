"""Run the Favorites store against Android JSON and an in-memory preferences implementation."""
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]
STUBS = {
    'Context.java': """package android.content;
public class Context {
    public final SharedPreferences prefs;
    public Context(SharedPreferences p){prefs=p;}
    public Context getApplicationContext(){return this;}
}""",
    'SharedPreferences.java': """package android.content;
public interface SharedPreferences {
    String getString(String key,String fallback);
    Editor edit();
    interface Editor {Editor putString(String key,String value); boolean commit();}
}""",
    'AccountProfiles.java': """package dev.pgrazor;
import android.content.*;
class AccountProfiles {
    static SharedPreferences preferences(Context context,String scope){return context.prefs;}
}""",
    'CoordinateClipboard.java': """package dev.pgrazor;
class CoordinateClipboard {
    static String text(double lat,double lon){return String.format(java.util.Locale.US,"%.6f, %.6f",lat,lon);}
}""",
}


class SavedPlacesJavaTests(unittest.TestCase):
    def test_store(self):
        sdk = Path(os.environ.get('ANDROID_HOME', str(Path.home() / 'Android/Sdk')))
        sources = sorted((sdk / 'sources').glob('android-*/org/json'), reverse=True)
        if not sources:
            self.skipTest('Android JSON sources are required')
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-places-') as tmp:
            work = Path(tmp)
            for name, content in STUBS.items():
                (work / name).write_text(content, encoding='utf-8')
            for src in sources[0].glob('*.java'):
                text = src.read_text(encoding='utf-8')
                text = re.sub(r'^import (?:static )?(?:android\.|libcore\.).*;\s*$', '', text, flags=re.M)
                text = re.sub(r'@(?:UnsupportedAppUsage|SystemApi|NonNull|Nullable)(?:\([^)]*\))?\s*', '', text)
                (work / src.name).write_text(text, encoding='utf-8')
            names = ['SavedPlaces', 'FavoriteCatalog', 'CooldownState', 'LocalTimeClock', 'TimeZoneLookup']
            java = list(work.glob('*.java')) + [ROOT / 'src/dev/pgrazor' / (name + '.java') for name in names]
            java.append(ROOT / 'test/SavedPlacesStoreTest.java')
            subprocess.run([compiler, '-encoding', 'UTF-8', '-d', work, *java], check=True, timeout=45)
            subprocess.run([runtime, '-cp', work, 'dev.pgrazor.SavedPlacesStoreTest'], check=True, timeout=30)
