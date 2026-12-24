#!/usr/bin/env python3
"""
CGI del puntero Poké Ball v2.2 (idea de el usuario: «crearlo en CGI y de
ahí adaptarlo a código para que sea una imagen de nivel de videojuegos»).

Blender headless + Cycles: esfera estilo Poké Ball de diseño ORIGINAL
nuestro (sin assets de Nintendo) con materiales PBR con clearcoat,
banda ecuatorial, botón central con bisel, luz de estudio
(arriba-izquierda), relleno, luz de borde y sombra de contacto sobre
plano shadow-catcher. Fondo transparente, 1024x1024.

Salidas:
  puntero-cgi-1024.png        estado normal
  puntero-cgi-click-1024.png  botón iluminado ámbar (animación de clic)
La app las embebe en res/drawable-nodpi/ escaladas por densidad con
filtrado suave: a 34dp en pantalla un render 1024 nunca pixela.
Los elementos dinámicos (arco de batería, scroll, halo) los dibuja
Canvas encima (BallArt.java).
"""
import bpy
import math
import os
import sys
from mathutils import Vector

HERE = os.path.dirname(os.path.abspath(__file__))


def clean():
    bpy.ops.object.select_all(action='SELECT')
    bpy.ops.object.delete()
    for block in (bpy.data.meshes, bpy.data.materials, bpy.data.lights,
                  bpy.data.cameras):
        for item in list(block):
            block.remove(item)


def material(name, color, roughness=0.2, metallic=0.0, clearcoat=1.0,
             emission=None, emission_strength=0.0):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    bsdf = m.node_tree.nodes['Principled BSDF']
    bsdf.inputs['Base Color'].default_value = (*color, 1.0)
    bsdf.inputs['Roughness'].default_value = roughness
    bsdf.inputs['Metallic'].default_value = metallic
    if 'Coat Weight' in bsdf.inputs:  # Blender 4.x
        bsdf.inputs['Coat Weight'].default_value = clearcoat
        bsdf.inputs['Coat Roughness'].default_value = 0.08
    elif 'Clearcoat' in bsdf.inputs:
        bsdf.inputs['Clearcoat'].default_value = clearcoat
        bsdf.inputs['Clearcoat Roughness'].default_value = 0.08
    if emission:
        key = 'Emission Color' if 'Emission Color' in bsdf.inputs else 'Emission'
        bsdf.inputs[key].default_value = (*emission, 1.0)
        bsdf.inputs['Emission Strength'].default_value = emission_strength
    return m


def look_at(obj, target=(0, 0, 0)):
    direction = Vector(target) - obj.location
    obj.rotation_euler = direction.to_track_quat('-Z', 'Y').to_euler()


def build(click=False):
    clean()
    red = material('Rojo', (0.72, 0.045, 0.012), roughness=0.16)
    white = material('Blanco', (0.93, 0.94, 0.95), roughness=0.20)
    band = material('Banda', (0.035, 0.05, 0.06), roughness=0.32, metallic=0.15,
                    clearcoat=0.6)
    btn_dark = material('BotonOscuro', (0.03, 0.045, 0.055), roughness=0.28,
                        metallic=0.2, clearcoat=0.8)
    if click:
        btn_white = material('BotonBlanco', (1.0, 0.72, 0.12), roughness=0.18,
                             emission=(1.0, 0.62, 0.05), emission_strength=1.6)
        btn_inner = material('BotonCentro', (1.0, 0.86, 0.35), roughness=0.15,
                             emission=(1.0, 0.78, 0.2), emission_strength=2.2)
    else:
        btn_white = material('BotonBlanco', (0.96, 0.97, 0.98), roughness=0.14)
        btn_inner = material('BotonCentro', (0.82, 0.88, 0.91), roughness=0.18)

    # --- Esfera con materiales por altura: rojo / banda / blanco ---
    bpy.ops.mesh.primitive_uv_sphere_add(segments=128, ring_count=96,
                                         radius=1.0, location=(0, 0, 0))
    ball = bpy.context.object
    ball.name = 'Esfera'
    for m in (red, band, white):
        ball.data.materials.append(m)
    band_half = 0.145
    for poly in ball.data.polygons:
        z = poly.center.z
        poly.material_index = 0 if z > band_half else (1 if z >= -band_half else 2)
        poly.use_smooth = True

    # --- Botón central con bisel: discos torneados frente a cámara (-Y) ---
    def disc(name, radius, depth, y, mat, bevel=0.035):
        bpy.ops.mesh.primitive_cylinder_add(
            vertices=128, radius=radius, depth=depth,
            location=(0, y, 0), rotation=(math.radians(90), 0, 0))
        o = bpy.context.object
        o.name = name
        o.data.materials.append(mat)
        mod = o.modifiers.new('Bisel', 'BEVEL')
        mod.width = bevel
        mod.segments = 6
        bpy.ops.object.shade_smooth()
        return o

    # La superficie de la esfera en el centro está en y=-1; el botón
    # sobresale ligeramente, como en la bola real.
    disc('BotonExterior', 0.335, 0.16, -0.955, btn_dark, bevel=0.045)
    disc('BotonBlanco', 0.245, 0.20, -0.965, btn_white, bevel=0.040)
    disc('BotonCentro', 0.125, 0.23, -0.975, btn_inner, bevel=0.030)

    # --- Plano receptor de sombra de contacto ---
    bpy.ops.mesh.primitive_plane_add(size=8, location=(0, 0, -1.03))
    ground = bpy.context.object
    ground.name = 'Sombra'
    ground.is_shadow_catcher = True

    # --- Luces de estudio ---
    def area(name, loc, energy, size, color=(1, 1, 1)):
        data = bpy.data.lights.new(name, 'AREA')
        data.energy = energy
        data.shape = 'DISK'
        data.size = size
        data.color = color
        o = bpy.data.objects.new(name, data)
        bpy.context.collection.objects.link(o)
        o.location = loc
        look_at(o)
        return o

    area('Clave', (-3.2, -4.2, 3.4), 900, 3.0)                    # arriba-izquierda
    area('Relleno', (3.6, -3.4, -0.6), 260, 4.0, (0.9, 0.95, 1.0))
    area('Borde', (1.8, 3.2, 3.8), 700, 2.4)                      # rim trasero
    area('FrontalSuave', (0.4, -5.0, 0.9), 180, 5.0)

    world = bpy.data.worlds['World']
    world.use_nodes = True
    bg = world.node_tree.nodes['Background']
    bg.inputs[0].default_value = (0.55, 0.60, 0.66, 1.0)
    bg.inputs[1].default_value = 0.35

    # --- Cámara ortográfica frontal, ligera vista desde arriba ---
    cam_data = bpy.data.cameras.new('Camara')
    cam_data.type = 'ORTHO'
    cam_data.ortho_scale = 2.94  # la bola ocupa ~68% del ancho (sitio al arco)
    cam = bpy.data.objects.new('Camara', cam_data)
    bpy.context.collection.objects.link(cam)
    cam.location = (0, -7, 0.42)
    look_at(cam, (0, 0, -0.02))
    bpy.context.scene.camera = cam

    # --- Render Cycles transparente 2048 ---
    scene = bpy.context.scene
    scene.render.engine = 'CYCLES'
    scene.cycles.samples = 64
    scene.cycles.use_adaptive_sampling = True
    scene.cycles.adaptive_threshold = 0.01
    scene.cycles.use_denoising = False  # build sin OpenImageDenoiser
    scene.cycles.device = 'CPU'
    # 1024 basta: en pantalla la bola mide 34dp; 2048 a 256 muestras
    # tardaba ~35 min/render en esta VM (1.5 CPU), medido en el log.
    scene.render.resolution_x = 1024
    scene.render.resolution_y = 1024
    scene.render.resolution_percentage = 100
    scene.render.film_transparent = True
    scene.render.image_settings.file_format = 'PNG'
    scene.render.image_settings.color_mode = 'RGBA'
    scene.view_settings.view_transform = 'Standard'
    name = 'puntero-cgi-click-1024.png' if click else 'puntero-cgi-1024.png'
    scene.render.filepath = os.path.join(HERE, name)
    bpy.ops.render.render(write_still=True)
    print('RENDER OK:', scene.render.filepath)


if __name__ == '__main__':
    build(click=False)
    build(click=True)
