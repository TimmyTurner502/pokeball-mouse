package com.alfredogomez.pokeballmouse;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;

/**
 * Motor BLE de la Poké Ball Plus, compartido por el servicio en primer
 * plano (dueño de la conexión) y la pantalla (solo observa y manda órdenes).
 * Así el mouse funciona sin tener la app abierta: el servicio vive aunque
 * se cierre la pantalla o cambie de app.
 *
 * Conexión directa al dispositivo emparejado/guardado («Pokemon PBP»),
 * porque emparejada puede no anunciarse con nombre (prueba real
 * 23-dic-2026: 604 notificaciones, palanca y botón rojo decodificados).
 * Reconexión automática (autoConnect): al presionar el botón rojo de la
 * bola se conecta sola. Sin red, sin cuentas. La única escritura GATT es
 * el descriptor CCCD para suscribirse a notificaciones.
 */
public final class BallEngine {

    public interface Listener {
        void onLog(String fullLog);
        void onStatus(String status);
        void onServices(String listing);
        void onInput(float joyX, float joyY, boolean top, boolean joy, String hex, long notifs);
        /** Batería en tiempo real: pct -1 = sin leer; present -1/0/1. */
        void onBattery(int pct, int present);
    }

    private static BallEngine instance;

    public static synchronized BallEngine get(Context ctx) {
        if (instance == null) instance = new BallEngine(ctx.getApplicationContext());
        return instance;
    }

    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    // Servicio estándar BLE Battery (la v1.1 ya leyó 47% en la prueba real).
    private static final UUID BATTERY_SERVICE = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb");
    private static final UUID BATTERY_CHAR = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb");
    private static final long BATTERY_POLL_MS = 120000L; // solo refresco suave; no fuerza mantener viva la bola
    private static final long FAST_RECONNECT_DELAY_MS = 250L;
    private static final long RECENT_USE_WINDOW_MS = 5000L;
    private static final long STALE_WATCHDOG_CHECK_MS = 5000L;
    private static final long STALE_INPUT_TIMEOUT_MS = 25000L;
    // Rangos de ejes observados por la comunidad (ver PROTOCOLO.md).
    private static final float JOY_X_MIN = 7980f, JOY_X_MAX = 49620f;
    private static final float JOY_Y_MIN = 13350f, JOY_Y_MAX = 50280f;

    private static final int PHASE_IDLE = 0, PHASE_DIRECT = 1,
            PHASE_DIRECT_RETRY = 2, PHASE_SCAN = 3, PHASE_CONNECTED = 4,
            PHASE_SCAN_CONNECT = 5, PHASE_AUTO = 6;

    private final Context app;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();

    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private boolean scanning = false;
    private boolean userDisconnected = false;
    private int phase = PHASE_IDLE;
    private BluetoothDevice bondedBall = null;
    private int searchGen = 0;
    private final Set<String> seenInScan = new HashSet<>();

    private final StringBuilder logBuf = new StringBuilder();
    private int logLines = 0;
    private long notifCount = 0;
    private String lastHex = "";
    private long lastHexMs = 0;
    private String status = "sin conectar";
    private String servicesListing = "(aún sin descubrir)";
    private float rawX = 0f, rawY = 0f;
    private float centerX = 0f, centerY = 0f;
    private boolean prevTop = false, prevJoy = false;

    private final Queue<Runnable> gattOps = new ArrayDeque<>();
    private boolean opRunning = false;
    private BluetoothGattCharacteristic batteryChar = null;
    private boolean batteryNotify = false;
    private boolean firstDiscoveryDone = false;
    private long lastUiNotifyMs = 0L;

    private long lastInputPacketMs = 0L;

    // Watchdog anti-enlace BLE pegado (§165): si figura conectado pero no llegan
    // paquetes de entrada durante 25 s, cierra y reconecta sin desactivar el mouse.
    private final Runnable staleWatchdog = new Runnable() {
        @Override public void run() {
            if (phase == PHASE_CONNECTED && gatt != null && !userDisconnected) {
                long now = System.currentTimeMillis();
                long ref = BallState.lastPacketMs > 0 ? BallState.lastPacketMs : BallState.connectedAtMs;
                long idleMs = ref > 0 ? now - ref : 0;
                if (idleMs >= STALE_INPUT_TIMEOUT_MS) {
                    BallState.reconnectCount++;
                    BallState.lastReconnectReason = "enlace pegado (" + (idleMs / 1000) + " s sin datos)";
                    log("WATCHDOG BLE (§165): " + BallState.lastReconnectReason
                            + ". Reconectando automáticamente sin apagar el mouse…");
                    ui.removeCallbacks(batteryPoll);
                    batteryChar = null;
                    closeGatt();
                    phase = PHASE_IDLE;
                    BallState.connected = false;
                    ui.postDelayed(BallEngine.this::maybeAutoConnect, 1200);
                    return;
                }
            }
            if (phase == PHASE_CONNECTED) ui.postDelayed(this, STALE_WATCHDOG_CHECK_MS);
        }
    };
    // Keep-alive suave de solo lectura cada 15 s (evita timeout de 30 s del firmware
    // cuando la bola no recibe ninguna lectura GATT) y mantiene la batería al día.
    private final Runnable batteryPoll = new Runnable() {
        @Override public void run() {
            boolean recentlyUsed = BallState.lastPacketMs > 0
                    && System.currentTimeMillis() - BallState.lastPacketMs < RECENT_USE_WINDOW_MS;
            if (phase == PHASE_CONNECTED && gatt != null && batteryChar != null && recentlyUsed) {
                enqueueRead(gatt, batteryChar);
            }
            if (phase == PHASE_CONNECTED) ui.postDelayed(this, BATTERY_POLL_MS);
        }
    };

    private void setBattery(int pct, int present) {
        BallState.batteryPercent = pct;
        BallState.batteryPresent = present;
        BallState.batteryUpdatedMs = System.currentTimeMillis();
        ui.post(() -> { for (Listener l : snapshot()) l.onBattery(pct, present); });
    }

    private void handleBatteryValue(byte[] value, String via) {
        if (value == null || value.length < 1) return;
        int pct = Math.max(0, Math.min(100, value[0] & 0xFF));
        if (pct != BallState.batteryPercent)
            log("Batería de la bola: " + pct + "% (" + via + ")");
        setBattery(pct, 1);
    }

    private BallEngine(Context app) {
        this.app = app;
        SharedPreferences prefs = app.getSharedPreferences("calib", Context.MODE_PRIVATE);
        centerX = prefs.getFloat("cx", 0f);
        centerY = prefs.getFloat("cy", 0f);
    }

    // ---------- Observadores (la pantalla) ----------
    public void addListener(Listener l) {
        synchronized (listeners) { if (!listeners.contains(l)) listeners.add(l); }
        l.onLog(logBuf.toString());
        l.onStatus(status);
        l.onServices(servicesListing);
        l.onBattery(BallState.batteryPercent, BallState.batteryPresent);
    }

    public void removeListener(Listener l) {
        synchronized (listeners) { listeners.remove(l); }
    }

    private List<Listener> snapshot() {
        synchronized (listeners) { return new ArrayList<>(listeners); }
    }

    public String fullLog() { return logBuf.toString(); }
    public boolean isConnectedPhase() { return phase == PHASE_CONNECTED; }

    public void calibrateCenter() {
        centerX = rawX; centerY = rawY;
        app.getSharedPreferences("calib", Context.MODE_PRIVATE).edit()
                .putFloat("cx", centerX).putFloat("cy", centerY).apply();
        log("Centro calibrado: x=" + fmt(centerX) + " y=" + fmt(centerY));
    }

    // ---------- Registro / estado ----------
    public synchronized void log(String s) {
        logBuf.append(s).append('\n');
        logLines++;
        if (logLines > 400) {
            int cut = logBuf.indexOf("\n", logBuf.length() / 3);
            if (cut > 0) logBuf.delete(0, cut + 1);
            logLines = 300;
        }
        String snap = logBuf.toString();
        ui.post(() -> { for (Listener l : snapshot()) l.onLog(snap); });
    }

    private void setStatus(String s) {
        status = s;
        ui.post(() -> { for (Listener l : snapshot()) l.onStatus(s); });
    }

    // ---------- Permisos ----------
    public boolean hasBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return app.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                    && app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private BluetoothAdapter adapter() {
        BluetoothManager bm = (BluetoothManager) app.getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = bm != null ? bm.getAdapter() : null;
        return adapter;
    }

    public boolean bluetoothOn() {
        BluetoothAdapter a = adapter();
        return a != null && a.isEnabled();
    }

    /**
     * Reconexión automática: deja una conexión autoConnect pendiente a la
     * bola guardada; al despertarla (botón rojo) se conecta sola, sin
     * abrir la app. Lo llama el servicio al arrancar y tras desconexión.
     */
    public void maybeAutoConnect() {
        if (userDisconnected || phase == PHASE_CONNECTED || phase == PHASE_AUTO
                || phase == PHASE_DIRECT || phase == PHASE_DIRECT_RETRY
                || phase == PHASE_SCAN || phase == PHASE_SCAN_CONNECT) return;
        if (!bluetoothOn() || !hasBluetoothPermissions()) return;
        bondedBall = findBondedBallQuiet();
        if (bondedBall == null) {
            BallState.bondNote = "sin emparejar (¿pasó 1 h? vuelve a emparejar en Ajustes Bluetooth)";
            return;
        }
        BallState.bondNote = "emparejada";
        phase = PHASE_AUTO;
        setStatus("esperando la bola… presiona su botón rojo");
        log("Reconexión automática (autoConnect) a " + safeName(bondedBall)
                + " (" + bondedBall.getAddress() + "). Presiona el botón rojo para despertarla.");
        try {
            gatt = bondedBall.connectGatt(app, true, gattCallback,
                    BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) { phase = PHASE_IDLE; log("autoConnect: connectGatt devolvió null."); }
        } catch (SecurityException e) {
            phase = PHASE_IDLE;
            log("autoConnect sin permiso: " + e.getMessage());
        }
    }

    /** Búsqueda manual desde la pantalla: directa a la guardada o escaneo. */
    public void startSearch() {
        userDisconnected = false;
        if (!bluetoothOn()) { log("Bluetooth apagado o no disponible."); return; }
        disconnectInternal();
        final int gen = ++searchGen;
        bondedBall = findBondedBall();
        if (bondedBall != null) {
            log("Bola emparejada/guardada encontrada: " + safeName(bondedBall) + "  "
                    + bondedBall.getAddress() + "  tipo=" + bondedBall.getType()
                    + "  estado=" + bondedBall.getBondState());
            setStatus("conectando directo a la bola guardada…");
            connectDirect(bondedBall, false, gen);
        } else {
            log("No hay ninguna bola emparejada/guardada con nombre Pokemon/PBP. "
                    + "Paso directo al escaneo sin filtro.");
            startScan(gen);
        }
    }

    /** Desconexión pedida por el usuario: no reconectar hasta que él lo pida. */
    public void userDisconnect() {
        userDisconnected = true;
        disconnectInternal();
        setStatus("sin conectar");
        log("Desconectado por el usuario. No reconecto hasta que toques Conectar o actives el mouse.");
    }

    /** Al activar el mouse: permitir reconexión automática de nuevo. */
    public void allowReconnect() {
        userDisconnected = false;
        maybeAutoConnect();
    }

    private void disconnectInternal() {
        ui.removeCallbacks(batteryPoll);
        ui.removeCallbacks(staleWatchdog);
        batteryChar = null;
        searchGen++;
        stopScan();
        closeGatt();
        phase = PHASE_IDLE;
        BallState.connected = false;
        // §166: NO apagar scrollMode en desconexiones/reconexiones transitorias.
        // Solo se apaga cuando el usuario toca Desactivar mouse o doble toque rojo.
    }

    private BluetoothDevice findBondedBall() {
        try {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            log("Dispositivos emparejados/guardados en el sistema: "
                    + (bonded == null ? 0 : bonded.size()));
            if (bonded == null) return null;
            for (BluetoothDevice d : bonded) if (isBallName(safeName(d))) return d;
        } catch (SecurityException e) {
            log("No pude leer los emparejados: " + e.getMessage());
        }
        return null;
    }

    private BluetoothDevice findBondedBallQuiet() {
        try {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded == null) return null;
            for (BluetoothDevice d : bonded) if (isBallName(safeName(d))) return d;
        } catch (SecurityException ignored) {}
        return null;
    }

    private String safeName(BluetoothDevice d) {
        try { return d.getName(); } catch (SecurityException e) { return null; }
    }

    private boolean isBallName(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT);
        return n.contains("pokemon") || n.contains("pbp");
    }

    private void connectDirect(BluetoothDevice dev, boolean autoConnect, final int gen) {
        phase = autoConnect ? PHASE_DIRECT_RETRY : PHASE_DIRECT;
        log("Conexión GATT directa a " + safeName(dev) + " (" + dev.getAddress()
                + "), autoConnect=" + autoConnect + ", transporte LE…");
        try {
            gatt = dev.connectGatt(app, autoConnect, gattCallback,
                    BluetoothDevice.TRANSPORT_LE);
        } catch (SecurityException e) {
            log("Error de permiso al conectar directo: " + e.getMessage());
            fallbackAfterDirect(gen, "permiso denegado");
            return;
        }
        if (gatt == null) {
            log("connectGatt devolvió null.");
            fallbackAfterDirect(gen, "connectGatt null");
            return;
        }
        final int waitMs = autoConnect ? 20000 : 15000;
        ui.postDelayed(() -> {
            if (gen == searchGen && phase != PHASE_CONNECTED
                    && (phase == PHASE_DIRECT || phase == PHASE_DIRECT_RETRY)) {
                log("Sin respuesta en " + (waitMs / 1000) + " s (autoConnect="
                        + autoConnect + "). Presiona el botón rojo de la bola para despertarla.");
                closeGatt();
                fallbackAfterDirect(gen, "sin respuesta");
            }
        }, waitMs);
    }

    private void fallbackAfterDirect(final int gen, String why) {
        if (gen != searchGen || phase == PHASE_CONNECTED) return;
        if (phase == PHASE_DIRECT && bondedBall != null) {
            log("Reintentando conexión directa con autoConnect=true (" + why + ")…");
            setStatus("reintentando conexión a la bola guardada…");
            connectDirect(bondedBall, true, gen);
        } else {
            log("Conexión directa no funcionó (" + why + "). Paso al escaneo sin filtro de nombre.");
            startScan(gen);
        }
    }

    private void startScan(final int gen) {
        phase = PHASE_SCAN;
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) { log("Escáner BLE no disponible."); phase = PHASE_IDLE; return; }
        seenInScan.clear();
        scanning = true;
        setStatus("buscando… (presiona el botón rojo de la bola)");
        log("Escaneando SIN filtro de nombre durante 30 s; registro todo lo que se vea…");
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                .build();
        try {
            scanner.startScan(null, settings, scanCallback);
        } catch (SecurityException e) {
            log("Error de permiso al escanear: " + e.getMessage());
            scanning = false;
            phase = PHASE_IDLE;
            return;
        }
        ui.postDelayed(() -> {
            if (gen == searchGen && scanning) {
                stopScan();
                phase = PHASE_IDLE;
                setStatus("no encontrada");
                log("Escaneo terminado: " + seenInScan.size()
                        + " dispositivo(s) visto(s) y ninguno era la bola. "
                        + "Acércala, presiona el botón rojo y verifica que no esté "
                        + "conectada a otro aparato. Si en Ajustes Bluetooth sigue "
                        + "como guardada, prueba olvidar/desemparejarla ahí y buscar de nuevo.");
                // Dejar reconexión automática pendiente si hay bola guardada.
                maybeAutoConnect();
            }
        }, 30000);
    }

    private void stopScan() {
        if (scanning && scanner != null) {
            try { scanner.stopScan(scanCallback); } catch (SecurityException ignored) {}
        }
        scanning = false;
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult result) {
            BluetoothDevice dev = result.getDevice();
            String name = safeName(dev);
            if (name == null && result.getScanRecord() != null)
                name = result.getScanRecord().getDeviceName();
            String addr = dev.getAddress();
            if (seenInScan.add(addr)) {
                log("Visto: " + (name != null ? name : "(sin nombre)")
                        + "  " + addr + "  RSSI " + result.getRssi());
            }
            boolean match = isBallName(name)
                    || (bondedBall != null && addr.equals(bondedBall.getAddress()));
            if (match && scanning) {
                stopScan();
                log("Encontrada en escaneo: " + (name != null ? name : "(sin nombre)")
                        + "  " + addr + "  RSSI " + result.getRssi());
                setStatus("conectando a la bola…");
                phase = PHASE_SCAN_CONNECT;
                try {
                    gatt = dev.connectGatt(app, false, gattCallback,
                            BluetoothDevice.TRANSPORT_LE);
                    if (gatt == null) log("connectGatt devolvió null tras escaneo.");
                } catch (SecurityException e) {
                    log("Error de permiso al conectar: " + e.getMessage());
                }
            }
        }
        @Override public void onScanFailed(int error) {
            scanning = false;
            phase = PHASE_IDLE;
            log("Escaneo falló, código " + error);
            setStatus("error de escaneo");
        }
    };

    private void closeGatt() {
        clearGattOps();
        if (gatt != null) {
            try { gatt.disconnect(); gatt.close(); } catch (SecurityException ignored) {}
            gatt = null;
        }
    }

    private void clearGattOps() {
        synchronized (gattOps) {
            gattOps.clear();
            opRunning = false;
        }
    }

    // ---------- GATT ----------
    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (gatt != null && g != gatt) return;
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                phase = PHASE_CONNECTED;
                BallState.connected = true;
                BallState.connectedAtMs = System.currentTimeMillis();
                lastInputPacketMs = 0L;
                // §167: pedir intervalo BLE rápido desde el inicio para evitar lag tras reconectar.
                try { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH); }
                catch (SecurityException ignored) {}
                // v2.5.0: solicitar LE 2M PHY si el hardware lo soporta (duplica tasa 1->2 Mbps).
                if (adapter != null && adapter.isLe2MPhySupported()) {
                    try {
                        g.setPreferredPhy(BluetoothDevice.PHY_LE_2M,
                                BluetoothDevice.PHY_LE_2M,
                                BluetoothDevice.PHY_OPTION_NO_PREFERRED);
                    } catch (SecurityException ignored) {}
                }
                setStatus("conectada, descubriendo servicios…");
                log("Conectado (status " + status + ", prioridad BLE HIGH). Descubriendo servicios…");
                ui.removeCallbacks(staleWatchdog);
                ui.postDelayed(staleWatchdog, STALE_WATCHDOG_CHECK_MS);
                try { g.discoverServices(); }
                catch (SecurityException e) { log("discoverServices: " + e.getMessage()); }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                ui.removeCallbacks(batteryPoll);
                ui.removeCallbacks(staleWatchdog);
                batteryChar = null;
                boolean wasConnected = phase == PHASE_CONNECTED;
                BallState.connected = false;
                BallState.lastPacketMs = 0L;
                lastInputPacketMs = 0L;
                clearGattOps();
                // §166: conservar scrollMode durante reconexiones transitorias.
                log("Desconectado (status " + status + "). Notificaciones recibidas: " + notifCount);
                if (phase == PHASE_AUTO && !userDisconnected) {
                    setStatus("esperando la bola… presiona su botón rojo");
                    return; // autoConnect sigue pendiente, no cerrar
                }
                try { g.close(); } catch (SecurityException ignored) {}
                if (gatt == g) gatt = null;
                if (phase == PHASE_DIRECT || phase == PHASE_DIRECT_RETRY) {
                    fallbackAfterDirect(searchGen, "status " + status);
                } else {
                    phase = PHASE_IDLE;
                    setStatus("en reposo — toca la palanca o botón rojo para despertar");
                    if (wasConnected && !userDisconnected) {
                        // v2.6.0: dejar que la bola duerma si estaba en reposo; si se
                        // estaba usando hace <5 s, reconectar rápido; en ambos casos
                        // autoConnect=true es pasivo (cero polling, cero batería quemada).
                        ui.postDelayed(BallEngine.this::maybeAutoConnect, FAST_RECONNECT_DELAY_MS);
                    }
                }
            }
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (gatt != null && g != gatt) return;
            // Evitar que operaciones huérfanas de sesiones previas bloqueen la cola GATT.
            clearGattOps();
            log("Servicios descubiertos (status " + status + "): " + g.getServices().size());
            StringBuilder sb = new StringBuilder();
            List<BluetoothGattCharacteristic> toSubscribe = new ArrayList<>();
            List<BluetoothGattCharacteristic> toRead = new ArrayList<>();
            for (BluetoothGattService svc : g.getServices()) {
                sb.append("SERVICIO ").append(svc.getUuid()).append('\n');
                for (BluetoothGattCharacteristic ch : svc.getCharacteristics()) {
                    sb.append("  ").append(ch.getUuid())
                      .append("  props=").append(props(ch.getProperties())).append('\n');
                    int p = ch.getProperties();
                    if ((p & (BluetoothGattCharacteristic.PROPERTY_NOTIFY
                            | BluetoothGattCharacteristic.PROPERTY_INDICATE)) != 0)
                        toSubscribe.add(ch);
                    if ((p & BluetoothGattCharacteristic.PROPERTY_READ) != 0)
                        toRead.add(ch);
                }
            }
            // Batería estándar 0x180F/0x2A19: lectura inicial (va en toRead)
            // + notificaciones si las soporta (va en toSubscribe); si no
            // notifica, relectura cada 60 s (batteryPoll).
            BluetoothGattService battSvc = g.getService(BATTERY_SERVICE);
            batteryChar = battSvc != null ? battSvc.getCharacteristic(BATTERY_CHAR) : null;
            if (batteryChar != null) {
                int bp = batteryChar.getProperties();
                batteryNotify = (bp & (BluetoothGattCharacteristic.PROPERTY_NOTIFY
                        | BluetoothGattCharacteristic.PROPERTY_INDICATE)) != 0;
                log("Servicio de batería presente (notify=" + batteryNotify + "). "
                        + (batteryNotify ? "Avisará cada cambio."
                                         : "Relectura cada 60 s."));
                setBattery(BallState.batteryPercent, 1);
                ui.removeCallbacks(batteryPoll);
                ui.postDelayed(batteryPoll, BATTERY_POLL_MS);
            } else {
                log("La bola no expone el servicio estándar de batería (0x180F).");
                setBattery(-1, 0);
            }
            servicesListing = sb.toString();
            String listing = servicesListing;
            ui.post(() -> { for (Listener l : snapshot()) l.onServices(listing); });
            log("Suscribiendo " + toSubscribe.size() + " características NOTIFY/INDICATE…");
            for (BluetoothGattCharacteristic ch : toSubscribe) enqueueSubscribe(g, ch);
            // v2.4.0: En reconexiones NO releer características estáticas (ahorra ~1-2 s de lag).
            if (!firstDiscoveryDone) {
                for (BluetoothGattCharacteristic ch : toRead) enqueueRead(g, ch);
                firstDiscoveryDone = true;
            } else if (batteryChar != null) {
                enqueueRead(g, batteryChar);
            }
            enqueue(() -> {
                try { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH); }
                catch (SecurityException ignored) {}
                setStatus("conectada — mouse listo si el interruptor está encendido");
                log("Listo (prioridad BLE HIGH). Palanca = puntero/scroll 2D, clic, doble clic, arrastrar.");
                opDone();
            });
        }

        @Override public void onPhyUpdate(BluetoothGatt g, int txPhy, int rxPhy, int status) {
            log("PHY negociado (status " + status + "): TX=" + phyName(txPhy)
                    + " RX=" + phyName(rxPhy));
        }

        private String phyName(int phy) {
            if (phy == BluetoothDevice.PHY_LE_2M) return "2M";
            if (phy == BluetoothDevice.PHY_LE_1M) return "1M";
            if (phy == BluetoothDevice.PHY_LE_CODED) return "CODED";
            return String.valueOf(phy);
        }

        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            log("CCCD " + d.getCharacteristic().getUuid() + " -> status " + status);
            opDone();
        }

        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic ch,
                                                   byte[] value, int status) {
            // BUG CORREGIDO (Android 13+/14+): antes faltaba leer la batería en este overload.
            if (BATTERY_CHAR.equals(ch.getUuid()) && status == BluetoothGatt.GATT_SUCCESS) {
                handleBatteryValue(value, "lectura");
            } else {
                log("READ " + ch.getUuid() + " status " + status + " = " + hex(value)
                        + printable(value));
            }
            opDone();
        }

        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic ch,
                                                   int status) {
            if (Build.VERSION.SDK_INT < 33) {
                byte[] value = ch.getValue();
                if (BATTERY_CHAR.equals(ch.getUuid()) && status == BluetoothGatt.GATT_SUCCESS) {
                    handleBatteryValue(value, "lectura");
                } else {
                    log("READ " + ch.getUuid() + " status " + status + " = " + hex(value)
                            + printable(value));
                }
                opDone();
            }
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g,
                                                      BluetoothGattCharacteristic ch, byte[] value) {
            onNotification(ch.getUuid(), value);
        }

        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt g,
                                                      BluetoothGattCharacteristic ch) {
            if (Build.VERSION.SDK_INT < 33) onNotification(ch.getUuid(), ch.getValue());
        }
    };

    private void enqueue(Runnable op) {
        synchronized (gattOps) {
            gattOps.add(op);
            if (!opRunning) {
                opRunning = true;
                Runnable next = gattOps.poll();
                if (next != null) next.run();
            }
        }
    }

    private void opDone() {
        synchronized (gattOps) {
            Runnable next = gattOps.poll();
            if (next != null) next.run();
            else opRunning = false;
        }
    }

    private void enqueueSubscribe(BluetoothGatt g, BluetoothGattCharacteristic ch) {
        enqueue(() -> {
            if (g == null || g != gatt) { opDone(); return; }
            try {
                boolean ok = g.setCharacteristicNotification(ch, true);
                BluetoothGattDescriptor cccd = ch.getDescriptor(CCCD);
                if (cccd == null) {
                    log("Sin descriptor CCCD en " + ch.getUuid() + " (setNotification=" + ok + ")");
                    opDone();
                    return;
                }
                byte[] val = (ch.getProperties()
                        & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                        ? BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                        : BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE;
                boolean started;
                if (Build.VERSION.SDK_INT >= 33) {
                    started = g.writeDescriptor(cccd, val) == BluetoothGatt.GATT_SUCCESS;
                } else {
                    cccd.setValue(val);
                    started = g.writeDescriptor(cccd);
                }
                if (!started) {
                    log("No se pudo escribir CCCD en " + ch.getUuid());
                    opDone();
                }
            } catch (SecurityException e) {
                log("Suscripción " + ch.getUuid() + ": " + e.getMessage());
                opDone();
            }
        });
    }

    private void enqueueRead(BluetoothGatt g, BluetoothGattCharacteristic ch) {
        enqueue(() -> {
            if (g == null || g != gatt) { opDone(); return; }
            try {
                if (!g.readCharacteristic(ch)) {
                    log("No se pudo leer " + ch.getUuid());
                    opDone();
                }
            } catch (SecurityException e) {
                log("Lectura " + ch.getUuid() + ": " + e.getMessage());
                opDone();
            }
        });
    }

    // ---------- Datos de entrada (hot path: cero asignaciones innecesarias) ----------
    private void onNotification(UUID uuid, byte[] value) {
        if (value == null) return;
        if (BATTERY_CHAR.equals(uuid)) {
            handleBatteryValue(value, "notificación");
            return;
        }
        notifCount++;
        boolean parsed = tryParseInput(value);
        if (!parsed) {
            // §168: detectar paquetes anómalos (posible modo interno de fábrica).
            if (value.length >= 1 && !BATTERY_CHAR.equals(uuid)) {
                BallState.anomalyCount++;
                BallState.anomalyNote = "Bytes atípicos (" + value.length + " B). Si vibra o va lenta, presiona la palanca 1 vez.";
            }
            if (notifCount <= 20 || notifCount % 50 == 0)
                log("NOTIF #" + notifCount + " " + uuid + " len=" + value.length + " " + hex(value));
            return;
        }
        if (BallState.avgPacketIntervalMs > 180f) {
            BallState.anomalyNote = "Intervalo BLE lento (" + Math.round(BallState.avgPacketIntervalMs)
                    + " ms). Si la bola parpadea raro, presiona la palanca 1 vez.";
        } else if (BallState.anomalyCount == 0 && BallState.anomalyNote.startsWith("Intervalo")) {
            BallState.anomalyNote = "";
        }
        if (notifCount == 1 || notifCount % 250 == 0) {
            log("Entrada #" + notifCount + " desde " + uuid + " len=" + value.length);
        }
        // Solo formatear hex y notificar a la UI si alguien está observando (cada ~60 ms).
        long now = System.currentTimeMillis();
        boolean hasListeners;
        synchronized (listeners) { hasListeners = !listeners.isEmpty(); }
        if (hasListeners && now - lastUiNotifyMs >= 60) {
            lastUiNotifyMs = now;
            String h = hex(value);
            float dx = BallState.joyX, dy = BallState.joyY;
            boolean top = BallState.topPressed, joy = BallState.joyPressed;
            long n = notifCount;
            ui.post(() -> { for (Listener l : snapshot()) l.onInput(dx, dy, top, joy, h, n); });
        }
    }

    /** Parseo defensivo del formato descrito en PROTOCOLO.md. */
    private boolean tryParseInput(byte[] b) {
        if (b.length < 14 || b.length > 24) return false;
        int buttons = b[1] & 0xFF;
        if ((buttons & ~0x03) != 0) return false;
        int h0 = (b[2] >> 4) & 0xF, h1 = b[2] & 0xF, h2 = (b[3] >> 4) & 0xF, h3 = b[3] & 0xF;
        int rawJoyX = (h3 << 12) | (h0 << 8) | (h2 << 4) | h1;
        int rawJoyY = ((b[4] & 0xFF) << 8) | (b[5] & 0xFF);
        if (rawJoyX < 2000 || rawJoyX > 60000 || rawJoyY < 4000 || rawJoyY > 60000) return false;

        rawX = clamp(2f * (rawJoyX - JOY_X_MIN) / (JOY_X_MAX - JOY_X_MIN) - 1f);
        rawY = clamp(-(2f * (rawJoyY - JOY_Y_MIN) / (JOY_Y_MAX - JOY_Y_MIN) - 1f));

        boolean top = (buttons & 0x01) != 0;
        boolean joy = (buttons & 0x02) != 0;
        BallState.joyX = clamp(rawX - centerX);
        BallState.joyY = clamp(rawY - centerY);
        BallState.topPressed = top;
        BallState.joyPressed = joy;
        long pktNow = System.currentTimeMillis();
        if (lastInputPacketMs > 0) {
            long delta = pktNow - lastInputPacketMs;
            if (delta > 0 && delta < 2000) {
                BallState.avgPacketIntervalMs = BallState.avgPacketIntervalMs == 0f
                        ? delta
                        : BallState.avgPacketIntervalMs * 0.85f + delta * 0.15f;
            }
        }
        lastInputPacketMs = pktNow;
        BallState.lastPacketMs = pktNow;

        if (top != prevTop) log("Botón rojo " + (top ? "PRESIONADO" : "soltado"));
        if (joy != prevJoy) log("Botón palanca " + (joy ? "PRESIONADO" : "soltado"));
        prevTop = top; prevJoy = joy;
        return true;
    }

    private static float clamp(float v) {
        return Math.max(-1f, Math.min(1f, v));
    }

    private static String fmt(float v) {
        return String.format(Locale.US, "%.2f", v);
    }

    private static String hex(byte[] b) {
        if (b == null) return "(null)";
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format(Locale.US, "%02x", x));
        return sb.toString();
    }

    private static String printable(byte[] b) {
        if (b == null || b.length == 0) return "";
        for (byte x : b) if (x < 32 || x > 126) return "";
        return "  \"" + new String(b) + "\"";
    }

    private static String props(int p) {
        StringBuilder sb = new StringBuilder();
        if ((p & BluetoothGattCharacteristic.PROPERTY_READ) != 0) sb.append("READ ");
        if ((p & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) sb.append("WRITE ");
        if ((p & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) sb.append("WRITE_NR ");
        if ((p & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) sb.append("NOTIFY ");
        if ((p & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) sb.append("INDICATE ");
        return sb.toString().trim();
    }
}
