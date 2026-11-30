package windowsfan.androiddev.playalertsecurity;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.view.View;
import android.widget.TextView;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.TilesOverlay;

public class ProgresoManager {
    private final SharedPreferences prefs;
    private GeoPoint ultimoPuntoGps = null;

    public ProgresoManager(Context ctx) {
        prefs = ctx.getSharedPreferences("playalert_progreso", Context.MODE_PRIVATE);
        prefs.edit().putInt("usos", prefs.getInt("usos", 0) + 1).apply();
    }

    public int getUsos() { return prefs.getInt("usos", 1); }
    public float getKmRecorridos() { return prefs.getFloat("km", 0f); }
    public int getSkinActiva() { return prefs.getInt("skin", 0); }
    public void setSkinActiva(int idx) { prefs.edit().putInt("skin", idx).apply(); }

    public String registrarMovimientoGps(GeoPoint actual) {
        if (actual == null) return null;
        if (ultimoPuntoGps != null) {
            float[] res = new float[1];
            Location.distanceBetween(ultimoPuntoGps.getLatitude(), ultimoPuntoGps.getLongitude(),
                    actual.getLatitude(), actual.getLongitude(), res);
            if (res[0] > 5f && res[0] < 50000f) {
                prefs.edit().putFloat("km", getKmRecorridos() + (res[0] / 1000f)).apply();
            }
        }
        ultimoPuntoGps = actual;
        return verificarNuevoLogro();
    }

    public String sumarKmCompletados(double kmExtra) {
        if (kmExtra > 0) {
            prefs.edit().putFloat("km", getKmRecorridos() + (float) kmExtra).apply();
        }
        return verificarNuevoLogro();
    }

    public String verificarNuevoLogro() {
        String[] metas = {"", "30 km o 5 usos", "80 km o 15 usos", "300 km o 30 usos"};
        String[] nombres = {"Cian Clasico", "Esmeralda Urbano", "Ambar Ruta 5", "Cyber Nocturno"};
        for (int i = 1; i <= 3; i++) {
            if (estaDesbloqueada(i) && !prefs.getBoolean("notificado_" + i, false)) {
                prefs.edit().putBoolean("notificado_" + i, true).apply();
                return "Cumpliste " + metas[i] + ": Skin " + nombres[i] + " recibida";
            }
        }
        return null;
    }

    public boolean estaDesbloqueada(int skinIdx) {
        float km = getKmRecorridos(); int usos = getUsos();
        if (skinIdx == 0) return true;
        if (skinIdx == 1) return km >= 30f || usos >= 5;
        if (skinIdx == 2) return km >= 80f || usos >= 15;
        if (skinIdx == 3) return km >= 300f || usos >= 30;
        return false;
    }

    public void aplicarSkin(View topBar, View bottomPanel, TextView titulo, MapView mapView) {
        int skin = getSkinActiva();
        int bgColor = 0xE8101622, strokeColor = 0x6638BDF8, titleColor = 0xFFFFFFFF;
        boolean mapaOscuro = false;
        if (skin == 1) { bgColor = 0xEB06201A; strokeColor = 0xAA10B981; titleColor = 0xFF34D399; }
        else if (skin == 2) { bgColor = 0xEB231706; strokeColor = 0xAAF59E0B; titleColor = 0xFFFBBF24; }
        else if (skin == 3) { bgColor = 0xEE160B28; strokeColor = 0xCCA855F7; titleColor = 0xFFE879F9; mapaOscuro = true; }

        for (View panel : new View[]{topBar, bottomPanel}) {
            GradientDrawable gd = new GradientDrawable();
            gd.setColor(bgColor); gd.setCornerRadius(48f); gd.setStroke(4, strokeColor);
            panel.setBackground(gd);
        }
        titulo.setTextColor(titleColor);
        mapView.getOverlayManager().getTilesOverlay().setColorFilter(mapaOscuro ? TilesOverlay.INVERT_COLORS : null);
        mapView.invalidate();
    }
}
