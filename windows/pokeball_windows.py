#!/usr/bin/env python3
"""
Poké Ball Mouse para Windows (v0.1).

Traductor ultraligero en Python:
  - Bluetooth LE vía bleak (WinRT nativo, sin drivers extra).
  - Entrada de mouse, scroll 2D (vertical + horizontal), teclas multimedia
    y navegación vía Win32 SendInput (ctypes, sin dependencias pesadas).
  - Perfiles automáticos por ventana activa (GetForegroundWindow):
      * música (Spotify, YouTube Music, VLC, etc.)
      * video / navegador (Chrome, Edge, Brave, Firefox, NouTube)
      * presentaciones / lectura (PowerPoint, SumatraPDF, Acrobat, Obsidian)
      * fotos / explorador
      * mouse / scroll 2D por defecto

Protocolo BLE exacto documentado en ../docs/protocolo-ble.md
(reimplementación limpia, sin certificación SFIDA, sin red, sin cuentas).
"""

from __future__ import annotations

import asyncio
import ctypes
from ctypes import wintypes
import logging
import math
import os
import sys
import time
from typing import Optional

try:
    from bleak import BleakClient, BleakScanner
except ImportError:
    print("Falta bleak. Instala con: pip install -r requirements.txt")
    sys.exit(1)

# --- Constantes BLE (de ../docs/protocolo-ble.md y BallEngine.java) ---
BATTERY_CHAR_UUID = "00002a19-0000-1000-8000-00805f9b34fb"
JOY_X_MIN, JOY_X_MAX = 7980.0, 49620.0
JOY_Y_MIN, JOY_Y_MAX = 13350.0, 50280.0

DEADZONE = 0.15
MAX_SPEED_PX_PER_SEC = 1150.0
TICK_SEC = 0.02
DOUBLE_TAP_SEC = 0.40
LONG_PRESS_SEC = 1.00
STICK_HOLD_SEC = 0.42
SCROLL_INTERVAL_SEC = 0.07
ACTION_INTERVAL_SEC = 0.42
VOL_INTERVAL_SEC = 0.12

# --- Win32 SendInput ---
INPUT_MOUSE = 0
INPUT_KEYBOARD = 1

MOUSEEVENTF_MOVE = 0x0001
MOUSEEVENTF_LEFTDOWN = 0x0002
MOUSEEVENTF_LEFTUP = 0x0004
MOUSEEVENTF_WHEEL = 0x0800
MOUSEEVENTF_HWHEEL = 0x1000

KEYEVENTF_KEYUP = 0x0002

VK_BACK = 0x08
VK_RETURN = 0x0D
VK_LEFT = 0x25
VK_UP = 0x26
VK_RIGHT = 0x27
VK_DOWN = 0x28
VK_LWIN = 0x5B
VK_CONTROL = 0x11
VK_MENU = 0x12  # Alt
VK_VOLUME_DOWN = 0xAE
VK_VOLUME_UP = 0xAF
VK_MEDIA_NEXT_TRACK = 0xB0
VK_MEDIA_PREV_TRACK = 0xB1
VK_MEDIA_PLAY_PAUSE = 0xB3
VK_BROWSER_BACK = 0xA6

PROCESS_QUERY_LIMITED_INFORMATION = 0x1000

user32 = ctypes.windll.user32
kernel32 = ctypes.windll.kernel32


class MOUSEINPUT(ctypes.Structure):
    _fields_ = [
        ("dx", wintypes.LONG),
        ("dy", wintypes.LONG),
        ("mouseData", wintypes.DWORD),
        ("dwFlags", wintypes.DWORD),
        ("time", wintypes.DWORD),
        ("dwExtraInfo", ctypes.POINTER(ctypes.c_ulong)),
    ]


class KEYBDINPUT(ctypes.Structure):
    _fields_ = [
        ("wVk", wintypes.WORD),
        ("wScan", wintypes.WORD),
        ("dwFlags", wintypes.DWORD),
        ("time", wintypes.DWORD),
        ("dwExtraInfo", ctypes.POINTER(ctypes.c_ulong)),
    ]


class _INPUT_UNION(ctypes.Union):
    _fields_ = [("mi", MOUSEINPUT), ("ki", KEYBDINPUT)]


class INPUT(ctypes.Structure):
    _fields_ = [("type", wintypes.DWORD), ("u", _INPUT_UNION)]


def _send_mouse(dx: int = 0, dy: int = 0, flags: int = 0, data: int = 0) -> None:
    inp = INPUT(
        type=INPUT_MOUSE,
        u=_INPUT_UNION(mi=MOUSEINPUT(dx=dx, dy=dy, mouseData=wintypes.DWORD(data & 0xFFFFFFFF), dwFlags=flags, time=0, dwExtraInfo=None)),
    )
    user32.SendInput(1, ctypes.byref(inp), ctypes.sizeof(INPUT))


def _send_key(vk: int, up: bool = False) -> None:
    inp = INPUT(
        type=INPUT_KEYBOARD,
        u=_INPUT_UNION(ki=KEYBDINPUT(wVk=vk, wScan=0, dwFlags=KEYEVENTF_KEYUP if up else 0, time=0, dwExtraInfo=None)),
    )
    user32.SendInput(1, ctypes.byref(inp), ctypes.sizeof(INPUT))


def tap_key(vk: int) -> None:
    _send_key(vk, False)
    _send_key(vk, True)


def key_combo(mod_vk: int, vk: int) -> None:
    _send_key(mod_vk, False)
    _send_key(vk, False)
    _send_key(vk, True)
    _send_key(mod_vk, True)


def move_rel(dx: int, dy: int) -> None:
    if dx or dy:
        _send_mouse(dx=dx, dy=dy, flags=MOUSEEVENTF_MOVE)


def mouse_click(double: bool = False) -> None:
    _send_mouse(flags=MOUSEEVENTF_LEFTDOWN)
    _send_mouse(flags=MOUSEEVENTF_LEFTUP)
    if double:
        _send_mouse(flags=MOUSEEVENTF_LEFTDOWN)
        _send_mouse(flags=MOUSEEVENTF_LEFTUP)


def mouse_down() -> None:
    _send_mouse(flags=MOUSEEVENTF_LEFTDOWN)


def mouse_up() -> None:
    _send_mouse(flags=MOUSEEVENTF_LEFTUP)


def scroll_v(delta: int) -> None:
    _send_mouse(flags=MOUSEEVENTF_WHEEL, data=delta)


def scroll_h(delta: int) -> None:
    _send_mouse(flags=MOUSEEVENTF_HWHEEL, data=delta)


def get_active_process_name() -> str:
    hwnd = user32.GetForegroundWindow()
    if not hwnd:
        return ""
    pid = wintypes.DWORD(0)
    user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
    if not pid.value:
        return ""
    proc = kernel32.OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, False, pid.value)
    if not proc:
        return ""
    try:
        buf = ctypes.create_unicode_buffer(512)
        size = wintypes.DWORD(512)
        if kernel32.QueryFullProcessImageNameW(proc, 0, buf, ctypes.byref(size)):
            return os.path.basename(buf.value).lower()
    finally:
        kernel32.CloseHandle(proc)
    return ""


def detect_profile(exe: str) -> str:
    if any(k in exe for k in ("spotify", "music", "vlc", "aimp", "foobar", "wmplayer")):
        return "music"
    if any(k in exe for k in ("powerpnt", "soffice", "impress", "acrobat", "sumatrapdf", "foxit", "obsidian")):
        return "slides"
    if any(k in exe for k in ("photos", "irfanview", "honeyview")):
        return "gallery"
    if any(k in exe for k in ("chrome", "msedge", "brave", "firefox")):
        return "browser"
    return "base"


def clamp(v: float, lo: float = -1.0, hi: float = 1.0) -> float:
    return max(lo, min(hi, v))


class PokeballTranslator:
    def __init__(self) -> None:
        self.raw_x = 0.0
        self.raw_y = 0.0
        self.center_x = 0.0
        self.center_y = 0.0
        self.joy_x = 0.0
        self.joy_y = 0.0
        self.top_pressed = False
        self.joy_pressed = False
        self.last_packet = 0.0
        self.scroll_mode = False
        self.dragging = False
        self.battery_pct: Optional[int] = None

        self.prev_top = False
        self.prev_joy = False
        self.top_down_t = 0.0
        self.top_long_fired = False
        self.last_top_release_t = 0.0
        self.pending_back_t: Optional[float] = None

        self.joy_down_t = 0.0
        self.last_joy_click_t = 0.0
        self.pending_joy_click_t: Optional[float] = None
        self.last_scroll_t = 0.0
        self.last_action_t = 0.0
        self.last_vol_t = 0.0
        self.active_profile = "base"

        self.accum_x = 0.0
        self.accum_y = 0.0

    def parse_notification(self, sender, data: bytearray) -> None:
        b = bytes(data)
        if len(b) < 14 or len(b) > 24:
            return
        buttons = b[1] & 0xFF
        if (buttons & ~0x03) != 0:
            return
        h0, h1 = (b[2] >> 4) & 0xF, b[2] & 0xF
        h2, h3 = (b[3] >> 4) & 0xF, b[3] & 0xF
        raw_joy_x = (h3 << 12) | (h0 << 8) | (h2 << 4) | h1
        raw_joy_y = ((b[4] & 0xFF) << 8) | (b[5] & 0xFF)
        if not (2000 <= raw_joy_x <= 60000 and 4000 <= raw_joy_y <= 60000):
            return

        self.raw_x = clamp(2.0 * (raw_joy_x - JOY_X_MIN) / (JOY_X_MAX - JOY_X_MIN) - 1.0)
        self.raw_y = clamp(-(2.0 * (raw_joy_y - JOY_Y_MIN) / (JOY_Y_MAX - JOY_Y_MIN) - 1.0))
        self.joy_x = clamp(self.raw_x - self.center_x)
        self.joy_y = clamp(self.raw_y - self.center_y)
        self.top_pressed = (buttons & 0x01) != 0
        self.joy_pressed = (buttons & 0x02) != 0
        self.last_packet = time.monotonic()

    def calibrate_center(self) -> None:
        self.center_x = self.raw_x
        self.center_y = self.raw_y
        print(f"Centro calibrado: x={self.center_x:.2f}, y={self.center_y:.2f}")

    def tick(self) -> None:
        now = time.monotonic()
        if now - self.last_packet > 2.0:
            if self.dragging:
                mouse_up()
                self.dragging = False
            return

        exe = get_active_process_name()
        prof = detect_profile(exe)
        if prof != self.active_profile:
            self.active_profile = prof
            print(f"[perfil] {prof} ({exe or 'sistema'})")

        # Atrás pendiente si no hubo doble toque
        if self.pending_back_t is not None and now >= self.pending_back_t:
            self.pending_back_t = None
            if self.active_profile == "browser":
                tap_key(VK_BROWSER_BACK)
            else:
                key_combo(VK_MENU, VK_LEFT)

        # Clic simple pendiente si no hubo doble clic
        if self.pending_joy_click_t is not None and now >= self.pending_joy_click_t:
            self.pending_joy_click_t = None
            if self.scroll_mode and self.active_profile == "music":
                tap_key(VK_MEDIA_PLAY_PAUSE)
            else:
                mouse_click(double=False)

        # --- Botón rojo ---
        if self.top_pressed and not self.prev_top:
            self.top_down_t = now
            self.top_long_fired = False
        if self.top_pressed and not self.top_long_fired and now - self.top_down_t >= LONG_PRESS_SEC:
            self.pending_back_t = None
            tap_key(VK_LWIN)  # Inicio en Windows
            self.top_long_fired = True
            self.last_top_release_t = 0.0
        if not self.top_pressed and self.prev_top and not self.top_long_fired:
            if now - self.last_top_release_t <= DOUBLE_TAP_SEC and self.pending_back_t is not None:
                self.pending_back_t = None
                self.last_top_release_t = 0.0
                self.scroll_mode = not self.scroll_mode
                estado = "SCROLL 2D / CONTROL" if self.scroll_mode else "MOUSE"
                print(f"[modo] {estado} (perfil={self.active_profile})")
            else:
                self.last_top_release_t = now
                self.pending_back_t = now + DOUBLE_TAP_SEC
        self.prev_top = self.top_pressed

        # --- Botón palanca: clic / doble clic / arrastrar ---
        if self.joy_pressed and not self.prev_joy:
            self.joy_down_t = now
        if self.joy_pressed and not self.scroll_mode and not self.dragging:
            if now - self.joy_down_t >= STICK_HOLD_SEC:
                self.pending_joy_click_t = None
                mouse_down()
                self.dragging = True
        if not self.joy_pressed and self.prev_joy:
            if self.dragging:
                mouse_up()
                self.dragging = False
            elif now - self.last_joy_click_t <= DOUBLE_TAP_SEC and self.pending_joy_click_t is not None:
                self.pending_joy_click_t = None
                self.last_joy_click_t = 0.0
                mouse_click(double=True)
            else:
                self.last_joy_click_t = now
                self.pending_joy_click_t = now + DOUBLE_TAP_SEC
        self.prev_joy = self.joy_pressed

        # --- Palanca ---
        x, y = self.joy_x, self.joy_y
        mag = math.hypot(x, y)
        if mag <= DEADZONE:
            return
        scaled = min(1.0, (mag - DEADZONE) / (1.0 - DEADZONE))
        ux, uy = x / mag, y / mag

        if not self.scroll_mode:
            speed = MAX_SPEED_PX_PER_SEC * scaled * scaled
            self.accum_x += ux * speed * TICK_SEC
            self.accum_y += -uy * speed * TICK_SEC
            dx, dy = int(self.accum_x), int(self.accum_y)
            self.accum_x -= dx
            self.accum_y -= dy
            move_rel(dx, dy)
            return

        # Scroll 2D / perfil con bloqueo de eje dominante
        horizontal = abs(x) > abs(y) * 1.15
        vertical = abs(y) > abs(x) * 1.15
        if not horizontal and not vertical:
            return
        axis_val = x if horizontal else y
        if abs(axis_val) < 0.30:
            return

        if self.active_profile == "music":
            if horizontal and now - self.last_action_t >= ACTION_INTERVAL_SEC:
                tap_key(VK_MEDIA_NEXT_TRACK if x > 0 else VK_MEDIA_PREV_TRACK)
                self.last_action_t = now
            elif vertical and now - self.last_vol_t >= VOL_INTERVAL_SEC:
                tap_key(VK_VOLUME_UP if y > 0 else VK_VOLUME_DOWN)
                self.last_vol_t = now
        elif self.active_profile == "slides" and horizontal:
            if now - self.last_action_t >= ACTION_INTERVAL_SEC:
                tap_key(VK_RIGHT if x > 0 else VK_LEFT)
                self.last_action_t = now
        elif self.active_profile == "gallery" and vertical:
            if now - self.last_scroll_t >= 0.14:
                key_combo(VK_CONTROL, VK_UP if y > 0 else VK_DOWN)
                self.last_scroll_t = now
        else:
            if now - self.last_scroll_t >= SCROLL_INTERVAL_SEC:
                step = int(120 * max(0.5, scaled * 1.8))
                if horizontal:
                    scroll_h(step if x > 0 else -step)
                else:
                    scroll_v(step if y > 0 else -step)
                self.last_scroll_t = now


async def find_pokeball():
    log.info("Buscando «Pokemon PBP» por Bluetooth LE… (presiona el botón rojo para despertarla)")
    try:
        devices = await BleakScanner.discover(timeout=12.0)
    except Exception as exc:
        log.info(f"Bluetooth no disponible aún ({exc}). Esperando a que se encienda…")
        await asyncio.sleep(10.0)
        return None
    for d in devices:
        name = (d.name or "").lower()
        if "pokemon" in name or "pbp" in name:
            return d
    return None


LOG_PATH = os.path.join(os.path.dirname(os.path.abspath(__file__)), "pokeball_windows.log")
logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s %(message)s",
    handlers=[
        logging.FileHandler(LOG_PATH, encoding="utf-8"),
        *([] if sys.stdout is None else [logging.StreamHandler(sys.stdout)]),
    ],
)
log = logging.getLogger("pokeball-mouse")

MUTEX_NAME = "Global\\PokeballMouseWindowsSingleInstance"
ERROR_ALREADY_EXISTS = 183


def acquire_single_instance() -> bool:
    """Evita ejecutar dos instancias simultáneas (doble clic/scroll)."""
    handle = kernel32.CreateMutexW(None, False, MUTEX_NAME)
    if not handle:
        return True
    last_err = kernel32.GetLastError()
    if last_err == ERROR_ALREADY_EXISTS:
        return False
    # Mantener referencia viva mientras corre el proceso
    acquire_single_instance._handle = handle  # type: ignore[attr-defined]
    return True


async def run() -> None:
    if not acquire_single_instance():
        log.info("Ya hay una instancia de Poké Ball Mouse ejecutándose. Saliendo.")
        return
    translator = PokeballTranslator()
    log.info("Poké Ball Mouse iniciado en segundo plano. Esperando «Pokemon PBP»…")
    while True:
        dev = await find_pokeball()
        if dev is None:
            log.info("No encontrada. Reintento en 5 s…")
            await asyncio.sleep(5.0)
            continue

        log.info(f"Conectando a {dev.name} ({dev.address})…")
        try:
            async with BleakClient(dev) as client:
                log.info("Conectada. Suscribiendo características NOTIFY/INDICATE…")
                try:
                    raw_batt = await client.read_gatt_char(BATTERY_CHAR_UUID)
                    if raw_batt:
                        translator.battery_pct = int(raw_batt[0])
                        log.info(f"Batería de la bola: {translator.battery_pct}%")
                except Exception:
                    pass

                for svc in client.services:
                    for ch in svc.characteristics:
                        if "notify" in ch.properties or "indicate" in ch.properties:
                            if ch.uuid.lower() == BATTERY_CHAR_UUID:
                                continue
                            try:
                                await client.start_notify(ch.uuid, translator.parse_notification)
                            except Exception:
                                pass

                log.info("¡Listo! Controles activos (Mouse / Scroll 2D / Perfiles).")
                while client.is_connected:
                    translator.tick()
                    await asyncio.sleep(TICK_SEC)
        except KeyboardInterrupt:
            log.info("Saliendo…")
            return
        except Exception as exc:
            log.info(f"Desconectada ({exc}). Reintentando en 3 s…")
            await asyncio.sleep(3.0)


if __name__ == "__main__":
    try:
        asyncio.run(run())
    except KeyboardInterrupt:
        print("\nCerrado.")
