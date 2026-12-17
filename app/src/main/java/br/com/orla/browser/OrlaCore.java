package br.com.orla.browser;

import android.net.Uri;
import java.net.IDN;
import java.util.Locale;

/** JNI receives scalar decisions only. No contents, URLs, handles or key material. */
final class OrlaCore {
    static { System.loadLibrary("orla_core"); }
    static final int LOCATION=1, CAMERA=2, MIC=4, STORAGE=8, DRM=16;
    private OrlaCore() {}
    static native int authorize(int kind, int context, int blocked);
    static native int allowAddress(int flags, int port);
    static native int shouldSuspend(int protectedTab,long idleMs,int live,int pressure);

    static String origin(String value) {
        if (value == null || value.isEmpty()) return null;
        Uri u = Uri.parse(value);
        String scheme = u.getScheme();
        if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) return null;
        String authority = u.getEncodedAuthority();
        if (authority == null || authority.isEmpty()) return null;
        int flags = 1;
        for (int i=0; i<authority.length(); i++) {
            char c=authority.charAt(i);
            if (c=='@' || c=='%' || c=='\\' || c<=32 || c==127 || Character.getType(c)==Character.FORMAT)
                flags |= 4;
        }
        if (value.indexOf('\\')>=0 || value.indexOf('\n')>=0 || value.indexOf('\r')>=0 || value.indexOf('\t')>=0) flags |= 8;
        String host = authority;
        int port=-1;
        int separator = authority.lastIndexOf(':');
        try {
            if (separator > authority.lastIndexOf(']')) {
                String digits = authority.substring(separator+1);
                if (!digits.matches("[0-9]{1,5}")) return null;
                port = Integer.parseInt(digits);
                host = authority.substring(0,separator);
            }
            if (host.startsWith("[")) {
                // Parsing validates IPv6 syntax without resolving any host.
                host = new java.net.URI("https://"+host).getHost();
            } else {
                host = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES);
            }
        } catch (IllegalArgumentException | java.net.URISyntaxException ex) { return null; }
        if (host != null && !host.isEmpty() && host.length() <= 255 && !host.equals(".")) flags |= 2;
        if (allowAddress(flags, port) != 1) return null;
        boolean tls = "https".equalsIgnoreCase(scheme);
        return (tls ? "https://" : "http://") + host.toLowerCase(Locale.ROOT)
                + (port==-1 || port==(tls ? 443 : 80) ? "" : ":"+port);
    }
}
