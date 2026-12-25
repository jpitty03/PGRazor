"""Check OverlayDrag tap, drag, cancel, and long-press state transitions against narrow View stubs."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]

STUBS = {
    "android/content/Context.java": "package android.content; public class Context { public Context getApplicationContext(){return this;} }",
    "android/content/SharedPreferences.java": """package android.content;
import java.util.*;
public class SharedPreferences {
 public interface OnSharedPreferenceChangeListener { void onSharedPreferenceChanged(SharedPreferences s, String k); }
 private final Map<String,Float> floats = new HashMap<>();
 public boolean contains(String k){return floats.containsKey(k);}
 public float getFloat(String k, float d){return floats.containsKey(k)?floats.get(k):d;}
 public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l){}
 public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l){}
 public Editor edit(){return new Editor();}
 public class Editor {
  private final Map<String,Float> pending = new HashMap<>();
  private final Set<String> removed = new HashSet<>();
  public Editor putFloat(String k, float v){pending.put(k,v);removed.remove(k);return this;}
  public Editor remove(String k){removed.add(k);pending.remove(k);return this;}
  public void apply(){for(String k:removed)floats.remove(k);floats.putAll(pending);}
 }
}""",
    "android/util/DisplayMetrics.java": "package android.util; public class DisplayMetrics { public float density = 1f; }",
    "android/content/res/Resources.java": "package android.content.res; import android.util.DisplayMetrics; public class Resources { private final DisplayMetrics m = new DisplayMetrics(); public DisplayMetrics getDisplayMetrics(){return m;} }",
    "android/graphics/Rect.java": "package android.graphics; public class Rect { public int left,top,right,bottom; public Rect(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;} public int width(){return right-left;} public int height(){return bottom-top;} public boolean isEmpty(){return left>=right||top>=bottom;} }",
    "android/view/Gravity.java": "package android.view; public class Gravity { public static final int TOP=48, BOTTOM=80, LEFT=3, RIGHT=5, CENTER_HORIZONTAL=1, VERTICAL_GRAVITY_MASK=112, HORIZONTAL_GRAVITY_MASK=7; public static int getAbsoluteGravity(int g, int d){return g;} }",
    "android/widget/FrameLayout.java": "package android.widget; import android.view.ViewGroup; public class FrameLayout { public static class LayoutParams extends ViewGroup.LayoutParams { public int gravity=-1, topMargin; } }",
    "android/view/MotionEvent.java": """package android.view;
public class MotionEvent {
 public static final int ACTION_DOWN=0, ACTION_UP=1, ACTION_MOVE=2, ACTION_CANCEL=3, ACTION_POINTER_DOWN=5;
 private final int action; private final float rawX, rawY;
 public MotionEvent(int action, float rawX, float rawY){this.action=action;this.rawX=rawX;this.rawY=rawY;}
 public int getActionMasked(){return action;} public float getRawX(){return rawX;} public float getRawY(){return rawY;}
 public int getPointerCount(){return action==ACTION_POINTER_DOWN?2:1;} public int getPointerId(int i){return 0;}
}""",
    "android/view/ViewConfiguration.java": "package android.view; import android.content.Context; public class ViewConfiguration { public static ViewConfiguration get(Context c){return new ViewConfiguration();} public int getScaledTouchSlop(){return 8;} public static int getLongPressTimeout(){return 500;} }",
    "android/view/View.java": """package android.view;
import android.content.Context;
import android.content.res.Resources;
public class View {
 public interface OnTouchListener { boolean onTouch(View v, MotionEvent e); }
 public interface OnLayoutChangeListener { void onLayoutChange(View v,int l,int t,int r,int b,int ol,int ot,int or,int ob); }
 private final Context ctx; private final Resources res = new Resources();
 public float x, y, scaleX = 1f, scaleY = 1f;
 public int width, height, clicks, longClicks;
 public boolean enabled = true, pressed, longClickable, shown = true, longClickResult = true;
 public Runnable delayed; public long delayedDelay;
 public OnTouchListener touchListener;
 public View(Context ctx){this.ctx = ctx;}
 public Context getContext(){return ctx;} public Resources getResources(){return res;}
 public void setOnTouchListener(OnTouchListener l){touchListener = l;}
 public void setEnabled(boolean v){enabled = v;} public boolean isEnabled(){return enabled;}
 public void setElevation(float e){}
 public boolean post(Runnable r){return true;}
 public boolean postDelayed(Runnable r, long d){delayed = r; delayedDelay = d; return true;}
 public boolean removeCallbacks(Runnable r){if(delayed == r) delayed = null; return true;}
 public void fireDelayed(){Runnable r = delayed; delayed = null; if(r != null) r.run();}
 public void addOnLayoutChangeListener(OnLayoutChangeListener l){}
 public void removeOnLayoutChangeListener(OnLayoutChangeListener l){}
 public void setPressed(boolean p){pressed = p;}
 public float getX(){return x;} public float getY(){return y;}
 public void setX(float v){x = v;} public void setY(float v){y = v;}
 public int getLeft(){return (int)x;} public int getTop(){return (int)y;}
 public void setPivotX(float v){} public void setPivotY(float v){}
 public void setScaleX(float v){scaleX = v;} public void setScaleY(float v){scaleY = v;}
 public ViewGroup.LayoutParams getLayoutParams(){return null;}
 public void setLayoutParams(ViewGroup.LayoutParams p){}
 public int getLayoutDirection(){return 0;}
 public int getWidth(){return width;} public int getHeight(){return height;}
 public float getScaleX(){return scaleX;} public float getScaleY(){return scaleY;}
 public boolean performClick(){clicks++; return true;}
 public boolean performLongClick(){if(!longClickable)return false; longClicks++; return longClickResult;}
 public boolean isLongClickable(){return longClickable;} public void setLongClickable(boolean v){longClickable = v;}
 public boolean isShown(){return shown;}
}""",
    "android/view/ViewGroup.java": "package android.view; import android.content.Context; public class ViewGroup extends View { public static class LayoutParams {} public ViewGroup(Context ctx){super(ctx);} public void requestDisallowInterceptTouchEvent(boolean d){} }",
    "dev/pgrazor/AccountProfiles.java": "package dev.pgrazor; import android.content.*; public class AccountProfiles { public static SharedPreferences preferences(Context c, String n){return new SharedPreferences();} }",
    "dev/pgrazor/UiViewport.java": "package dev.pgrazor; import android.graphics.Rect; import android.view.View; public class UiViewport { public static Rect bounds(View v){return new Rect(0,0,v.getWidth(),v.getHeight());} }",
}


class OverlayDragJavaTests(unittest.TestCase):
    def test_tap_drag_cancel_and_long_press(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-overlay-drag-') as tmp:
            work = Path(tmp)
            sources = []
            for rel, code in STUBS.items():
                path = work / rel
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(code, encoding='utf-8')
                sources.append(path)
            classes = work / 'classes'
            classes.mkdir()
            subprocess.run([
                str(compiler), '-encoding', 'UTF-8', '-d', str(classes),
                *map(str, sources),
                str(ROOT / 'src/dev/pgrazor/UiViewportPolicy.java'),
                str(ROOT / 'src/dev/pgrazor/OverlayDrag.java'),
                str(ROOT / 'test/OverlayDragTest.java'),
            ], check=True, timeout=45)
            result = subprocess.run([str(runtime), '-cp', str(classes), 'dev.pgrazor.OverlayDragTest'],
                                    capture_output=True, text=True, timeout=20)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn('PASS: OverlayDrag', result.stdout)
