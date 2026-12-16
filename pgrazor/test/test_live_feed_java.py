"""Run the actual feed parser against Android's org.json implementation, offline.

Uses the installed SDK sources; only Android annotation imports/annotations are
removed in a temporary copy so the same JSON implementation runs on the JVM.
No captured account data, credentials, or network requests are used.
"""
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]


class LiveFeedJavaTests(unittest.TestCase):
    def test_feed_data(self):
        sdk = Path(os.environ.get('ANDROID_HOME', str(Path(os.environ.get('LOCALAPPDATA', str(Path.home()))) / 'Android/Sdk')))
        candidates = sorted((sdk / 'sources').glob('android-*/org/json'), reverse=True)
        if not candidates:
            self.skipTest('Install Android SDK sources to run the Android JSON parser on the JVM')
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-feed-test-') as directory:
            work = Path(directory)
            sources = []
            for original in candidates[0].glob('*.java'):
                text = original.read_text(encoding='utf-8')
                text = re.sub(r'^import (?:static )?(?:android\.|libcore\.).*;\s*$', '', text, flags=re.M)
                text = re.sub(r'@(?:UnsupportedAppUsage|SystemApi|NonNull|Nullable)(?:\([^)]*\))?\s*', '', text)
                target = work / original.name
                target.write_text(text, encoding='utf-8')
                sources.append(target)
            sources += [ROOT / 'src/dev/pgrazor/LiveFeedData.java', ROOT / 'src/dev/pgrazor/LiveFeedFilters.java', ROOT / 'src/dev/pgrazor/MapTapSequence.java', ROOT / 'src/dev/pgrazor/BerryPriority.java', ROOT / 'src/dev/pgrazor/SettingsBackupRules.java', ROOT / 'src/dev/pgrazor/GymItinerary.java', ROOT / 'src/dev/pgrazor/CooldownState.java', ROOT / 'src/dev/pgrazor/AutoRaidPreferences.java', ROOT / 'src/dev/pgrazor/AutoRocketPreferences.java', ROOT / 'src/dev/pgrazor/AutoMaxPreferences.java', ROOT / 'src/dev/pgrazor/AutoGymPreferences.java', ROOT / 'src/dev/pgrazor/GymAutomationPreferences.java', ROOT / 'src/dev/pgrazor/VgpTriggerPreferences.java', ROOT / 'src/dev/pgrazor/SessionStatsHistory.java', ROOT / 'src/dev/pgrazor/BuddyEmotionPreferences.java', ROOT / 'src/dev/pgrazor/ResearchPreferences.java', ROOT / 'test/LiveFeedDataTest.java', ROOT / 'test/SettingsBackupRulesTest.java', ROOT / 'src/dev/pgrazor/BackupReview.java', ROOT / 'test/BackupReviewTest.java',
                        ROOT / 'src/dev/pgrazor/PogoFeedData.java', ROOT / 'src/dev/pgrazor/PogoFeedFilters.java', ROOT / 'test/PogoFeedDataTest.java', ROOT / 'test/PogoFeedFiltersTest.java',
                        ROOT / 'src/dev/pgrazor/RaidLineup.java', ROOT / 'test/RaidLineupTest.java']
            if (ROOT / 'test/LiveFeedFiltersTest.java').exists(): sources.append(ROOT / 'test/LiveFeedFiltersTest.java')
            result = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', str(work), *map(str, sources)], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            for main in ['LiveFeedDataTest','SettingsBackupRulesTest','dev.pgrazor.BackupReviewTest','PogoFeedDataTest','PogoFeedFiltersTest','dev.pgrazor.RaidLineupTest'] + (['LiveFeedFiltersTest'] if (ROOT / 'test/LiveFeedFiltersTest.java').exists() else []):
                result = subprocess.run([str(runtime), '-cp', str(work), main], capture_output=True, text=True, timeout=30)
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_backup_knows_every_quick_menu_entry(self):
        """A new menu entry must not make every settings export fail (v0.3.19)."""
        source = lambda name: (ROOT / 'src/dev/pgrazor' / name).read_text(encoding='utf-8')
        count = lambda name: int(re.search(r'QUICK_MENU_ENTRIES=(\d+);', source(name)).group(1))
        menu = source('QuickMenu.java')
        names = re.search(r'enum Entry\s*\{(.*?);', menu, re.S).group(1)
        ids = re.findall(r'^\s*([A-Z_]+)\("', names, re.M)
        self.assertEqual(ids[-1], 'SETTINGS')
        self.assertEqual(ids[:19], 'MAP WALK AUTOWALK ROUTES FEEDS FAVORITES HOTSPOTS TELEPORT ACCOUNTS '
                         'EVENTS AUTOMATION RESEARCH HIDE CATCH MAP_TAP GIFTS SHINY TRANSFER PIP'.split())
        self.assertCountEqual(ids, re.findall(r'add\(Entry\.([A-Z_]+),', menu))
        self.assertEqual(count('SettingsBackupRules.java'), count('Control.java'))
        self.assertEqual(len(ids) - 1, count('Control.java'))

    def test_nearby(self):
        """Nearby model, merger, fixture and iFlowGo parsers, controller; offline, fake clock, no network."""
        sdk = Path(os.environ.get('ANDROID_HOME', str(Path(os.environ.get('LOCALAPPDATA', str(Path.home()))) / 'Android/Sdk')))
        candidates = sorted((sdk / 'sources').glob('android-*/org/json'), reverse=True)
        if not candidates:
            self.skipTest('Install Android SDK sources to run the Android JSON parser on the JVM')
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-nearby-test-') as directory:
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
                        ('NearbyData', 'NearbyMerger', 'NearbyProvider', 'NearbyController', 'IflowNearbyClient',
                         'CatchDust', 'Hunt', 'SightingWalk', 'GpxRoute', 'GpxCodec',
                         'NearbyItem', 'NearbyResults', 'NearbyCombiner', 'NearbyLivePokeMap', 'LiveFeedData')]
            sources.append(ROOT / 'test/NearbyFixtureProvider.java')  # test-only provider
            sources.append(ROOT / 'test/NearbyTest.java')
            sources.append(ROOT / 'test/FieldGuideTest.java')
            sources.append(ROOT / 'test/HuntTest.java')
            result = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', str(work), *map(str, sources)], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            for name in ('NearbyTest', 'FieldGuideTest', 'HuntTest'):
                result = subprocess.run([str(runtime), '-cp', str(work), 'dev.pgrazor.' + name], capture_output=True, text=True, timeout=30)
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == '__main__':
    unittest.main()
