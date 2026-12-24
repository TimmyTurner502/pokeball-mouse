#!/usr/bin/env python3
"""Hoja comparativa v2.2: puntero vectorial (gradientes Canvas) vs
render CGI (Blender/Cycles) embebido, a 34/68/136dp sobre claro y
oscuro, con arco de batería y estados scroll/clic.
Genera puntero-comparativa.png y la vista previa final
puntero-vista-previa.png (la ganadora, CGI, con estados)."""
import os
from PIL import Image, ImageDraw
from render_puntero import draw_ball, font, battery_color

HERE = os.path.dirname(os.path.abspath(__file__))


def cgi_ball(size, battery=82, scroll=False, click=False):
    """Compone el render CGI como lo hace la app: bola al 68% del lienzo,
    arco de batería / anillo scroll / halo dibujados encima."""
    # Ganador CGI: render por código (numpy). El de Blender salió lavado;
    # queda como evidencia en puntero-cgi-1024.png (ver README).
    name = 'puntero-cgi-numpy-click-2048.png' if click else 'puntero-cgi-numpy-2048.png'
    src = Image.open(os.path.join(HERE, name)).convert('RGBA')
    img = src.resize((size, size), Image.LANCZOS)
    # Arco/anillo con el mismo criterio que BallArt.java
    SS = 4
    ov = Image.new('RGBA', (size * SS, size * SS), (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)
    cx = cy = size * SS / 2
    R = size * SS * 0.34
    if battery is not None and battery >= 0:
        ar = R * 1.16
        w = max(2, int(R * 0.085))
        d.arc([cx - ar, cy - ar, cx + ar, cy + ar], 0, 360,
              fill=(120, 130, 140, 70), width=w)
        d.arc([cx - ar, cy - ar, cx + ar, cy + ar], -90,
              -90 + 360 * battery / 100.0,
              fill=battery_color(battery) + (235,), width=w)
    if scroll:
        sr = R * 1.34
        w = max(2, int(R * 0.09))
        blue = (30, 110, 220, 255)
        d.arc([cx - sr, cy - sr, cx + sr, cy + sr], 0, 360, fill=blue, width=w)
        ah = R * 0.20
        d.polygon([(cx, cy - sr - ah), (cx - ah * 0.62, cy - sr + ah * 0.35),
                   (cx + ah * 0.62, cy - sr + ah * 0.35)], fill=blue)
        d.polygon([(cx, cy + sr + ah), (cx - ah * 0.62, cy + sr - ah * 0.35),
                   (cx + ah * 0.62, cy + sr - ah * 0.35)], fill=blue)
    if click:
        hr = R * 1.28
        d.arc([cx - hr, cy - hr, cx + hr, cy + hr], 0, 360,
              fill=(255, 213, 79, 200), width=max(2, int(R * 0.07)))
    img.alpha_composite(ov.resize((size, size), Image.LANCZOS))
    return img


def sheet(path, title, rows):
    """rows: [(etiqueta_fila, [(label, imagen, px), ...])] claro/oscuro."""
    W, cell_h, lab = 1240, 300, 46
    H = lab + len(rows) * (cell_h + lab) + 16
    out = Image.new('RGB', (W, H), (245, 246, 248))
    d = ImageDraw.Draw(out)
    d.text((20, 10), title, fill=(20, 30, 40), font=font(25))
    for ri, (row_label, cells) in enumerate(rows):
        dark = ri % 2 == 1
        bg = (23, 32, 42) if dark else (245, 246, 248)
        fg = (235, 240, 245) if dark else (20, 30, 40)
        y = lab + ri * (cell_h + lab)
        d.rectangle([0, y, W, y + cell_h + lab], fill=bg)
        d.text((20, y + 8), row_label, fill=fg, font=font(20))
        for i, (label, img, px) in enumerate(cells):
            x = 10 + i * 205
            out.paste(img, (x + (190 - px) // 2, y + 36 + (190 - px) // 2), img)
            d.text((x + 4, y + 232), label, fill=fg, font=font(18))
    out.save(path)
    print('hoja:', path, out.size)


if __name__ == '__main__':
    def cells(make):
        return [('34dp', make(102, battery=82), 102),
                ('68dp', make(190, battery=82), 190),
                ('bat. 35%', make(170, battery=35), 170),
                ('bat. 12%', make(170, battery=12), 170),
                ('scroll', make(170, battery=82, scroll=True), 170),
                ('clic', make(170, battery=82, click=True), 170)]

    sheet(os.path.join(HERE, 'puntero-comparativa.png'),
          'Puntero v2.2 — vectorial (gradientes) vs CGI (render por código)',
          [('VECTORIAL fondo claro', cells(lambda s, **k: draw_ball(s, **k))),
           ('VECTORIAL fondo oscuro', cells(lambda s, **k: draw_ball(s, **k))),
           ('CGI fondo claro', cells(cgi_ball)),
           ('CGI fondo oscuro', cells(cgi_ball))])

    # Vista previa final: la ganadora (CGI) grande + estados
    big = cgi_ball(544, battery=82)
    W, lab = 1240, 46
    H = lab + 560 + 2 * (300 + lab) + 16
    out = Image.new('RGB', (W, H), (245, 246, 248))
    d = ImageDraw.Draw(out)
    d.text((20, 10), 'Puntero Poké Ball v2.2 — render CGI (diseño original)',
           fill=(20, 30, 40), font=font(26))
    d.rectangle([0, lab, W // 2, lab + 560], fill=(245, 246, 248))
    d.rectangle([W // 2, lab, W, lab + 560], fill=(23, 32, 42))
    out.paste(big, ((W - 544) // 2, lab + 8), big)
    d.text((20, lab + 16), '136dp fondo claro', fill=(20, 30, 40), font=font(22))
    d.text((W // 2 + 20, lab + 16), '136dp fondo oscuro',
           fill=(235, 240, 245), font=font(22))
    for ri in range(2):
        dark = ri == 1
        bg = (23, 32, 42) if dark else (245, 246, 248)
        fg = (235, 240, 245) if dark else (20, 30, 40)
        y = lab + 560 + ri * (300 + lab)
        d.rectangle([0, y, W, y + 300 + lab], fill=bg)
        for i, (label, img, px) in enumerate(cells(cgi_ball)):
            x = 10 + i * 205
            out.paste(img, (x + (190 - px) // 2, y + 6 + (190 - px) // 2), img)
            d.text((x + 4, y + 202), label, fill=fg, font=font(18))
    out.save(os.path.join(HERE, 'puntero-vista-previa.png'))
    print('vista previa final guardada')
