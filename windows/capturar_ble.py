#!/usr/bin/env python3
"""
Captura BLE de solo lectura para analizar modos internos de la Poké Ball Plus (§168.4).

NO escribe ninguna característica GATT (solo se suscribe a NOTIFY/INDICATE),
NO toca SFIDA, NO resetea la bola ni arriesga datos de fábrica.

Guarda un CSV con: timestamp_iso, dt_ms, uuid, len, hex, top, joy, joy_x, joy_y, nota.
Uso:
    .venv\\Scripts\\python.exe capturar_ble.py [segundos]
"""

from __future__ import annotations

import asyncio
import csv
from datetime import datetime
import os
import sys
import time
from typing import Optional

from bleak import BleakClient, BleakScanner

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
OUT_CSV = os.path.join(BASE_DIR, f"captura_ble_{datetime.now().strftime('%Y%m%d_%H%M%S')}.csv")
BATTERY_CHAR_UUID = "00002a19-0000-1000-8000-00805f9b34fb"
JOY_X_MIN, JOY_X_MAX = 7980.0, 49620.0
JOY_Y_MIN, JOY_Y_MAX = 13350.0, 50280.0


def clamp(v: float, lo: float = -1.0, hi: float = 1.0) -> float:
    return max(lo, min(hi, v))


def decode_input(b: bytes):
    if len(b) < 14 or len(b) > 24:
        return None
    buttons = b[1] & 0xFF
    if (buttons & ~0x03) != 0:
        return None
    h0, h1 = (b[2] >> 4) & 0xF, b[2] & 0xF
    h2, h3 = (b[3] >> 4) & 0xF, b[3] & 0xF
    raw_x = (h3 << 12) | (h0 << 8) | (h2 << 4) | h1
    raw_y = ((b[4] & 0xFF) << 8) | (b[5] & 0xFF)
    if not (2000 <= raw_x <= 60000 and 4000 <= raw_y <= 60000):
        return None
    jx = round(clamp(2.0 * (raw_x - JOY_X_MIN) / (JOY_X_MAX - JOY_X_MIN) - 1.0), 3)
    jy = round(clamp(-(2.0 * (raw_y - JOY_Y_MIN) / (JOY_Y_MAX - JOY_Y_MIN) - 1.0)), 3)
    return (buttons & 0x01) != 0, (buttons & 0x02) != 0, jx, jy


async def main(duration_sec: int = 90) -> None:
    print("Buscando «Pokemon PBP» (presiona el botón rojo para despertarla)…")
    devices = await BleakScanner.discover(timeout=12.0)
    target = next((d for d in devices if d.name and ("pokemon" in d.name.lower() or "pbp" in d.name.lower())), None)
    if not target:
        print("No se encontró «Pokemon PBP». Verifica Bluetooth encendido y botón rojo.")
        return

    print(f"Conectando en solo lectura a {target.name} ({target.address})…")
    print(f"Guardando evidencia en: {OUT_CSV}")
    print("Sugerencia de prueba:")
    print("  0-20 s: uso normal (mover palanca, clic corto)")
    print("  20-40 s: mantener palanca ~2 s y observar vibración/LED")
    print("  40-60 s: presionar palanca 1 vez para salir y volver a probar")

    last_t: Optional[float] = None
    joy_down_t: Optional[float] = None
    count = 0

    with open(OUT_CSV, "w", newline="", encoding="utf-8") as f:
        writer = csv.writer(f)
        writer.writerow(["timestamp_iso", "dt_ms", "uuid", "len", "hex", "top", "joy", "joy_x", "joy_y", "nota"])

        def on_notify(sender, data: bytearray) -> None:
            nonlocal last_t, joy_down_t, count
            b = bytes(data)
            now = time.monotonic()
            dt_ms = 0 if last_t is None else round((now - last_t) * 1000.0, 1)
            last_t = now
            count += 1
            decoded = decode_input(b)
            nota = ""
            if decoded is None:
                nota = "ATIPICO"
                top = joy = jx = jy = ""
            else:
                top, joy, jx, jy = decoded
                if joy and joy_down_t is None:
                    joy_down_t = now
                elif not joy and joy_down_t is not None:
                    held_s = now - joy_down_t
                    joy_down_t = None
                    if held_s >= 1.5:
                        nota = f"PALANCA_MANTENIDA_{held_s:.1f}s"
                if dt_ms > 180:
                    nota = (nota + " " if nota else "") + f"DT_LENTO_{dt_ms}ms"
            writer.writerow([datetime.now().isoformat(timespec="milliseconds"), dt_ms, str(sender), len(b), b.hex(), top, joy, jx, jy, nota])
            if count == 1 or count % 50 == 0 or nota:
                print(f"#{count:04d} dt={dt_ms:6.1f}ms len={len(b)} top={top} joy={joy} x={jx} y={jy} {nota}")

        async with BleakClient(target, timeout=10.0, winrt={"use_cached_services": True}) as client:
            for svc in client.services:
                for ch in svc.characteristics:
                    if ("notify" in ch.properties or "indicate" in ch.properties) and ch.uuid.lower() != BATTERY_CHAR_UUID:
                        try:
                            await client.start_notify(ch.uuid, on_notify)
                        except Exception:
                            pass
            t0 = time.monotonic()
            while client.is_connected and (time.monotonic() - t0) < duration_sec:
                await asyncio.sleep(0.25)

    print(f"Captura finalizada: {count} notificaciones guardadas en {OUT_CSV}")


if __name__ == "__main__":
    secs = int(sys.argv[1]) if len(sys.argv) > 1 else 90
    asyncio.run(main(secs))
