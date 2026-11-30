package windowsfan.androiddev.playalertsecurity;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import java.io.InputStream;
import java.security.MessageDigest;
public class IntegridadHelper {
    public static String verificarTodo(Context ctx) {
        try {
            try (InputStream is1 = ctx.getResources().openRawResource(R.raw.red_chile); InputStream is2 = ctx.getResources().openRawResource(R.raw.isrgrootx1)) {
                if (is1.available() < 100 || is2.available() < 100) return "Recursos danados o incompletos";
            }
            String sha = obtenerSha256Firma(ctx);
            if (sha == null || sha.isEmpty()) return "Firma de paquete invalida";
            android.util.Log.i("PlayAlertIntegridad", "SHA256_FIRMA=" + sha);
            return null;
        } catch (Exception e) { return "Error de integridad: " + e.getMessage(); }
    }
    public static String obtenerSha256Firma(Context ctx) {
        try {
            PackageManager pm = ctx.getPackageManager();
            Signature[] sigs;
            if (Build.VERSION.SDK_INT >= 28) {
                PackageInfo pi = pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
                sigs = pi.signingInfo != null ? pi.signingInfo.getApkContentsSigners() : null;
            } else {
                PackageInfo pi = pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNATURES);
                sigs = pi.signatures;
            }
            if (sigs == null || sigs.length == 0) return null;
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sigs[0].toByteArray());
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02X", b));
            return sb.toString();
        } catch (Exception e) { return null; }
    }
}
