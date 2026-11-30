package windowsfan.androiddev.playalertsecurity;
import android.content.Context;
import java.io.InputStream;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
public class LegacySslHelper {
    private static SSLSocketFactory customFactory;
    public static void habilitarCompatibilidadLollipop(Context context) {
        try {
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            Certificate ca;
            try (InputStream is = context.getResources().openRawResource(R.raw.isrgrootx1)) { ca = cf.generateCertificate(is); }
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            ks.setCertificateEntry("photon", ca);
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ks);
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, tmf.getTrustManagers(), null);
            customFactory = sc.getSocketFactory();
            // Solo aplicar por conexion
        } catch (Exception ignored) {}
    }
    public static void aplicar(java.net.URLConnection conn) {
        if (customFactory != null && conn instanceof HttpsURLConnection && conn.getURL().getHost().contains("komoot")) ((HttpsURLConnection) conn).setSSLSocketFactory(customFactory);
    }
}
