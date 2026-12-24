# Lecciones de Ingeniería y Optimización — Poké Ball Mouse

> Documento vivo del equipo (24-dic-2026). Registra **errores reales capturados en hardware** (Redmi Note 13 Pro, Android 14 / HyperOS), **causas raíz verificadas**, **métricas antes/después** y **optimizaciones oficiales investigadas** para no repetir ningún fallo en futuras versiones ni en otros proyectos del equipo.

---

## 1. Fallos reales encontrados y cómo se resolvieron

### A. Crash silencioso del servicio de accesibilidad (`Path bounds must not be negative`)
- **Síntoma:** al hacer scroll vertical u horizontal cerca de un borde, el puntero desaparecía y la app dejaba de responder.
- **Evidencia (`logcat -b crash`):**
  ```text
  java.lang.IllegalArgumentException: Path bounds must not be negative
    at android.accessibilityservice.GestureDescription$StrokeDescription.<init>
    at MouseAccessibilityService.scrollAtCursor (v2.2, línea 260)
    at MouseAccessibilityService.swipeHorizontal (v2.3, línea 609)
  ```
- **Causa raíz:** se hacía `clamp(pos, dist * 0.6f, max - dist * 0.6f)` y luego `pos + dir * dist`, produciendo `-0.4 * dist` (< 0) cuando `dir = -1`. Android marca el `AccessibilityService` como `Crashed services`.
- **Solución definitiva (`v2.3.1`):**
  - Clamp estricto de **ambos extremos** (`x0, y0` y `x1, y1`) dentro de `[margin, max - margin]`.
  - Si el puntero está pegado al borde, recentrar automáticamente el recorrido del swipe.
  - Wrapper único `safeDispatch(GestureDescription)` con `try/catch (RuntimeException)` en todos los gestos.

### B. Batería atrapada en «Leyendo…» (`—%`) en Android 13+/14+ (API 33+)
- **Síntoma:** en el Redmi (Android 14), el `%` de batería no aparecía en la app ni se dibujaba el anillo de batería en el puntero.
- **Causa raíz (`BallEngine.java`):** el overload moderno `onCharacteristicRead(g, ch, value, status)` (API 33+) solo escribía el log y **nunca llamaba a `handleBatteryValue(...)`**. Solo el overload deprecado `< 33` leía la batería.
- **Solución (`v2.3.2`):** invocar `handleBatteryValue(value, "lectura")` también en el overload API 33+, y engrosar el anillo central con halo oscuro para que se lea claro a `34dp`.

### C. Desconexión cada `~30.4 s` por el firmware de la Poké Ball Plus
- **Síntoma:** se encendía la luz bajo el joystick y la bola se desconectaba sola.
- **Evidencia (`dumpsys bluetooth_manager`):**
  ```text
  15:06:13.777 Encryption success → 15:06:44.224 REMOTE_USER_TERMINATED_CONNECTION (30.4 s)
  15:06:47.173 Encryption success → 15:07:17.765 REMOTE_USER_TERMINATED_CONNECTION (30.6 s)
  15:07:26.661 Encryption success → 15:07:57.052 REMOTE_USER_TERMINATED_CONNECTION (30.4 s)
  15:07:57.764 Encryption success → 15:08:29.598 REMOTE_USER_TERMINATED_CONNECTION (31.8 s)
  15:08:32.378 Encryption success → 15:09:02.843 REMOTE_USER_TERMINATED_CONNECTION (30.4 s)
  ```
- **Lección clave:** `REMOTE_USER_TERMINATED_CONNECTION` significa que **corta el periférico**, no HyperOS ni nuestra app. La luz bajo el joystick es el aviso de timeout del firmware (sin handshake SFIDA).
- **Regla de seguridad:** **NO** sugerir factory reset de la bola (riesgo de perder datos de fábrica).

### D. Cola GATT bloqueada para siempre (`opRunning = true`) tras el primer corte
- **Síntoma (§165):** tras dejar de usar la bola y despertarla, se conectaba 5–10 s y Android cerraba el enlace con `l2c_link_timeout: All channels closed`. Solo revivía cerrando y reabriendo la app.
- **Causa raíz (`BallEngine.java`, presente desde v2.2):** ni `closeGatt()` ni `STATE_DISCONNECTED` ni `onServicesDiscovered()` limpiaban `gattOps` ni reseteaban `opRunning = false`. Si el corte ocurría con un `readCharacteristic` en vuelo, **`opRunning` quedaba `true` para siempre** y bloqueaba todas las suscripciones futuras.
- **Solución (`v2.3.4`):** helper `clearGattOps()` llamado al cerrar GATT, desconectar y descubrir servicios; reset de `lastPacketMs`; guarda `if (g != gatt)` en cada operación encolada.
- **Resultado medido:** la reconexión bajó a **`0.09–0.51 s`** sin cerrar la app ni apagar el mouse.

### E. El modo scroll se desactivaba solo (§166)
- **Causa raíz:** `disconnectInternal()` y `STATE_DISCONNECTED` ejecutaban `BallState.scrollMode = false`. Cada micro-reconexión de 30.4 s apagaba el scroll en silencio.
- **Solución (`v2.3.2`):** `scrollMode` **solo** cambia por acción explícita del usuario (doble toque del botón rojo o apagar el mouse).

### F. Control de reproductor en Musicolet y otros players
- **Lección:** `AudioManager.dispatchMediaKeyEvent` solo no siempre llega al reproductor deseado en Android 12–14.
- **Solución (`v2.3.2`):** enviar primero `Intent.ACTION_MEDIA_BUTTON` dirigido explícitamente con `setPackage(BallState.activePackage)` (`ACTION_DOWN` + `ACTION_UP`), y mantener `AudioManager.dispatchMediaKeyEvent` como respaldo universal.

### G. Instalación ADB y HyperOS
- **`am force-stop` borra `enabled_accessibility_services`:** nunca usar `force-stop` tras activar accesibilidad sin volver a habilitarla.
- **`SYSTEM_ALERT_WINDOW` en HyperOS:** verificar siempre con `appops get` (a veces requiere `appops set --user 0 <pkg> SYSTEM_ALERT_WINDOW allow`).
- **«Instalar vía USB» + *Denegar* + *Recordar*:** en Xiaomi bloquea silenciosamente `adb install` con `INSTALL_FAILED_USER_RESTRICTED`; se resuelve desde UI (reactivar *Instalar vía USB* / *Revocar autorizaciones* o limpiar datos de *Seguridad*).

### H. Windows PC (`bleak`) con Bluetooth apagado
- `BleakScanner.discover()` lanza `BleakBluetoothNotAvailableError` si la radio BT está apagada al iniciar Windows.
- **Solución:** envolver `discover()` en `try/except`, esperar silenciosamente (`10 s`) y usar **mutex Win32** (`CreateMutexW`) + `pythonw.exe` en `Startup` + log en archivo.

---

## 2. Rendimiento medido en hardware real (antes vs después)

El mayor culpable del lag del puntero **no era Bluetooth**: era el overlay de dibujo.

| Versión | Estrategia de overlay | CPU app | CPU `surfaceflinger` | Notas |
|---|---|---|---|---|
| `v2.2–v2.3.4` | `wm.updateViewLayout()` IPC en cada tick | Alto (IPC continuo) | Alto | Round-trip a `system_server` por movimiento |
| `v2.4.0` | `MATCH_PARENT` + `LAYER_TYPE_HARDWARE` + `invalidate()` a 100 Hz | **`33.3%`** | **`33.3%`** | **`19.14%` jank**, **`72.7 MB` Graphics** |
| **`v2.4.1`** | `FrameLayout` `MATCH_PARENT` vacío (`setWillNotDraw(true)`) + **`CursorView` `64dp` movido con `setTranslationX/Y`** | **`3.1%`** (~11× menos) | **`0.0%`** | Cero IPC, cero `invalidate()` al mover, cero `postInvalidateDelayed(500)` |

Otras mejoras aplicadas en `v2.4.0`:
- **Hot path BLE cero asignaciones:** no formatear `hex(value)` si no hay listeners de UI activos (throttle `60 ms` / ~16 Hz).
- **No releer características `READ` estáticas** al reconectar (`firstDiscoveryDone = true`).
- **Filtro EMA** (`0.35 / 0.65`) + decaimiento automático si `ageMs > 120 ms` (cero deriva fantasma durante reconexión).

---

## 3. Optimizaciones oficiales aplicadas en `v2.5.0` (Android) y `v0.2` (Windows)

1. **`Choreographer.postFrameCallback()` (APLICADO en Android `v2.5.0`):**
   - Sincroniza el movimiento del puntero directamente al pulso **VSYNC** del panel (escala automático a 60 / 90 / 120 Hz con `frameTimeNanos`, sin desfase de `Handler.postDelayed`).
2. **`BluetoothGatt.setPreferredPhy(PHY_LE_2M, PHY_LE_2M, PHY_OPTION_NO_PREFERRED)` (APLICADO en Android `v2.5.0`):**
   - Verifica `BluetoothAdapter.isLe2MPhySupported()` y registra el resultado en `onPhyUpdate()` con respaldo automático a `PHY_LE_1M`.
   - Duplica la tasa del radio (`1 → 2 Mbps`), reduciendo tiempo de transmisión y consumo junto a `CONNECTION_PRIORITY_HIGH`.
3. **Buffers reutilizables en `BallArt.drawCenterRing()` (APLICADO en Android `v2.5.0`):** cero asignaciones `Paint`/`RectF`/`Path` por frame.
4. **Windows `bleak` WinRT `use_cached_services=True` + dirección guardada (APLICADO en Windows `v0.2`):** evita re-escanear `12 s` y releer la tabla GATT en cada ciclo de `30.4 s` de la bola (`<1 s` de reconexión). Además: filtro EMA, decaimiento `0.12 s`, keep-alive `15 s` y watchdog `25 s`.
5. **Pendiente opcional (`v2.6+`):** efectos CGI/sprite del puntero (§161) e icono ligero en bandeja del sistema en Windows (`pystray`).
6. **Seguridad y mantenimiento:** mantener siempre el paquete definitivo `com.alfredogomez.pokeballmouse`, cero permisos invasivos (`QUERY_ALL_PACKAGES`, `USAGE_STATS`, `canRetrieveWindowContent=false`), y la llave de firma oficial **fuera** del repo, Drive y buzón.
