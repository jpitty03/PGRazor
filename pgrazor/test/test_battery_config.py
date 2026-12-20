"""Offline regression for the battery command shared by graphics and AOD stats."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parent

class BatteryConfigTests(unittest.TestCase):
    def test_aod_dark_bit(self):
        compiler = shutil.which("c++") or shutil.which("clang++") or shutil.which("g++")
        if not compiler:
            self.skipTest("C++ compiler not installed")
        with tempfile.TemporaryDirectory(prefix="pgrazor-battery-") as directory:
            executable = Path(directory) / "battery_config_test"
            subprocess.run([compiler, "-std=c++17", str(ROOT / "battery_config_test.cpp"),
                            "-o", str(executable)], check=True, timeout=30)
            subprocess.run([str(executable)], check=True, timeout=15)
