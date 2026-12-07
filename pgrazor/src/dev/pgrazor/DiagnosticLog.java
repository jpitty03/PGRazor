package dev.pgrazor;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads current and legacy log records without decoding or rewriting unrelated bytes. */
final class DiagnosticLog {
    private DiagnosticLog() {}

    // Control.event uses an ISO timestamp, followed by the event kind in brackets.
    private static final Pattern LABEL_RECORD = Pattern.compile(
            "^(?:\\[retained-context\\] )?\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}"
            + "(?:Z|[+-]\\d{2}:\\d{2}) \\[(conceal-username(?:-text)?)\\] ");

    static void copyTail(File source, OutputStream destination, long limit) throws IOException {
        try (FileInputStream file = new FileInputStream(source)) {
            long start = Math.max(0, file.getChannel().size() - limit);
            if (start > 0) file.getChannel().position(start - 1);
            BufferedInputStream input = new BufferedInputStream(file);
            // Reading the preceding byte keeps a complete first row when the window is aligned.
            if (start > 0) {
                int c;
                do { c = input.read(); } while (c != '\n' && c != -1);
            }
            copyRecords(input, destination);
        }
    }

    static void copy(InputStream source, OutputStream destination) throws IOException {
        copyRecords(new BufferedInputStream(source), destination);
    }

    private static void copyRecords(BufferedInputStream input, OutputStream destination) throws IOException {
        BufferedOutputStream output = new BufferedOutputStream(destination);
        // The timestamp, optional retention marker, event name and toggle state fit in 96 bytes.
        byte[] head = new byte[96];
        int c = input.read();
        while (c != -1) {
            int length = 0;
            while (length < head.length && c != -1 && c != '\n' && c != '\r') {
                head[length++] = (byte)c;
                c = input.read();
            }
            String prefix = new String(head, 0, length, StandardCharsets.ISO_8859_1);
            Matcher event = LABEL_RECORD.matcher(prefix);
            boolean redact = event.find();
            if (redact) {
                output.write(head, 0, event.end());
                String state = "changed";
                if ("conceal-username".equals(event.group(1))) {
                    if (prefix.startsWith("ON", event.end())) state = "ON";
                    else if (prefix.startsWith("OFF", event.end())) state = "OFF";
                }
                output.write(state.getBytes(StandardCharsets.US_ASCII));
            } else {
                output.write(head, 0, length);
            }
            while (c != -1 && c != '\n' && c != '\r') {
                if (!redact) output.write(c);
                c = input.read();
            }
            while (c == '\n' || c == '\r') {
                output.write(c);
                c = input.read();
            }
        }
        output.flush();
    }
}
