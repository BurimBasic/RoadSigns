package io.github.burimbasic.roadsigns;

import java.io.FileInputStream;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import javax.net.ssl.X509TrustManager;

public final class MapTrustTest {
    private static X509TrustManager mock(boolean trusted, int[] calls) {
        return new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] c, String a)
                    throws CertificateException { throw new CertificateException("client rejected"); }
            @Override public void checkServerTrusted(X509Certificate[] c, String a)
                    throws CertificateException {
                calls[0]++;
                if (!trusted) throw new CertificateException("server rejected");
            }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
    }

    public static void main(String[] args) throws Exception {
        int[] primary = {0}, fallback = {0};
        MapTrust.combine(mock(true, primary), mock(false, fallback)).checkServerTrusted(null, "RSA");
        if (primary[0] != 1 || fallback[0] != 0) throw new AssertionError("Unexpected fallback");
        MapTrust.combine(mock(false, primary), mock(true, fallback)).checkServerTrusted(null, "RSA");
        if (primary[0] != 2 || fallback[0] != 1) throw new AssertionError("Fallback not tried");
        try {
            MapTrust.combine(mock(false, primary), mock(false, fallback)).checkServerTrusted(null, "RSA");
            throw new AssertionError("Unknown certificate was accepted");
        } catch (CertificateException expected) {
            if (expected.getSuppressed().length != 1) throw new AssertionError("Failure not preserved");
        }
        try (FileInputStream x1 = new FileInputStream("app/src/main/res/raw/isrg_root_x1.pem");
             FileInputStream x2 = new FileInputStream("app/src/main/res/raw/isrg_root_x2.pem")) {
            X509TrustManager real = MapTrust.create(x1, x2);
            if (real.getAcceptedIssuers().length < 2) throw new AssertionError("Bundled roots missing");
        }
        System.out.println("4 trust checks passed");
    }
}
