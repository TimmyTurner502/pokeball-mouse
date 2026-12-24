#!/usr/bin/env python3
"""
CGI por código (numpy) del puntero v2.2: trazado analítico de la esfera
con normales reales, materiales PBR simplificados (difuso + especular
Blinn-Phong + clearcoat + fresnel con entorno procedural), botón
torneado con bisel y sombra de contacto. Diseño original, sin assets
de Nintendo. Render 2048x2048 transparente.

Es el candidato B frente al render de Blender (escena_cgi.py): se
comparan en puntero-comparativa.png y la app embebe el ganador.
"""
import numpy as np
from PIL import Image, ImageDraw, ImageFilter
import os

HERE = os.path.dirname(os.path.abspath(__file__))
S = 2048


def norm(v):
    v = np.array(v, dtype=np.float64)
    return v / np.linalg.norm(v)


KEY = norm([-0.55, 0.68, 0.72])     # luz clave arriba-izquierda-frente
FILL = norm([0.72, -0.25, 0.62])    # relleno derecha-abajo
RIM = norm([0.35, 0.85, -0.55])     # borde trasero superior


def shade(normal, base, roughness=0.18, clearcoat=1.0, emission=None):
    """normal: HxWx3; base: HxWx3 en 0..1 (sRGB aprox). Devuelve RGB 0..1."""
    n = normal
    view = np.array([0.0, 0.0, 1.0])
    diff = (np.clip(n @ KEY, 0, 1)[..., None] * 1.05
            + np.clip(n @ FILL, 0, 1)[..., None] * 0.32
            + np.clip(n @ RIM, 0, 1)[..., None] * 0.55)
    ambient = 0.30 + 0.14 * np.clip(n[..., 1:2], -1, 1)  # hemisferio
    col = base * (ambient + diff * 0.82)

    def spec(light, power, strength):
        h = norm(light + view)
        return (np.clip(n @ h, 0, 1) ** power)[..., None] * strength

    shininess = 150.0 * (1.0 - roughness) + 20.0
    col += spec(KEY, shininess, 0.42) + spec(FILL, shininess * 0.6, 0.15)
    col += spec(KEY, 16.0, 0.20)  # brillo amplio y suave de estudio
    col += spec(KEY, 340.0, 0.50 * clearcoat)          # capa transparente
    # Fresnel: reflejo del entorno procedural (cielo arriba, suelo abajo)
    fres = (1.0 - np.clip(n[..., 2:3], 0, 1)) ** 3
    env = np.where(n[..., 1:2] > 0,
                   np.array([0.75, 0.82, 0.92]), np.array([0.32, 0.36, 0.40]))
    col += fres * env * (0.16 + 0.30 * clearcoat)
    if emission is not None:
        col += np.array(emission)
    return np.clip(col, 0, 1)


def render(click=False):
    # Coordenadas del lienzo: bola radio 0.68/2 del ancho => R=0.34*S,
    # en unidades de esfera (radio 1) el lienzo abarca +-1.47.
    lin = (np.arange(S) + 0.5) / S * 2 - 1
    xx, yy = np.meshgrid(lin * 1.47, -lin * 1.47)  # y hacia arriba
    r2 = xx ** 2 + yy ** 2
    img = np.zeros((S, S, 4), dtype=np.float64)

    # Sombra de contacto
    sh = Image.new('L', (S, S), 0)
    d = ImageDraw.Draw(sh)
    cx = cy = S / 2
    R = S * 0.34
    d.ellipse([cx - R * 0.86, cy + R * 0.82, cx + R * 0.86, cy + R * 1.16], fill=115)
    sh = sh.filter(ImageFilter.GaussianBlur(R * 0.09))
    img[..., 3] = np.asarray(sh, dtype=np.float64)

    # --- Esfera ---
    inside = r2 <= 1.0
    z = np.sqrt(np.clip(1 - r2, 0, 1))
    n = np.stack([xx, yy, z], axis=-1)
    red = np.array([0.80, 0.09, 0.03])
    white = np.array([0.94, 0.95, 0.96])
    bandc = np.array([0.10, 0.13, 0.15])
    base = np.where((yy > 0.145)[..., None], red,
                    np.where((yy >= -0.145)[..., None], bandc, white))
    rough = np.where(np.abs(yy) <= 0.145, 0.34, 0.17)[..., None]
    col = shade(n, base, roughness=0.17)
    # Banda algo más mate: mezclar hacia su difuso
    band_mask = (np.abs(yy) <= 0.145) & inside
    col[band_mask] = col[band_mask] * 0.82 + base[band_mask] * 0.10
    img[inside, :3] = col[inside] * 255
    img[inside, 3] = 255

    # --- Botón torneado con bisel (perfil de revolución) ---
    rb = np.sqrt(r2)
    # (radio, color, rugosidad, emisión): exterior oscuro, blanco, centro
    if click:
        layers = [(0.335, [0.10, 0.13, 0.15], 0.30, None),
                  (0.245, [1.00, 0.72, 0.12], 0.18, [0.55, 0.30, 0.0]),
                  (0.125, [1.00, 0.87, 0.38], 0.15, [0.65, 0.42, 0.05])]
    else:
        layers = [(0.335, [0.10, 0.13, 0.15], 0.30, None),
                  (0.245, [0.96, 0.97, 0.98], 0.14, None),
                  (0.125, [0.83, 0.89, 0.92], 0.18, None)]
    for radius, color, rough_b, emis in layers:
        bevel = 0.045
        m = rb <= radius
        # Normal del bisel: plana en el centro, gira en el borde
        t = np.clip((rb - (radius - bevel)) / bevel, 0, 1)
        ang = t * np.pi / 2.4
        radial_dir = np.stack([xx / np.maximum(rb, 1e-9),
                               yy / np.maximum(rb, 1e-9),
                               np.zeros_like(rb)], axis=-1)
        nb = radial_dir * np.sin(ang)[..., None]
        nb[..., 2] = np.cos(ang)
        nb = nb / np.linalg.norm(nb, axis=-1, keepdims=True)
        base_b = np.broadcast_to(np.array(color), (S, S, 3))
        col_b = shade(nb, base_b, roughness=rough_b, emission=emis)
        img[m, :3] = col_b[m] * 255
        img[m, 3] = 255

    out = Image.fromarray(np.clip(img, 0, 255).astype(np.uint8), 'RGBA')
    name = 'puntero-cgi-numpy-click-2048.png' if click else 'puntero-cgi-numpy-2048.png'
    out.save(os.path.join(HERE, name))
    print('render numpy:', name)


if __name__ == '__main__':
    render(click=False)
    render(click=True)
