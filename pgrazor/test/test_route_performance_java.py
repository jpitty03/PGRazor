"""Route run performance history: measured counters, incomplete runs, storage roundtrip."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]

class RoutePerformanceJavaTests(unittest.TestCase):
    def test_route_performance(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-route-performance-') as work:
            sources = [ROOT / 'src/dev/pgrazor/SessionStatsHistory.java',
                       ROOT / 'src/dev/pgrazor/RoutePerformance.java',
                       ROOT / 'test/RoutePerformanceTest.java']
            result = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', work, *map(str, sources)], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([str(runtime), '-cp', work, 'dev.pgrazor.RoutePerformanceTest'], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
