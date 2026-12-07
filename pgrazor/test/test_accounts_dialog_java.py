"""Run the actual account-dialog renderer against an in-memory Android view tree."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]
STUBS = {
    'android/content/Context.java': 'package android.content; public class Context {}',
    'android/content/DialogInterface.java': '''
package android.content;
public interface DialogInterface {
 interface OnClickListener { void onClick(DialogInterface dialog,int which); }
 interface OnShowListener { void onShow(DialogInterface dialog); }
 interface OnCancelListener { void onCancel(DialogInterface dialog); }
}
''',
    'android/app/Activity.java': 'package android.app; public class Activity extends android.content.Context {}',
    'android/app/AlertDialog.java': '''
package android.app;
import android.content.*;
import android.view.View;
public class AlertDialog implements DialogInterface {
 public static AlertDialog latest;
 public View content;
 public String title;
 public OnClickListener positive;
 OnShowListener showing;
 boolean shown;
 public void setOnShowListener(OnShowListener listener){showing=listener;}
 public boolean isShowing(){return shown;}
 public void show(){latest=this;shown=true;if(showing!=null)showing.onShow(this);}
 public static class Builder {
   private final AlertDialog d=new AlertDialog();
   public Builder(Context c){}
   public Builder setTitle(CharSequence title){d.title=title.toString();return this;}
   public Builder setMessage(CharSequence msg){return this;}
   public Builder setView(View v){d.content=v;return this;}
   public Builder setNegativeButton(CharSequence t,OnClickListener l){return this;}
   public Builder setPositiveButton(CharSequence t,OnClickListener l){d.positive=l;return this;}
   public Builder setOnCancelListener(OnCancelListener l){return this;}
   public AlertDialog create(){return d;}
   public AlertDialog show(){d.show();return d;}
 }
}
''',
    'android/view/View.java': '''
package android.view;
import android.content.Context;
public class View {
 public static final int VISIBLE=0, INVISIBLE=4, GONE=8;
 public interface OnClickListener { void onClick(View view); }
 protected final Context context;
 ViewGroup parent;
 private int visibility=VISIBLE;
 private boolean enabled=true;
 private OnClickListener click;
 private Object tag;
 public void setTag(Object value){tag=value;}
 public Object getTag(){return tag;}
 public View(Context c){context=c;}
 public Context getContext(){return context;}
 public void setVisibility(int value){visibility=value;}
 public int getVisibility(){return visibility;}
 public boolean isShown(){return visibility==VISIBLE&&(parent==null||parent.isShown());}
 public void setEnabled(boolean value){enabled=value;}
 public boolean isEnabled(){return enabled;}
 public void setContentDescription(CharSequence value){}
 public void setPadding(int a,int b,int c,int d){}
 public void setOnClickListener(OnClickListener listener){click=listener;}
 public boolean performClick(){if(!enabled||click==null)return false;click.onClick(this);return true;}
}
''',
    'android/view/ViewGroup.java': '''
package android.view;
import android.content.Context;
public class ViewGroup extends View {
 public static class LayoutParams { public LayoutParams(int w,int h){} }
 private final java.util.ArrayList<View> children=new java.util.ArrayList<>();
 public ViewGroup(Context c){super(c);}
 public void addView(View child){children.add(child);child.parent=this;}
 public void addView(View child,LayoutParams lp){addView(child);}
 public void removeView(View child){if(children.remove(child))child.parent=null;}
 public void removeAllViews(){for(View v:children)v.parent=null;children.clear();}
 public View getChildAt(int i){return children.get(i);}
 public int getChildCount(){return children.size();}
}
''',
    'android/view/Gravity.java': '''
package android.view; public class Gravity { public static final int CENTER_VERTICAL=16,END=8388613; }
''',
    'android/widget/TextView.java': '''
package android.widget;
import android.content.Context; import android.view.View;
public class TextView extends View {
 private CharSequence text="", hint="";
 public TextView(Context c){super(c);}
 public void setText(CharSequence value){text=value;}
 public CharSequence getText(){return text;}
 public void setHint(CharSequence value){hint=value;}
 public CharSequence getHint(){return hint;}
 public void setTextSize(float size){}
}
''',
    'android/widget/Button.java': '''
package android.widget;
public class Button extends TextView { public Button(android.content.Context c){super(c);} }
''',
    'android/widget/CompoundButton.java': '''
package android.widget;
public class CompoundButton extends Button {
 public interface OnCheckedChangeListener { void onCheckedChanged(CompoundButton v,boolean checked); }
 private boolean checked; private OnCheckedChangeListener listener;
 public CompoundButton(android.content.Context c){super(c);}
 public void setChecked(boolean value){
   if(checked==value)return;checked=value;if(listener!=null)listener.onCheckedChanged(this,value);
 }
 public void setOnCheckedChangeListener(OnCheckedChangeListener l){listener=l;}
}
''',
    **{f'android/widget/{name}.java':
       f'package android.widget; public class {name} extends CompoundButton {{public {name}(android.content.Context c){{super(c);}}}}'
       for name in ('Switch', 'CheckBox')},
    'android/widget/LinearLayout.java': '''
package android.widget;
import android.view.ViewGroup; import android.content.Context;
public class LinearLayout extends ViewGroup {
 public static final int HORIZONTAL=0,VERTICAL=1;
 public static class LayoutParams extends ViewGroup.LayoutParams {
   public LayoutParams(int w,int h){super(w,h);}
   public LayoutParams(int w,int h,float weight){super(w,h);}
 }
 public LinearLayout(Context c){super(c);}
 public void setOrientation(int orientation){}
 public void setGravity(int gravity){}
}
''',
    'android/widget/ScrollView.java': '''
package android.widget;
public class ScrollView extends android.view.ViewGroup { public ScrollView(android.content.Context c){super(c);} }
''',
    'android/text/Editable.java': '''
package android.text; public interface Editable extends CharSequence {}
''',
    'android/text/TextWatcher.java': '''
package android.text;
public interface TextWatcher {
 void beforeTextChanged(CharSequence s,int start,int count,int after);
 void onTextChanged(CharSequence s,int start,int before,int count);
 void afterTextChanged(Editable s);
}
''',
    'android/widget/EditText.java': '''
package android.widget;
import android.text.*;
public class EditText extends TextView {
 private final java.util.ArrayList<TextWatcher> watchers=new java.util.ArrayList<>();
 public EditText(android.content.Context c){super(c);}
 public void setSingleLine(boolean enabled){}
 public void addTextChangedListener(TextWatcher listener){watchers.add(listener);}
 @Override public void setText(CharSequence s){
   CharSequence old=getText();
   for(TextWatcher w:watchers)w.beforeTextChanged(old,0,old.length(),s.length());
   super.setText(s);
   for(TextWatcher w:watchers)w.onTextChanged(s,0,old.length(),s.length());
   final String value=s.toString();
   Editable e=new Editable(){
     public int length(){return value.length();}
     public char charAt(int i){return value.charAt(i);}
     public CharSequence subSequence(int a,int b){return value.subSequence(a,b);}
     public String toString(){return value;}
   };
   for(TextWatcher w:watchers)w.afterTextChanged(e);
 }
}
''',
    'android/widget/Toast.java': '''
package android.widget; public class Toast {
 public static final int LENGTH_SHORT=0;
 public static Toast makeText(android.content.Context c,CharSequence t,int length){return new Toast();}
 public void show(){}
}
''',
    'android/os/Looper.java': '''
package android.os; public class Looper { public static Looper getMainLooper(){return new Looper();} }
''',
    'android/os/Handler.java': '''
package android.os; public class Handler {
 public Handler(Looper l){}
 public boolean post(Runnable r){r.run();return true;}
 public boolean postDelayed(Runnable r,long delay){return true;}
 public void removeCallbacksAndMessages(Object token){}
}
''',
    'android/util/AtomicFile.java': '''
package android.util; public class AtomicFile {
 public AtomicFile(java.io.File f){}
 public byte[] readFully()throws java.io.IOException {throw new java.io.FileNotFoundException();}
}
''',
    'android/icu/lang/UCharacter.java': '''
package android.icu.lang;
public class UCharacter {
 public static final int FOLD_CASE_DEFAULT=0;
 public static int calls=0;
 // Test-double equivalences only; the Android SDK implements the full Unicode table.
 public static String foldCase(String s,boolean defaultMapping){
   calls++;return s.toLowerCase(java.util.Locale.ROOT).replace("ß","ss").replace('ς','σ');
 }
 public static String foldCase(String s,int option){return foldCase(s,option==FOLD_CASE_DEFAULT);}
}
''',
    'dev/pgrazor/AccountsDialogStubs.java': '''
package dev.pgrazor;
import android.app.*;
import android.content.Context;
import android.view.View;
import java.io.File;
import java.util.*;
class AccountProfileStore {
 static final class Profile {
   final String id,label;
   Profile(String id,String label){this.id=id;this.label=label;}
 }
 final List<Profile> profiles=new ArrayList<>();
 int listCalls,locationReads,mutations;
 List<Profile> list(){listCalls++;return new ArrayList<>(profiles);}
 String locationOwner(String id){return id;}
 File dataFile(String id,String name){locationReads++;return new File(name);}
}
class AccountProfiles {
 static final String LOCATION_FILE="fixture-location";
 static AccountProfileStore store;
 static boolean ready=true;
 static String switchedTo;
 static AccountProfileStore store(){return store;}
 static String status(){return "fixture status";}
 static boolean globalSettings(){return false;}
 static boolean globalLocation(){return false;}
 static String mainId(){return "a";}
 static String currentId(){return "b";}
 static boolean canSwitch(){return ready;}
 static boolean canDelete(String id){return !id.equals(currentId());}
 static boolean canResetSignIn(){return !ready;}
 static boolean settingsOwnerChanges(boolean on,String main){return false;}
 static boolean locationOwnerChanges(boolean on,String main){return false;}
 static boolean deleteTakesSettings(String id){return false;}
 static boolean deleteTakesLocation(String id){return false;}
 static void rename(String id,String label,Runnable done){store.mutations++;done.run();}
 static void delete(Activity a,String id,Runnable done){store.mutations++;done.run();}
 static void setGlobalSettings(boolean on,boolean loc,String id,Runnable done){store.mutations++;done.run();}
 static void resetSignIn(){store.mutations++;}
 static void add(Activity a,String name){store.mutations++;}
 static void switchTo(Activity a,String id){store.mutations++;switchedTo=id;}
}
class LocationState {
 double latitude,longitude;
 static LocationState decode(String s){return new LocationState();}
}
class MapTheme {
 static Context wrap(Activity a){return a;}
 static int dp(Activity a,int n){return n;}
 static void fullScreen(AlertDialog d){}
 static void style(View v){}
 static void styleButtons(AlertDialog d){}
}
class DialogLifecycle {
 static void bind(Activity a,AlertDialog d,Runnable dispose){}
}
''',
}


class AccountsDialogJavaTests(unittest.TestCase):
    def test_real_dialog_search(self):
        try:
            compiler, runtime = java_tools()
            javac = [str(compiler)]
        except unittest.SkipTest:
            runtime = shutil.which('java')
            if not runtime:
                raise
            # Some compact JDK installs include jdk.compiler, but not its javac launcher.
            javac = [runtime, '-m', 'jdk.compiler/com.sun.tools.javac.Main']
        original = Path(os.environ.get('PGRAZOR_ACCOUNTS_DIALOG_SOURCE',
                                       ROOT/'src/dev/pgrazor/AccountsDialog.java'))
        with tempfile.TemporaryDirectory(prefix='pgrazor-accounts-search-') as temp:
            work = Path(temp)
            sources = []
            for relative, text in STUBS.items():
                source = work/relative
                source.parent.mkdir(parents=True, exist_ok=True)
                source.write_text(text, encoding='utf-8')
                sources.append(source)
            dialog = work/'dev/pgrazor/AccountsDialog.java'
            dialog.write_bytes(original.read_bytes())
            sources.extend([dialog, ROOT/'test/AccountsDialogSearchTest.java'])
            compiled = subprocess.run([*javac, '-encoding', 'UTF-8', '-d', str(work), *map(str, sources)],
                                      text=True, capture_output=True, timeout=30)
            self.assertEqual(compiled.returncode, 0, compiled.stdout + compiled.stderr)
            for case in ('search', 'matching', 'six-versus-five', 'reset', 'keyboard-layout'):
                with self.subTest(case=case):
                    tested = subprocess.run([str(runtime), '-cp', str(work),
                                             'dev.pgrazor.AccountsDialogSearchTest', case],
                                            text=True, capture_output=True, timeout=15)
                    self.assertEqual(tested.returncode, 0, tested.stdout + tested.stderr)
