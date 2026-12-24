# Poké Ball Mouse

Convierte una Poké Ball Plus en un mouse y control de navegación para Android, Android TV y (en camino) Windows. Un solo repositorio para todos los dispositivos.

La bola sola no es un mouse genérico: cada aparato necesita esta app traductora instalada una vez. La app lee por Bluetooth LE la palanca y los botones, y los convierte en puntero, clic, scroll y botones del sistema.

## Estado
- **Android (móvil): funcional, v2.5.0.** Puntero CGI con anillo central contrastado a `34dp`, batería en tiempo real (fix API 33+), **Scroll 2D (vertical + lateral)**, gestos completos (clic, doble clic/Like, clic largo, arrastrar), perfiles automáticos por app (Musicolet, NouTube, Xuper, TikTok/Reels, Cámara, Galería, Mapas, Launcher, Lectura), `Choreographer` VSYNC, `PHY_LE_2M` y `setTranslationX/Y` (CPU app `3.1%`, `surfaceflinger` `0.0%`).
- **Android TV (TCL Android 9): preparado** (`LEANBACK_LAUNCHER`, `touchscreen`/`leanback` no requeridos).
- **Windows: funcional, v0.2** (`windows/` — instalador único, auto-inicio silencioso `pythonw.exe`, reconexión rápida `<1 s` con `winrt={"use_cached_services": True}`, Scroll 2D, multimedia y perfiles por ventana activa).

## Estructura
- `android/` — app Android (Java puro, sin Gradle ni librerías de terceros). Móvil y TV.
- `windows/` — traductor para PC (Python + bleak + Win32 SendInput).
- `docs/` — manual de usuario, protocolo BLE, cómo compilar, ideas y pendientes.
- `arte/` — scripts CGI que generan el puntero y renders. El arte se hace primero en CGI y luego se adapta a código.

## Controles (Android)
- Palanca: mueve el puntero (velocidad proporcional).
- Presionar la palanca: clic.
- Botón rojo corto: Atrás. Mantenido 1 s: Inicio.
- Doble toque del botón rojo: modo scroll (anillo azul); doble toque otra vez para salir.
- El anillo central muestra la batería: verde, amarillo o rojo según la carga.

Manual completo: `docs/manual.md`. Protocolo: `docs/protocolo-ble.md`. Lecciones y benchmarks: `docs/lecciones-y-optimizacion.md`.

## Nombre de paquete
**Nombre de paquete definitivo:** `com.alfredogomez.pokeballmouse`. No se cambia en ninguna versión futura (Android ni TV): cambiarlo rompe las actualizaciones de quienes ya instalaron la app, porque Android lo trata como una app distinta.

## Privacidad y seguridad
Sin red, sin cuentas, sin analítica, sin root. El servicio de accesibilidad no lee el contenido de la pantalla. No se comanda la luz ni la vibración de la bola (protegidas por la certificación SFIDA del modo Pokémon GO Plus).

## Licencia y marcas
Código bajo licencia MIT (ver `LICENSE`). Proyecto de aficionados, sin afiliación con Nintendo, Game Freak ni The Pokémon Company. Pokémon y Poké Ball son marcas de sus respectivos dueños. Todo el arte es diseño original generado por código CGI; no se usan assets de Nintendo.
