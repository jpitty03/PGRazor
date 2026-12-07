"""Offline unit test for the two read-only feed projections."""
from pathlib import Path
import subprocess
import tempfile
import unittest

from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]


class FeedPaneJavaTests(unittest.TestCase):
    def test_local_snapshot_and_single_list_fallback(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-feed-pane-test-') as work:
            for command in (
                [compiler, '-encoding', 'UTF-8', '-d', work,
                 ROOT / 'src/dev/pgrazor/FeedPaneSnapshot.java', ROOT / 'test/FeedPaneSnapshotTest.java'],
                [runtime, '-cp', work, 'dev.pgrazor.FeedPaneSnapshotTest'],
            ):
                result = subprocess.run(list(map(str, command)), capture_output=True, text=True, timeout=30)
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
