#!/usr/bin/env python3
"""Vista previa: anillos de color en el CENTRO, alrededor del botón
(pedido de el usuario 2026-12-24). El botón es pieza aparte con su propio
color (blanco normal, ámbar al clic); el anillo lleva el estado:
verde/amarillo/rojo = batería (arco proporcional), azul = scroll.
Solo vista previa, la app no se toca."""
import os
from PIL import Image, ImageDraw
from render_puntero import font, battery_color

HERE = os.path.dirname(os.path.abspath(__file__))


def ball(size, battery=82, scroll=False, click=False):
    name = ('puntero-cgi-numpy-click-2048.png' if click
            else 'puntero-cgi-numpy-2048.png')
    src = Image.open(os.path.join(HERE, name)).convert('RGBA')
    img = src.resize((size, size), Image.LANCZOS)
    SS = 4
    ov = Image.new('RGBA', (size * SS, size * SS), (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)
    cx = cy = size * SS / 2
    # Geometría del render: bola R=0.34*lienzo; botón blanco r=0.0833,
    # bisel oscuro hasta r=0.1139. El anillo va sobre el bisel oscuro,
    # rodeando el botón sin tocarlo: r=0.099, grosor 0.026 del lienzo.
    ar = size * SS * 0.099
    w = max(3, int(size * SS * 0.026))
    if scroll:
        blue = (30, 110, 220, 255)
        d.arc([cx - ar, cy - ar, cx + ar, cy + ar], 0, 360, fill=blue, width=w)
        ah = size * SS * 0.030
        d.polygon([(cx, cy - ar - ah * 1.5), (cx - ah * 0.75, cy - ar - ah * 0.1),
                   (cx + ah * 0.75, cy - ar - ah * 0.1)], fill=blue)
        d.polygon([(cx, cy + ar + ah * 1.5), (cx - ah * 0.75, cy + ar + ah * 0.1),
                   (cx + ah * 0.75, cy + ar + ah * 0.1)], fill=blue)
    elif battery is not None and battery >= 0:
        d.arc([cx - ar, cy - ar, cx + ar, cy + ar], 0, 360,
              fill=(150, 160, 170, 90), width=w)
        d.arc([cx - ar, cy - ar, cx + ar, cy + ar], -90,
              -90 + 360 * battery / 100.0,
              fill=battery_color(battery) + (255,), width=w)
    img.alpha_composite(ov.resize((size, size), Image.LANCZOS))
    return img


def cells():
    return [('34dp real', ball(102, battery=82), 102),
            ('68dp', ball(190, battery=82), 190),
            ('bat. media 35%', ball(170, battery=35), 170),
            ('bat. baja 12%', ball(170, battery=12), 170),
            ('scroll (azul)', ball(170, scroll=True), 170),
            ('clic (botón ámbar)', ball(170, battery=82, click=True), 170)]


if __name__ == '__main__':
    big = ball(544, battery=82)
    W, lab = 1240, 92
    H = lab + 560 + 2 * (300 + 46) + 16
    out = Image.new('RGB', (W, H), (245, 246, 248))
    d = ImageDraw.Draw(out)
    d.text((20, 10), 'Anillo de color en el centro, alrededor del botón',
           fill=(20, 30, 40), font=font(28))
    d.text((20, 50), 'El botón es aparte: blanco normal, ámbar al clic. '
           'El anillo lleva la batería o el scroll.',
           fill=(70, 85, 100), font=font(20))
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
        y = lab + 560 + ri * (300 + 46)
        d.rectangle([0, y, W, y + 300 + 46], fill=bg)
        for i, (label, img, px) in enumerate(cells()):
            x = 10 + i * 205
            out.paste(img, (x + (190 - px) // 2, y + 6 + (190 - px) // 2), img)
            d.text((x + 4, y + 202), label, fill=fg, font=font(18))
    path = os.path.join(HERE, 'puntero-anillo-centro-vista-previa.png')
    out.save(path)
    print('guardada:', path, out.size)
