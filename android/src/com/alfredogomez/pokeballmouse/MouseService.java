package com.alfredogomez.pokeballmouse;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Servicio en primer plano (dispositivo conectado) dueño del mouse:
 * mantiene la conexión BLE (BallEngine) y la reconexión automática
 * aunque el usuario cierre la pantalla de la app o cambie de app.
 * Notificación discreta con acciones «Desactivar mouse» y «Abrir app».
 * START_STICKY: si HyperOS mata el proceso, Android lo reinicia y el
 * servicio retoma la reconexión a la bola guardada.
 */
public class MouseService extends Service implements BallEngine.Listener {

    public static final String ACTION_START = "com.alfredogomez.pokeballmouse.START_MOUSE";
    public static final String ACTION_STOP = "com.alfredogomez.pokeballmouse.STOP_MOUSE";

    private static final String CHANNEL = "pokeball-mouse";
    private static final int NOTIF_ID = 7;

    public static boolean mouseEnabledPref(Context ctx) {
        return ctx.getSharedPreferences("mouse", Context.MODE_PRIVATE)
                .getBoolean("enabled", false);
    }

    public static void setMouseEnabledPref(Context ctx, boolean on) {
        ctx.getSharedPreferences("mouse", Context.MODE_PRIVATE).edit()
                .putBoolean("enabled", on).apply();
        BallState.mouseEnabled = on;
    }

    /** Arranca el servicio (desde la app en primer plano o accesibilidad). */
    public static boolean start(Context ctx) {
        try {
            Intent i = new Intent(ctx, MouseService.class).setAction(ACTION_START);
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
            return true;
        } catch (RuntimeException e) {
            BallEngine.get(ctx).log("No pude iniciar el servicio del mouse: " + e.getMessage());
            return false;
        }
    }

    public static void stop(Context ctx) {
        try { ctx.stopService(new Intent(ctx, MouseService.class)); }
        catch (RuntimeException ignored) {}
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            // Acción «Desactivar mouse» de la notificación.
            setMouseEnabledPref(this, false);
            BallState.scrollMode = false;
            BallEngine.get(this).log("Mouse desactivado desde la notificación.");
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        BallState.mouseEnabled = mouseEnabledPref(this);
        showNotification();
        BallEngine engine = BallEngine.get(this);
        engine.addListener(this); // para reflejar la batería en la notificación
        engine.log("Servicio del mouse activo en segundo plano (sin abrir la app).");
        engine.allowReconnect();
        return START_STICKY;
    }

    // ---------- BallEngine.Listener (solo batería) ----------
    @Override public void onLog(String fullLog) {}
    @Override public void onStatus(String status) {}
    @Override public void onServices(String listing) {}
    @Override public void onInput(float x, float y, boolean t, boolean j, String h, long n) {}
    @Override public void onBattery(int pct, int present) {
        // Actualizar la notificación permanente con el porcentaje en vivo.
        if (!mouseEnabledPref(this)) return;
        try { showNotification(); } catch (RuntimeException ignored) {}
    }

    @Override public void onDestroy() {
        BallEngine.get(this).removeListener(this);
        // Si el sistema lo mata con el mouse encendido, START_STICKY lo
        // reinicia; la conexión autoConnect se retoma en onStartCommand.
        super.onDestroy();
    }

    private void showNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL, "Poké Ball Mouse", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Avisa mientras el mouse de la Poké Ball está activo.");
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, MouseService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        int pct = BallState.batteryPercent;
        String title = pct >= 0
                ? "Poké Ball Mouse · batería " + pct + "%"
                : "Poké Ball Mouse activo";
        String text = BallState.connected
                ? (pct >= 0 ? "Bola conectada · batería " + pct + "% en tiempo real."
                            : "Bola conectada. Leyendo batería…")
                : "Funciona sin abrir la app. Botón rojo de la bola para despertarla.";
        Notification n = new Notification.Builder(this, CHANNEL)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_stat_pokeball)
                .setContentIntent(openPi)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Abrir app", openPi).build())
                .addAction(new Notification.Action.Builder(null, "Desactivar mouse", stopPi).build())
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }
}
