"""Exercise the WebView retry guard without opening a browser or sending credentials."""
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]


@unittest.skipUnless(shutil.which("javac") and shutil.which("java"), "JDK required")
class PtcLoginAttemptTest(unittest.TestCase):
    def test_navigation_and_delayed_callbacks(self):
        with tempfile.TemporaryDirectory() as tmp:
            fixture = Path(tmp) / "AttemptTest.java"
            fixture.write_text("""
package dev.pgrazor;

public class AttemptTest {
    public static void main(String[] args) {
        String page = "https://access.pokemon.com/login";
        PtcLoginAttempt dialog = new PtcLoginAttempt();
        assert !dialog.beginCheck(null);
        assert !dialog.beginCheck("http://access.pokemon.com/login");
        assert !dialog.beginCheck("https://other.pokemon.com/");
        assert !dialog.beginCheck("https://access.pokemon.com.example.org/");
        assert !dialog.beginCheck("https://access.pokemon.com@other.example.org/");
        assert !dialog.beginCheck("https://access.pokemon.com:444/");
        assert dialog.beginCheck(page);
        assert !dialog.beginCheck(page) : "overlapping page callbacks";
        dialog.formAbsent();
        assert dialog.beginCheck(page) : "form finished loading";
        assert !dialog.beginCheck(page) : "navigation before submission callback";
        dialog.stop();
        dialog.formAbsent();
        assert !dialog.beginCheck(page) : "late timer after submission or dismissal";
        assert new PtcLoginAttempt().beginCheck(page) : "independent new dialog";
    }
}
""", encoding="utf-8")
            source = ROOT / "src/dev/pgrazor/PtcLoginAttempt.java"
            subprocess.run(["javac", "-d", tmp, str(source), str(fixture)], check=True, timeout=30)
            subprocess.run(["java", "-ea", "-cp", tmp, "dev.pgrazor.AttemptTest"], check=True, timeout=30)
