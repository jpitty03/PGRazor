package dev.pgrazor;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;

/** A user-selected attachment; the Discord signature stays in memory only for this request. */
final class DiscordGpx {
    static URI attachment(String text) throws IOException {
        URI uri;
        try { uri = new URI(text.trim()); }
        catch (URISyntaxException e) { throw new IOException("Paste the link to the GPX attachment."); }
        String path = uri.getPath();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null ||
                uri.getPort() != -1 || uri.getFragment() != null ||
                !("cdn.discordapp.com".equalsIgnoreCase(uri.getHost()) || "media.discordapp.net".equalsIgnoreCase(uri.getHost())) ||
                path == null || !path.matches("/attachments/[0-9]+/[0-9]+/[^/\\\\\\p{Cntrl}]+") ||
                !path.toLowerCase(Locale.ROOT).endsWith(".gpx"))
            throw new IOException("Copy the .gpx attachment link from Discord. A message link opens the conversation.");
        return uri;
    }

    static List<GpxRoute> read(URI uri, String name) throws IOException {
        HttpURLConnection http = (HttpURLConnection)uri.toURL().openConnection();
        try {
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setConnectTimeout(10000);
            http.setReadTimeout(15000);
            int status = http.getResponseCode();
            if (status == 403 || status == 404)
                throw new IOException("This attachment expired or was removed. Copy a fresh attachment link from Discord.");
            if (status != 200) throw new IOException("Discord could not deliver the attachment (HTTP " + status + ").");
            if (http.getContentLengthLong() > GpxCodec.MAX_BYTES) throw new IOException("The GPX attachment exceeds 2 MB.");
            try (InputStream in = http.getInputStream()) { return GpxCodec.read(in, name); }
        } finally { http.disconnect(); }
    }
}
