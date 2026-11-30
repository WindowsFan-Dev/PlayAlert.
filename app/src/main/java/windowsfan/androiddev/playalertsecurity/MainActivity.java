package windowsfan.androiddev.playalertsecurity;

import android.Manifest;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.json.JSONArray;
import org.json.JSONObject;
import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider;
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private static final String FIREBASE_DB_URL = "https" + "://playalert-chile-default-rtdb.firebaseio.com/alertas.json";

    private static class Estacion {
        final String nombre;
        final double lat;
        final double lon;
        Estacion(String n, double lat, double lon) { this.nombre = n; this.lat = lat; this.lon = lon; }
        @Override public String toString() { return nombre; }
    }

    private MapView mapView;
    private MyLocationNewOverlay locationOverlay;
    private TextView txtEstadoVivo;
    private TextView txtContadorAlertas;
    private TextView txtInfoRuta;
    private TextView txtBannerLogro;
    private View panelRutaActiva;
    private Button btnEmpezarRuta;
    private boolean navegandoActivo = false;
    private double kmRutaPendiente = 0.0;
    private EditText etDestino;
    private ProgresoManager progreso;
    private GeoPoint destinoRutaActual = null;
    private long inicioRutaMs = 0;

    private boolean traficoActivo = true;
    private Polyline rutaNavegacionActual = null;
    private Marker marcadorDestinoActual = null;

    private final List<Polyline> lineasTrafico = new ArrayList<>();
    private final List<Marker> marcadoresEnVivo = new ArrayList<>();
    private final List<Estacion> listaMetro = new ArrayList<>();
    private final List<Estacion> listaEFE = new ArrayList<>();

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final ActivityResultLauncher<String[]> permisoUbicacionLauncher =
        registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
            Boolean fine = result.getOrDefault(Manifest.permission.ACCESS_FINE_LOCATION, false);
            Boolean coarse = result.getOrDefault(Manifest.permission.ACCESS_COARSE_LOCATION, false);
            if (Boolean.TRUE.equals(fine) || Boolean.TRUE.equals(coarse)) activarGpsReal();
        });

    private final Runnable refrescoPeriodico = new Runnable() {
        @Override public void run() {
            sincronizarAlertasReales();
            mainHandler.postDelayed(this, 10000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        System.setProperty("java.net.preferIPv4Stack", "true");
        LegacySslHelper.habilitarCompatibilidadLollipop(this);
        String errIntegridad = IntegridadHelper.verificarTodo(this);
        if (errIntegridad != null) { new AlertDialog.Builder(this).setTitle("Integridad comprometida").setMessage(errIntegridad + ". Reinstala PlayAlert desde la fuente oficial.").setCancelable(false).setPositiveButton("Salir", (d, w) -> finish()).show(); return; }

        File basePath = new File(getCacheDir(), "osmdroid");
        File tileCache = new File(basePath, "tiles_v2");
        basePath.mkdirs();
        tileCache.mkdirs();
        Configuration.getInstance().setOsmdroidBasePath(basePath);
        Configuration.getInstance().setOsmdroidTileCache(tileCache);
        Configuration.getInstance().setUserAgentValue("PlayAlertChileApp/1.0 (contact: windowsfan.dev@github.com)");

        setContentView(R.layout.activity_main);
        cargarCatalogoTransporte();

        View hudOverlay = findViewById(R.id.hudOverlay);
        ViewCompat.setOnApplyWindowInsetsListener(hudOverlay, (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            int pad = (int) (14 * getResources().getDisplayMetrics().density);
            v.setPadding(insets.left + pad, insets.top + pad, insets.right + pad, insets.bottom + pad);
            return WindowInsetsCompat.CONSUMED;
        });

        mapView = findViewById(R.id.mapView);
        txtEstadoVivo = findViewById(R.id.txtEstadoVivo);
        txtContadorAlertas = findViewById(R.id.txtContadorAlertas);
        txtInfoRuta = findViewById(R.id.txtInfoRuta);
        txtBannerLogro = findViewById(R.id.txtBannerLogro);
        panelRutaActiva = findViewById(R.id.panelRutaActiva);
        btnEmpezarRuta = findViewById(R.id.btnEmpezarRuta);
        etDestino = findViewById(R.id.etDestino);

        mapView.setTileSource(TileSourceFactory.MAPNIK);
        mapView.setMultiTouchControls(true);
        mapView.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);

        GeoPoint quintaNormal = new GeoPoint(-33.4408, -70.6806);
        mapView.getController().setZoom(14.5);
        mapView.getController().setCenter(quintaNormal);

        dibujarCapaTrafico();
        verificarPermisoGps();

        Button btnTrafico = findViewById(R.id.btnToggleTrafico);
        btnTrafico.setOnClickListener(v -> {
            traficoActivo = !traficoActivo;
            btnTrafico.setText(traficoActivo ? "Trafico: ON" : "Trafico: OFF");
            btnTrafico.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                    traficoActivo ? 0xFFEF4444 : 0xFF475569));
            for (Polyline linea : lineasTrafico) linea.setVisible(traficoActivo);
            mapView.invalidate();
        });

        findViewById(R.id.btnBuscarRuta).setOnClickListener(v -> buscarDestinoYCalcularRuta());
        etDestino.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { buscarDestinoYCalcularRuta(); return true; }
            return false;
        });

        txtContadorAlertas.setOnClickListener(v -> {
            if (locationOverlay != null && locationOverlay.getMyLocation() != null) {
                mapView.getController().animateTo(locationOverlay.getMyLocation());
                mapView.getController().setZoom(16.0);
                Toast.makeText(this, "Centrado en tu GPS real", Toast.LENGTH_SHORT).show();
            } else verificarPermisoGps();
        });

        findViewById(R.id.btnReportarMetro).setOnClickListener(v -> {
            String[] problemas = {"Estacion cerrada / acceso restringido", "Retraso en frecuencia de trenes", "Anden colapsado / alta aglomeracion", "Corte de servicio / falla tecnica"};
            abrirSelectorBuscable("Metro de Santiago (" + listaMetro.size() + " estaciones)", listaMetro, problemas);
        });

        findViewById(R.id.btnReportarEFE).setOnClickListener(v -> {
            String[] problemas = {"Demora en salida del tren", "Cruce ferroviario bloqueado / incidente", "Alta congestion en estacion", "Servicio normalizado"};
            abrirSelectorBuscable("EFE Trenes de Chile (" + listaEFE.size() + " estaciones)", listaEFE, problemas);
        });

        progreso = new ProgresoManager(this);
        View topBar = findViewById(R.id.topBar);
        View bottomPanel = findViewById(R.id.bottomPanel);
        TextView txtTituloApp = findViewById(R.id.txtTituloApp);
        progreso.aplicarSkin(topBar, bottomPanel, txtTituloApp, mapView); topBar.invalidate(); bottomPanel.invalidate();
        String logroIni = progreso.verificarNuevoLogro();
        if (logroIni != null) { txtBannerLogro.setText(logroIni); txtBannerLogro.setVisibility(View.VISIBLE); }


        View splash = findViewById(R.id.splashOverlay);
        View logo = findViewById(R.id.imgSplashLogo);
        logo.setScaleX(0.55f); logo.setScaleY(0.55f);
        logo.animate().scaleX(1.05f).scaleY(1.05f).setDuration(750).withEndAction(() ->
            splash.animate().alpha(0f).setDuration(450).withEndAction(() -> splash.setVisibility(View.GONE)).start()
        ).start();

        findViewById(R.id.btnLogrosSkins).setOnClickListener(v -> {
            String[] opciones = {
                (progreso.estaDesbloqueada(0) ? "[OK] " : "[BLOQ] ") + "Cian Clasico (Inicial)",
                (progreso.estaDesbloqueada(1) ? "[OK] " : "[BLOQ] ") + "Esmeralda Urbano (30 km o 5 usos)",
                (progreso.estaDesbloqueada(2) ? "[OK] " : "[BLOQ] ") + "Ambar Ruta 5 (80 km o 15 usos)",
                (progreso.estaDesbloqueada(3) ? "[OK] " : "[BLOQ] ") + "Cyber Nocturno + Mapa Oscuro (300 km o 30 usos)"
            };
            new AlertDialog.Builder(this)
                .setTitle(String.format(Locale.US, "Logros: %.1f km • %d usos", progreso.getKmRecorridos(), progreso.getUsos()))
                .setItems(opciones, (d, which) -> {
                    if (progreso.estaDesbloqueada(which)) {
                        progreso.setSkinActiva(which);
                        progreso.aplicarSkin(topBar, bottomPanel, txtTituloApp, mapView); topBar.invalidate(); bottomPanel.invalidate();
        String logroInicial = progreso.verificarNuevoLogro();
        if (logroInicial != null) { txtBannerLogro.setText(logroInicial); txtBannerLogro.setVisibility(View.VISIBLE); }
                        Toast.makeText(this, "Skin equipada!", Toast.LENGTH_SHORT).show();
                    } else Toast.makeText(this, "Sigue usando la app o recorriendo km", Toast.LENGTH_SHORT).show();
                }).setNeutralButton("Llamar 133", (d, w) -> startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:133"))))
                    .setNegativeButton("Cerrar", null).show();
        });

        findViewById(R.id.btnReportarUnificado).setOnClickListener(v -> {
            GeoPoint punto = (locationOverlay != null && locationOverlay.getMyLocation() != null) ? locationOverlay.getMyLocation() : (GeoPoint) mapView.getMapCenter();
            String[] categorias = {"Taco / Congestion vehicular", "Choque / Accidente de transito", "Arbol caido / Via bloqueada", "Perro / Mascota perdida", "Ruidos molestos en el sector", "Corte de luz o agua", "Persona extraviada / Ayuda vecinal", "Emergencia grave / Riesgo de seguridad"};
            new AlertDialog.Builder(this).setTitle("Reportar en PlayAlert").setItems(categorias, (d, which) -> {
                String catElegida = categorias[which];
                String[] lugares = {"En mi ubicacion actual (GPS)", "En el centro del mapa", "Escribir calle o interseccion..."};
                new AlertDialog.Builder(this).setTitle("Donde ocurre?").setItems(lugares, (dl, wl) -> {
                    android.widget.LinearLayout box = new android.widget.LinearLayout(this);
                    box.setOrientation(android.widget.LinearLayout.VERTICAL);
                    box.setPadding(40, 20, 40, 10);
                    EditText inLugar = new EditText(this);
                    inLugar.setHint("Ej: Matucana con San Pablo, Quinta Normal");
                    if (wl == 2) box.addView(inLugar);
                    EditText input = new EditText(this);
                    input.setHint("Agrega detalles (opcional)...");
                    box.addView(input);
                    new AlertDialog.Builder(this).setTitle(catElegida).setView(box).setPositiveButton("Publicar", (d2, w) -> {
                        String desc = input.getText().toString().trim();
                        String descFinal = desc.isEmpty() ? "Reporte en vivo en el sector" : desc;
                        if (wl == 1) { GeoPoint cMap = (GeoPoint) mapView.getMapCenter(); publicarAlertaNube(cMap, catElegida, descFinal); sugerirEntidadEmergencia(catElegida); }
                        else if (wl == 2 && !inLugar.getText().toString().trim().isEmpty()) { publicarEnCalleBuscada(inLugar.getText().toString().trim(), catElegida, descFinal); }
                        else { publicarAlertaNube(punto, catElegida, descFinal); sugerirEntidadEmergencia(catElegida); }
                    }).setNegativeButton("Cancelar", null).show();
                }).show();
            }).show();
        });

        mainHandler.post(refrescoPeriodico);
    }

    private void cargarCatalogoTransporte() {
        try {
            InputStream is = getResources().openRawResource(R.raw.red_chile);
            BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(); String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            reader.close();
            JSONObject root = new JSONObject(sb.toString());
            JSONArray arrMetro = root.getJSONArray("metro");
            for (int i = 0; i < arrMetro.length(); i++) {
                JSONObject o = arrMetro.getJSONObject(i);
                listaMetro.add(new Estacion(o.getString("n"), o.getDouble("lat"), o.getDouble("lon")));
            }
            JSONArray arrEfe = root.getJSONArray("efe");
            for (int i = 0; i < arrEfe.length(); i++) {
                JSONObject o = arrEfe.getJSONObject(i);
                listaEFE.add(new Estacion(o.getString("n"), o.getDouble("lat"), o.getDouble("lon")));
            }
        } catch (Exception e) {
            listaMetro.add(new Estacion("L5 - Quinta Normal", -33.4408, -70.6806));
            listaEFE.add(new Estacion("EFE Nos - Estacion Central", -33.4522, -70.6795));
        }
    }

    private void abrirSelectorBuscable(String titulo, List<Estacion> estaciones, String[] problemas) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL); layout.setPadding(36, 24, 36, 12);
        EditText buscador = new EditText(this);
        buscador.setHint("Escribe linea o estacion (ej: L5, L7, Quinta, Nos)...");
        layout.addView(buscador);
        ListView listView = new ListView(this);
        ArrayAdapter<Estacion> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>(estaciones));
        listView.setAdapter(adapter); layout.addView(listView);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(titulo).setView(layout).setNegativeButton("Cancelar", null).create();
        buscador.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { adapter.getFilter().filter(s); }
            @Override public void afterTextChanged(Editable s) {}
        });
        listView.setOnItemClickListener((parent, view, position, id) -> {
            Estacion est = adapter.getItem(position); dialog.dismiss();
            if (est != null) {
                new AlertDialog.Builder(this).setTitle("Que ocurre en " + est.nombre + "?")
                    .setItems(problemas, (d2, idxProb) -> publicarAlertaNube(new GeoPoint(est.lat, est.lon), est.nombre, problemas[idxProb])).show();
            }
        });
        dialog.show();
    }

    private void buscarDestinoYCalcularRuta() {
        String query = etDestino.getText().toString().trim();
        if (query.isEmpty()) { Toast.makeText(this, "Escribe un destino primero", Toast.LENGTH_SHORT).show(); return; }
        if (panelRutaActiva != null) panelRutaActiva.setVisibility(View.VISIBLE);
        txtInfoRuta.setVisibility(View.VISIBLE);
        txtInfoRuta.setText("Buscando coincidencias para " + query + "...");
        GeoPoint origen = (locationOverlay != null && locationOverlay.getMyLocation() != null) ? locationOverlay.getMyLocation() : (GeoPoint) mapView.getMapCenter();
        executor.execute(() -> {
            try {
                String encoded = URLEncoder.encode(query + " Chile", "UTF-8");
                URL geoUrl = new URL("https" + "://photon.komoot.io/api/?q=" + URLEncoder.encode(etDestino.getText().toString().trim() + ", Chile", "UTF-8") + "&limit=5&lat=-33.4489&lon=-70.6693");
                HttpURLConnection geoConn = (HttpURLConnection) geoUrl.openConnection();
                LegacySslHelper.aplicar(geoConn);
                geoConn.setConnectTimeout(10000); geoConn.setReadTimeout(10000);
                geoConn.setRequestProperty("User-Agent", "PlayAlertChileApp/1.0");
                BufferedReader br = new BufferedReader(new InputStreamReader(geoConn.getInputStream(), StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder(); String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close(); geoConn.disconnect();

                JSONArray features = new JSONObject(sb.toString()).getJSONArray("features");
                if (features.length() == 0) { mainHandler.post(() -> txtInfoRuta.setText("Sin resultados para: " + query)); return; }

                List<String> etiquetas = new ArrayList<>();
                List<GeoPoint> puntos = new ArrayList<>();
                List<String> nombresCortos = new ArrayList<>();

                for (int i = 0; i < features.length(); i++) {
                    JSONObject feat = features.getJSONObject(i);
                    JSONArray gCoords = feat.getJSONObject("geometry").getJSONArray("coordinates");
                    double dLon = gCoords.getDouble(0), dLat = gCoords.getDouble(1);
                    JSONObject props = feat.getJSONObject("properties");
                    String nom = props.optString("name", query);
                    String ciudad = props.optString("city", props.optString("town", props.optString("village", "")));
                    String estado = props.optString("state", "");
                    String sub = (ciudad.isEmpty() ? "" : ciudad + ", ") + estado;
                    etiquetas.add(sub.isEmpty() ? nom : nom + "\n(" + sub + ")");
                    nombresCortos.add(nom);
                    puntos.add(new GeoPoint(dLat, dLon));
                }

                mainHandler.post(() -> {
                    txtInfoRuta.setVisibility(View.GONE);
                    new AlertDialog.Builder(this)
                        .setTitle("Elige tu destino (" + etiquetas.size() + " resultados)")
                        .setItems(etiquetas.toArray(new String[0]), (d, which) ->
                            calcularRutaHacia(origen, puntos.get(which), nombresCortos.get(which)))
                        .setNegativeButton("Cancelar", null)
                        .show();
                });
            } catch (Exception e) {
                mainHandler.post(() -> txtInfoRuta.setText("Error: " + e.getMessage()));
            }
        });
    }

    private void calcularRutaHacia(GeoPoint origen, GeoPoint destino, String displayName) {
        if (panelRutaActiva != null) panelRutaActiva.setVisibility(View.VISIBLE);
        txtInfoRuta.setVisibility(View.VISIBLE);
        txtInfoRuta.setText("Trazando ruta hacia " + displayName + "...");
        executor.execute(() -> {
            try {
                String line;
                String routeUrlStr = String.format(Locale.US, "https://openstreetmap.de" + "/routed-car/route/v1/driving/%f,%f;%f,%f?overview=simplified&geometries=geojson",
                        origen.getLongitude(), origen.getLatitude(), destino.getLongitude(), destino.getLatitude());
                HttpURLConnection routeConn = (HttpURLConnection) new URL(routeUrlStr).openConnection();
                routeConn.setConnectTimeout(6000); routeConn.setReadTimeout(6000);
                routeConn.setRequestProperty("User-Agent", "PlayAlertChileApp/1.0");
                BufferedReader rbr = new BufferedReader(new InputStreamReader(routeConn.getInputStream(), StandardCharsets.UTF_8));
                StringBuilder rsb = new StringBuilder();
                while ((line = rbr.readLine()) != null) rsb.append(line);
                rbr.close(); routeConn.disconnect();

                JSONObject route0 = new JSONObject(rsb.toString()).getJSONArray("routes").getJSONObject(0);
                double distanciaKm = route0.getDouble("distance") / 1000.0;
                int duracionMin = Math.max(1, (int) Math.round(route0.getDouble("duration") / 60.0));
                JSONArray coords = route0.getJSONObject("geometry").getJSONArray("coordinates");
                List<GeoPoint> puntosRuta = new ArrayList<>();
                for (int i = 0; i < coords.length(); i++) {
                    JSONArray pt = coords.getJSONArray(i);
                    puntosRuta.add(new GeoPoint(pt.getDouble(1), pt.getDouble(0)));
                }
                mainHandler.post(() -> dibujarRutaNavegacion(origen, destino, displayName, distanciaKm, duracionMin, puntosRuta));
            } catch (Exception e) {
                float[] distRes = new float[1];
                android.location.Location.distanceBetween(origen.getLatitude(), origen.getLongitude(), destino.getLatitude(), destino.getLongitude(), distRes);
                double kmDirecto = (distRes[0] / 1000.0) * 1.18;
                int minDirecto = Math.max(1, (int) Math.round((kmDirecto / 75.0) * 60.0));
                List<GeoPoint> lineaDirecta = new ArrayList<>();
                lineaDirecta.add(origen);
                lineaDirecta.add(destino);
                mainHandler.post(() -> dibujarRutaNavegacion(origen, destino, displayName + " (Ruta Directa)", kmDirecto, minDirecto, lineaDirecta));
            }
        });
    }

    private void dibujarRutaNavegacion(GeoPoint origen, GeoPoint destino, String nombreDestino, double km, int min, List<GeoPoint> puntos) {
        if (rutaNavegacionActual != null) mapView.getOverlays().remove(rutaNavegacionActual);
        if (marcadorDestinoActual != null) mapView.getOverlays().remove(marcadorDestinoActual);
        rutaNavegacionActual = new Polyline(); rutaNavegacionActual.setPoints(puntos);
        rutaNavegacionActual.getOutlinePaint().setColor(0xDD0284C7); rutaNavegacionActual.getOutlinePaint().setStrokeWidth(14f);
        mapView.getOverlays().add(rutaNavegacionActual);

        marcadorDestinoActual = new Marker(mapView); marcadorDestinoActual.setPosition(destino);
        marcadorDestinoActual.setTitle("Destino: " + nombreDestino);
        marcadorDestinoActual.setSnippet(String.format(Locale.US, "%.1f km • %d min aprox.", km, min));
        marcadorDestinoActual.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        mapView.getOverlays().add(marcadorDestinoActual); marcadorDestinoActual.showInfoWindow();

        kmRutaPendiente = km;
            destinoRutaActual = destino;
        navegandoActivo = false;
        if (panelRutaActiva != null) panelRutaActiva.setVisibility(View.VISIBLE);
        if (panelRutaActiva != null) panelRutaActiva.setVisibility(View.VISIBLE);
        txtInfoRuta.setVisibility(View.VISIBLE);
        txtInfoRuta.setText(String.format(Locale.US, "%s: %.1f km (%d min)", nombreDestino, km, min));
        btnEmpezarRuta.setText("Empezar");
        btnEmpezarRuta.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF10B981));

        btnEmpezarRuta.setOnClickListener(v -> {
            if (!navegandoActivo) {
                navegandoActivo = true;
                btnEmpezarRuta.setText("Llegue");
                btnEmpezarRuta.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFF59E0B));
                mapView.getController().animateTo(origen);
                mapView.getController().setZoom(16.8);
                if (locationOverlay != null) locationOverlay.enableFollowLocation();
                Toast.makeText(this, "Recorrido iniciado! Sumando km...", Toast.LENGTH_SHORT).show();
            } else {
                navegandoActivo = false;
                GeoPoint posActual = (locationOverlay != null) ? locationOverlay.getMyLocation() : null;
                long segs = (System.currentTimeMillis() - inicioRutaMs) / 1000;
                if (segs < 15) { android.widget.Toast.makeText(this, "Viaje muy corto para validar llegada", android.widget.Toast.LENGTH_SHORT).show(); return; }
                if (posActual != null && destinoRutaActual != null && posActual.distanceToAsDouble(destinoRutaActual) > 500.0) { double faltaKm = posActual.distanceToAsDouble(destinoRutaActual) / 1000.0; android.widget.Toast.makeText(this, String.format("Aun estas a %.1f km del destino", faltaKm), android.widget.Toast.LENGTH_LONG).show(); return; }
                String logro = progreso.sumarKmCompletados(kmRutaPendiente);
                if (rutaNavegacionActual != null) mapView.getOverlays().remove(rutaNavegacionActual);
                if (marcadorDestinoActual != null) mapView.getOverlays().remove(marcadorDestinoActual);
                if (panelRutaActiva != null) panelRutaActiva.setVisibility(View.GONE);
                mapView.invalidate();
                Toast.makeText(this, String.format(Locale.US, "Recorrido completado (+%.1f km)", kmRutaPendiente), Toast.LENGTH_SHORT).show();
                if (logro != null) {
                    txtBannerLogro.setText(logro);
                    txtBannerLogro.setVisibility(View.VISIBLE);
                }
            }
        });

        try {
            if (puntos.size() >= 2) {
                if (locationOverlay != null) locationOverlay.disableFollowLocation(); if (km < 30.0) { mapView.zoomToBoundingBox(BoundingBox.fromGeoPoints(puntos), true, 60); } else { mapView.getController().setZoom(11.0); mapView.getController().setCenter(destino); }
            }
        } catch (Exception ex) {
            mapView.getController().setZoom(7.0);
            mapView.getController().setCenter(destino);
        }
        mapView.invalidate();
    }

    private void verificarPermisoGps() {
        boolean fineOk = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean coarseOk = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if (fineOk || coarseOk) activarGpsReal();
        else permisoUbicacionLauncher.launch(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION});
    }

    private void activarGpsReal() {
        if (locationOverlay == null) {
            locationOverlay = new MyLocationNewOverlay(new GpsMyLocationProvider(this), mapView);
            locationOverlay.enableMyLocation(); locationOverlay.enableFollowLocation();
            mapView.getOverlays().add(locationOverlay);
            locationOverlay.runOnFirstFix(() -> mainHandler.post(() -> {
                if (locationOverlay.getMyLocation() != null) {
                    mapView.getController().animateTo(locationOverlay.getMyLocation()); mapView.getController().setZoom(15.5);
                }
            }));
        }
    }

    private void publicarAlertaNube(GeoPoint punto, String titulo, String detalle) {
        dibujarPinEnMapa(null, punto, titulo, detalle);
        mapView.getController().animateTo(punto); mapView.getController().setZoom(15.5);
        txtEstadoVivo.setText("ENVIANDO EN VIVO: " + titulo + " (" + detalle + ")");
        executor.execute(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(FIREBASE_DB_URL).openConnection();
                conn.setRequestMethod("POST"); conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8"); conn.setDoOutput(true);
                JSONObject json = new JSONObject();
                json.put("titulo", titulo); json.put("detalle", detalle); json.put("lat", punto.getLatitude()); json.put("lon", punto.getLongitude()); json.put("timestamp", System.currentTimeMillis());
                try (OutputStream os = conn.getOutputStream()) { os.write(json.toString().getBytes(StandardCharsets.UTF_8)); }
                int code = conn.getResponseCode(); conn.disconnect();
                mainHandler.post(() -> {
                    if (code >= 200 && code < 300) {
                        txtEstadoVivo.setText("EN VIVO (NUBE): " + titulo + " (" + detalle + ")");
                        Toast.makeText(this, "Publicado en tiempo real", Toast.LENGTH_SHORT).show(); sincronizarAlertasReales();
                    }
                });
            } catch (Exception e) { mainHandler.post(() -> txtEstadoVivo.setText("Sin alertas activas en el sector")); }
        });
    }

    private void sincronizarAlertasReales() {
        executor.execute(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(FIREBASE_DB_URL).openConnection();
                conn.setRequestMethod("GET"); conn.setConnectTimeout(5000); conn.setReadTimeout(5000);
                if (conn.getResponseCode() == 200) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
                    StringBuilder sb = new StringBuilder(); String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close(); String raw = sb.toString().trim();
                    mainHandler.post(() -> actualizarMarcadoresDesdeJson(raw));
                }
                conn.disconnect();
            } catch (Exception e) { mainHandler.post(() -> android.widget.Toast.makeText(this, "Error Firebase: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show()); }
        });
    }

    private void actualizarMarcadoresDesdeJson(String raw) {
        for (Marker m : marcadoresEnVivo) mapView.getOverlays().remove(m);
        marcadoresEnVivo.clear();
        if (raw.equals("null") || raw.isEmpty()) { txtContadorAlertas.setText("0 alertas • Toca para GPS"); mapView.invalidate(); return; }
        try {
            JSONObject root = new JSONObject(raw); Iterator<String> keys = root.keys(); long ahora = System.currentTimeMillis();
            while (keys.hasNext()) {
                String id = keys.next(); JSONObject item = root.optJSONObject(id);
                if (item == null) continue;
                long ts = item.optLong("timestamp", ahora);
                if (ahora - ts > 3600000L) continue;
                long mins = Math.max(0, (ahora - ts) / 60000L);
                dibujarPinEnMapa(id, new GeoPoint(item.optDouble("lat", -33.4408), item.optDouble("lon", -70.6806)),
                        item.optString("titulo", "Alerta"), item.optString("detalle", "") + " (hace " + mins + " min)");
            }
            int count = marcadoresEnVivo.size();
            txtContadorAlertas.setText(count + (count == 1 ? " alerta • Toca para GPS" : " alertas • Toca para GPS")); mapView.invalidate();
        } catch (Exception e) { mainHandler.post(() -> android.widget.Toast.makeText(this, "Error Firebase: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show()); }
    }

    private void dibujarPinEnMapa(String firebaseId, GeoPoint punto, String titulo, String detalle) {
        Marker marker = new Marker(mapView); marker.setPosition(punto); marker.setTitle(titulo);
        marker.setSnippet(detalle + "\n(Toca para marcar como resuelto)"); marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        marker.setOnMarkerClickListener((m, mv) -> {
            m.showInfoWindow();
            if (firebaseId != null) {
                new AlertDialog.Builder(this).setTitle(titulo).setMessage(detalle + "\n\n¿Marcar como resuelta?")
                    .setPositiveButton("Si, resuelto", (d, w) -> eliminarAlertaNube(firebaseId)).setNeutralButton("Llamar 133", (d, w) -> startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:133"))))
                    .setNegativeButton("Cerrar", null).show();
            }
            return true;
        });
        marcadoresEnVivo.add(marker); mapView.getOverlays().add(marker);
    }

    private void eliminarAlertaNube(String firebaseId) {
        executor.execute(() -> {
            try {
                String delUrl = FIREBASE_DB_URL.replace("/alertas.json", "/alertas/" + firebaseId + ".json");
                HttpURLConnection conn = (HttpURLConnection) new URL(delUrl).openConnection();
                conn.setRequestMethod("DELETE"); conn.getResponseCode(); conn.disconnect();
                mainHandler.post(() -> { Toast.makeText(this, "Alerta eliminada", Toast.LENGTH_SHORT).show(); sincronizarAlertasReales(); });
            } catch (Exception e) { mainHandler.post(() -> android.widget.Toast.makeText(this, "Error Firebase: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show()); }
        });
    }

    private void dibujarCapaTrafico() {
        Polyline alameda = new Polyline();
        alameda.addPoint(new GeoPoint(-33.4525, -70.6820)); alameda.addPoint(new GeoPoint(-33.4463, -70.6606)); alameda.addPoint(new GeoPoint(-33.4415, -70.6460));
        alameda.getOutlinePaint().setColor(0xBBEF4444); alameda.getOutlinePaint().setStrokeWidth(12f);
        Polyline velasquez = new Polyline();
        velasquez.addPoint(new GeoPoint(-33.4350, -70.6945)); velasquez.addPoint(new GeoPoint(-33.4540, -70.6920));
        velasquez.getOutlinePaint().setColor(0xBBF59E0B); velasquez.getOutlinePaint().setStrokeWidth(11f);
        Polyline mapocho = new Polyline();
        mapocho.addPoint(new GeoPoint(-33.4385, -70.6920)); mapocho.addPoint(new GeoPoint(-33.4360, -70.6750));
        mapocho.getOutlinePaint().setColor(0xBB10B981); mapocho.getOutlinePaint().setStrokeWidth(10f);
        lineasTrafico.add(alameda); lineasTrafico.add(velasquez); lineasTrafico.add(mapocho);
        mapView.getOverlays().addAll(lineasTrafico);
    }

    @Override protected void onResume() { super.onResume(); if (mapView != null) mapView.onResume(); if (locationOverlay != null) locationOverlay.enableMyLocation(); mainHandler.post(refrescoPeriodico); }
    @Override protected void onPause() { super.onPause(); if (mapView != null) mapView.onPause(); if (locationOverlay != null) locationOverlay.disableMyLocation(); mainHandler.removeCallbacks(refrescoPeriodico); }

    private void sugerirEntidadEmergencia(String cat) {
        String ent = null, tel = null, msg = null;
        if (cat.startsWith("Choque")) { ent = "SAMU (131)"; tel = "tel//131".replace("//",":"); msg = "Hay lesionados? Contacta a SAMU (131) o Carabineros (133)."; }
        else if (cat.startsWith("Arbol caido")) { ent = "Bomberos (132)"; tel = "tel//132".replace("//",":"); msg = "Un arbol caido puede bloquear vias o cortar cables. Avisar a Bomberos (132)?"; }
        else if (cat.startsWith("Corte de luz")) { ent = "SEC Chile (600 600 2233)"; tel = "tel//6006002233".replace("//",":"); msg = "Reportar corte de suministro a la SEC?"; }
        else if (cat.startsWith("Emergencia grave")) { ent = "Carabineros (133)"; tel = "tel//133".replace("//",":"); msg = "Ante riesgo grave de seguridad, llama a Carabineros (133)."; }
        if (ent != null) {
            final String t = tel;
            AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Aviso a Emergencias").setMessage(msg).setPositiveButton("Llamar " + ent, (d, w) -> startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse(t)))).setNegativeButton("Solo publicar", null);
            if (cat.startsWith("Choque")) b.setNeutralButton("Carabineros (133)", (d, w) -> startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel//133".replace("//",":")))));
            b.show();
        }
    }
    @Override protected void onDestroy() { super.onDestroy(); executor.shutdownNow(); }

    private void publicarEnCalleBuscada(String calle, String cat, String desc) {
        executor.execute(() -> {
            try {
                URL u = new URL("https" + "://photon.komoot.io/api/?q=" + URLEncoder.encode(calle + ", Chile", "UTF-8") + "&limit=1&lat=-33.4489&lon=-70.6693");
                HttpURLConnection c = (HttpURLConnection) u.openConnection();
                LegacySslHelper.aplicar(c);
                java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream()));
                StringBuilder sb = new StringBuilder(); String line; while ((line = br.readLine()) != null) sb.append(line);
                org.json.JSONArray feats = new org.json.JSONObject(sb.toString()).getJSONArray("features");
                if (feats.length() > 0) {
                    org.json.JSONArray coords = feats.getJSONObject(0).getJSONObject("geometry").getJSONArray("coordinates");
                    GeoPoint gp = new GeoPoint(coords.getDouble(1), coords.getDouble(0));
                    mainHandler.post(() -> { mapView.getController().setCenter(gp); publicarAlertaNube(gp, cat + " (" + calle + ")", desc); sugerirEntidadEmergencia(cat); });
                } else { mainHandler.post(() -> android.widget.Toast.makeText(this, "No se encontro esa calle", android.widget.Toast.LENGTH_SHORT).show()); }
            } catch (Exception e) { mainHandler.post(() -> android.widget.Toast.makeText(this, "Error calle: " + e.getMessage(), android.widget.Toast.LENGTH_SHORT).show()); }
        });
    }
}