package com.alfredogomez.pokeballmouse;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;

/**
 * Mouse en cualquier app: puntero visible en overlay + gestos de accesibilidad.
 * - Palanca: mueve el puntero, velocidad proporcional (zona muerta 15%).
 * - Presionar palanca: toque (clic) donde está el puntero.
 * - Botón rojo: Atrás (con espera breve para detectar doble toque).
 * - Botón rojo mantenido 1 s: Inicio.
 * - Doble toque rápido del botón rojo: alterna modo scroll
 *   (palanca arriba/abajo desplaza donde está el puntero).
 * Solo actúa si el interruptor de la app está encendido y la bola conectada.
 * No lee contenido de pantalla (canRetrieveWindowContent=false).
 */
public class MouseAccessibilityService extends AccessibilityService {

    private static final float DEADZONE = 0.15f;
    private static final long TICK_MS = 20;
    private static final long DOUBLE_TAP_MS = 400;
    private static final long LONG_PRESS_MS = 1000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private CursorView cursorView;
    private WindowManager.LayoutParams cursorParams;
    private boolean overlayShown = false;

    private boolean prevJoyPressed = false;
    private boolean prevTopPressed = false;
    private long topDownMs = 0L;
    private boolean topLongFired = false;
    private long lastShortReleaseMs = 0L;
    private Runnable pendingBack = null;
    private long lastScrollMs = 0L;
    private long lastTickMs = 0L;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            poll();
            handler.postDelayed(this, TICK_MS);
        }
    };

    @Override protected void onServiceConnected() {
        BallState.accessibilityReady = true;
        BallState.mouseEnabled = MouseService.mouseEnabledPref(this);
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        handler.post(tick);
        // Si el mouse quedó encendido, retomar el servicio BLE sin abrir la app.
        if (BallState.mouseEnabled) MouseService.start(this);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { /* no leemos eventos */ }

    @Override public void onInterrupt() { }

    @Override public boolean onUnbind(Intent intent) {
        BallState.accessibilityReady = false;
        handler.removeCallbacks(tick);
        hideOverlay();
        return super.onUnbind(intent);
    }

    private boolean active() {
        return BallState.mouseEnabled && BallState.connected
                && System.currentTimeMillis() - BallState.lastPacketMs < 2000;
    }

    private void poll() {
        long now = System.currentTimeMillis();
        long dt = lastTickMs == 0 ? TICK_MS : Math.min(100, now - lastTickMs);
        lastTickMs = now;

        if (!BallState.mouseEnabled) {
            hideOverlay();
            prevJoyPressed = BallState.joyPressed;
            prevTopPressed = BallState.topPressed;
            return;
        }
        ensureOverlay();
        if (cursorView != null) cursorView.refreshIfChanged();
        if (!active()) {
            prevJoyPressed = BallState.joyPressed;
            prevTopPressed = BallState.topPressed;
            return;
        }

        // --- Botón rojo ---
        if (BallState.topPressed && !prevTopPressed) {
            topDownMs = now;
            topLongFired = false;
        }
        if (BallState.topPressed && !topLongFired && now - topDownMs >= LONG_PRESS_MS) {
            cancelPendingBack();
            performGlobalAction(GLOBAL_ACTION_HOME);
            topLongFired = true;
            lastShortReleaseMs = 0;
        }
        if (!BallState.topPressed && prevTopPressed && !topLongFired) {
            if (now - lastShortReleaseMs <= DOUBLE_TAP_MS && pendingBack != null) {
                // Doble toque: alternar modo scroll, sin hacer Atrás.
                cancelPendingBack();
                BallState.scrollMode = !BallState.scrollMode;
                lastShortReleaseMs = 0;
                toast(BallState.scrollMode
                        ? "Modo scroll: palanca arriba/abajo desplaza"
                        : "Modo mouse: palanca mueve el puntero");
                if (cursorView != null) {
                    // Redibujo inmediato en AMBOS sentidos (bug 24-dic:
                    // el anillo azul no se quitaba al salir de scroll).
                    cursorView.invalidate();
                    cursorView.postInvalidateDelayed(50);
                    cursorView.postInvalidateDelayed(150);
                }
            } else {
                lastShortReleaseMs = now;
                pendingBack = () -> {
                    pendingBack = null;
                    performGlobalAction(GLOBAL_ACTION_BACK);
                };
                handler.postDelayed(pendingBack, DOUBLE_TAP_MS);
            }
        }
        prevTopPressed = BallState.topPressed;

        // --- Presionar palanca = clic en el puntero ---
        if (BallState.joyPressed && !prevJoyPressed) tapAtCursor();
        prevJoyPressed = BallState.joyPressed;

        // --- Palanca ---
        float x = BallState.joyX, y = BallState.joyY;
        float mag = (float) Math.hypot(x, y);
        if (mag <= DEADZONE) return;
        float scaled = Math.min(1f, (mag - DEADZONE) / (1f - DEADZONE));
        float ux = x / mag, uy = y / mag;

        if (BallState.scrollMode) {
            if (now - lastScrollMs >= 300 && Math.abs(y) > 0.35f) {
                // Palanca arriba = subir en la página (dedo baja), como la rueda.
                scrollAtCursor(y > 0 ? 1f : -1f, scaled);
                lastScrollMs = now;
            }
        } else {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            float maxSpeedPxPerSec = 950f * dm.density; // rápido al fondo, fino cerca del centro
            float speed = maxSpeedPxPerSec * scaled * scaled;
            moveCursor(ux * speed * dt / 1000f, -uy * speed * dt / 1000f);
        }
    }

    private void cancelPendingBack() {
        if (pendingBack != null) {
            handler.removeCallbacks(pendingBack);
            pendingBack = null;
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ---------- Overlay ----------
    private void ensureOverlay() {
        if (overlayShown || wm == null) return;
        if (!Settings.canDrawOverlays(this)) return; // falta permiso «mostrar sobre otras apps»
        DisplayMetrics dm = getResources().getDisplayMetrics();
        if (BallState.cursorX < 0) {
            BallState.cursorX = dm.widthPixels / 2f;
            BallState.cursorY = dm.heightPixels / 2f;
        }
        int size = Math.round(64 * dm.density); // ventana del puntero; la bola mide ~34dp
        cursorParams = new WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        cursorParams.gravity = Gravity.TOP | Gravity.START;
        cursorParams.x = Math.round(BallState.cursorX - size / 2f);
        cursorParams.y = Math.round(BallState.cursorY - size / 2f);
        cursorView = new CursorView(this);
        try {
            wm.addView(cursorView, cursorParams);
            overlayShown = true;
        } catch (RuntimeException e) {
            overlayShown = false;
        }
    }

    private void hideOverlay() {
        if (overlayShown && wm != null && cursorView != null) {
            try { wm.removeView(cursorView); } catch (RuntimeException ignored) {}
        }
        overlayShown = false;
        cursorView = null;
    }

    private void moveCursor(float dx, float dy) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        BallState.cursorX = clamp(BallState.cursorX + dx, 0, dm.widthPixels - 1);
        BallState.cursorY = clamp(BallState.cursorY + dy, 0, dm.heightPixels - 1);
        if (overlayShown && cursorView != null && cursorParams != null) {
            int size = cursorParams.width;
            cursorParams.x = Math.round(BallState.cursorX - size / 2f);
            cursorParams.y = Math.round(BallState.cursorY - size / 2f);
            try { wm.updateViewLayout(cursorView, cursorParams); }
            catch (RuntimeException ignored) {}
        }
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ---------- Gestos ----------
    private void tapAtCursor() {
        BallState.clickPulseMs = System.currentTimeMillis();
        if (cursorView != null) cursorView.invalidate();
        Path p = new Path();
        p.moveTo(BallState.cursorX, BallState.cursorY);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 60))
                .build();
        dispatchGesture(g, null, null);
    }

    /** dirY: +1 dedo baja (sube la página), -1 dedo sube (baja la página). */
    private void scrollAtCursor(float dirY, float strength) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float dist = dm.heightPixels * (0.18f + 0.30f * strength);
        float cx = BallState.cursorX;
        float cy = clamp(BallState.cursorY, dist * 0.6f, dm.heightPixels - dist * 0.6f);
        Path p = new Path();
        p.moveTo(cx, cy);
        p.lineTo(cx, cy + dirY * dist);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 200))
                .build();
        dispatchGesture(g, null, null);
    }

    /**
     * Puntero v2.2 nivel videojuego: render CGI (diseño original)
     * embebido a alta resolución y escalado por densidad con filtrado
     * suave; a 34dp nunca pixela. Encima, Canvas dibuja lo dinámico: el
     * anillo de color en el CENTRO, alrededor del botón (aprobado por
     * el usuario el 2026-12-24): batería verde/amarillo/rojo proporcional al
     * %, o azul con flechitas en modo scroll. El botón es pieza aparte
     * con color propio (blanco normal, ámbar al clic en el render
     * cgiClick), independiente del anillo. Si el render no estuviera,
     * BallArt dibuja la esfera vectorial de respaldo y el mismo anillo.
     * La punta de clic es el centro exacto de la bola.
     */
    static class CursorView extends View {
        private final float density;
        private Bitmap cgiNormal;
        private Bitmap cgiClick;
        private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG
                | Paint.FILTER_BITMAP_FLAG);
        private int lastBatteryShown = Integer.MIN_VALUE;
        private boolean lastScrollShown = false;
        private long lastForcedRedrawMs = 0L;

        CursorView(Context c) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            try {
                cgiNormal = BitmapFactory.decodeResource(
                        c.getResources(), R.drawable.puntero_cgi);
                cgiClick = BitmapFactory.decodeResource(
                        c.getResources(), R.drawable.puntero_cgi_click);
            } catch (RuntimeException ignored) {
                cgiNormal = null;
                cgiClick = null;
            }
        }

        private float dp(float v) { return v * density; }

        /**
         * La accesibilidad llama esto en cada tick (20 ms): si el estado
         * (scroll/batería) difiere de lo último DIBUJADO, pedir redibujo.
         * lastScrollShown/lastBatteryShown solo se actualizan en onDraw,
         * así que si un frame se pierde se reintenta en el siguiente tick
         * hasta que el anillo aparezca/desaparezca de verdad. Además, un
         * redibujo forzado cada 500 ms garantiza sincronía pase lo que pase.
         */
        void refreshIfChanged() {
            long now = System.currentTimeMillis();
            if (BallState.batteryPercent != lastBatteryShown
                    || BallState.scrollMode != lastScrollShown
                    || now - lastForcedRedrawMs >= 500) {
                lastForcedRedrawMs = now;
                invalidate();
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = dp(17f); // bola de ~34dp de diámetro
            lastBatteryShown = BallState.batteryPercent;
            lastScrollShown = BallState.scrollMode;

            long sinceClick = System.currentTimeMillis() - BallState.clickPulseMs;
            float pulse = sinceClick < 300 ? 1f - sinceClick / 300f : 0f;
            if (pulse > 0f) postInvalidateDelayed(16);

            Bitmap bmp = (pulse > 0.35f && cgiClick != null) ? cgiClick : cgiNormal;
            float ringScale;
            if (bmp != null) {
                // El render trae la bola al ~68% del lienzo (con sombra);
                // se escala para que la bola mida 34dp y el centro coincida.
                ringScale = 1f + 0.05f * pulse;
                float side = (2f * r) / 0.68f * ringScale;
                RectF dst = new RectF(cx - side / 2f, cy - side / 2f,
                        cx + side / 2f, cy + side / 2f);
                canvas.drawBitmap(bmp, null, dst, bmpPaint);
            } else {
                BallArt.drawBall(canvas, cx, cy, r, pulse);
                ringScale = 1f + 0.18f * pulse; // el botón vectorial pulsa así
            }
            // Anillo central SOBRE la bola, alrededor del botón: el botón
            // conserva su color (ámbar al clic) y el anillo lleva el estado.
            BallArt.drawCenterRing(canvas, cx, cy, r,
                    BallState.batteryPercent, BallState.scrollMode, ringScale);
        }
    }
}
