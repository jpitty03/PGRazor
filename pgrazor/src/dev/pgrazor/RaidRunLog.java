package dev.pgrazor;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONObject;

/** The latest multi-account raid run, independent of process log rotation. One bounded file
 * per account slot. No trainer names, account IDs, target coordinates or session tokens. */
final class RaidRunLog {
    private static final int MAX_BYTES = 64 * 1024;
    private final File directory;
    private final String header;
    private final int count;
    private String previous = "";
    private int previousSlot = -1;

    RaidRunLog(File directory, long started, int count) {
        this.directory = directory;
        this.count = Math.min(count, AccountProfileStore.MAX_PROFILES);
        header = "Multi-account Auto-Raid started at " + started + " (epoch ms), accounts " + count + "\n";
    }

    private File file(int slot) { return new File(directory, "multi-raid-" + (slot + 1) + ".log"); }

    synchronized void event(int slot, JSONObject event) {
        String phase = event.optString("phase", "");
        StringBuilder line = new StringBuilder(phase);
        for (String key : new String[]{"outcome", "completed", "throw", "status", "bonusBallsRemaining", "selected"}) {
            String value = event.optString(key, "");
            if (!value.isEmpty()) line.append(' ').append(key).append('=').append(value);
        }
        if ("error".equals(phase) || "stopped".equals(phase) || "done".equals(phase) || "catching".equals(phase))
            line.append(' ').append(event.optString("message", ""));
        // Skip repeated status heartbeats while waiting for a lobby, battle or UI.
        String detail = line.toString();
        if (slot != previousSlot || !detail.equals(previous)) append(slot, detail);
        previousSlot = slot;
        previous = detail;
    }

    synchronized void append(int slot, String detail) {
        if (slot < 0 || slot >= count) return;
        if (detail.length() > 1024) detail = detail.substring(0, 1024);
        File file = file(slot);
        try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
            if (!matches(out)) {
                out.setLength(0);
                out.write(header.getBytes(StandardCharsets.UTF_8));
            }
            byte[] line = (System.currentTimeMillis() + " " + detail + "\n").getBytes(StandardCharsets.UTF_8);
            if (out.length() + line.length > MAX_BYTES) {
                // Keep the most recent complete lines, including the eventual terminal state.
                byte[] tail = new byte[MAX_BYTES / 2];
                out.seek(out.length() - tail.length);
                out.readFully(tail);
                int offset = 0;
                while (offset < tail.length && tail[offset++] != '\n') {}
                out.setLength(0);
                out.write((header + "[earlier events trimmed]\n").getBytes(StandardCharsets.UTF_8));
                out.write(tail, offset, tail.length - offset);
            }
            out.seek(out.length());
            out.write(line);
        } catch (IOException | SecurityException ignored) {
            // Logging must never interrupt a raid or account switch.
        }
    }

    private boolean matches(RandomAccessFile input) throws IOException {
        return input.length() > 0 && header.equals(input.readLine() + "\n");
    }

    // Release the log lock before writing to a potentially slow document provider.
    private synchronized byte[] snapshot(int slot) {
        try (RandomAccessFile in = new RandomAccessFile(file(slot), "r")) {
            if (in.length() > MAX_BYTES || !matches(in)) return null;
            byte[] data = new byte[(int) in.length()];
            in.seek(0);
            in.readFully(data);
            return data;
        } catch (IOException | SecurityException unavailable) {
            return null; // An unvisited or unreadable slot must not prevent the main export.
        }
    }

    void addTo(ZipOutputStream zip) throws IOException {
        for (int i = 0; i < count; i++) {
            byte[] data = snapshot(i);
            if (data == null) continue;
            zip.putNextEntry(new ZipEntry("multi-raid/account-" + (i + 1) + ".txt"));
            zip.write(data);
            zip.closeEntry();
        }
    }
}
