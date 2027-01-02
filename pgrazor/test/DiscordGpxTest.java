package dev.pgrazor;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;

public final class DiscordGpxTest {
    private static final String LINK = "https://cdn.discordapp.com/attachments/123/456/Sendai%20tour.gpx?ex=123&hm=signature";
    private static byte[] data = "<gpx><wpt lat='38.26' lon='140.87'/></gpx>".getBytes(StandardCharsets.UTF_8);
    private static int response = 200;
    private static boolean closed;

    public static void main(String[] args) throws Exception {
        URI link = DiscordGpx.attachment(LINK);
        if (!LINK.equals(link.toString())) throw new AssertionError("Lost attachment signature");
        for (String invalid : new String[]{LINK.replace("https:", "http:"), LINK.replace(".com/", ".com.example/"),
                LINK.replace(".com/", ".com:8080/"), LINK.replace("//cdn", "//user@cdn"),
                LINK.replace(".gpx?", ".txt?"), LINK.replace("Sendai%20", "folder%2F"),
                "https://discord.com/channels/1/2/3"}) {
            try { DiscordGpx.attachment(invalid); throw new AssertionError("Invalid link accepted"); }
            catch (IOException expected) { }
        }
        URL.setURLStreamHandlerFactory(protocol -> !"https".equals(protocol) ? null : new URLStreamHandler() {
            @Override protected HttpURLConnection openConnection(URL url) {
                return new HttpURLConnection(url) {
                    public boolean usingProxy() { return false; }
                    public void connect() {}
                    public void disconnect() { closed = true; }
                    public int getResponseCode() {
                        if (getInstanceFollowRedirects() || getUseCaches()) throw new AssertionError("Unsafe download options");
                        return response;
                    }
                    public long getContentLengthLong() { return -1; }
                    public InputStream getInputStream() { return new ByteArrayInputStream(data); }
                };
            }
        });
        if (DiscordGpx.read(link,"Sendai").get(0).size() != 1 || !closed) throw new AssertionError("GPX import failed");
        for (int code : new int[]{302,403,404,429,500}) { response = code; rejectDownload(link); }
        response = 200;
        data = new byte[GpxCodec.MAX_BYTES + 1];
        rejectDownload(link);
        data = "not a GPX".getBytes(StandardCharsets.UTF_8);
        rejectDownload(link);
        System.out.println("PASS: Discord signed GPX link, host restrictions, valid import, redirect, expired link, rate limit, size cap and invalid file");
    }
    private static void rejectDownload(URI link) {
        closed = false;
        try { DiscordGpx.read(link,"Sendai"); throw new AssertionError("Invalid response accepted"); }
        catch (IOException expected) { if (!closed) throw new AssertionError("Connection left open"); }
    }
}
