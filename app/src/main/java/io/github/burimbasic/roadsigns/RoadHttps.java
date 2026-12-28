package io.github.burimbasic.roadsigns;

import android.content.Context;
import android.os.Build;
import org.conscrypt.Conscrypt;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;

/** Shared legacy TLS configuration. Hostname checks stay with HTTPS. */
final class RoadHttps {
    static final String YANDEX_TRAFFIC_HOST = "export.yandex.ru";
    private static SSLSocketFactory legacy;
    private static SSLSocketFactory yandex;

    static synchronized void configure(Context app, HttpsURLConnection connection) throws Exception {
        if (YANDEX_TRAFFIC_HOST.equalsIgnoreCase(connection.getURL().getHost())) {
            if (yandex == null) {
                try (InputStream r46 = app.getResources().openRawResource(R.raw.globalsign_root_r46)) {
                    yandex = socketFactory(r46);
                }
            }
            connection.setSSLSocketFactory(yandex);
            return;
        }
        if (Build.VERSION.SDK_INT >= 21) return;
        if (legacy == null) {
            try (InputStream x1 = app.getResources().openRawResource(R.raw.isrg_root_x1);
                 InputStream x2 = app.getResources().openRawResource(R.raw.isrg_root_x2)) {
                legacy = socketFactory(x1, x2);
            }
        }
        connection.setSSLSocketFactory(legacy);
    }

    private static SSLSocketFactory socketFactory(InputStream... roots) throws Exception {
        boolean kitKat = Build.VERSION.SDK_INT < 21;
        boolean bundled = kitKat && Conscrypt.isAvailable();
        SSLContext tls = bundled ? SSLContext.getInstance("TLS", Conscrypt.newProvider())
                : SSLContext.getInstance(kitKat ? "TLSv1.2" : "TLS");
        tls.init(null, new TrustManager[]{MapTrust.create(roots)}, null);
        return kitKat && !bundled ? new KitKatTls(tls.getSocketFactory()) : tls.getSocketFactory();
    }

    private static final class KitKatTls extends SSLSocketFactory {
        private final SSLSocketFactory delegate;
        KitKatTls(SSLSocketFactory delegate) { this.delegate = delegate; }
        private Socket tls(Socket socket) {
            ((SSLSocket) socket).setEnabledProtocols(new String[]{"TLSv1.2"});
            return socket;
        }
        @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }
        @Override public Socket createSocket() throws IOException { return tls(delegate.createSocket()); }
        @Override public Socket createSocket(Socket s, String h, int p, boolean close) throws IOException { return tls(delegate.createSocket(s, h, p, close)); }
        @Override public Socket createSocket(String h, int p) throws IOException { return tls(delegate.createSocket(h, p)); }
        @Override public Socket createSocket(String h, int p, InetAddress a, int q) throws IOException { return tls(delegate.createSocket(h, p, a, q)); }
        @Override public Socket createSocket(InetAddress h, int p) throws IOException { return tls(delegate.createSocket(h, p)); }
        @Override public Socket createSocket(InetAddress h, int p, InetAddress a, int q) throws IOException { return tls(delegate.createSocket(h, p, a, q)); }
    }
    private RoadHttps() {}
}
