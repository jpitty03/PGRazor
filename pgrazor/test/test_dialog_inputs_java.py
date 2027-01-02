"""Focused input, dialog navigation and password-manager lifecycle regressions."""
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
            'android/widget/EditText.java': '''package android.widget; public class EditText {
                private String text="";private int start,end;private boolean focused;
                public void setText(String v){text=v;}public String getText(){return text;}public int length(){return text.length();}
                public void setSelection(int s,int e){start=s;end=e;} public int getSelectionStart(){return start;}
                public int getSelectionEnd(){return end;} public void requestFocus(){focused=true;}public boolean hasFocus(){return focused;}
            }''',
            'android/widget/Toast.java': '''package android.widget; public class Toast {
                public static final int LENGTH_SHORT=0;
                public static Toast makeText(android.content.Context c,String s,int duration){return new Toast();}public void show(){}}''',
            'android/app/Activity.java': '''package android.app; public class Activity extends android.content.Context {
                public boolean isFinishing(){return false;}public boolean isDestroyed(){return false;}
                public final Application app=new Application();public Application getApplication(){return app;}}''',
            'android/app/Dialog.java': '''package android.app; public class Dialog {
                public boolean showing=true;public interface Listener{void dismiss(Dialog d);}private Listener listener;
                public boolean isShowing(){return showing;}public void setOnDismissListener(Listener l){listener=l;}
                public void dismiss(){if(showing){showing=false;listener.dismiss(this);}}}''',
            'dev/pgrazor/Theme.java': 'package dev.pgrazor; public final class Theme { static void prepare(android.app.Dialog d){} }',
            'android/app/AlertDialog.java': 'package android.app; public class AlertDialog extends Dialog {}',
            'android/widget/ScrollView.java': '''package android.widget; public class ScrollView {
                int y; public int getScrollY(){return y;}public void scrollTo(int x,int y){this.y=y;}
                public void post(Runnable task){task.run();}
            }''',
            'dev/pgrazor/NavigationStubs.java': '''package dev.pgrazor;
                import android.app.*;
                import android.widget.*;
                class Pad {
                    final Activity activity;
                    final DialogNavigation navigation=new DialogNavigation();
                    Pad(Activity owner){activity=owner;}
                    void openCoordinates(boolean restoring){throw new AssertionError();}
                    void openHotspots(){throw new AssertionError();}
                }
                class AccountProfiles {
                    static String profile="first";
                    static String currentId(){return profile;}
                }
                class Control {
                    static boolean hidden;
                    static boolean overlaysHidden(){return hidden;}
                    static Pad pad;
                    static Pad panelFor(Activity owner){return pad.activity==owner?pad:null;}
                    static void event(String key,String value){}
                }
                class PokemonSpeciesDialog {
                    static class Session {
                        SpeciesPickerDraft snapshot(){return null;}
                        void restore(SpeciesPickerDraft draft){}
                        void close(){}
                    }
                }
                class ResearchSettings {
                    static ScrollView scroll;
                    static EditText field;
                    static AlertDialog dialog;
                    static void show(Activity owner){
                        scroll=new ScrollView();field=new EditText();dialog=new AlertDialog();
                        DialogNavigation.bind(owner,dialog,DialogNavigation.Page.RESEARCH,scroll,field,null,null);
                    }
                }
                class UnexpectedScreen {static void show(Activity owner){throw new AssertionError();}}
                class AutomationPanel {
                    static boolean only;
                    static ScrollView scroll;
                    static void show(Activity owner){open(owner,false);}
                    static void showActive(Activity owner){open(owner,true);}
                    static void open(Activity owner,boolean active){
                        only=active;
                        scroll=new ScrollView();
                        DialogNavigation.bind(owner,new AlertDialog(),DialogNavigation.Page.AUTOMATION,
                            scroll,null,null,null,()->only);
                    }
                }
                class FeedChooser extends UnexpectedScreen {}
                class ShinyScanner extends UnexpectedScreen {}
                class BuddyEmotionSettings extends UnexpectedScreen {}
                class GymAutomationSettings extends UnexpectedScreen {}
            ''',
            'dev/pgrazor/DialogInputsTest.java': '''package dev.pgrazor;
                import android.app.*;
                public class DialogInputsTest {
                    static void check(boolean ok){if(!ok)throw new AssertionError();}
                    static void sniperBerries(){
                        check(BerryPriority.sniperOrDefault("").isEmpty());
                        check(BerryPriority.sniperOrDefault("706,701").equals("706,701"));
                        String none=BerryPriority.selectSniper("705,708", BerryPriority.NONE_OPTION);
                        check(none.equals("none") && BerryPriority.sniperOrDefault(none).equals(none));
                        check(BerryPriority.selectSniper(none,0).isEmpty());
                        check(BerryPriority.selectSniper(none,705).equals("705"));
                        check(BerryPriority.selectSniper("705",706).equals("705,706"));
                        check(BerryPriority.sniperOrDefault("none,701").isEmpty());
                        check(BerryPriority.standardOrEmpty(none).isEmpty());
                    }
                    static void sniperAction(){
                        check(SniperAction.forState(false, DiscordState.SIGNED_OUT)==SniperAction.SIGN_IN);
                        check(SniperAction.forState(false, DiscordState.RETRY)==SniperAction.SIGN_IN);
                        check(SniperAction.forState(false, DiscordState.WAITING)==SniperAction.WAIT);
                        check(!SniperAction.WAIT.accepts(false, DiscordState.WAITING));
                        check(SniperAction.START.accepts(false, DiscordState.SIGNED_IN));
                        for(DiscordState state:DiscordState.values()){
                            check(SniperAction.STOP.accepts(true, state));
                            check(!SniperAction.START.accepts(true, state));
                        }
                        // A search can stop or sign-in can complete between header refreshes.
                        check(!SniperAction.STOP.accepts(false, DiscordState.SIGNED_IN));
                        check(!SniperAction.SIGN_IN.accepts(false, DiscordState.SIGNED_IN));
                        check(!SniperAction.START.accepts(false, DiscordState.SIGNED_OUT));
                    }
                    static void speciesDraft(){
                        java.util.Set<Integer> saved=new java.util.TreeSet<>();
                        for(int id=61;id<=82;id++)saved.add(id);
                        java.util.Set<Integer> edits=new java.util.TreeSet<>(saved);
                        for(int id=2;id<=6;id++)edits.add(id);
                        android.widget.EditText old=new android.widget.EditText();
                        old.setText("legend");old.requestFocus();old.setSelection(1,4);
                        SpeciesPickerDraft draft=new SpeciesPickerDraft(SpeciesPickerDraft.Setting.CATCH_ONLY,
                            "61,62",edits,new SearchDraft(old),3,17,-9,52);
                        edits.clear();old.setText("");
                        java.util.Set<Integer> restored=new java.util.TreeSet<>(saved);
                        draft.restoreSelection(restored);
                        check(saved.size()==22 && restored.size()==27 && restored.contains(6));
                        check(draft.setting==SpeciesPickerDraft.Setting.CATCH_ONLY && draft.category==3);
                        check(draft.first==17 && draft.offset==-9 && draft.categoryScroll==52);
                        android.widget.EditText field=new android.widget.EditText();draft.search.restore(field);
                        check(field.getText().equals("legend") && field.getSelectionStart()==1 && field.getSelectionEnd()==4 && field.hasFocus());
                        new SpeciesPickerDraft(SpeciesPickerDraft.Setting.KEEP,"",edits,new SearchDraft(field),0,0,0,-1)
                            .restoreSelection(restored);
                        check(restored.isEmpty() && saved.size()==22);
                    }
                    static java.util.Set<Integer> ids(String list){
                        java.util.Set<Integer> ids=new java.util.TreeSet<>();
                        for(String id:list.split(","))ids.add(Integer.parseInt(id));
                        return ids;
                    }
                    static void sniperCatchDuringAppSwitch(){
                        ShundoSpeciesFilter filter=new ShundoSpeciesFilter(500);
                        filter.excluded.addAll(ids("129,447,448"));
                        String opened=SpeciesPickerDraft.opened(null,ShundoSpeciesFilter.list(filter.excluded));
                        // The user unticks 129 and ticks 150, then switches apps.
                        SpeciesPickerDraft draft=new SpeciesPickerDraft(SpeciesPickerDraft.Setting.SNIPER_EXCLUDE,
                            opened,ids("150,447,448"),new SearchDraft(new android.widget.EditText()),0,0,0,-1);
                        check(filter.excludeFamily(25));
                        java.util.Set<Integer> selected=ids(ShundoSpeciesFilter.list(filter.excluded));
                        opened=SpeciesPickerDraft.opened(draft,ShundoSpeciesFilter.list(filter.excluded));
                        draft.restoreSelection(selected);
                        check(filter.editExcluded(ids(opened),selected));
                        if(!filter.excluded.equals(ids("25,26,150,172,447,448")))
                            throw new AssertionError("a restored picker saves only the user's edits: "+filter.excluded);
                    }
                    /** Invert shown works on the unsaved selection an app switch brought back, not on the saved one. */
                    static void invertRestoredDraft(){
                        java.util.List<Integer> dex=new java.util.ArrayList<>();
                        for(int id=1;id<=1025;id++)dex.add(id);
                        android.widget.EditText field=new android.widget.EditText();
                        java.util.Set<Integer> selected=new java.util.TreeSet<>(java.util.Arrays.asList(150));
                        SpeciesPickerDraft draft=new SpeciesPickerDraft(SpeciesPickerDraft.Setting.CATCH_ONLY,
                            "150",java.util.Set.of(16,19),new SearchDraft(field),0,0,0,-1);
                        draft.restoreSelection(selected);
                        check(SpeciesInversion.apply(selected,dex,2000,draft.setting.emptyMeansAll)==SpeciesInversion.Outcome.APPLIED);
                        check(selected.size()==1023 && !selected.contains(16) && !selected.contains(19) && selected.contains(150));
                        // The inverted list survives another switch, and a full filter still cannot become empty.
                        java.util.Set<Integer> again=new java.util.TreeSet<>();
                        draft=new SpeciesPickerDraft(SpeciesPickerDraft.Setting.CATCH_ONLY,"150",selected,new SearchDraft(field),0,0,0,-1);
                        draft.restoreSelection(again);
                        check(again.equals(selected));
                        again.addAll(dex);
                        check(SpeciesInversion.apply(again,dex,2000,draft.setting.emptyMeansAll)==SpeciesInversion.Outcome.EMPTY_MEANS_ALL);
                        check(again.size()==1025);
                    }
                    /** An empty exclude list means nothing is excluded, so inverting may empty it, also after an app switch. */
                    static void invertExcludedDraft(){
                        ShundoSpeciesFilter filter=new ShundoSpeciesFilter(500);
                        filter.excluded.addAll(ids("129,447,448"));
                        String opened=SpeciesPickerDraft.opened(null,ShundoSpeciesFilter.list(filter.excluded));
                        java.util.Set<Integer> selected=ids(opened);
                        boolean emptyMeansAll=SpeciesPickerDraft.Setting.SNIPER_EXCLUDE.emptyMeansAll;
                        check(SpeciesInversion.apply(selected,java.util.List.of(129,447,448),500,emptyMeansAll)==SpeciesInversion.Outcome.APPLIED);
                        check(selected.isEmpty());
                        SpeciesPickerDraft draft=new SpeciesPickerDraft(SpeciesPickerDraft.Setting.SNIPER_EXCLUDE,
                            opened,selected,new SearchDraft(new android.widget.EditText()),0,0,0,-1);
                        // The sniper catches a Pikachu while the app is in the background.
                        check(filter.excludeFamily(25));
                        java.util.Set<Integer> restored=ids(ShundoSpeciesFilter.list(filter.excluded));
                        draft.restoreSelection(restored);
                        check(restored.isEmpty());
                        opened=SpeciesPickerDraft.opened(draft,ShundoSpeciesFilter.list(filter.excluded));
                        check(filter.editExcluded(ids(opened),restored) && filter.excluded.equals(ids("25,26,172")));
                        check(filter.wants(129) && !filter.nothingLeft());
                        // Inverting the whole list would pass the limit and changes nothing.
                        java.util.List<Integer> dex=new java.util.ArrayList<>();
                        for(int id=1;id<=1025;id++)dex.add(id);
                        restored.add(129);
                        check(SpeciesInversion.apply(restored,dex,500,emptyMeansAll)==SpeciesInversion.Outcome.OVER_LIMIT);
                        check(restored.equals(ids("129")));
                    }
                    static void navigation(){
                        Activity owner=new Activity();
                        Pad old=Control.pad=new Pad(owner);
                        ResearchSettings.show(owner);
                        ResearchSettings.scroll.scrollTo(0,231);
                        ResearchSettings.field.setText("berries");
                        DialogNavigation.State state=old.navigation.save();
                        ResearchSettings.field.setText("");
                        owner.app.callback.onActivityPaused(owner);
                        check(!ResearchSettings.dialog.isShowing() && old.navigation.save()==null);
                        Pad fresh=Control.pad=new Pad(owner);
                        fresh.navigation.restore(fresh,state);
                        check(ResearchSettings.field.getText().equals("berries"));
                        check(ResearchSettings.scroll.getScrollY()==231);
                        DialogNavigation.ListWindow list=new DialogNavigation.ListWindow();
                        list.track(ResearchSettings.dialog, ResearchSettings.scroll);
                        int heldY=list.position();
                        check(heldY==231);
                        list.close();
                        check(list.position()==-1 && fresh.navigation.save()==null);
                        // Saved routes can reopen with new rows or just an empty message.
                        android.widget.ScrollView rows=new android.widget.ScrollView();
                        list.track(new android.app.AlertDialog(),rows);
                        check(list.position()==0);
                        list.restore(heldY);
                        check(rows.getScrollY()==231);
                        list.track(new android.app.AlertDialog(),null);
                        list.restore(heldY);
                        check(list.position()==0);
                        for(boolean selected:new boolean[]{true,false}){
                            AutomationPanel.open(owner,!selected);
                            AutomationPanel.only=selected;
                            AutomationPanel.scroll.scrollTo(0,92);
                            state=fresh.navigation.save();
                            owner.app.callback.onActivityPaused(owner);
                            AutomationPanel.only=!selected;
                            fresh=Control.pad=new Pad(owner);
                            fresh.navigation.restore(fresh,state);
                            check(AutomationPanel.only==selected && AutomationPanel.scroll.getScrollY()==92);
                            owner.app.callback.onActivityPaused(owner);
                        }
                        ResearchSettings.show(new Activity());
                        check(fresh.navigation.save()==null);
                    }
                    static void retainedWindows(){
                        Activity owner=new Activity();
                        Dialog list=new Dialog();
                        boolean[] polling={true};
                        int[] resumes={0};
                        DialogLifecycle.bindRetained(owner,list,()->polling[0]=false,
                            ()->{polling[0]=true;resumes[0]++;});
                        Application.ActivityLifecycleCallbacks cb=owner.app.callback;
                        cb.onActivityPaused(new Activity());
                        check(list.isShowing() && polling[0]);
                        for(int i=1;i<=3;i++){
                            cb.onActivityPaused(owner);
                            check(list.isShowing() && !polling[0]);
                            cb.onActivityResumed(owner);
                            check(list.isShowing() && polling[0] && resumes[0]==i);
                        }
                        cb.onActivityPaused(owner);
                        AccountProfiles.profile="second";
                        cb.onActivityResumed(owner);
                        check(!list.isShowing() && !polling[0] && resumes[0]==3 && owner.app.callback==null);
                        Dialog routes=new Dialog();
                        DialogLifecycle.bindRetained(owner,routes,()->{},()->resumes[0]++);
                        cb=owner.app.callback;
                        cb.onActivityPaused(owner);
                        Control.hidden=true;
                        cb.onActivityResumed(owner);
                        check(!routes.isShowing() && resumes[0]==3 && owner.app.callback==null);
                        Control.hidden=false;
                        Dialog editor=new Dialog();
                        DialogLifecycle.bindRetained(owner,editor,()->{},()->resumes[0]++);
                        cb=owner.app.callback;
                        cb.onActivityPaused(owner);
                        cb.onActivityDestroyed(owner);
                        cb.onActivityResumed(owner);
                        check(!editor.isShowing() && resumes[0]==3 && owner.app.callback==null);
                    }
                    public static void main(String[] args){
                        retainedWindows();
                        navigation();
                        sniperAction();
                        sniperBerries();
                        speciesDraft();
                        sniperCatchDuringAppSwitch();
                        invertRestoredDraft();
                        invertExcludedDraft();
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
            paths += [ROOT / 'src/dev/pgrazor/SpeciesPickerDraft.java', ROOT / 'src/dev/pgrazor/SpeciesInversion.java', ROOT / 'src/dev/pgrazor/SearchDraft.java']
            paths += [ROOT / 'src/dev/pgrazor/DialogNavigation.java']
            paths += [ROOT / 'src/dev/pgrazor/DiscordState.java', ROOT / 'src/dev/pgrazor/SniperAction.java', ROOT / 'src/dev/pgrazor/BerryPriority.java']
            paths += [ROOT / 'src/dev/pgrazor/ShundoSpeciesFilter.java', ROOT / 'src/dev/pgrazor/PokemonCategories.java']
            paths += [ROOT / 'src/dev/pgrazor/CoordinateInput.java', ROOT / 'src/dev/pgrazor/CoordinateClipboard.java', ROOT / 'src/dev/pgrazor/DialogLifecycle.java']
            result = subprocess.run([str(javac), '-d', str(work), *map(str, paths)], capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            result = subprocess.run([str(java), '-cp', str(work), 'dev.pgrazor.DialogInputsTest'], capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
