# Manual de usuario — Poké Ball Mouse

## Qué necesitas
- Una Poké Ball Plus cargada (USB-C bajo la tapita blanca cerca de la correa).
- Android 8 o superior. Bluetooth activado.
- Para ver la batería: desconectada, mantén botón rojo + palanca unos 5 s; verde alta, amarillo media, rojo baja. En la app el porcentaje se ve en tiempo real.

## Instalación (Android)
1. Instala el APK firmado. Como declara accesibilidad y puntero sobre otras apps, Play Protect puede bloquear la instalación directa; la vía segura es instalar por ADB desde una computadora (`adb install -r pokeball-mouse.apk`) sin desactivar Play Protect.
2. Abre la app y concede Bluetooth.
3. Empareja la bola en Ajustes Bluetooth (aparece como «Pokemon PBP») y presiona el botón rojo para despertarla.
4. En la app: activa el permiso de mostrar sobre otras apps y el servicio de accesibilidad «Poké Ball Mouse». Si aparece en gris («configuración restringida»): Ajustes → Aplicaciones → Poké Ball Mouse → menú → Permitir configuración restringida.
5. Toca «Activar mouse». Desde ahí funciona aunque cierres la app: presiona el botón rojo y se reconecta sola.

## Controles (v2.7.0)
| Acción | Qué hace |
|---|---|
| Palanca | Mueve el puntero (sincronizado VSYNC con `Choreographer` bajo demanda + `setTranslationX/Y`, `0.0%` CPU en reposo) |
| Presionar palanca (toque corto) | Clic instantáneo (`0 ms`). Dos toques rápidos = doble clic (en TikTok/Reels = Like). *No mantener ~2 s: activa el modo de juego de fábrica de la bola (§168)* |
| Botón rojo corto | Atrás (`220 ms`) |
| Botón rojo mantenido `0.8 s` | Inicio |
| Doble toque botón rojo | Entra/sale del **modo Scroll 2D / perfil** (persistente; en **Cámara** = toma foto) |
| En Scroll 2D, palanca | Arriba/abajo e izquierda/derecha (con bloqueo de eje y protección de bordes) |
| En Música / Musicolet / NouTube | Izq/der = canción ant/sig (`ACTION_MEDIA_BUTTON` dirigido + `AudioManager`), arriba/abajo = volumen, clic = play/pausa |
| En Video / Xuper | Izq/der = adelantar/atrasar, arriba/abajo = volumen, clic = play/pausa |
| En Galería / Mapas | Izq/der = foto/mover, arriba/abajo = zoom pinch de 2 dedos |
| En Cámara | Doble toque rojo = foto, arriba/abajo = zoom pinch |

El anillo central es más grueso y con halo oscuro para verse claro a `34dp`: verde/amarillo/rojo = batería (en vivo en Android 8–15), azul con 4 flechas = Scroll 2D, violeta = Música, cian = Cámara. El botón se pone ámbar al hacer clic.

La app incluye una tarjeta **«Perfiles por app»** y diagnóstico BLE en vivo (último dato, intervalo estimado, reconexiones del watchdog).

## Windows (PC, v0.2)
Ver `windows/README.md`: instalación única con `instalar_windows.ps1`, auto-inicio silencioso (`pythonw.exe` en `Startup`), reconexión directa en `<1 s` con `winrt={"use_cached_services": True}`, Scroll 2D y perfiles por ventana activa.

## Límites honestos
- No funciona en pantalla de bloqueo ni para PIN/contraseñas.
- Apps de banca y algunas protegidas pueden ignorar toques sintéticos.
- Luz y vibración de la bola no se comandan (certificación SFIDA).
- No resetees la bola sin saber: las nuevas traían un Mew transferible una sola vez.

## Problemas frecuentes
- **No encuentra la bola:** presiona el botón rojo, acércala, verifica que no esté conectada a otro aparato y cierra Pokémon GO.
- **Solo funciona con la app abierta:** revisa inicio automático y batería sin restricciones para la app (en HyperOS/MIUI), y que el mouse quedó activado.
- **El anillo de scroll no se quita:** actualiza a v2.2 o posterior.
