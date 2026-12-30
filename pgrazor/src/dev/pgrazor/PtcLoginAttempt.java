package dev.pgrazor;

import java.net.URI;

/** Main-thread state for one sign-in dialog, including all navigations and delayed callbacks. */
final class PtcLoginAttempt {
    static final String ORIGIN = "https://access.pokemon.com";
    private boolean checking;
    private boolean stopped;

    static boolean trusted(String url) {
        if (url == null) return false;
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme())
                && "access.pokemon.com".equalsIgnoreCase(uri.getHost())
                && uri.getRawUserInfo() == null && (uri.getPort() == -1 || uri.getPort() == 443);
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    boolean beginCheck(String page) {
        if (stopped || checking || !trusted(page)) return false;
        checking = true;
        return true;
    }

    // Only a definite absence of the form permits another check. A lost callback may
    // mean the browser navigated during submission, so never replay that attempt.
    void formAbsent() { checking = false; }

    void stop() { stopped = true; }
}
