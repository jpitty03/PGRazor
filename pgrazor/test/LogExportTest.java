package dev.pgrazor;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import org.json.JSONObject;

public final class LogExportTest {
    public static void main(String[] args)throws Exception {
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
        String stamp="2026-12-07T10:00:00.000+05:30 ";
        String unrelated=stamp+"[test] literal [conceal-username-text] stays ☃\r\n";
        // Split the first sensitive event tag at the 8192-byte buffer boundary.
        String padding="x".repeat(8192-stamp.length()-10-2)+"\r\n";
        String legacy=padding+stamp+"[conceal-username-text] FirstFixture\r\n"+unrelated
                +"[retained-context] "+stamp+"[conceal-username] ON (SecondFixture)";
        byte[] original=legacy.getBytes(StandardCharsets.UTF_8);
        byte[] expected=(padding+stamp+"[conceal-username-text] changed\r\n"+unrelated
                +"[retained-context] "+stamp+"[conceal-username] ON").getBytes(StandardCharsets.UTF_8);
        bytes.reset();
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        LogExport.writeExport(new ByteArrayInputStream(original),"session.txt",null,new DigestOutputStream(bytes,digest));
        if(!Arrays.equals(expected,bytes.toByteArray())||
                !Arrays.equals(digest.digest(),MessageDigest.getInstance("SHA-256").digest(expected)))
            throw new AssertionError("plain export content or digest");
        bytes.reset();
        LogExport.writeExport(new ByteArrayInputStream(original),"session.txt",json,bytes);
        try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            if(!"session.txt".equals(zip.getNextEntry().getName())||!Arrays.equals(zip.readAllBytes(),expected))
                throw new AssertionError("legacy label or damaged unrelated record in ZIP");
            if(!"settings.json".equals(zip.getNextEntry().getName())||!Arrays.equals(zip.readAllBytes(),json))
                throw new AssertionError("settings entry changed");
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
        System.out.println("PASS compact JSON escaping, ZIP log/settings byte-exact round trip and picked log kept across a restart");
    }
}
