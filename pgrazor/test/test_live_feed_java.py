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
from test_gpx_java import gpx_store_sources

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
            sources.append(ROOT / 'src/dev/pgrazor/MotionEngine.java')
            sources.append(ROOT / 'src/dev/pgrazor/SavedPlaces.java')
            sources += [ROOT / 'src/dev/pgrazor/IPlateauData.java', ROOT / 'src/dev/pgrazor/IPlateauSession.java',
                        ROOT / 'test/IPlateauDataTest.java']
            sources += [ROOT / 'src/dev/pgrazor/LiveFeedClient.java', ROOT / 'test/LiveFeedClientTest.java']
            sources += [ROOT / 'src/dev/pgrazor/LiveFeedData.java', ROOT / 'src/dev/pgrazor/PokemonTypes.java', ROOT / 'src/dev/pgrazor/LiveFeedFilters.java', ROOT / 'src/dev/pgrazor/MapTapSequence.java', ROOT / 'src/dev/pgrazor/GymItinerary.java', ROOT / 'src/dev/pgrazor/CooldownState.java', ROOT / 'src/dev/pgrazor/BerryPriority.java', ROOT / 'src/dev/pgrazor/SettingsBackupRules.java', *gpx_store_sources(work), ROOT / 'src/dev/pgrazor/AutoRaidPreferences.java', ROOT / 'src/dev/pgrazor/AutoRocketPreferences.java', ROOT / 'src/dev/pgrazor/AutoMaxPreferences.java', ROOT / 'src/dev/pgrazor/AutoGymPreferences.java', ROOT / 'src/dev/pgrazor/GymAutomationPreferences.java', ROOT / 'src/dev/pgrazor/VgpTriggerPreferences.java', ROOT / 'src/dev/pgrazor/SessionStatsHistory.java', ROOT / 'src/dev/pgrazor/BuddyEmotionPreferences.java', ROOT / 'src/dev/pgrazor/ResearchPreferences.java', ROOT / 'test/LiveFeedDataTest.java', ROOT / 'test/SettingsBackupRulesTest.java',
                        ROOT / 'src/dev/pgrazor/PogoFeedData.java', ROOT / 'src/dev/pgrazor/PogoFeedFilters.java', ROOT / 'test/PogoFeedDataTest.java', ROOT / 'test/PogoFeedFiltersTest.java',
                        ROOT / 'src/dev/pgrazor/RaidLineup.java', ROOT / 'test/RaidLineupTest.java',
                        ROOT / 'src/dev/pgrazor/RocketLineups.java', ROOT / 'test/RocketLineupsTest.java',
                        ROOT / 'src/dev/pgrazor/RocketCatches.java', ROOT / 'test/RocketCatchesTest.java']
            control = work / 'Control.java'  # RocketLineups only logs through it
            control.write_text('package dev.pgrazor;final class Control{static void event(String kind,String detail){}}', encoding='utf-8')
            sources.append(control)
            if (ROOT / 'test/LiveFeedFiltersTest.java').exists(): sources.append(ROOT / 'test/LiveFeedFiltersTest.java')
            result = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', str(work), *map(str, sources)], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            for main in ['dev.pgrazor.IPlateauDataTest','LiveFeedDataTest','dev.pgrazor.LiveFeedClientTest','SettingsBackupRulesTest','PogoFeedDataTest','PogoFeedFiltersTest','dev.pgrazor.RaidLineupTest','dev.pgrazor.RocketLineupsTest','dev.pgrazor.RocketCatchesTest'] + (['LiveFeedFiltersTest'] if (ROOT / 'test/LiveFeedFiltersTest.java').exists() else []):
                result = subprocess.run([str(runtime), '-cp', str(work), main], capture_output=True, text=True, timeout=30)
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_one_rocket_lineup_download(self):
        """Smart battling and the stop details must not disagree after a rotation."""
        users = [p.name for p in (ROOT / 'src').rglob('*.java') if 'rocketLineups' in p.read_text(encoding='utf-8')]
        self.assertEqual(users, ['RocketLineups.java'])

    def test_backup_knows_every_quick_menu_entry(self):
        """A new menu entry must not make every settings export fail (v0.3.19)."""
        source = lambda name: (ROOT / 'src/dev/pgrazor' / name).read_text(encoding='utf-8')
        count = lambda name: int(re.search(r'QUICK_MENU_ENTRIES=(\d+);', source(name)).group(1))
        names = re.search(r'CUSTOMIZABLE = \{(.*?)\};', source('QuickMenu.java'), re.S).group(1)
        self.assertEqual(count('SettingsBackupRules.java'), count('Control.java'))
        self.assertEqual(len(re.findall(r'"[^"]*"', names)), count('Control.java'))

    def test_nearby_review_dispatch_wiring(self):
        """Pin the Android callbacks to the tested pure guard and provider throttle."""
        details = (ROOT / 'src/dev/pgrazor/NearbyDetails.java').read_text(encoding='utf-8')
        self.assertIn('mapMove(activity, item, session, lat, lon, true)', details)
        self.assertIn('mapMove(activity, item, session, lat, lon, false)', details)
        dispatch = details.split('private static boolean mapMove(', 1)[1].split('private static void track(', 1)[0]
        self.assertLess(dispatch.index('NearbyResults.mapDestinationAllowed'), dispatch.index('Control.teleport'))
        self.assertIn('() -> current(activity, session, item, null)', dispatch)
        self.assertRegex(details, r'if \(!valid && rocket != null\) \{[\s\S]*?detail\.dismiss\(\);\s*return;')
        feeds = (ROOT / 'src/dev/pgrazor/NearbyFeeds.java').read_text(encoding='utf-8')
        completion = feeds.split('main.post(() -> {', 1)[1]
        stale = completion.index('if (!f.active || !Control.nearby.current(token)) return;')
        self.assertLess(completion.index('f.rateLimit.record'), stale)
        self.assertLess(completion.index('if (stop) f.refused = true;'), stale)
        self.assertGreater(completion.index('f.error = failed;'), stale)
        self.assertIn('if (f.refused || f.rateLimit.waiting(now)', feeds)
        self.assertIn('if (!f.refused) f.error = null;', feeds)
        self.assertIn('if (!stop) f.nextAt =', completion)
        self.assertIn('else if (f.refused) sb.append("access refused");', feeds)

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
                         'NearbyItem', 'NearbyResults', 'NearbyCombiner', 'PokemonTypes', 'NearbyLivePokeMap', 'LiveFeedData', 'PogoMapClient')]
            sources.append(ROOT / 'test/NearbyFixtureProvider.java')  # test-only provider
            sources.append(ROOT / 'test/NearbyTest.java')
            result = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', str(work), *map(str, sources)], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([str(runtime), '-cp', str(work), 'dev.pgrazor.NearbyTest'], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == '__main__':
    unittest.main()
