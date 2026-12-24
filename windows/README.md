# Poké Ball Mouse para Windows (v0.2)

Traductor ultraligero en Python: `bleak` para Bluetooth LE (WinRT nativo) + Win32 `SendInput` (`ctypes`) para mover el puntero, clic, doble clic, arrastrar, **scroll 2D (vertical + horizontal)**, teclas multimedia y perfiles automáticos por ventana activa.

Usa exactamente el protocolo BLE documentado en `../docs/protocolo-ble.md` (sin certificación SFIDA, sin red, sin cuentas, sin drivers externos).

## Novedades v0.2 (aprendido en hardware real)
- **Reconexión rápida (`<1 s`):** guarda la dirección BLE en `last_device.json` y conecta directo con `winrt={"use_cached_services": True}` (evita el escaneo de 12 s y la relectura de servicios en cada ciclo de 30.4 s del firmware de la bola).
- **Cero deriva fantasma:** filtro EMA (`0.35 / 0.65`) + decaimiento automático si un paquete tarda `>0.12 s`.
- **Keep-alive + Watchdog:** lectura de batería cada `15 s` y reconexión automática si pasan `25 s` sin datos.
- **Scroll persistente:** no se desactiva durante las micro-reconexiones de la bola.
- **Tolerancia a Bluetooth apagado:** espera silenciosamente hasta que enciendas el Bluetooth.

## Instalación única (auto-inicio y reconexión automática)
Ejecuta **una sola vez** desde PowerShell:
```powershell
cd windows
powershell -ExecutionPolicy Bypass -File .\instalar_windows.ps1
```

Qué hace:
1. Crea `.venv` aislado e instala `bleak` (si tienes `uv`, lo usa automáticamente para ahorrar disco).
2. Crea un acceso directo silencioso (`pythonw.exe`, sin ventana negra) en tu carpeta de **Inicio de Windows** (`Startup`).
3. Arranca en segundo plano: cada vez que enciendas la PC y presiones el botón rojo de la Poké Ball Plus, **se conecta sola y empieza a funcionar**.
4. Usa un mutex de instancia única para no duplicar clics/scroll si se lanza dos veces.
5. Registro en `windows/pokeball_windows.log`.

## Desinstalar / detener
```powershell
powershell -ExecutionPolicy Bypass -File .\desinstalar_windows.ps1
```

## Controles
| Acción | Qué hace |
|---|---|
| Palanca | Mueve el puntero (o scroll 2D / control de música/slides) |
| Presionar palanca | Clic · doble presión = doble clic · mantener = arrastrar |
| Botón rojo corto | Atrás (`Alt+Izquierda` o atrás en navegador) |
| Botón rojo mantenido 1 s | Inicio (tecla Windows) |
| Doble toque botón rojo | Alterna **Mouse ↔ Scroll 2D / Perfil** |

## Perfiles automáticos por ventana activa
- **Música** (`spotify`, `vlc`, `music`): izq/der = anterior/siguiente, arriba/abajo = volumen, clic = play/pausa.
- **Presentaciones / lectura** (`powerpnt`, `acrobat`, `sumatrapdf`, `obsidian`): izq/der = diapositiva/página.
- **Navegadores** (`chrome`, `msedge`, `brave`, `firefox`): scroll 2D + atrás nativo.
- **Otros**: Mouse + Scroll 2D universal.
