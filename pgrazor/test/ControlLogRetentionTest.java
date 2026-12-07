package dev.pgrazor;
import java.io.*;import java.nio.file.*;import java.lang.reflect.*;
public class ControlLogRetentionTest {
 static void set(String n,Object v)throws Exception{Field f=Control.class.getDeclaredField(n);f.setAccessible(true);f.set(null,v);}
 static void checkPrivateLabels(File active) throws Exception {
  Control.setConcealUsernameText("FirstFixture");
  Control.setConcealUsername(true);
  Control.setConcealUsernameText("SecondFixture");
  Control.setConcealUsername(false);
  String disk=Files.readString(active.toPath());
  String logcat=String.join("\n",android.util.Log.lines);
  for(String text:new String[]{disk,logcat}){
   if(text.contains("FirstFixture")||text.contains("SecondFixture"))throw new AssertionError("display label in logs");
   if(!text.contains("[conceal-username-text] changed")||!text.contains("[conceal-username] ON")||!text.contains("[conceal-username] OFF"))throw new AssertionError("missing safe status");
  }
  if(Control.diagnosticSettings().containsKey("concealUsernameText"))throw new AssertionError("display label in settings projection");
  if(!"SecondFixture".equals(Control.concealUsernameText()))throw new AssertionError("display preference changed");
 }
 static void checkRecovery(Path root) throws Exception {
  Path runs=Files.createDirectories(root.resolve("pgrazor-logs"));
  Path copies=Files.createDirectories(root.resolve("copies"));
  String prefix="2026-12-07T10:00:00.000Z ";
  String sensitive=prefix+"[conceal-username-text] FirstFixture\n";
  String last=prefix+"[conceal-username] ON (SecondFixture)\n";
  String good=prefix+"[test] retained row\n";
  int limit=512*1024;
  // The recovery window starts inside the old label in the first record.
  String suffix="Fixture\n";
  String padding="x".repeat(limit-suffix.length()-good.length()-last.length()-1)+"\n";
  String original="y".repeat(limit+1)+"\n"+sensitive+padding+good+last;
  Path source=runs.resolve("20261207-100000-000.txt");
  Files.writeString(source,original);
  android.app.Application app=new android.app.Application(){
   public File getFilesDir(){return root.toFile();}
   public File getExternalFilesDir(String type){return copies.toFile();}
  };
  Method recover=Control.class.getDeclaredMethod("recoverRunLogs",android.app.Application.class);
  recover.setAccessible(true);recover.invoke(null,app);
  String copy=Files.readString(copies.resolve(source.getFileName()));
  if(!copy.startsWith(padding)||!copy.contains(good)||copy.contains("SecondFixture"))throw new AssertionError("recovery leaked a full or partial label");
  if(!Files.readString(source).equals(original))throw new AssertionError("recovery modified source");
  String aligned=good+"z".repeat(limit-good.length()-1)+"\n";
  Files.writeString(source,"old row\n"+aligned);
  recover.invoke(null,app);
  if(!Files.readString(copies.resolve(source.getFileName())).equals(aligned))throw new AssertionError("aligned recovery dropped a full record");
  Files.delete(copies.resolve(source.getFileName()));Files.delete(source);Files.delete(copies);Files.delete(runs);
 }
 public static void main(String[] args)throws Exception{
  File dir=Files.createTempDirectory("pgr-log-test").toFile();
  try{
   File unrelated=new File(dir,"evidence.txt");Files.write(unrelated.toPath(),new byte[]{1});
   for(int i=0;i<9;i++)Files.write(new File(dir,"20261030-120000-00"+i+".txt").toPath(),new byte[]{1});
   Control.event("native-scheduler-unavailable","status=-3 retained startup reason");
   Control.event("session-root","rootStatus=not-detected retained root evidence");
   Control.event("cutscene-skip","{\"phase\":\"post-hatch-eggs-waiting\",\"reason\":\"covered-by-another-gui\"}");
   Control.event("cutscene-skip","{\"phase\":\"post-hatch-eggs-released\",\"reason\":\"readiness-timeout\"}");
   Control.event("cutscene-skip","{\"phase\":\"skipped\",\"kind\":\"egg-inventory\",\"reason\":\"hatch-completed-without-inventory\"}");
   for(int i=0;i<50;i++)Control.event("cutscene-skip","{\"phase\":\"gui-open\",\"class\":\"trace-only-"+i+"\"}");
   File current=new File(dir,"20261031-120000-000.txt");set("logFile",current);set("log",new PrintWriter(new FileOutputStream(current),true));set("logBytes",1048576L);
   Control.event("test","latest marker");
   File active=Control.currentLog();if(active.equals(current)||active.length()>1048576||!unrelated.exists())throw new AssertionError("rotation");
   File[] logs=dir.listFiles((d,n)->!n.equals("evidence.txt"));if(logs.length!=6)throw new AssertionError("retention "+logs.length);
   String big=new String(new char[100000]).replace('\0','x');Control.event("test",big);
   if(active.length()>65536+2048)throw new AssertionError("event cap");
   String tail=new String(Files.readAllBytes(active.toPath()),"UTF-8");if(!tail.contains("[retained-context]")||!tail.contains("retained startup reason")||!tail.contains("retained root evidence")||!tail.contains("latest marker")||!tail.contains("[truncated]"))throw new AssertionError("tail content");
   if(!tail.contains("covered-by-another-gui")||!tail.contains("readiness-timeout")||!tail.contains("hatch-completed-without-inventory")||tail.contains("trace-only-"))throw new AssertionError("egg context survives GUI trace and rotation");
   checkPrivateLabels(active);checkRecovery(dir.toPath());
   Field writer=Control.class.getDeclaredField("log");writer.setAccessible(true);((PrintWriter)writer.get(null)).close();
   set("log",new PrintWriter(new OutputStream(){public void write(int b)throws IOException{throw new IOException("fixture disk full");}},true));
   // The JVM Log.e fixture throws; require the expected disk-write error, not silent PrintWriter failure.
   try{Control.event("test","write failure must surface");throw new AssertionError("missing write error");}
   catch(AssertionError expected){if(!"File logging unavailable".equals(expected.getMessage())||!(expected.getCause() instanceof IOException))throw expected;}
   if(writer.get(null)!=null)throw new AssertionError("failed writer retained");
   System.out.println("PASS bounded rotating logs, retained newest segments, unrelated evidence preserved and oversized event cap");
  }finally{Field f=Control.class.getDeclaredField("log");f.setAccessible(true);PrintWriter w=(PrintWriter)f.get(null);if(w!=null)w.close();set("log",null);for(File p:dir.listFiles())p.delete();dir.delete();}
 }
}
