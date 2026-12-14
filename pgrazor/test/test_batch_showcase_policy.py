from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]


class BatchShowcasePolicyTests(unittest.TestCase):
    def test_native_policy(self):
        compiler = shutil.which("c++") or shutil.which("g++")
        if not compiler:
            self.skipTest("No host C++ compiler is available")
        with tempfile.TemporaryDirectory(prefix="pgrazor-showcase-policy-") as directory:
            binary = Path(directory) / "batch-showcase-policy-test"
            subprocess.run(
                [compiler, "-std=c++17", "-Wall", "-Wextra", "-I", str(ROOT / "native"),
                 str(ROOT / "native/batch_showcase_policy_test.cpp"), "-o", str(binary)],
                check=True, capture_output=True, text=True, timeout=60,
            )
            result = subprocess.run([str(binary)], check=True, capture_output=True, text=True, timeout=10)
            self.assertIn("batch_showcase_policy_test ok", result.stdout)


if __name__ == "__main__":
    unittest.main()
