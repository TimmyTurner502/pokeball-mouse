package com.alfredogomez.pokeballmouse;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Poké Ball Mouse v2.2: pantalla de control y guía, con batería en tiempo real.
 * La conexión BLE vive en MouseService (servicio en primer plano) vía
 * BallEngine, así el mouse funciona SIN tener la app abierta: basta
 * dejar el interruptor encendido y presionar el botón rojo de la bola.
 * Esta pantalla solo observa el motor y manda órdenes.
 */
public class MainActivity extends Activity implements BallEngine.Listener {

    private static final int REQ_PERMS = 41;
    private static final int BG = Color.rgb(23, 32, 42);
    private static final int CARD = Color.rgb(33, 45, 58);
    private static final int INK = Color.rgb(245, 247, 250);
    private static final int MUTED = Color.rgb(176, 190, 197);
    private static final int RED = Color.rgb(227, 53, 13);

    private BallEngine engine;
    private TextView statusView, buttonsView, hexView, servicesView, logView;
    private TextView batteryView, batterySubView;
    private TextView mouseStatusView;
    private StickView stickView;
    private Switch mouseSwitch;
    private boolean syncingSwitch = false;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        engine = BallEngine.get(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(24));
        scroll.addView(root);

        // Encabezado
        LinearLayout head = card();
        head.addView(text("Poké Ball Mouse", 28, true, INK));
        head.addView(text("Tu Poké Ball Plus como mouse para cualquier app. "
                + "Con el interruptor encendido funciona SIN abrir esta app: "
                + "presiona el botón rojo de la bola y se conecta sola.", 15, false, MUTED));
        statusView = text("Estado: sin conectar", 18, true, INK);
        head.addView(statusView);
        batteryView = text("🔋 —%", 44, true, INK);
        head.addView(batteryView);
        batterySubView = text("Batería de la bola: conecta la bola para verla en tiempo real.",
                15, false, MUTED);
        head.addView(batterySubView);
        root.addView(head);

        // Conexión
        LinearLayout conn = card();
        conn.addView(text("Conexión", 20, true, INK));
        Button searchBtn = button("Conectar Poké Ball");
        searchBtn.setOnClickListener(v -> onSearchClicked());
        conn.addView(searchBtn);
        Button disconnectBtn = button("Desconectar");
        disconnectBtn.setOnClickListener(v -> engine.userDisconnect());
        conn.addView(disconnectBtn);
        stickView = new StickView(this);
        stickView.setLayoutParams(new LinearLayout.LayoutParams(dp(200), dp(200)));
        conn.addView(stickView);
        buttonsView = text("Botón rojo: —    Botón palanca: —", 16, true, INK);
        conn.addView(buttonsView);
        hexView = text("Últimos bytes: —", 12, false, MUTED);
        hexView.setTypeface(Typeface.MONOSPACE);
        conn.addView(hexView);
        Button calibBtn = button("Calibrar centro (suelta la palanca y toca aquí)");
        calibBtn.setOnClickListener(v -> { engine.calibrateCenter(); toast("Centro guardado"); });
        conn.addView(calibBtn);
        root.addView(conn);

        // Activación
        LinearLayout act = card();
        act.addView(text("Activar el mouse", 20, true, INK));
        act.addView(text("Android pide dos permisos especiales: accesibilidad "
                + "(nuestro servicio no lee tu pantalla, solo hace gestos) y "
                + "«mostrar sobre otras apps» (para dibujar el puntero).", 15, false, MUTED));
        mouseStatusView = text("", 15, true, INK);
        act.addView(mouseStatusView);
        Button a11yBtn = button("1. Abrir Ajustes de accesibilidad");
        a11yBtn.setOnClickListener(v -> openSettings(
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "accesibilidad"));
        act.addView(a11yBtn);
        act.addView(text("Busca «Poké Ball Mouse — navegación» en servicios instalados y actívalo. "
                + "Si sale en gris: Ajustes → Aplicaciones → Poké Ball Mouse → ⋮ → "
                + "«Permitir configuración restringida».", 14, false, MUTED));
        Button overlayBtn = button("2. Permitir mostrar sobre otras apps");
        overlayBtn.setOnClickListener(v -> openSettings(
                new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())), "overlay"));
        act.addView(overlayBtn);
        mouseSwitch = new Switch(this);
        mouseSwitch.setText("3. ACTIVAR MOUSE");
        mouseSwitch.setTextSize(22);
        mouseSwitch.setTextColor(INK);
        mouseSwitch.setPadding(0, dp(14), 0, dp(14));
        boolean savedMouse = MouseService.mouseEnabledPref(this);
        BallState.mouseEnabled = savedMouse;
        mouseSwitch.setChecked(savedMouse);
        mouseSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (!syncingSwitch) setMouseEnabled(checked);
        });
        act.addView(mouseSwitch);
        Switch profilesSwitch = new Switch(this);
        profilesSwitch.setText("Perfiles automáticos por app");
        profilesSwitch.setTextSize(17);
        profilesSwitch.setTextColor(INK);
        profilesSwitch.setPadding(0, dp(8), 0, dp(8));
        boolean savedProfiles = MouseAccessibilityService.autoProfilesPref(this);
        BallState.autoProfilesEnabled = savedProfiles;
        profilesSwitch.setChecked(savedProfiles);
        profilesSwitch.setOnCheckedChangeListener((btn, checked) -> {
            MouseAccessibilityService.setAutoProfilesPref(this, checked);
            refreshMouseStatus();
        });
        act.addView(profilesSwitch);
        act.addView(text("Al activarlo queda una notificación discreta: desde ahí puedes "
                + "desactivar el mouse o abrir la app. Puedes cerrar esta pantalla; "
                + "el mouse sigue funcionando en cualquier app.", 14, false, MUTED));
        root.addView(act);

        // Guía de controles
        LinearLayout guide = card();
        guide.addView(text("Qué puedo hacer y cómo", 20, true, INK));
        guide.addView(guideLine("Mover el puntero",
                "Mueve la palanca. Suave cerca del centro para precisión, al fondo para ir rápido. "
                + "El centro de la bola es la punta exacta del clic."));
        guide.addView(guideLine("Clic y doble clic (toque corto)",
                "Presionar palanca = clic instantáneo (0 ms). Dos toques rápidos = doble clic (en TikTok/Reels = Like). "
                + "No mantengas la palanca hundida ~2 s: eso activa el modo de juego de fábrica de la Poké Ball Plus."));
        guide.addView(guideLine("Aviso de fábrica (§168)",
                "Si la bola vibra/parpadea raro o se pone lenta tras presionar ambos botones o mantener la palanca, "
                + "presiona la palanca 1 vez para salir. No se usa rojo + palanca (mute/soporte de fábrica)."));
        guide.addView(guideLine("Modo scroll 2D y perfiles",
                "Doble toque rápido del botón rojo: el anillo central se pone azul (o violeta en Música) "
                + "con 4 flechas. Arriba/abajo e izquierda/derecha desplazan (o cambian canciones/volumen en Música/NouTube, "
                + "y zoom pinch en Galería/Mapas). En Cámara: doble toque rojo dispara foto y arriba/abajo hace zoom."));
        guide.addView(guideLine("Encender / apagar el mouse",
                "Interruptor «3. ACTIVAR MOUSE» de esta pantalla, o «Desactivar mouse» "
                + "en la notificación. Apagado, la bola no mueve nada."));
        guide.addView(guideLine("Si la bola se duerme",
                "Presiona su botón rojo: despierta y se reconecta sola, sin abrir la app. "
                + "La bola no tiene botón de apagado; se duerme sola sin uso."));
        guide.addView(guideLine("Carga y batería",
                "El porcentaje se ve arriba en grande, en la notificación y como anillo "
                + "de color en el centro de la bola, alrededor del botón (verde más de 50, "
                + "amarillo 20–50, "
                + "rojo menos de 20), en tiempo real mientras la bola está conectada. "
                + "Se carga por USB-C bajo la tapita blanca cerca de la correa."));
        guide.addView(guideLine("Límites honestos",
                "No actúa en la pantalla de bloqueo ni en apps que bloquean toques "
                + "sintéticos (algunas de banca). Arrastrar fino aún no está."));
        root.addView(guide);

        // Perfiles por app visibles dentro de la app (§166)
        LinearLayout profilesCard = card();
        profilesCard.addView(text("Perfiles por app (qué hace en cada una)", 20, true, INK));
        profilesCard.addView(text("El modo Scroll 2D / Perfil se activa y desactiva SOLO con doble toque del botón rojo "
                + "(no se apaga solo). En Cámara, doble toque del botón rojo dispara foto.", 14, false, MUTED));
        profilesCard.addView(guideLine("Música (Musicolet, NouTube, YT Music, Claro Música)",
                "Izq/der: canción anterior / siguiente · Arriba/abajo: volumen · Clic palanca: play/pausa · "
                + "Rojo corto: Atrás · Rojo mantenido: Inicio."));
        profilesCard.addView(guideLine("Video / TV (Xuper, YouTube, NewPipe, VLC, Stremio)",
                "En Mouse: elige canales/videos · En modo control: izq/der adelantar/atrasar, "
                + "arriba/abajo volumen, clic play/pausa."));
        profilesCard.addView(guideLine("TikTok / Reels",
                "Arriba/abajo: siguiente / anterior video · Clic: pausa · Doble clic: Like · "
                + "Izq/der: swipe lateral."));
        profilesCard.addView(guideLine("Cámara",
                "Doble toque del botón rojo: tomar foto · Arriba/abajo: zoom pinch · "
                + "Rojo corto: Atrás · Rojo mantenido: Inicio."));
        profilesCard.addView(guideLine("Galería y Mapas",
                "Izq/der: cambiar foto / mover · Arriba/abajo: zoom pinch de 2 dedos."));
        profilesCard.addView(guideLine("Inicio (Launcher MIUI)",
                "Izq/der: cambiar páginas · Arriba: cajón de apps · Abajo: notificaciones."));
        profilesCard.addView(guideLine("Lectura / Slides (Moon+, LibreOffice, Obsidian)",
                "Izq/der: página / diapositiva · Arriba/abajo: scroll vertical."));
        root.addView(profilesCard);

        // HyperOS / Xiaomi
        LinearLayout hyper = card();
        hyper.addView(text("Que HyperOS no lo duerma (Redmi)", 20, true, INK));
        hyper.addView(text("Xiaomi a veces mata apps en segundo plano. Para que el mouse "
                + "siga vivo sin abrir la app, permite estas dos cosas una sola vez:", 15, false, MUTED));
        Button autostartBtn = button("Permitir inicio automático");
        autostartBtn.setOnClickListener(v -> openAutostart());
        hyper.addView(autostartBtn);
        hyper.addView(text("Busca Poké Ball Mouse en la lista y activa su interruptor.", 14, false, MUTED));
        Button batteryBtn = button("Batería sin restricciones");
        batteryBtn.setOnClickListener(v -> openSettings(
                new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), "batería"));
        hyper.addView(batteryBtn);
        hyper.addView(text("En la lista elige Poké Ball Mouse → «Sin restricciones» "
                + "(o «No optimizar»).", 14, false, MUTED));
        root.addView(hyper);

        // Diagnóstico
        LinearLayout diag = card();
        diag.addView(text("Diagnóstico", 20, true, INK));
        Button copyBtn = button("Copiar registro");
        copyBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("registro-pokeball", engine.fullLog()));
            toast("Registro copiado. Pégalo en WhatsApp.");
        });
        diag.addView(copyBtn);
        diag.addView(text("Servicios y características GATT", 16, true, INK));
        servicesView = text("(aún sin descubrir)", 12, false, MUTED);
        servicesView.setTypeface(Typeface.MONOSPACE);
        servicesView.setTextIsSelectable(true);
        diag.addView(servicesView);
        diag.addView(text("Registro", 16, true, INK));
        logView = text("", 12, false, MUTED);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        diag.addView(logView);
        root.addView(diag);

        setContentView(scroll);
        engine.log("Pantalla abierta (v2.7.0). Android " + Build.VERSION.RELEASE
                + " (API " + Build.VERSION.SDK_INT + ")");
        engine.addListener(this);
        refreshMouseStatus();
        if (savedMouse) {
            MouseService.start(this);
            engine.allowReconnect();
        } else {
            engine.maybeAutoConnect();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        engine.addListener(this);
        // Reflejar cambios hechos desde la notificación.
        boolean pref = MouseService.mouseEnabledPref(this);
        BallState.mouseEnabled = pref;
        if (mouseSwitch != null && mouseSwitch.isChecked() != pref) {
            syncingSwitch = true;
            mouseSwitch.setChecked(pref);
            syncingSwitch = false;
        }
        refreshMouseStatus();
        if (pref) engine.allowReconnect(); else engine.maybeAutoConnect();
    }

    @Override protected void onPause() {
        // v2.6.0: no actualizar TextViews ni StickView cuando la app está oculta.
        engine.removeListener(this);
        super.onPause();
    }

    @Override protected void onDestroy() {
        engine.removeListener(this);
        super.onDestroy();
    }

    // ---------- BallEngine.Listener ----------
    @Override public void onLog(String fullLog) {
        if (logView != null) logView.setText(fullLog);
    }

    @Override public void onStatus(String status) {
        if (statusView != null) statusView.setText("Estado: " + status);
    }

    @Override public void onServices(String listing) {
        if (servicesView != null) servicesView.setText(listing);
    }

    @Override public void onBattery(int pct, int present) {
        if (batteryView == null) return;
        if (pct >= 0) {
            batteryView.setText("🔋 " + pct + "%");
            batteryView.setTextColor(BallArt.batteryColor(pct));
            batterySubView.setText("Batería de la bola en tiempo real"
                    + (pct < 20 ? " — cárgala pronto (USB-C bajo la tapita blanca)."
                                : "."));
        } else if (present == 0) {
            batteryView.setText("🔋 —%");
            batteryView.setTextColor(MUTED);
            batterySubView.setText("Esta bola no expone su batería por Bluetooth; "
                    + "solo se puede ver con su luz (botón rojo + palanca 5 s, desconectada).");
        } else {
            batteryView.setText("🔋 —%");
            batteryView.setTextColor(MUTED);
            batterySubView.setText("Batería de la bola: conecta la bola para verla en tiempo real.");
        }
    }

    @Override public void onInput(float joyX, float joyY, boolean top, boolean joy,
                                  String hex, long notifs) {
        if (stickView != null) stickView.setPoint(joyX, joyY);
        if (buttonsView != null) buttonsView.setText(
                "Botón rojo: " + (top ? "PRESIONADO" : "—")
                + "    Botón palanca: " + (joy ? "PRESIONADO" : "—")
                + "\nPalanca x=" + fmt(joyX) + " y=" + fmt(joyY));
        if (hexView != null) hexView.setText("Últimos bytes (" + notifs + " notif.): " + hex);
    }

    // ---------- Acciones ----------
    private void onSearchClicked() {
        if (!engine.bluetoothOn()) {
            engine.log("Bluetooth apagado. Enciéndelo y vuelve a buscar.");
            try { startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); }
            catch (SecurityException e) { engine.log("No pude abrir el diálogo de Bluetooth: " + e.getMessage()); }
            return;
        }
        List<String> perms = neededPermissions();
        if (!perms.isEmpty()) {
            engine.log("Pidiendo permisos de Bluetooth (solo para buscar y conectar la bola)…");
            requestPermissions(perms.toArray(new String[0]), REQ_PERMS);
            return;
        }
        engine.startSearch();
    }

    private List<String> neededPermissions() {
        List<String> perms = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED)
                perms.add(Manifest.permission.BLUETOOTH_SCAN);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                perms.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                perms.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        return perms;
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == REQ_PERMS) {
            boolean ok = results.length > 0;
            for (int r : results) ok &= r == PackageManager.PERMISSION_GRANTED;
            engine.log("Permisos Bluetooth: " + (ok ? "concedidos" : "DENEGADOS"));
            if (ok) engine.startSearch();
            else toast("Sin permiso de Bluetooth no puedo buscar la bola.");
        }
    }

    private void setMouseEnabled(boolean on) {
        MouseService.setMouseEnabledPref(this, on);
        engine.log("Mouse " + (on ? "ACTIVADO" : "desactivado") + " desde el interruptor.");
        if (on) {
            if (!isAccessibilityEnabled() && !BallState.accessibilityReady)
                toast("Falta activar la accesibilidad (botón 1).");
            else if (!Settings.canDrawOverlays(this))
                toast("Falta «mostrar sobre otras apps» (botón 2).");
            else
                toast("Mouse activo. Puedes cerrar la app; presiona el botón rojo de la bola.");
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 42);
            }
            MouseService.start(this);
            engine.allowReconnect();
        } else {
            BallState.scrollMode = false;
            MouseService.stop(this);
        }
        refreshMouseStatus();
    }

    private void refreshMouseStatus() {
        if (mouseStatusView == null) return;
        boolean a11y = BallState.accessibilityReady || isAccessibilityEnabled();
        boolean overlay = Settings.canDrawOverlays(this);
        long lastPktAgo = BallState.lastPacketMs > 0
                ? Math.max(0, System.currentTimeMillis() - BallState.lastPacketMs) : -1;
        String bleDiag = "Último dato BLE: " + (lastPktAgo >= 0 ? (lastPktAgo + " ms atrás") : "sin datos")
                + "\nIntervalo estimado: " + (BallState.avgPacketIntervalMs > 0
                        ? String.format(Locale.US, "%.0f ms", BallState.avgPacketIntervalMs) : "—")
                + "\nEmparejamiento: " + BallState.bondNote
                + "\nReconexiones watchdog: " + BallState.reconnectCount
                + " (" + BallState.lastReconnectReason + ")"
                + (BallState.anomalyNote.isEmpty() ? "" : "\nAviso: " + BallState.anomalyNote);
        mouseStatusView.setText("Accesibilidad: " + (a11y ? "ACTIVADA ✓" : "falta activar")
                + "\nMostrar sobre otras apps: " + (overlay ? "PERMITIDO ✓" : "falta permitir")
                + "\nMouse: " + (BallState.mouseEnabled ? "ENCENDIDO (funciona sin abrir la app)" : "apagado")
                + (BallState.scrollMode ? " · SCROLL/CONTROL ACTIVO" : " · MODO MOUSE")
                + "\nPerfil activo: " + BallState.activeProfile.label
                + (BallState.autoProfilesEnabled ? " (auto)" : " (manual)")
                + "\n" + bleDiag);
    }

    private boolean isAccessibilityEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return enabled != null && enabled.contains(getPackageName());
    }

    private void openSettings(Intent intent, String what) {
        try { startActivity(intent); }
        catch (RuntimeException e) {
            engine.log("No pude abrir ajustes de " + what + ": " + e.getMessage());
            toast("No pude abrir esos ajustes en este teléfono.");
        }
    }

    /** Inicio automático de MIUI/HyperOS, con respaldo a info de la app. */
    private void openAutostart() {
        String[][] candidates = {
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                {"com.miui.securitycenter", "com.miui.appmanager.ApplicationsDetailsActivity"},
        };
        for (String[] c : candidates) {
            try {
                Intent i = new Intent();
                i.setComponent(new ComponentName(c[0], c[1]));
                if ("com.miui.appmanager.ApplicationsDetailsActivity".equals(c[1]))
                    i.putExtra("package_name", getPackageName());
                startActivity(i);
                return;
            } catch (RuntimeException ignored) {}
        }
        openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())), "inicio automático");
        toast("Busca «Inicio automático» en la información de la app.");
    }

    // ---------- UI helpers ----------
    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(16));
        l.setBackground(bg);
        l.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        l.setLayoutParams(lp);
        return l;
    }

    private TextView text(String s, int sp, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(t.getTypeface(), Typeface.BOLD);
        t.setPadding(0, dp(5), 0, dp(5));
        return t;
    }

    private TextView guideLine(String title, String body) {
        TextView t = new TextView(this);
        t.setText(title + "\n" + body);
        t.setTextSize(15);
        t.setTextColor(MUTED);
        t.setPadding(0, dp(7), 0, dp(7));
        return t;
    }

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(17);
        b.setTextColor(INK);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(55, 71, 79));
        bg.setCornerRadius(dp(12));
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        lp.bottomMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private static String fmt(float v) {
        return String.format(Locale.US, "%.2f", v);
    }

    /** Cuadrado con el punto de la palanca, en el estilo de la app. */
    static class StickView extends View {
        private float px = 0f, py = 0f;
        private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cross = new Paint(Paint.ANTI_ALIAS_FLAG);

        StickView(android.content.Context c) {
            super(c);
            box.setStyle(Paint.Style.STROKE);
            box.setStrokeWidth(4f);
            box.setColor(Color.rgb(144, 164, 174));
            dot.setStyle(Paint.Style.FILL);
            dot.setColor(RED);
            cross.setColor(Color.rgb(69, 90, 100));
            cross.setStrokeWidth(2f);
        }

        void setPoint(float x, float y) {
            px = x; py = y;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            float m = 10f;
            canvas.drawRect(m, m, w - m, h - m, box);
            canvas.drawLine(w / 2f, m, w / 2f, h - m, cross);
            canvas.drawLine(m, h / 2f, w - m, h / 2f, cross);
            float cx = w / 2f + px * (w / 2f - m - 14f);
            float cy = h / 2f - py * (h / 2f - m - 14f);
            canvas.drawCircle(cx, cy, 16f, dot);
            dot.setColor(Color.WHITE);
            canvas.drawCircle(cx, cy, 6f, dot);
            dot.setColor(RED);
        }
    }
}
