package com.alfredogomez.pokeballmouse;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * Arte del puntero v2.2: esfera estilo Poké Ball de diseño ORIGINAL
 * nuestro (sin assets de Nintendo), dibujada con gradientes vectoriales
 * en Canvas: luz desde arriba-izquierda, banda con profundidad, botón
 * con bisel, reflejo especular y sombra de contacto. Al ser rutas y
 * gradientes (no bitmap) escala nítida a cualquier resolución.
 *
 * Es el respaldo vectorial: si el render CGI embebido
 * (res/drawable-nodpi/puntero_cgi.png) está presente, el puntero usa
 * esa imagen de alta resolución y este código solo dibuja el elemento
 * dinámico: el anillo de color en el CENTRO, alrededor del botón
 * (diseño aprobado por el usuario el 2026-12-24, ver
 * puntero/puntero-anillo-centro-vista-previa.png). El botón es pieza
 * aparte con color propio (blanco normal, ámbar al clic); el anillo
 * lleva el estado (batería o scroll). Ya no hay anillo rodeando toda
 * la bola por fuera.
 * Ver README: investigación imagen→vector vs CGI→código.
 */
public final class BallArt {

    private BallArt() {}

    public static int batteryColor(int pct) {
        if (pct > 50) return Color.rgb(0, 230, 118);   // verde más vivo para 34dp
        if (pct >= 20) return Color.rgb(255, 196, 0);  // ámbar más saturado para 34dp
        return Color.rgb(255, 59, 48);                 // rojo brillante para 34dp
    }

    private static RadialGradient radial(float cx, float cy, float r,
                                         int[] colors, float[] stops) {
        return new RadialGradient(cx, cy, r, colors, stops, Shader.TileMode.CLAMP);
    }

    /**
     * Dibuja la esfera completa centrada en (cx, cy) con radio r.
     * pulse: 0..1 animación de clic. La punta de clic es el centro.
     */
    public static void drawBall(Canvas canvas, float cx, float cy, float r, float pulse) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        RectF box = new RectF(cx - r, cy - r, cx + r, cy + r);

        // Sombra de contacto suave bajo la bola.
        p.setStyle(Paint.Style.FILL);
        p.setShader(radial(cx, cy + r * 0.97f, r * 0.88f,
                new int[]{Color.argb(105, 0, 0, 0), Color.argb(0, 0, 0, 0)},
                new float[]{0f, 1f}));
        canvas.save();
        canvas.scale(1f, 0.30f, cx, cy + r * 0.97f);
        canvas.drawCircle(cx, cy + r * 0.97f, r * 0.88f, p);
        canvas.restore();
        p.setShader(null);

        // Esfera: gradiente radial con luz arriba-izquierda.
        float lx = cx - r * 0.38f, ly = cy - r * 0.44f;
        canvas.save();
        Path clip = new Path();
        clip.addCircle(cx, cy, r, Path.Direction.CW);
        canvas.clipPath(clip);

        p.setShader(radial(lx, ly, r * 1.62f,
                new int[]{0xFFFF9E7A, 0xFFF4511E, 0xFFD32F0B, 0xFFA61E04, 0xFF6E1202},
                new float[]{0f, 0.28f, 0.55f, 0.82f, 1f}));
        canvas.drawArc(box, 180f, 180f, true, p);
        p.setShader(radial(lx, ly, r * 1.62f,
                new int[]{0xFFFFFFFF, 0xFFF4F6F7, 0xFFCFD8DC, 0xFF8FA3AD},
                new float[]{0f, 0.45f, 0.78f, 1f}));
        canvas.drawArc(box, 0f, 180f, true, p);

        // Oscurecer el borde (volumen esférico) + luz de rebote.
        p.setShader(radial(cx, cy, r,
                new int[]{Color.argb(0, 0, 0, 0), Color.argb(0, 0, 0, 0),
                        Color.argb(88, 10, 18, 24)},
                new float[]{0f, 0.72f, 1f}));
        canvas.drawCircle(cx, cy, r, p);
        p.setShader(radial(cx + r * 0.55f, cy + r * 0.62f, r * 0.95f,
                new int[]{Color.argb(42, 255, 255, 255), Color.argb(0, 255, 255, 255)},
                new float[]{0f, 1f}));
        canvas.drawCircle(cx, cy, r, p);
        p.setShader(null);

        // Banda ecuatorial con profundidad.
        float bandHalf = r * 0.145f;
        p.setShader(new LinearGradient(cx, cy - bandHalf, cx, cy + bandHalf,
                new int[]{0xFF607D8B, 0xFF37474F, 0xFF1C262B, 0xFF0B1114},
                new float[]{0f, 0.25f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(cx - r, cy - bandHalf, cx + r, cy + bandHalf, p);
        p.setShader(null);
        // Línea de luz sobre la banda y sombra bajo ella.
        p.setColor(Color.argb(110, 255, 255, 255));
        canvas.drawRect(cx - r, cy - bandHalf - r * 0.035f, cx + r, cy - bandHalf, p);
        p.setShader(new LinearGradient(cx, cy + bandHalf, cx, cy + bandHalf + r * 0.07f,
                Color.argb(95, 0, 0, 0), Color.argb(0, 0, 0, 0), Shader.TileMode.CLAMP));
        canvas.drawRect(cx - r, cy + bandHalf, cx + r, cy + bandHalf + r * 0.07f, p);
        p.setShader(null);

        // Reflejo especular principal (elipse rotada arriba-izquierda).
        canvas.save();
        canvas.rotate(-32f, cx - r * 0.40f, cy - r * 0.56f);
        p.setShader(radial(cx - r * 0.40f, cy - r * 0.56f, r * 0.42f,
                new int[]{Color.argb(205, 255, 255, 255), Color.argb(0, 255, 255, 255)},
                new float[]{0f, 1f}));
        canvas.save();
        canvas.scale(1f, 0.48f, cx - r * 0.40f, cy - r * 0.56f);
        canvas.drawCircle(cx - r * 0.40f, cy - r * 0.56f, r * 0.42f, p);
        canvas.restore();
        canvas.restore();
        p.setShader(null);
        canvas.restore(); // fin clip esfera

        // Contorno nítido + luz de borde superior izquierda.
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.2f, r * 0.045f));
        p.setColor(Color.argb(215, 20, 32, 42));
        canvas.drawCircle(cx, cy, r - p.getStrokeWidth() / 2f, p);
        p.setColor(Color.argb(150, 255, 255, 255));
        p.setStrokeWidth(Math.max(1f, r * 0.03f));
        canvas.drawArc(new RectF(cx - r + 1, cy - r + 1, cx + r - 1, cy + r - 1),
                195f, 70f, false, p);
        p.setStyle(Paint.Style.FILL);

        // Botón central con bisel = punta de clic.
        float scale = 1f + 0.18f * pulse;
        float btnOuter = r * 0.335f * scale;
        p.setShader(radial(cx - btnOuter * 0.35f, cy - btnOuter * 0.4f, btnOuter * 1.7f,
                new int[]{0xFF546E7A, 0xFF263238, 0xFF0E1518},
                new float[]{0f, 0.5f, 1f}));
        canvas.drawCircle(cx, cy, btnOuter, p);
        float btnWhite = r * 0.245f * scale;
        if (pulse > 0f) {
            p.setShader(radial(cx - btnWhite * 0.35f, cy - btnWhite * 0.4f, btnWhite * 1.7f,
                    new int[]{0xFFFFF8E1, 0xFFFFD54F, 0xFFFFA000},
                    new float[]{0f, 0.6f, 1f}));
        } else {
            p.setShader(radial(cx - btnWhite * 0.35f, cy - btnWhite * 0.4f, btnWhite * 1.7f,
                    new int[]{0xFFFFFFFF, 0xFFECEFF1, 0xFFB7C4CB},
                    new float[]{0f, 0.6f, 1f}));
        }
        canvas.drawCircle(cx, cy, btnWhite, p);
        p.setShader(null);
        p.setColor(pulse > 0f ? 0xFFFFECB3 : 0xFFDCE6EB);
        canvas.drawCircle(cx, cy, r * 0.125f * scale, p);
        // Brillo del botón.
        p.setShader(radial(cx - r * 0.09f, cy - r * 0.11f, r * 0.10f,
                new int[]{Color.argb(170, 255, 255, 255), Color.argb(0, 255, 255, 255)},
                new float[]{0f, 1f}));
        canvas.drawCircle(cx - r * 0.09f, cy - r * 0.11f, r * 0.10f, p);
        p.setShader(null);
    }

    /**
     * Anillo de color en el CENTRO, alrededor del botón central, sobre el
     * bisel oscuro y sin tocar el botón (diseño aprobado por el usuario el
     * 2026-12-24; geometría de puntero/anillo_centro.py: en el render la
     * bola tiene R=0.34 del lienzo, el botón blanco r=0.0833, el bisel
     * llega a r=0.1139 y el anillo va a r=0.099 con grosor 0.026 del
     * lienzo, o sea r=0.291 y grosor 0.0765 en unidades del radio de la
     * bola; la misma proporción cae sobre el bisel del respaldo vectorial).
     *
     * El botón queda aparte con su color propio (blanco normal, ámbar al
     * clic, en el render CGI o en drawBall); este anillo lleva el estado:
     * - scroll: anillo azul completo con flechitas arriba/abajo (reemplaza
     *   al de batería mientras dura el modo scroll, como en la vista previa).
     * - batería: arco proporcional al % sobre pista tenue, verde >50,
     *   amarillo 20-50, rojo <20. Sin dato (pct<0) no se dibuja.
     * scale acompaña el pulso de clic de la bola para que el anillo no se
     * despegue del bisel.
     */
    public static void drawCenterRing(Canvas canvas, float cx, float cy, float r,
                                      int batteryPct, boolean scroll, float scale) {
        drawCenterRing(canvas, cx, cy, r, batteryPct, scroll, scale, AppProfile.BASE);
    }

    // Buffers reutilizables para evitar asignaciones por frame al dibujar el anillo.
    private static final Paint RING_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF RING_BOX = new RectF();
    private static final Path RING_ARROW = new Path();

    /**
     * Versión v2.5 del anillo central: más grueso y saturado con halo oscuro
     * para que se distinga con claridad a 34dp sin deformar la esfera, y
     * flechitas 2D en modo scroll. Cero asignaciones por frame.
     */
    public static void drawCenterRing(Canvas canvas, float cx, float cy, float r,
                                      int batteryPct, boolean scroll, float scale,
                                      AppProfile profile) {
        float ar = r * 0.320f * scale;
        float w = Math.max(3.2f, r * 0.135f * scale);
        Paint p = RING_PAINT;
        RectF box = RING_BOX;
        box.set(cx - ar, cy - ar, cx + ar, cy + ar);

        // Respaldo oscuro más firme para que el color del anillo salte a la vista en 34dp.
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(w + Math.max(1.8f, r * 0.065f * scale));
        p.setColor(Color.argb(215, 8, 12, 16));

        if (scroll) {
            int ringColor = (profile == AppProfile.MUSIC)
                    ? Color.rgb(190, 92, 255)   // violeta vivo: música
                    : (profile == AppProfile.CAMERA)
                    ? Color.rgb(0, 229, 255)    // cian vivo: cámara
                    : Color.rgb(41, 150, 255);  // azul vivo: scroll 2D
            canvas.drawArc(box, 0f, 360f, false, p);
            p.setStrokeWidth(w);
            p.setColor(ringColor);
            canvas.drawArc(box, 0f, 360f, false, p);

            p.setStyle(Paint.Style.FILL);
            float ah = r * 0.105f * scale;
            drawArrow(canvas, p, cx, cy - ar - ah * 1.45f, 0f, ah);
            drawArrow(canvas, p, cx, cy + ar + ah * 1.45f, 180f, ah);
            drawArrow(canvas, p, cx - ar - ah * 1.45f, cy, -90f, ah);
            drawArrow(canvas, p, cx + ar + ah * 1.45f, cy, 90f, ah);
        } else if (batteryPct >= 0) {
            canvas.drawArc(box, 0f, 360f, false, p);
            p.setStrokeWidth(w);
            p.setColor(Color.argb(110, 180, 195, 210));
            canvas.drawArc(box, 0f, 360f, false, p);
            p.setColor(batteryColor(batteryPct));
            canvas.drawArc(box, -90f,
                    360f * Math.min(100, batteryPct) / 100f, false, p);
        }
    }

    private static void drawArrow(Canvas canvas, Paint p, float tipX, float tipY,
                                  float deg, float ah) {
        canvas.save();
        canvas.rotate(deg, tipX, tipY);
        RING_ARROW.reset();
        RING_ARROW.moveTo(tipX, tipY);
        RING_ARROW.lineTo(tipX - ah * 0.72f, tipY + ah * 1.15f);
        RING_ARROW.lineTo(tipX + ah * 0.72f, tipY + ah * 1.15f);
        RING_ARROW.close();
        canvas.drawPath(RING_ARROW, p);
        canvas.restore();
    }
}
