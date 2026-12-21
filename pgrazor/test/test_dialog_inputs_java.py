"""Focused coordinate parsing and password-manager dialog lifecycle regressions."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]


class DialogInputTests(unittest.TestCase):
    def test_inputs_and_pause_resume(self):
        javac, java = java_tools()
        sources = {
            'android/os/Bundle.java': 'package android.os; public class Bundle {}',
            'android/app/Application.java': '''package android.app; public class Application {
                public ActivityLifecycleCallbacks callback; public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){callback=c;}
                public void unregisterActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){callback=null;}
                public interface ActivityLifecycleCallbacks {
                    void onActivityPaused(Activity a);void onActivityResumed(Activity a);void onActivityDestroyed(Activity a);
                    void onActivityCreated(Activity a,android.os.Bundle b);void onActivityStarted(Activity a);
                    void onActivityStopped(Activity a);void onActivitySaveInstanceState(Activity a,android.os.Bundle b);
                }}''',
            'android/content/Context.java': '''package android.content; public class Context {
                public static final String CLIPBOARD_SERVICE="clipboard";
                public ClipboardManager clipboard=new ClipboardManager();
                public Object getSystemService(String key){return clipboard;}}''',
            'android/content/ClipDescription.java': '''package android.content; public class ClipDescription {
                public static final String MIMETYPE_TEXT_PLAIN="text/plain",MIMETYPE_TEXT_HTML="text/html";
                public String mime="text/plain";public boolean hasMimeType(String value){return mime.equals(value);}}''',
            'android/content/ClipData.java': '''package android.content; public class ClipData {
                public CharSequence text;public int count=1;
                public static ClipData newPlainText(String label,CharSequence text){ClipData c=new ClipData();c.text=text;return c;}
                public int getItemCount(){return count;}public ClipData getItemAt(int index){return this;}
                public CharSequence getText(){return text;}}''',
            'android/content/ClipboardManager.java': '''package android.content; public class ClipboardManager {
                public ClipDescription description=new ClipDescription();public ClipData clip;public boolean denied;public int reads;
                public ClipDescription getPrimaryClipDescription(){return description;}
                public ClipData getPrimaryClip(){reads++;if(denied)throw new SecurityException();return clip;}
                public void setPrimaryClip(ClipData value){clip=value;}}''',
            'android/widget/Toast.java': '''package android.widget; public class Toast {
                public static final int LENGTH_SHORT=0;
                public static Toast makeText(android.content.Context c,String s,int duration){return new Toast();}public void show(){}}''',
            'android/app/Activity.java': '''package android.app; public class Activity extends android.content.Context {
                public final Application app=new Application();public Application getApplication(){return app;}}''',
            'android/app/Dialog.java': '''package android.app; public class Dialog {
                public boolean showing=true;public interface Listener{void dismiss(Dialog d);}private Listener listener;
                public boolean isShowing(){return showing;}public void setOnDismissListener(Listener l){listener=l;}
                public android.view.Window getWindow(){return new android.view.Window();}
                public void dismiss(){if(showing){showing=false;listener.dismiss(this);}}}''',
            'android/app/AlertDialog.java': '''package android.app; public class AlertDialog extends Dialog {
                public android.content.Context getContext(){return new android.content.Context();}}''',
            'android/view/View.java': '''package android.view; public class View {
                public interface OnAttachStateChangeListener{void onViewAttachedToWindow(View v);void onViewDetachedFromWindow(View v);}
                public void addOnAttachStateChangeListener(OnAttachStateChangeListener l){}
                public void removeOnAttachStateChangeListener(OnAttachStateChangeListener l){}
                public boolean post(Runnable r){r.run();return true;}}''',
            'android/view/ViewGroup.java': '''package android.view; public class ViewGroup extends View {
                public static class LayoutParams {public static final int MATCH_PARENT=-1;public int width,height;}}''',
            'android/view/Window.java': '''package android.view; public class Window {
                public View getDecorView(){return new View();}
                public ViewGroup.LayoutParams getAttributes(){return new ViewGroup.LayoutParams();}
                public View findViewById(int id){return null;}}''',
            'dev/pgrazor/MapTheme.java': '''package dev.pgrazor; class MapTheme {
                static void styleDialog(android.app.AlertDialog dialog){}}''',
            'dev/pgrazor/Theme.java': 'package dev.pgrazor; public final class Theme { static void prepare(android.app.Dialog d){} }',
            'dev/pgrazor/DialogInputsTest.java': '''package dev.pgrazor;
                import android.app.*;
                public class DialogInputsTest {
                    static void check(boolean ok){if(!ok)throw new AssertionError();}
                    public static void main(String[] args){
                        for(String text:new String[]{"42.647372, 23.337947","42.647372,23.337947"," 42.647372 , 23.337947 ","42.647372 23.337947","  42.647372   23.337947 "}){
                            double[] p=CoordinateInput.parse(text);check(p[0]==42.647372&&p[1]==23.337947);
                        }
                        double[] p=CoordinateInput.parse("-90,-180");check(p[0]==-90&&p[1]==-180);
                        double[] found=CoordinateInput.find("-33.8568 151.2153");check(found!=null&&found[0]==-33.8568&&found[1]==151.2153);
                        for(String text:new String[]{"Central Park","1 Main Street","10 Downing Street, London","91 0","",null})check(CoordinateInput.find(text)==null);
                        for(String text:new String[]{"","1","1,2,3","1 2 3","1, 2 3","NaN,2","1,Infinity","91,0","0,-181","1,","0x1,2"}){
                            boolean rejected=false;try{CoordinateInput.parse(text);}catch(IllegalArgumentException e){rejected=true;}check(rejected);
                        }
                        Activity owner=new Activity();Dialog dialog=new Dialog();int[] calls={0,0,0};boolean[] login={true};
                        android.content.ClipboardManager cbm=owner.clipboard;
                        check(CoordinateClipboard.coordinates(owner).isEmpty());
                        for(String text:new String[]{"42.647372,23.337947"," 42.647372   23.337947 ","0.0000001,-0.0000001","-90,-180","1\\n2"}){
                            cbm.clip=android.content.ClipData.newPlainText("coordinates",text);
                            String filled=CoordinateClipboard.coordinates(owner);
                            double[] expected=CoordinateInput.parse(text),actual=CoordinateInput.parse(filled);
                            check(actual[0]==expected[0]&&actual[1]==expected[1]&&!filled.contains("\\n"));
                        }
                        for(String text:new String[]{"Meet at 1,2","https://example.com/1,2","91,0","token",null,new String(new char[257])}){
                            cbm.clip=android.content.ClipData.newPlainText("other",text);check(CoordinateClipboard.coordinates(owner).isEmpty());
                        }
                        cbm.clip=android.content.ClipData.newPlainText("coordinates","1,2");
                        cbm.description.mime="image/png";int reads=cbm.reads;
                        check(CoordinateClipboard.coordinates(owner).isEmpty()&&cbm.reads==reads);
                        cbm.description.mime="text/html";check(CoordinateClipboard.coordinates(owner).equals("1.0, 2.0"));
                        cbm.denied=true;check(CoordinateClipboard.coordinates(owner).isEmpty());cbm.denied=false;
                        cbm.clip.count=0;check(CoordinateClipboard.coordinates(owner).isEmpty());
                        cbm.description=null;check(CoordinateClipboard.coordinates(owner).isEmpty());
                        owner.clipboard=null;check(CoordinateClipboard.coordinates(owner).isEmpty());
                        DialogLifecycle.bind(owner,dialog,()->calls[0]++,()->login[0],()->calls[1]++,()->calls[2]++);
                        Application.ActivityLifecycleCallbacks cb=owner.app.callback;
                        cb.onActivityPaused(new Activity());check(calls[1]==0);
                        cb.onActivityPaused(owner);check(dialog.showing&&calls[1]==1&&calls[0]==0);
                        cb.onActivityResumed(owner);check(calls[2]==1);
                        login[0]=false;cb.onActivityPaused(owner);check(!dialog.showing&&calls[0]==1&&owner.app.callback==null);
                        dialog=new Dialog();DialogLifecycle.bind(owner,dialog,()->calls[0]++,()->true,()->{},()->{});
                        owner.app.callback.onActivityDestroyed(owner);check(!dialog.showing&&calls[0]==2);
                        dialog=new Dialog();DialogLifecycle.bind(owner,dialog,null);owner.app.callback.onActivityPaused(owner);check(!dialog.showing);
                        System.out.println("PASS coordinate input and autofill pause/resume lifecycle");
                    }
                }''',
        }
        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp)
            paths = []
            for name, source in sources.items():
                p = work / name
                p.parent.mkdir(parents=True, exist_ok=True)
                p.write_text(source, encoding='utf-8')
                paths.append(p)
            paths += [ROOT / 'src/dev/pgrazor/CoordinateInput.java', ROOT / 'src/dev/pgrazor/CoordinateClipboard.java', ROOT / 'src/dev/pgrazor/DialogLifecycle.java']
            result = subprocess.run([str(javac), '-d', str(work), *map(str, paths)], capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            result = subprocess.run([str(java), '-cp', str(work), 'dev.pgrazor.DialogInputsTest'], capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
