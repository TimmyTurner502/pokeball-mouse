#!/usr/bin/env python3
"""
Puntero Poké Ball v2.2 — diseño original nuestro, dibujado por código.

Este script es la referencia visual del mismo algoritmo que dibuja la app
en Android Canvas (BallArt.java): gradientes radiales con luz desde
arriba-izquierda, banda con profundidad, botón con bisel, reflejo
especular, sombra de contacto y arco de batería. Al ser rutas/gradientes
(no bitmap) escala nítido a cualquier resolución.

También genera la imagen base 1024x1024 para el experimento de trazado
bitmap->vector (vtracer/potrace) documentado en el README.
"""
import math
import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

SS = 4  # supersampling para bordes suaves en la vista previa


def hexrgb(h):
    h = h.lstrip('#')
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def ramp(t, stops):
    """t: array 0..1; stops: [(pos, (r,g,b)), ...] -> array HxWx3 float."""
    out = np.zeros(t.shape + (3,), dtype=np.float64)
    for i in range(len(stops) - 1):
        p0, c0 = stops[i]
        p1, c1 = stops[i + 1]
        m = (t >= p0) & (t <= p1)
        f = np.where(p1 > p0, (t - p0) / max(p1 - p0, 1e-9), 0.0)
        for ch in range(3):
            out[..., ch] = np.where(m, c0[ch] + (c1[ch] - c0[ch]) * f, out[..., ch])
    out[t < stops[0][0]] = stops[0][1]
    out[t > stops[-1][0]] = stops[-1][1]
    return out


# Mismos colores/paradas que BallArt.java
RED_STOPS = [(0.0, hexrgb('#FF9E7A')), (0.28, hexrgb('#F4511E')),
             (0.55, hexrgb('#D32F0B')), (0.82, hexrgb('#A61E04')),
             (1.0, hexrgb('#6E1202'))]
WHITE_STOPS = [(0.0, hexrgb('#FFFFFF')), (0.45, hexrgb('#F4F6F7')),
               (0.78, hexrgb('#CFD8DC')), (1.0, hexrgb('#8FA3AD'))]
BAND_STOPS = [(0.0, hexrgb('#607D8B')), (0.25, hexrgb('#37474F')),
              (0.55, hexrgb('#1C262B')), (1.0, hexrgb('#0B1114'))]
BTN_DARK_STOPS = [(0.0, hexrgb('#546E7A')), (0.5, hexrgb('#263238')),
                  (1.0, hexrgb('#0E1518'))]
BTN_WHITE_STOPS = [(0.0, hexrgb('#FFFFFF')), (0.6, hexrgb('#ECEFF1')),
                   (1.0, hexrgb('#B7C4CB'))]


def battery_color(pct):
    if pct > 50:
        return hexrgb('#2ECC71')
    if pct >= 20:
        return hexrgb('#F5B041')
    return hexrgb('#E74C3C')


def draw_ball(size, battery=82, scroll=False, click=False):
    """Dibuja la bola en un lienzo cuadrado transparente de `size` px.
    La bola ocupa el centro con radio 0.34*size (deja sitio a sombra,
    arco de batería y anillo scroll), igual que la ventana del overlay."""
    S = size * SS
    cx = cy = S / 2.0
    R = S * 0.34
    yy, xx = np.mgrid[0:S, 0:S].astype(np.float64)
    dx, dy = xx - cx, yy - cy
    dist = np.hypot(dx, dy)
    img = np.zeros((S, S, 4), dtype=np.float64)

    # --- Sombra de contacto (elipse difuminada bajo la bola) ---
    sh = Image.new('L', (S, S), 0)
    d = ImageDraw.Draw(sh)
    d.ellipse([cx - R * 0.84, cy + R * 0.80, cx + R * 0.84, cy + R * 1.14], fill=110)
    sh = sh.filter(ImageFilter.GaussianBlur(R * 0.10))
    img[..., 3] = np.maximum(img[..., 3], np.asarray(sh, dtype=np.float64))

    # --- Esfera: gradiente radial con luz arriba-izquierda ---
    lx, ly = cx - R * 0.38, cy - R * 0.44
    t = np.clip(np.hypot(xx - lx, yy - ly) / (R * 1.62), 0, 1)
    sphere = np.where((dy < 0)[..., None], ramp(t, RED_STOPS), ramp(t, WHITE_STOPS))
    # Oscurecer el borde (volumen esférico)
    edge = np.clip((dist / R - 0.72) / 0.28, 0, 1) ** 2 * 0.34
    sphere *= (1 - edge)[..., None]
    # Luz de rebote suave abajo-derecha
    bx, by = cx + R * 0.55, cy + R * 0.62
    bounce = np.clip(1 - np.hypot(xx - bx, yy - by) / (R * 0.95), 0, 1) ** 2 * 0.16
    sphere += bounce[..., None] * 255
    inside = dist <= R
    img[inside, :3] = np.clip(sphere[inside], 0, 255)
    img[inside, 3] = 255

    # --- Banda ecuatorial con profundidad (gradiente vertical) ---
    band_half = R * 0.145
    band = inside & (np.abs(dy) <= band_half)
    bt = np.clip((dy + band_half) / (2 * band_half), 0, 1)
    img[band, :3] = ramp(bt, BAND_STOPS)[band]
    # Línea de luz sobre la banda y sombra bajo ella
    hl = inside & (dy > -band_half - R * 0.035) & (dy <= -band_half)
    img[hl, :3] = img[hl, :3] * 0.55 + np.array([255, 255, 255]) * 0.45
    sd = inside & (dy >= band_half) & (dy < band_half + R * 0.07)
    fade = 1 - (dy[sd] - band_half) / (R * 0.07)
    img[sd, :3] *= (0.62 + 0.38 * (1 - fade))[:, None]

    # --- Botón central con bisel (punta de clic = centro) ---
    pulse = 1.18 if click else 1.0
    for rad, stops in [(R * 0.335 * pulse, BTN_DARK_STOPS),
                       (R * 0.245 * pulse, BTN_WHITE_STOPS)]:
        m = dist <= rad
        tt = np.clip(np.hypot(xx - (cx - rad * 0.35), yy - (cy - rad * 0.4)) / (rad * 1.7), 0, 1)
        img[m, :3] = ramp(tt, stops)[m]
        img[m, 3] = 255
    inner = dist <= R * 0.125 * pulse
    img[inner, :3] = hexrgb('#FFD54F') if click else hexrgb('#DCE6EB')
    img[inner, 3] = 255
    # Brillo del botón
    spec_b = np.clip(1 - np.hypot(xx - (cx - R * 0.09), yy - (cy - R * 0.11)) / (R * 0.10), 0, 1) ** 2
    m = dist <= R * 0.245 * pulse
    img[m, :3] += (spec_b[m] * 90)[:, None]

    # --- Reflejo especular principal (elipse rotada, arriba-izquierda) ---
    ang = math.radians(-32)
    ex, ey = cx - R * 0.40, cy - R * 0.56
    u = (dx + R * 0.40) * math.cos(ang) + (dy + R * 0.56) * math.sin(ang)
    v = -(dx + R * 0.40) * math.sin(ang) + (dy + R * 0.56) * math.cos(ang)
    ell = (u / (R * 0.42)) ** 2 + (v / (R * 0.20)) ** 2
    spec = np.clip(1 - ell, 0, 1) ** 1.6 * 0.80
    m = inside & (dy < -band_half)
    img[m, :3] += ((255 - img[m, :3]) * spec[m][:, None])

    # --- Contorno nítido + luz de borde superior ---
    rim = (dist > R - max(1.5, R * 0.035)) & (dist <= R)
    img[rim, :3] = img[rim, :3] * 0.35 + np.array(hexrgb('#14202A')) * 0.65
    top_rim = rim & (dy < -R * 0.55) & (dx < 0)
    img[top_rim, :3] = img[top_rim, :3] * 0.4 + np.array([255, 255, 255]) * 0.6

    out = Image.fromarray(np.clip(img, 0, 255).astype(np.uint8), 'RGBA')

    # --- Arco de batería + anillo scroll (vectorial, con PIL a SS) ---
    ov = Image.new('RGBA', (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)
    if battery is not None and battery >= 0:
        ar = R * 1.14
        wdt = max(2, int(R * 0.075))
        d.arc([cx - ar, cy - ar, cx + ar, cy + ar], 0, 360,
              fill=(120, 130, 140, 70), width=wdt)
        d.arc([cx - ar, cy - ar, cx + ar, cy + ar], -90, -90 + 360 * battery / 100.0,
              fill=battery_color(battery) + (235,), width=wdt)
    if scroll:
        sr = R * 1.30
        wdt = max(2, int(R * 0.085))
        blue = (30, 110, 220, 255)
        d.arc([cx - sr, cy - sr, cx + sr, cy + sr], 0, 360, fill=blue, width=wdt)
        ah = R * 0.20
        d.polygon([(cx, cy - sr - ah), (cx - ah * 0.62, cy - sr + ah * 0.35),
                   (cx + ah * 0.62, cy - sr + ah * 0.35)], fill=blue)
        d.polygon([(cx, cy + sr + ah), (cx - ah * 0.62, cy + sr - ah * 0.35),
                   (cx + ah * 0.62, cy + sr - ah * 0.35)], fill=blue)
    if click:
        hr = R * 1.22
        d.arc([cx - hr, cy - hr, cx + hr, cy + hr], 0, 360,
              fill=(255, 213, 79, 200), width=max(2, int(R * 0.07)))
    out.alpha_composite(ov)
    return out.resize((size, size), Image.LANCZOS)


def font(sz):
    for p in ['/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf',
              '/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf']:
        try:
            return ImageFont.truetype(p, sz)
        except OSError:
            pass
    return ImageFont.load_default()


def preview_sheet(path):
    """Hoja de revisión: 34/68/136 dp sobre claro y oscuro + estados."""
    cells = [
        ('34dp · batería 82%', dict(battery=82), 136),
        ('68dp · batería 82%', dict(battery=82), 272),
        ('136dp · batería 82%', dict(battery=82), 544),
        ('batería 35%', dict(battery=35), 272),
        ('batería 12%', dict(battery=12), 272),
        ('modo scroll', dict(battery=82, scroll=True), 272),
        ('clic', dict(battery=82, click=True), 272),
    ]
    # Fila claro / fila oscuro, celdas de 300px (la de 136dp va sola arriba)
    W, cell, lab = 1240, 300, 44
    H = lab + 560 + 2 * (cell + lab) + 20
    sheet = Image.new('RGB', (W, H), (245, 246, 248))
    d = ImageDraw.Draw(sheet)
    d.text((20, 10), 'Puntero Poké Ball v2.2 — vista previa (diseño original, gradientes vectoriales)',
           fill=(20, 30, 40), font=font(26))
    # Grande 136dp sobre mitad claro / mitad oscuro
    big = draw_ball(544, battery=82)
    y0 = lab
    d.rectangle([0, y0, W // 2, y0 + 560], fill=(245, 246, 248))
    d.rectangle([W // 2, y0, W, y0 + 560], fill=(23, 32, 42))
    sheet.paste(big, ((W - 544) // 2, y0 + 8), big)
    d.text((20, y0 + 16), '136dp fondo claro', fill=(20, 30, 40), font=font(22))
    d.text((W // 2 + 20, y0 + 16), '136dp fondo oscuro', fill=(235, 240, 245), font=font(22))
    rest = [('34dp', dict(battery=82), 102), ('68dp', dict(battery=82), 190),
            ('bat. 35%', dict(battery=35), 170), ('bat. 12%', dict(battery=12), 170),
            ('scroll', dict(battery=82, scroll=True), 170),
            ('clic', dict(battery=82, click=True), 170)]
    for row, (bg, fg) in enumerate([((245, 246, 248), (20, 30, 40)),
                                     ((23, 32, 42), (235, 240, 245))]):
        y = lab + 560 + row * (cell + lab)
        d.rectangle([0, y, W, y + cell + lab], fill=bg)
        for i, (label, kw, px) in enumerate(rest):
            x = 20 + i * (cell // 1) if False else 10 + i * 205
            ball = draw_ball(px, **kw)
            sheet.paste(ball, (x + (190 - px) // 2, y + 6 + (190 - px) // 2), ball)
            d.text((x + 4, y + 202), label, fill=fg, font=font(19))
    sheet.save(path)
    print('vista previa:', path, sheet.size)


if __name__ == '__main__':
    import os
    here = os.path.dirname(os.path.abspath(__file__))
    preview_sheet(os.path.join(here, 'puntero-vista-previa.png'))
    # Imagen base 1024 para el experimento de trazado bitmap->vector
    base = Image.new('RGBA', (1024, 1024), (0, 0, 0, 0))
    ball = draw_ball(1024, battery=None)
    base.alpha_composite(ball)
    base.save(os.path.join(here, 'puntero-base-1024.png'))
    print('base 1024 guardada')
