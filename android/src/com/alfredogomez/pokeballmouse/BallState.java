package com.alfredogomez.pokeballmouse;

/** Estado compartido entre el motor BLE (servicio) y accesibilidad (mouse). */
public final class BallState {
    private BallState() {}

    public static volatile boolean mouseEnabled = false;
    public static volatile boolean autoProfilesEnabled = true;
    public static volatile boolean connected = false;
    public static volatile float joyX = 0f;      // -1..1, ya con centro restado
    public static volatile float joyY = 0f;      // -1..1 (positivo = palanca hacia arriba)
    public static volatile boolean topPressed = false;
    public static volatile boolean joyPressed = false;
    public static volatile long lastPacketMs = 0L;
    public static volatile long connectedAtMs = 0L;
    public static volatile float avgPacketIntervalMs = 0f;
    public static volatile int reconnectCount = 0;
    public static volatile String lastReconnectReason = "—";
    public static volatile int anomalyCount = 0;
    public static volatile String anomalyNote = "";
    public static volatile String bondNote = "OK";
    public static volatile boolean accessibilityReady = false;
    // Solo cambia por acción explícita del usuario (doble toque rojo o apagar mouse).
    public static volatile boolean scrollMode = false;
    public static volatile String activePackage = "";
    public static volatile AppProfile activeProfile = AppProfile.BASE;
    public static volatile float cursorX = -1f;  // px; -1 = aun sin colocar (centro)
    public static volatile float cursorY = -1f;
    public static volatile long clickPulseMs = 0L; // animación del botón central al clic
    // Batería BLE (servicio 0x180F / característica 0x2A19), en tiempo real.
    public static volatile int batteryPercent = -1; // -1 = aún sin leer
    public static volatile int batteryPresent = -1; // -1 sin descubrir, 0 no expone, 1 sí
    public static volatile long batteryUpdatedMs = 0L;
}
