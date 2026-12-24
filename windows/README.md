# Poké Ball Mouse para Windows (v0.1)

Traductor ultraligero en Python: `bleak` para Bluetooth LE (WinRT nativo) + Win32 `SendInput` (`ctypes`) para mover el puntero, clic, doble clic, arrastrar, **scroll 2D (vertical + horizontal)**, teclas multimedia y perfiles automáticos por ventana activa.

Usa exactamente el protocolo BLE documentado en `../docs/protocolo-ble.md` (sin certificación SFIDA, sin red, sin cuentas, sin drivers externos).

## Instalación y uso
```powershell
cd windows
python -m venv .venv
.venv\Scripts\activate
pip install -r requirements.txt
python pokeball_windows.py
```

Presiona el botón rojo de la Poké Ball Plus para despertarla y conectar.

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
