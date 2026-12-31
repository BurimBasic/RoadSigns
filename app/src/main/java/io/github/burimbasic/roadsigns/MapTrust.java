package io.github.burimbasic.roadsigns;

import java.io.InputStream;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/** Additional trust roots for the HTTPS map client on legacy Android. */
final class MapTrust {
    static X509TrustManager create(InputStream... certificatesToTrust) throws Exception {
        KeyStore roots = KeyStore.getInstance(KeyStore.getDefaultType());
        roots.load(null, null);
        CertificateFactory certificates = CertificateFactory.getInstance("X.509");
        for (int i = 0; i < certificatesToTrust.length; i++) {
            roots.setCertificateEntry("road-root-" + i, certificates.generateCertificate(certificatesToTrust[i]));
        }
        return combine(manager(null), manager(roots));
    }

    private static X509TrustManager manager(KeyStore roots) throws Exception {
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(roots);
        for (TrustManager candidate : factory.getTrustManagers()) {
            if (candidate instanceof X509TrustManager) return (X509TrustManager) candidate;
        }
        throw new CertificateException("No X.509 trust manager");
    }

    static X509TrustManager combine(X509TrustManager platform, X509TrustManager fallback) {
        return new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String authType)
                    throws CertificateException {
                platform.checkClientTrusted(chain, authType);
            }

            @Override public void checkServerTrusted(X509Certificate[] chain, String authType)
                    throws CertificateException {
                try {
                    platform.checkServerTrusted(chain, authType);
                } catch (CertificateException systemFailure) {
                    try {
                        fallback.checkServerTrusted(chain, authType);
                    } catch (CertificateException fallbackFailure) {
                        systemFailure.addSuppressed(fallbackFailure);
                        throw systemFailure;
                    }
                }
            }

            @Override public X509Certificate[] getAcceptedIssuers() {
                X509Certificate[] system = platform.getAcceptedIssuers();
                X509Certificate[] additional = fallback.getAcceptedIssuers();
                X509Certificate[] issuers = new X509Certificate[system.length + additional.length];
                System.arraycopy(system, 0, issuers, 0, system.length);
                System.arraycopy(additional, 0, issuers, system.length, additional.length);
                return issuers;
            }
        };
    }

    private MapTrust() {}
}
