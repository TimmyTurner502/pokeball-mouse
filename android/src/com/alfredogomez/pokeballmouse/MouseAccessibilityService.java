package com.alfredogomez.pokeballmouse;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.FrameLayout;
import android.widget.Toast;

/**
 * Mouse en cualquier app (v2.3): puntero CGI visible en overlay + gestos
 * de accesibilidad + Scroll 2D (vertical + lateral) + perfiles por app.
 *
 * Controles globales:
 * - Palanca: mueve el puntero (velocidad proporcional, zona muerta 15%).
 * - Presionar palanca (toque): clic. Doble presión rápida: doble clic
 *   (en TikTok/Reels = Like). Mantener palanca: clic largo / arrastrar.
 * - Botón rojo corto: Atrás.
 * - Botón rojo mantenido 1 s: Inicio.
 * - Doble toque rápido del botón rojo: alterna Mouse ↔ Scroll 2D / modo
 *   del perfil (en Cámara: dispara foto).
 *
 * No lee contenido de pantalla (canRetrieveWindowContent=false); solo lee
 * event.getPackageName() de TYPE_WINDOW_STATE_CHANGED para elegir perfil.
 */
public class MouseAccessibilityService extends AccessibilityService {

    private static final float DEADZONE = 0.14f;
    private static final long TICK_MS = 16;
    private static final long IDLE_POLL_MS = 40; // ~25 Hz liviano en reposo (0% CPU)
    private static final long SHRINK_AFTER_IDLE_MS = 350; // §172: encoger a 64dp al soltar
    private static final long HIDE_AFTER_IDLE_MS = 5000;  // §172: quitar overlay (0% tapado) tras 5 s
    private static final long DOUBLE_TAP_MS = 220; // más rápido: Atrás responde casi al instante
    private static final long LONG_PRESS_MS = 800;
    private static final long STICK_WARN_MS = 1000; // §168: evitar activar Play Mode de fábrica (~2 s)

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private AudioManager audio;
    private FrameLayout overlayRoot;
    private CursorView cursorView;
    private int cursorSizePx = 0;
    private WindowManager.LayoutParams cursorParams;
    private boolean overlayShown = false;
    private boolean overlayExpanded = false; // true = MATCH_PARENT (solo al mover), false = 64dp
    private long lastActivityMs = 0L;

    // Estado botón rojo
    private boolean prevTopPressed = false;
    private long topDownMs = 0L;
    private boolean topLongFired = false;
    private long lastShortReleaseMs = 0L;
    private Runnable pendingBack = null;

    // Estado botón palanca (v2.7.0: SOLO toque corto para no activar Play Mode ~2 s de fábrica)
    private boolean prevJoyPressed = false;
    private long joyDownMs = 0L;
    private boolean joyHoldWarned = false;
    private long lastJoyClickMs = 0L;
    private Runnable pendingJoyTap = null;
    private GestureDescription.StrokeDescription activeDragStroke = null;
    private float lastDragX = 0f, lastDragY = 0f;

    // Scroll 2D / acciones repetidas
    private long lastScrollMs = 0L;
    private long lastActionMs = 0L;
    private long lastTickMs = 0L;
    private long lastFrameNanos = 0L;
    private boolean choreographerActive = false;
    private float smoothX = 0f, smoothY = 0f;

    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override public void doFrame(long frameTimeNanos) {
            if (!choreographerActive) return;
            long dtMs = lastFrameNanos == 0L ? TICK_MS
                    : Math.max(1L, Math.min(50L, (frameTimeNanos - lastFrameNanos) / 1_000_000L));
            lastFrameNanos = frameTimeNanos;
            boolean busy = poll(dtMs);
            if (busy && choreographerActive) {
                Choreographer.getInstance().postFrameCallback(this);
            } else {
                choreographerActive = false;
                lastFrameNanos = 0L;
                handler.postDelayed(idleWake, IDLE_POLL_MS);
            }
        }
    };

    private final Runnable idleWake = new Runnable() {
        @Override public void run() {
            if (!BallState.accessibilityReady) return;
            boolean busy = poll(IDLE_POLL_MS);
            if (busy) {
                choreographerActive = true;
                lastFrameNanos = 0L;
                Choreographer.getInstance().postFrameCallback(frameCallback);
            } else {
                handler.postDelayed(this, IDLE_POLL_MS);
            }
        }
    };

    public static boolean autoProfilesPref(Context ctx) {
        return ctx.getSharedPreferences("mouse", Context.MODE_PRIVATE)
                .getBoolean("auto_profiles", true);
    }

    public static void setAutoProfilesPref(Context ctx, boolean on) {
        ctx.getSharedPreferences("mouse", Context.MODE_PRIVATE).edit()
                .putBoolean("auto_profiles", on).apply();
        BallState.autoProfilesEnabled = on;
        if (!on) BallState.activeProfile = AppProfile.BASE;
    }

    @Override protected void onServiceConnected() {
        BallState.accessibilityReady = true;
        BallState.mouseEnabled = MouseService.mouseEnabledPref(this);
        BallState.autoProfilesEnabled = autoProfilesPref(this);
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        handler.post(idleWake);
        if (BallState.mouseEnabled) MouseService.start(this);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkgCs = event.getPackageName();
        if (pkgCs == null) return;
        String pkg = pkgCs.toString();
        if (pkg.isEmpty() || pkg.equals(getPackageName()) || pkg.equals("com.android.systemui")) return;
        if (pkg.equals(BallState.activePackage)) return;

        BallState.activePackage = pkg;
        AppProfile next = BallState.autoProfilesEnabled ? AppProfile.forPackage(pkg) : AppProfile.BASE;
        if (next != BallState.activeProfile) {
            BallState.activeProfile = next;
            // §166: NO cambiar scrollMode automáticamente al entrar/salir de una app.
            // Solo cambia cuando Freddy hace doble toque del botón rojo o apaga el mouse.
            if (cursorView != null) cursorView.invalidate();
        }
    }

    @Override public void onInterrupt() { }

    @Override public boolean onUnbind(Intent intent) {
        BallState.accessibilityReady = false;
        choreographerActive = false;
        Choreographer.getInstance().removeFrameCallback(frameCallback);
        handler.removeCallbacks(idleWake);
        endDragIfActive();
        hideOverlay();
        return super.onUnbind(intent);
    }

    private boolean active() {
        return BallState.mouseEnabled && BallState.connected
                && System.currentTimeMillis() - BallState.lastPacketMs < 2000;
    }

    private boolean poll(long dt) {
        long now = System.currentTimeMillis();
        lastTickMs = now;

        if (!BallState.mouseEnabled) {
            endDragIfActive();
            hideOverlay();
            prevJoyPressed = BallState.joyPressed;
            prevTopPressed = BallState.topPressed;
            return false;
        }
        if (!active()) {
            endDragIfActive();
            // §172: si la bola duerme / no hay enlace, quitar el overlay para dejar 0% tapado.
            hideOverlay();
            prevJoyPressed = BallState.joyPressed;
            prevTopPressed = BallState.topPressed;
            return false;
        }
        if (cursorView != null) cursorView.refreshIfChanged();

        AppProfile profile = BallState.autoProfilesEnabled ? BallState.activeProfile : AppProfile.BASE;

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
                cancelPendingBack();
                lastShortReleaseMs = 0;
                if (profile == AppProfile.CAMERA) {
                    // Decisión de Freddy: en Cámara, doble toque del botón rojo dispara foto.
                    triggerCameraShutter();
                    toast("Foto");
                } else {
                    BallState.scrollMode = !BallState.scrollMode;
                    toast(scrollModeHint(profile));
                    forceRedrawCursor();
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

        // --- Leer palanca: respuesta directa con mínimo suavizado (cero sensación pegajosa) ---
        long ageMs = now - BallState.lastPacketMs;
        float rawX = ageMs > 150 ? 0f : BallState.joyX;
        float rawY = ageMs > 150 ? 0f : BallState.joyY;
        smoothX = smoothX * 0.15f + rawX * 0.85f;
        smoothY = smoothY * 0.15f + rawY * 0.85f;
        float x = smoothX, y = smoothY;
        float mag = (float) Math.hypot(x, y);
        float scaled = mag > DEADZONE ? Math.min(1f, (mag - DEADZONE) / (1f - DEADZONE)) : 0f;
        float ux = mag > 0.001f ? x / mag : 0f;
        float uy = mag > 0.001f ? y / mag : 0f;

        // --- Botón de palanca: v2.7.0 SOLO toque corto (0 ms) para evitar Play Mode (~2 s) ---
        if (BallState.joyPressed && !prevJoyPressed) {
            joyDownMs = now;
            joyHoldWarned = false;
        }
        if (BallState.joyPressed && !joyHoldWarned && now - joyDownMs >= STICK_WARN_MS) {
            joyHoldWarned = true;
            BallState.anomalyNote = "Palanca mantenida >=1 s: suéltala para no activar el modo de juego de fábrica (~2 s).";
            toast("Suelta la palanca (mantenerla ~2 s activa el modo de juego de fábrica)");
        }
        if (!BallState.joyPressed && prevJoyPressed) {
            if (!joyHoldWarned) {
                handleJoyShortClick(now, profile);
            }
        }
        prevJoyPressed = BallState.joyPressed;

        boolean animatingClick = (now - BallState.clickPulseMs) < 320;
        boolean buttonHeld = BallState.topPressed || BallState.joyPressed;
        if (mag <= DEADZONE) {
            if (buttonHeld || animatingClick) {
                lastActivityMs = now;
                ensureOverlay(false);
                return true;
            }
            // §172: tras soltar, encoger a 64dp; tras 5 s en reposo, ocultar por completo.
            if (overlayShown) {
                long idleMs = now - lastActivityMs;
                if (idleMs >= HIDE_AFTER_IDLE_MS) {
                    hideOverlay();
                } else if (overlayExpanded && idleMs >= SHRINK_AFTER_IDLE_MS) {
                    shrinkOverlayToSmall();
                }
            }
            return false;
        }

        lastActivityMs = now;
        ensureOverlay(!BallState.scrollMode);

        if (BallState.scrollMode) {
            handleScrollOrProfileAxis(now, profile, x, y, scaled);
        } else {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            float maxSpeedPxPerSec = 1050f * dm.density;
            // Curva ágil (0.45 lineal + 0.55 cuadrática): preciso al inicio sin sentirse lento.
            float speed = maxSpeedPxPerSec * (0.45f * scaled + 0.55f * scaled * scaled);
            moveCursor(ux * speed * dt / 1000f, -uy * speed * dt / 1000f);
        }
        return true;
    }

    private String scrollModeHint(AppProfile profile) {
        if (!BallState.scrollMode) return "Modo mouse: palanca mueve el puntero";
        switch (profile) {
            case MUSIC: return "Modo Música: izq/der canción, arriba/abajo volumen, clic pausa";
            case VIDEO: return "Modo Video: izq/der adelantar/atrasar, arriba/abajo volumen";
            case REELS: return "Modo Videos cortos: arriba/abajo cambia video, doble clic Like";
            case GALLERY: return "Modo Galería: izq/der foto, arriba/abajo zoom";
            case READING: return "Modo Lectura: izq/der página, arriba/abajo scroll";
            case CAMERA: return "Modo Cámara: arriba/abajo zoom, doble toque rojo toma foto";
            case MAPS: return "Modo Mapas: arriba/abajo zoom, izq/der mover";
            case LAUNCHER: return "Modo Inicio 2D: izq/der páginas, arriba cajón, abajo notif.";
            default: return "Modo Scroll 2D: arriba/abajo e izq/der";
        }
    }

    private void handleJoyShortClick(long now, AppProfile profile) {
        if (BallState.scrollMode && (profile == AppProfile.MUSIC || profile == AppProfile.VIDEO)) {
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            pulseCursor();
            return;
        }
        // v2.6.1: CERO retraso (0 ms) en cada clic.
        // Dos clics seguidos rápidos actúan nativamente como doble clic / Like en cualquier app.
        cancelPendingJoyTap();
        if (BallState.scrollMode && profile == AppProfile.REELS) {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            tapAt(dm.widthPixels / 2f, dm.heightPixels / 2f);
        } else {
            tapAtCursor();
        }
    }

    /**
     * Scroll 2D con bloqueo de eje dominante (dead-zone angular) para no
     * mezclar desplazamiento lateral con vertical.
     */
    private void handleScrollOrProfileAxis(long now, AppProfile profile, float x, float y, float scaled) {
        boolean horizontal = Math.abs(x) > Math.abs(y) * 1.15f;
        boolean vertical = Math.abs(y) > Math.abs(x) * 1.15f;
        if (!horizontal && !vertical) return;
        float axisVal = horizontal ? x : y;
        if (Math.abs(axisVal) < 0.35f) return;

        switch (profile) {
            case MUSIC:
                if (horizontal && now - lastActionMs >= 450) {
                    sendMediaKey(x > 0 ? KeyEvent.KEYCODE_MEDIA_NEXT : KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                    lastActionMs = now;
                } else if (vertical && now - lastActionMs >= 160) {
                    adjustVolume(y > 0);
                    lastActionMs = now;
                }
                return;
            case VIDEO:
                if (horizontal && now - lastActionMs >= 420) {
                    sendMediaKey(x > 0 ? KeyEvent.KEYCODE_MEDIA_FAST_FORWARD : KeyEvent.KEYCODE_MEDIA_REWIND);
                    lastActionMs = now;
                } else if (vertical && now - lastActionMs >= 160) {
                    adjustVolume(y > 0);
                    lastActionMs = now;
                }
                return;
            case CAMERA:
                if (vertical && now - lastScrollMs >= 260) {
                    pinchZoomAtCenter(y > 0);
                    lastScrollMs = now;
                } else if (horizontal && now - lastActionMs >= 600) {
                    // Nota honesta: CameraManager.setTorchMode se bloquea con la cámara abierta
                    // y canRetrieveWindowContent=false protege la privacidad del usuario.
                    toast("Flash: usa el botón Flash en pantalla (Android bloquea el flash externo en Cámara)");
                    lastActionMs = now;
                }
                return;
            case GALLERY:
            case MAPS:
                if (vertical && now - lastScrollMs >= 260) {
                    pinchZoomAtCursor(y > 0);
                    lastScrollMs = now;
                } else if (horizontal && now - lastScrollMs >= 320) {
                    swipeHorizontal(x > 0 ? -1f : 1f, scaled);
                    lastScrollMs = now;
                }
                return;
            case LAUNCHER:
                if (now - lastScrollMs >= 340) {
                    if (horizontal) {
                        swipeHorizontal(x > 0 ? -1f : 1f, scaled);
                    } else if (y > 0) {
                        // Arriba = cajón de apps (dedo sube)
                        scrollVertical(-1f, 0.85f);
                    } else {
                        // Abajo = panel de notificaciones
                        performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
                    }
                    lastScrollMs = now;
                }
                return;
            case REELS:
                if (now - lastScrollMs >= 360) {
                    if (vertical) {
                        // Arriba = siguiente video (dedo sube)
                        scrollVertical(y > 0 ? -1f : 1f, 0.8f);
                    } else {
                        swipeHorizontal(x > 0 ? -1f : 1f, 0.75f);
                    }
                    lastScrollMs = now;
                }
                return;
            case READING:
            case BASE:
            default:
                if (now - lastScrollMs >= 300) {
                    if (horizontal) {
                        // Palanca derecha = ir a la derecha (dedo desliza hacia la izquierda).
                        swipeHorizontal(x > 0 ? -1f : 1f, scaled);
                    } else {
                        // Palanca arriba = subir en la página (dedo baja), como la rueda.
                        scrollVertical(y > 0 ? 1f : -1f, scaled);
                    }
                    lastScrollMs = now;
                }
        }
    }

    private void sendMediaKey(int keyCode) {
        long t = SystemClock.uptimeMillis();
        // 1) Broadcast explícito al reproductor en primer plano (Musicolet, NouTube, etc.).
        String targetPkg = BallState.activePackage;
        if (targetPkg != null && !targetPkg.isEmpty()) {
            try {
                Intent down = new Intent(Intent.ACTION_MEDIA_BUTTON);
                down.setPackage(targetPkg);
                down.putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keyCode, 0));
                sendOrderedBroadcast(down, null);

                Intent up = new Intent(Intent.ACTION_MEDIA_BUTTON);
                up.setPackage(targetPkg);
                up.putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(t, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, keyCode, 0));
                sendOrderedBroadcast(up, null);
            } catch (RuntimeException ignored) {}
        }
        // 2) Respaldo estándar vía AudioManager (para reproductores con MediaSession activa).
        if (audio != null) {
            audio.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keyCode, 0));
            audio.dispatchMediaKeyEvent(new KeyEvent(t, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, keyCode, 0));
        }
    }

    private void adjustVolume(boolean up) {
        if (audio == null) return;
        audio.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                up ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                AudioManager.FLAG_SHOW_UI);
    }

    private void triggerCameraShutter() {
        // Sin INJECT_EVENTS no se puede emitir KEYCODE_VOLUME_UP a otra app;
        // tocamos la zona estándar del obturador (inferior central).
        DisplayMetrics dm = getResources().getDisplayMetrics();
        tapAt(dm.widthPixels / 2f, dm.heightPixels * 0.86f);
    }

    private void cancelPendingBack() {
        if (pendingBack != null) {
            handler.removeCallbacks(pendingBack);
            pendingBack = null;
        }
    }

    private void cancelPendingJoyTap() {
        if (pendingJoyTap != null) {
            handler.removeCallbacks(pendingJoyTap);
            pendingJoyTap = null;
        }
    }

    private void forceRedrawCursor() {
        if (cursorView != null) {
            cursorView.invalidate();
            cursorView.postInvalidateDelayed(50);
            cursorView.postInvalidateDelayed(150);
        }
    }

    private void pulseCursor() {
        BallState.clickPulseMs = System.currentTimeMillis();
        if (cursorView != null) cursorView.invalidate();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ---------- Overlay híbrido (§172: cero bloqueo en pantallas sensibles) ----------
    private WindowManager.LayoutParams buildOverlayParams(boolean expanded) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                expanded ? WindowManager.LayoutParams.MATCH_PARENT : cursorSizePx,
                expanded ? WindowManager.LayoutParams.MATCH_PARENT : cursorSizePx,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        if (!expanded) {
            p.x = Math.round(BallState.cursorX - cursorSizePx / 2f);
            p.y = Math.round(BallState.cursorY - cursorSizePx / 2f);
        }
        return p;
    }

    private void ensureOverlay(boolean expanded) {
        if (wm == null || !Settings.canDrawOverlays(this)) return;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        if (cursorSizePx == 0) cursorSizePx = Math.round(64 * dm.density);
        if (BallState.cursorX < 0) {
            BallState.cursorX = dm.widthPixels / 2f;
            BallState.cursorY = dm.heightPixels / 2f;
        }
        if (overlayShown) {
            if (expanded && !overlayExpanded) expandOverlayToFull();
            else if (!expanded && overlayExpanded) shrinkOverlayToSmall();
            return;
        }
        cursorParams = buildOverlayParams(expanded);
        overlayRoot = new FrameLayout(this);
        overlayRoot.setWillNotDraw(true);
        cursorView = new CursorView(this);
        cursorView.setLayoutParams(new FrameLayout.LayoutParams(cursorSizePx, cursorSizePx));
        if (expanded) {
            cursorView.setTranslationX(BallState.cursorX - cursorSizePx / 2f);
            cursorView.setTranslationY(BallState.cursorY - cursorSizePx / 2f);
        } else {
            cursorView.setTranslationX(0f);
            cursorView.setTranslationY(0f);
        }
        overlayRoot.addView(cursorView);
        try {
            wm.addView(overlayRoot, cursorParams);
            overlayShown = true;
            overlayExpanded = expanded;
        } catch (RuntimeException e) {
            overlayShown = false;
            overlayExpanded = false;
            overlayRoot = null;
            cursorView = null;
        }
    }

    private void expandOverlayToFull() {
        if (!overlayShown || overlayExpanded || wm == null || overlayRoot == null || cursorView == null) return;
        cursorParams = buildOverlayParams(true);
        cursorView.setTranslationX(BallState.cursorX - cursorSizePx / 2f);
        cursorView.setTranslationY(BallState.cursorY - cursorSizePx / 2f);
        try {
            wm.updateViewLayout(overlayRoot, cursorParams);
            overlayExpanded = true;
        } catch (RuntimeException ignored) {}
    }

    private void shrinkOverlayToSmall() {
        if (!overlayShown || !overlayExpanded || wm == null || overlayRoot == null || cursorView == null) return;
        cursorParams = buildOverlayParams(false);
        cursorView.setTranslationX(0f);
        cursorView.setTranslationY(0f);
        try {
            wm.updateViewLayout(overlayRoot, cursorParams);
            overlayExpanded = false;
        } catch (RuntimeException ignored) {}
    }

    private void hideOverlay() {
        if (overlayShown && wm != null && overlayRoot != null) {
            try { wm.removeView(overlayRoot); } catch (RuntimeException ignored) {}
        }
        overlayShown = false;
        overlayExpanded = false;
        overlayRoot = null;
        cursorView = null;
    }

    private void moveCursor(float dx, float dy) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float nx = clamp(BallState.cursorX + dx, 0, dm.widthPixels - 1);
        float ny = clamp(BallState.cursorY + dy, 0, dm.heightPixels - 1);
        if (nx == BallState.cursorX && ny == BallState.cursorY) return;
        BallState.cursorX = nx;
        BallState.cursorY = ny;
        if (!overlayShown || cursorView == null) return;
        if (overlayExpanded) {
            // Solo translación de hardware mientras se mueve (0 IPC, 0 redraw).
            cursorView.setTranslationX(nx - cursorSizePx / 2f);
            cursorView.setTranslationY(ny - cursorSizePx / 2f);
        } else if (wm != null && overlayRoot != null && cursorParams != null) {
            cursorParams.x = Math.round(nx - cursorSizePx / 2f);
            cursorParams.y = Math.round(ny - cursorSizePx / 2f);
            try { wm.updateViewLayout(overlayRoot, cursorParams); }
            catch (RuntimeException ignored) {}
        }
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ---------- Gestos (blindados: nunca coordenadas negativas ni fuera de pantalla) ----------
    private boolean safeDispatch(GestureDescription g) {
        if (g == null) return false;
        try {
            return dispatchGesture(g, null, null);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private float safeX(float x) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        return clamp(x, 2f, Math.max(2f, dm.widthPixels - 3f));
    }

    private float safeY(float y) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        return clamp(y, 2f, Math.max(2f, dm.heightPixels - 3f));
    }

    private void tapAtCursor() {
        pulseCursor();
        tapAt(BallState.cursorX, BallState.cursorY);
    }

    private void tapAt(float x, float y) {
        Path p = new Path();
        p.moveTo(safeX(x), safeY(y));
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 60))
                .build();
        safeDispatch(g);
    }

    private void doubleTapAt(float x, float y) {
        pulseCursor();
        float sx = safeX(x), sy = safeY(y);
        Path p1 = new Path();
        p1.moveTo(sx, sy);
        Path p2 = new Path();
        p2.moveTo(sx, sy);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p1, 0, 50))
                .addStroke(new GestureDescription.StrokeDescription(p2, 110, 50))
                .build();
        safeDispatch(g);
    }

    private void longPressAtCursor() {
        pulseCursor();
        Path p = new Path();
        p.moveTo(safeX(BallState.cursorX), safeY(BallState.cursorY));
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 650))
                .build();
        safeDispatch(g);
    }

    private void startDrag(float x, float y) {
        pulseCursor();
        float sx = safeX(x), sy = safeY(y);
        Path p = new Path();
        p.moveTo(sx, sy);
        activeDragStroke = new GestureDescription.StrokeDescription(p, 0, 60, true);
        lastDragX = sx;
        lastDragY = sy;
        safeDispatch(new GestureDescription.Builder().addStroke(activeDragStroke).build());
    }

    private void continueDrag(float x, float y) {
        if (activeDragStroke == null) return;
        float nx = safeX(x), ny = safeY(y);
        Path p = new Path();
        p.moveTo(safeX(lastDragX), safeY(lastDragY));
        p.lineTo(nx, ny);
        try {
            activeDragStroke = activeDragStroke.continueStroke(p, 0, 55, true);
            lastDragX = nx;
            lastDragY = ny;
            safeDispatch(new GestureDescription.Builder().addStroke(activeDragStroke).build());
        } catch (RuntimeException e) {
            activeDragStroke = null;
        }
    }

    private void endDragIfActive() {
        if (activeDragStroke == null) return;
        Path p = new Path();
        p.moveTo(safeX(lastDragX), safeY(lastDragY));
        p.lineTo(safeX(BallState.cursorX), safeY(BallState.cursorY));
        try {
            GestureDescription.StrokeDescription fin = activeDragStroke.continueStroke(p, 0, 40, false);
            safeDispatch(new GestureDescription.Builder().addStroke(fin).build());
        } catch (RuntimeException ignored) {}
        activeDragStroke = null;
    }

    /** dirY: +1 dedo baja (sube la página), -1 dedo sube (baja la página). */
    private void scrollVertical(float dirY, float strength) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float maxW = dm.widthPixels, maxH = dm.heightPixels;
        float margin = Math.max(16f, maxH * 0.08f);
        float dist = maxH * (0.20f + 0.30f * strength);
        float cx = safeX(BallState.cursorX);
        float y0 = clamp(BallState.cursorY, margin, maxH - margin);
        float y1 = clamp(y0 + dirY * dist, margin, maxH - margin);
        // Si el puntero estaba muy pegado al borde, recentrar el recorrido del swipe.
        if (Math.abs(y1 - y0) < maxH * 0.16f) {
            y0 = dirY > 0 ? maxH * 0.25f : maxH * 0.75f;
            y1 = dirY > 0 ? maxH * 0.75f : maxH * 0.25f;
        }
        Path p = new Path();
        p.moveTo(cx, y0);
        p.lineTo(cx, y1);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 200))
                .build();
        safeDispatch(g);
    }

    /** dirX: -1 dedo va a la izquierda (avanza a la derecha), +1 dedo va a la derecha. */
    private void swipeHorizontal(float dirX, float strength) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float maxW = dm.widthPixels, maxH = dm.heightPixels;
        float margin = Math.max(16f, maxW * 0.08f);
        float dist = maxW * (0.30f + 0.35f * strength);
        float cy = safeY(BallState.cursorY);
        float x0 = clamp(BallState.cursorX, margin, maxW - margin);
        float x1 = clamp(x0 + dirX * dist, margin, maxW - margin);
        // Si el puntero estaba pegado al borde lateral, usar un recorrido centrado completo.
        if (Math.abs(x1 - x0) < maxW * 0.22f) {
            x0 = dirX > 0 ? maxW * 0.18f : maxW * 0.82f;
            x1 = dirX > 0 ? maxW * 0.82f : maxW * 0.18f;
        }
        Path p = new Path();
        p.moveTo(x0, cy);
        p.lineTo(x1, cy);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 220))
                .build();
        safeDispatch(g);
    }

    private void pinchZoomAtCenter(boolean zoomIn) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        pinchZoomAt(dm.widthPixels / 2f, dm.heightPixels / 2f, zoomIn);
    }

    private void pinchZoomAtCursor(boolean zoomIn) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float cx = clamp(BallState.cursorX, 260f, Math.max(260f, dm.widthPixels - 260f));
        float cy = clamp(BallState.cursorY, 260f, Math.max(260f, dm.heightPixels - 260f));
        pinchZoomAt(cx, cy, zoomIn);
    }

    private void pinchZoomAt(float cx, float cy, boolean zoomIn) {
        float near = 70f, far = 240f;
        float s0 = zoomIn ? near : far;
        float s1 = zoomIn ? far : near;
        float sy = safeY(cy);
        Path p1 = new Path();
        p1.moveTo(safeX(cx - s0), sy);
        p1.lineTo(safeX(cx - s1), sy);
        Path p2 = new Path();
        p2.moveTo(safeX(cx + s0), sy);
        p2.lineTo(safeX(cx + s1), sy);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p1, 0, 240))
                .addStroke(new GestureDescription.StrokeDescription(p2, 0, 240))
                .build();
        safeDispatch(g);
    }

    static class CursorView extends View {
        private final float density;
        private Bitmap cgiNormal;
        private Bitmap cgiClick;
        private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG
                | Paint.FILTER_BITMAP_FLAG);
        private int lastBatteryShown = Integer.MIN_VALUE;
        private boolean lastScrollShown = false;
        private AppProfile lastProfileShown = AppProfile.BASE;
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

        void refreshIfChanged() {
            if (BallState.batteryPercent != lastBatteryShown
                    || BallState.scrollMode != lastScrollShown
                    || BallState.activeProfile != lastProfileShown) {
                invalidate();
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float r = dp(17f);
            lastBatteryShown = BallState.batteryPercent;
            lastScrollShown = BallState.scrollMode;
            lastProfileShown = BallState.activeProfile;

            long sinceClick = System.currentTimeMillis() - BallState.clickPulseMs;
            float pulse = sinceClick < 300 ? 1f - sinceClick / 300f : 0f;
            if (pulse > 0f) postInvalidateDelayed(16);

            Bitmap bmp = (pulse > 0.35f && cgiClick != null) ? cgiClick : cgiNormal;
            float ringScale;
            if (bmp != null) {
                ringScale = 1f + 0.05f * pulse;
                float side = (2f * r) / 0.68f * ringScale;
                RectF dst = new RectF(cx - side / 2f, cy - side / 2f,
                        cx + side / 2f, cy + side / 2f);
                canvas.drawBitmap(bmp, null, dst, bmpPaint);
            } else {
                BallArt.drawBall(canvas, cx, cy, r, pulse);
                ringScale = 1f + 0.18f * pulse;
            }
            BallArt.drawCenterRing(canvas, cx, cy, r,
                    BallState.batteryPercent, BallState.scrollMode, ringScale,
                    BallState.activeProfile);
        }
    }
}
