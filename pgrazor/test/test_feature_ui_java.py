"""Every feature has an icon that exists, and a task status gives its progress, on the plain JVM."""
from pathlib import Path
import os, shutil, subprocess, tempfile, unittest

ROOT = Path(__file__).resolve().parents[1]


class FeatureUiTests(unittest.TestCase):
    def test_icons_and_progress(self):
        home = Path(os.environ.get('JAVA_HOME', '')) / 'bin'
        suffix = '.exe' if os.name == 'nt' else ''
        javac = str(home / ('javac' + suffix)) if (home / ('javac' + suffix)).is_file() else shutil.which('javac')
        java = str(home / ('java' + suffix)) if (home / ('java' + suffix)).is_file() else shutil.which('java')
        if not javac or not java:
            self.skipTest('JDK required')
        with tempfile.TemporaryDirectory(prefix='pgrazor-feature-ui-') as work:
            out = Path(work) / 'classes'
            subprocess.run([javac, '-encoding', 'UTF-8', '-d', str(out),
                            *(str(ROOT / f'src/dev/pgrazor/{name}.java') for name in
                              ('RailIconPaths', 'FeatureIcons', 'Hue', 'SettingsSearch', 'TaskProgress', 'RailLayout',
                               'FriendlyStatus', 'TaskOptions', 'RailOrder', 'Steps')),
                            str(ROOT / 'test/FeatureUiTest.java')], check=True, timeout=60)
            result = subprocess.run([java, '-cp', str(out), 'dev.pgrazor.FeatureUiTest'], capture_output=True, text=True, timeout=20)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn('FeatureUi', result.stdout)


if __name__ == '__main__':
    unittest.main()
