package dev.pgrazor;

import java.io.*;
import java.nio.file.Files;
import java.util.Arrays;

/** Exercise the real save path with a provider that may accept writes but store different bytes. */
public final class VerifiedExportTest {
    private enum Fault { NONE, DENIED, NO_STREAM, FULL, CLOSE, EMPTY, SHORT, CORRUPT, EXTRA, READ, PUBLISH }
    private static final byte[] DATA = new byte[20_000];

    private static final class Provider implements VerifiedExport.Destination {
        final Fault fault;
        byte[] stored;
        boolean published, discarded, denyCleanup;
        Provider(Fault fault) { this.fault = fault; }

        public OutputStream openWrite() {
            if (fault == Fault.DENIED) throw new SecurityException("Denied");
            if (fault == Fault.NO_STREAM) return null;
            return new FilterOutputStream(new ByteArrayOutputStream()) {
                public void write(byte[] data, int offset, int length) throws IOException {
                    if (fault == Fault.FULL) throw new IOException("Disk full");
                    out.write(data,offset,length);
                }
                public void close() throws IOException {
                    super.close();
                    if (fault == Fault.CLOSE) throw new IOException("Close failed");
                    stored=((ByteArrayOutputStream)out).toByteArray();
                    switch (fault) {
                        case EMPTY: stored=new byte[0]; break;
                        case SHORT: stored=Arrays.copyOf(stored,stored.length-1); break;
                        case EXTRA: stored=Arrays.copyOf(stored,stored.length+1); break;
                        case CORRUPT: stored[stored.length-1]^=1; break;
                    }
                }
            };
        }
        public InputStream openRead() {
            if (fault == Fault.READ) throw new SecurityException("Read denied");
            if (stored == null) throw new AssertionError("Reopened before close");
            return new ByteArrayInputStream(stored);
        }
        public void publish() throws IOException {
            if (fault == Fault.PUBLISH) throw new IOException("Publish failed");
            published=true;
        }
        public boolean discard() {
            if (denyCleanup) throw new SecurityException("Cannot delete placeholder");
            discarded=true;return true;
        }
    }

    public static void main(String[] args) throws Exception {
        new java.util.Random(42).nextBytes(DATA);
        for (Fault fault : Fault.values()) {
            Provider provider=new Provider(fault);
            provider.denyCleanup=fault==Fault.DENIED;
            try {
                long count=VerifiedExport.save(provider,out->{out.write(DATA[0]);out.write(DATA,1,DATA.length-1);});
                if (fault!=Fault.NONE || count!=DATA.length || !provider.published || provider.discarded
                        || !Arrays.equals(provider.stored,DATA)) throw new AssertionError(fault);
            } catch (IOException expected) {
                if (fault==Fault.NONE || provider.published) throw expected;
                if (provider.denyCleanup) {
                    if (!expected.getMessage().contains("incomplete") || !(expected.getCause() instanceof SecurityException))
                        throw new AssertionError("Permission failure or cleanup warning lost");
                } else if (!provider.discarded) throw new AssertionError(fault);
            }
        }
        Provider empty=new Provider(Fault.NONE);
        try { VerifiedExport.save(empty,out->{}); throw new AssertionError("Accepted empty source"); }
        catch (IOException expected) { if (!empty.discarded) throw expected; }

        File dir=Files.createTempDirectory("backup-test").toFile(), backup=new File(dir,"backup.json");
        try {
            VerifiedExport.save(VerifiedExport.local(backup),out->out.write(DATA));
            try {
                VerifiedExport.save(VerifiedExport.local(backup),out->{out.write(1);throw new IOException("Interrupted");});
                throw new AssertionError("Accepted failed replacement");
            } catch (IOException expected) {
                if (!Arrays.equals(Files.readAllBytes(backup.toPath()),DATA) || dir.list().length!=1)
                    throw new AssertionError("Existing backup damaged or temporary file left behind");
            }
            VerifiedExport.save(VerifiedExport.local(backup),out->out.write(123));
            if (backup.length()!=1) throw new AssertionError("Failed to replace backup");
        } finally { Files.deleteIfExists(backup.toPath()); Files.deleteIfExists(dir.toPath()); }
        System.out.println("PASS verified exports, provider failures, cleanup warnings and atomic replacement");
    }
}
