package dev.pgrazor;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.json.JSONObject;

public final class LogExportTest {
    // Model an Android provider which accepts every byte but returns an empty file on reopen.
    private static void rejectEmptyFile(VerifiedExport.Body body) throws Exception {
        ByteArrayOutputStream accepted=new ByteArrayOutputStream();
        VerifiedExport.Destination provider=new VerifiedExport.Destination() {
            public OutputStream openWrite(){return accepted;}
            public InputStream openRead(){return new ByteArrayInputStream(new byte[0]);}
            public boolean discard(){return true;}
        };
        try {
            VerifiedExport.save(provider,body);
            throw new AssertionError("Reported a zero-byte export as saved");
        } catch(IOException expected) {
            if(accepted.size()==0 || !expected.getMessage().contains("incomplete"))throw expected;
        }
    }

    public static void main(String[] args)throws Exception {
        // Settings backups use a separate JSON schema from settings.json inside a diagnostic ZIP.
        JSONObject backup=new JSONObject().put("format","PGRazor settings").put("version",1).put("speedKmh",9.3)
            .put("settings",new JSONObject().put("vgpOptions","15")).put("preferences",new JSONObject());
        List<String> skipped=new ArrayList<>();
        File file=File.createTempFile("settings-export-", ".json");
        try {
            VerifiedExport.Body settingsBody=out->{
                try { SettingsBackup.writeBackup(backup,out,skipped); }
                catch(org.json.JSONException error){throw new IOException(error);}
            };
            rejectEmptyFile(settingsBody);
            VerifiedExport.save(VerifiedExport.local(file),settingsBody);
            JSONObject saved=new JSONObject(new String(java.nio.file.Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8));
            SettingsBackupRules.validate(saved);
            if (!skipped.isEmpty() || !"15".equals(saved.getJSONObject("settings").getString("vgpOptions")))
                throw new AssertionError("Autopilot options omitted from settings backup");
        } finally { file.delete(); }
        Properties settings=new Properties();
        settings.setProperty("smartCatchEnabled","true");
        settings.setProperty("escaped","quotes\" and newline\nUnicode \u2603");
        byte[] json=LogExport.settingsJson(settings,9.5);
        String line=new String(json,StandardCharsets.UTF_8);
        if(line.contains("\n")||line.contains("\r"))throw new AssertionError("Not single line");
        JSONObject parsed=new JSONObject(line);
        if(!parsed.getJSONObject("settings").getString("escaped").equals(settings.getProperty("escaped")))throw new AssertionError("JSON escaping");
        if(parsed.getDouble("speedKmh")!=9.5)throw new AssertionError("Speed");
        byte[] log=new byte[25000];new Random(42).nextBytes(log);
        rejectEmptyFile(out->LogExport.bundle(new ByteArrayInputStream(log),"session.txt",json,out));
        rejectEmptyFile(out->out.write(log));
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        LogExport.bundle(new ByteArrayInputStream(log),"session.txt",json,bytes);
        try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            for(String name:new String[]{"session.txt","settings.json"}) {
                ZipEntry entry=zip.getNextEntry();
                if(entry==null||!name.equals(entry.getName()))throw new AssertionError("Entry name");
                ByteArrayOutputStream data=new ByteArrayOutputStream();byte[] buffer=new byte[1024];int n;
                while((n=zip.read(buffer))!=-1)data.write(buffer,0,n);
                if(!Arrays.equals(data.toByteArray(),name.endsWith(".txt")?log:json))throw new AssertionError("Archive content");
            }
            if(zip.getNextEntry()!=null)throw new AssertionError("Unexpected entry");
        }
        // The game can restart while the file picker is open: the save keeps the log picked before it.
        File dir=java.nio.file.Files.createTempDirectory("pgrazor-logs").toFile(),other=java.nio.file.Files.createTempDirectory("pgrazor-other").toFile();
        File picked=new File(dir,"20260101-000000-000.txt"),current=new File(dir,"20260101-000100-000.txt"),stray=new File(other,"20260101-000000-000.txt");
        for(File f:new File[]{picked,current,stray})try(FileOutputStream out=new FileOutputStream(f)){out.write(1);}
        if(!picked.equals(LogExport.pending(picked,current)))throw new AssertionError("Picked log kept after a restart");
        if(!current.equals(LogExport.pending(null,current)))throw new AssertionError("No pick uses the current log");
        if(!current.equals(LogExport.pending(new File(dir,"pruned.txt"),current)))throw new AssertionError("Pruned pick falls back");
        if(!current.equals(LogExport.pending(stray,current)))throw new AssertionError("Only this run's log folder");
        if(!current.equals(LogExport.pending(new File(dir,"."),current)))throw new AssertionError("Only log files");
        for(File f:new File[]{picked,current,stray,dir,other})f.delete();
        // A run's segments: "<start>.txt", then "<time>-1.txt", "-2"... Export joins them, oldest first,
        // without the startup lines each later segment repeats; an earlier run is not included.
        File logs=java.nio.file.Files.createTempDirectory("pgrazor-run").toFile();
        String[][] files={{"20261218-031000-000.txt","old run\n"},{"20261218-032016-761.txt","start\n"},
            {"20261218-032200-100-1.txt","[retained-context] start\nmiddle\n"},{"20261218-032443-230-2.txt","[retained-context] start\nend\n"}};
        for(String[] f:files)try(FileOutputStream out=new FileOutputStream(new File(logs,f[0]))){out.write(f[1].getBytes(StandardCharsets.UTF_8));}
        File last=new File(logs,files[3][0]);
        List<File> run=LogExport.runSegments(last);
        if(run.size()!=3||!run.get(0).getName().equals(files[1][0])||!run.get(2).equals(last))throw new AssertionError("Run segments "+run);
        ByteArrayOutputStream joined=new ByteArrayOutputStream();LogExport.writeRun(run,joined);
        String expect="start\n[log-segment] "+files[2][0]+"\nmiddle\n[log-segment] "+files[3][0]+"\nend\n";
        if(!expect.equals(joined.toString("UTF-8")))throw new AssertionError("Joined run: "+joined);
        // A pruned middle segment ends the run there; a run's first file is the run by itself.
        new File(logs,files[2][0]).delete();
        if(LogExport.runSegments(last).size()!=1)throw new AssertionError("Gap ends the run");
        if(LogExport.runSegments(new File(logs,files[1][0])).size()!=1)throw new AssertionError("Unsegmented run");
        if(LogExport.segment("20261218-032443-230-12.txt")!=12||LogExport.segment("notes.txt")!=-1)throw new AssertionError("Segment numbers");
        RaidRunLog old=new RaidRunLog(logs,1,3);
        old.append(2,"previous run");
        RaidRunLog first=new RaidRunLog(logs,2,3);
        first.event(0,new JSONObject("{\"phase\":\"catch-result\",\"status\":2,\"bonusBallsRemaining\":7,\"token\":\"private\",\"latitude\":42}"));
        RaidRunLog second=new RaidRunLog(logs,2,3);
        for(int i=0;i<2600;i++)second.append(1,"waiting for encounter "+i);
        second.append(1,"manual review");
        bytes.reset();
        LogExport.bundle(out->out.write(log),"session.txt",json,bytes,second);
        try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            zip.getNextEntry();zip.getNextEntry();
            for(int i=1;i<=2;i++){
                if(!zip.getNextEntry().getName().equals("multi-raid/account-"+i+".txt"))throw new AssertionError("Account slot");
                byte[] data=zip.readAllBytes();
                String events=new String(data,StandardCharsets.UTF_8);
                if(events.contains("private")||events.contains("latitude")||events.contains("previous run"))throw new AssertionError("Unrelated data");
                if(i==1 && !events.contains("status=2 bonusBallsRemaining=7"))throw new AssertionError("Lost first account");
                if(i==2 && (data.length>65536 || !events.contains("manual review") || !events.contains("trimmed")))throw new AssertionError("Missing bounded tail");
            }
            if(zip.getNextEntry()!=null)throw new AssertionError("Included older account");
        }
        for(File f:logs.listFiles())f.delete();logs.delete();
        System.out.println("PASS compact JSON escaping, ZIP log/settings byte-exact round trip, picked log kept across a restart and whole-run export");
    }
}
