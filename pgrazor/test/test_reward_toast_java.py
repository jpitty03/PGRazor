"""RewardToast's pop-up text (Show rewards), compiled against tiny Android stubs."""
from pathlib import Path
import os, shutil, subprocess, tempfile, unittest

ROOT = Path(__file__).resolve().parents[1]
STUBS = {
    'android/view/View.java': 'package android.view; public class View { public static final int VISIBLE=0, GONE=8; '
        'public boolean post(Runnable r){return true;} public boolean postDelayed(Runnable r,long d){return true;} '
        'public void setVisibility(int v){} public void setAlpha(float a){} public void setContentDescription(CharSequence c){} '
        'public android.view.ViewPropertyAnimator animate(){return new ViewPropertyAnimator();} }',
    'android/view/ViewPropertyAnimator.java': 'package android.view; public class ViewPropertyAnimator { '
        'public void cancel(){} public ViewPropertyAnimator alpha(float a){return this;} public ViewPropertyAnimator setDuration(long d){return this;} '
        'public ViewPropertyAnimator withEndAction(Runnable r){return this;} public void start(){} }',
    'android/widget/TextView.java': 'package android.widget; public class TextView extends android.view.View { public void setText(CharSequence s){} }',
    'dev/pgrazor/Control.java': 'package dev.pgrazor; final class Control { static boolean showRewards(){return true;} }',
}


class RewardToastTests(unittest.TestCase):
    def test_format(self):
        home = Path(os.environ.get('JAVA_HOME', '')) / 'bin'
        suffix = '.exe' if os.name == 'nt' else ''
        javac = str(home / ('javac' + suffix)) if (home / ('javac' + suffix)).is_file() else shutil.which('javac')
        java = str(home / ('java' + suffix)) if (home / ('java' + suffix)).is_file() else shutil.which('java')
        if not javac or not java:
            self.skipTest('JDK required')
        with tempfile.TemporaryDirectory(prefix='pgrazor-reward-toast-') as work:
            src = Path(work) / 'src'
            for name, body in STUBS.items():
                (src / name).parent.mkdir(parents=True, exist_ok=True)
                (src / name).write_text(body, encoding='utf-8')
            out = Path(work) / 'classes'
            subprocess.run([javac, '-encoding', 'UTF-8', '-d', str(out), *[str(src / n) for n in STUBS],
                            str(ROOT / 'src/dev/pgrazor/RewardToast.java'), str(ROOT / 'test/RewardToastTest.java')],
                           check=True, timeout=60)
            result = subprocess.run([java, '-cp', str(out), 'dev.pgrazor.RewardToastTest'], capture_output=True, text=True, timeout=20)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn('RewardToast format OK', result.stdout)


if __name__ == '__main__':
    unittest.main()
