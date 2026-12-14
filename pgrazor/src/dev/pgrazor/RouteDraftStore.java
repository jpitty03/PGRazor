package dev.pgrazor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.zip.CRC32;

/** One private working copy beside the account's saved GPX files. Called on the serial draft worker. */
final class RouteDraftStore {
    private static final int VERSION=2, MAX_BYTES=(18+3*GpxRoute.POINT_NAME_LIMIT)*GpxCodec.MAX_POINTS+3*GpxRoute.NAME_LIMIT+32;
    private final File file;
    private byte[] previous;
    private boolean loaded;

    RouteDraftStore(File directory){file=new File(directory,"draft.bin");}

    private byte[] read() throws IOException {
        if(!file.exists())return null;
        long size=file.length();
        if(size>MAX_BYTES)throw new IOException("Draft is too large.");
        byte[] bytes=new byte[(int)size];
        try(DataInputStream in=new DataInputStream(new FileInputStream(file))){
            in.readFully(bytes);
            if(in.read()!=-1)throw new IOException("Draft changed while reading.");
        }
        return bytes;
    }
    RouteDraft load() throws IOException {
        previous=read();
        loaded=true;
        if(previous==null)return RouteDraft.EMPTY;
        DataInputStream in=new DataInputStream(new ByteArrayInputStream(previous));
        CRC32 crc=new CRC32();
        if(previous.length<4)throw new IOException("Incomplete draft.");
        crc.update(previous,0,previous.length-4);
        int version=in.readInt();
        if(version!=1&&version!=VERSION)throw new IOException("Unknown draft format.");
        String name=in.readUTF();
        boolean imported=in.readBoolean(),loop=in.readBoolean();
        int count=in.readInt();
        if(count<1||count>GpxCodec.MAX_POINTS||in.available()<16*count+4)throw new IOException("Invalid stop count.");
        double[][] points=new double[count][2];
        for(double[] point:points){point[0]=in.readDouble();point[1]=in.readDouble();}
        String[] labels=null;
        if(version==VERSION){
            labels=new String[count];
            for(int i=0;i<count;i++){
                labels[i]=in.readUTF();
                if(labels[i].length()>GpxRoute.POINT_NAME_LIMIT)throw new IOException("Invalid stop label.");
            }
        }
        if(in.available()!=4||in.readInt()!=(int)crc.getValue())throw new IOException("Damaged draft.");
        try{return RouteDraft.from(new GpxRoute(name,points,labels),imported,loop);}
        catch(IllegalArgumentException error){throw new IOException("Invalid draft.",error);}
    }
    private byte[] encode(RouteDraft draft) throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        DataOutputStream out=new DataOutputStream(bytes);
        out.writeInt(VERSION);out.writeUTF(draft.name);
        out.writeBoolean(draft.imported);out.writeBoolean(draft.loop);out.writeInt(draft.size());
        for(int i=0;i<draft.size();i++){out.writeDouble(draft.lat(i));out.writeDouble(draft.lon(i));}
        for(int i=0;i<draft.size();i++)out.writeUTF(draft.label(i));
        CRC32 crc=new CRC32();crc.update(bytes.toByteArray());
        out.writeInt((int)crc.getValue());
        return bytes.toByteArray();
    }
    void save(RouteDraft draft) throws IOException {
        if(!loaded || !Arrays.equals(previous,read()))throw new IOException("Draft changed in another map.");
        if(draft.size()==0){
            if(file.exists()&&!file.delete())throw new IOException("Could not clear draft.");
            previous=null;return;
        }
        byte[] bytes=encode(draft);
        File dir=file.getParentFile();
        if(!dir.isDirectory()&&!dir.mkdirs()&&!dir.isDirectory())throw new IOException("Cannot open route folder.");
        File temp=File.createTempFile("draft",".tmp",dir);
        try{
            try(FileOutputStream out=new FileOutputStream(temp)){out.write(bytes);out.getFD().sync();}
            try{Files.move(temp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING);}
            catch(IOException error){throw new IOException("Cannot save draft.",error);}
            previous=bytes;
        }finally{temp.delete();}
    }
}
