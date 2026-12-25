# Protocolo BLE de la Poké Ball Plus — lo aprendido (23-dic-2026)

Investigación de fuentes públicas de la comunidad. Nada de esto es documentación oficial de Nintendo. Se distingue qué está confirmado por código público y qué queda por verificar en la unidad de el usuario.

## Dos caras del mismo aparato

La Poké Ball Plus se anuncia por BLE como **"Pokemon PBP"** (así aparece en el teléfono Android de el usuario) y expone, según las fuentes, dos mundos:

1. **Modo Pokémon GO Plus**: servicios de batería, LED/botón y certificación SFIDA. Antes de usar LED y botón de captura hay que pasar la certificación SFIDA (AES, clave por dispositivo). Sin esa clave no se puede comandar LED/vibración por esta vía.
2. **Entrada tipo control (Switch)**: una característica de entrada que entrega palanca, botones, giroscopio y acelerómetro. El código público de la comunidad la lee y se suscribe a sus notificaciones **sin pasar SFIDA**.

## Confirmado por código público

### Entrada (palanca/botones/giro) — gist `pokeball_plus.py` (Bleak, Python)
Fuente: https://gist.githubusercontent.com/Q-Bert-Reynolds/3ae3d151bd17cf5ac7bfc689159b716a/raw/6deee2c2a015befb90f6328d36c6ccc0f007ebc7/pokeball_plus.py

- Busca el dispositivo por nombre exacto `Pokemon PBP`, lee fabricante, revisión de software y nivel de batería por handles GATT conocidos (batería handle 33, fabricante 49, software 51, entrada 65). Los handles pueden variar; en Android se trabaja por UUID y descubrimiento, no por handle.
- Formato del paquete de entrada (muestra real registrada en el gist, 17 bytes: `0a:00:ec:86:7a:d9:ff:db:01:67:10:20:00:d0:ff:e2:ff`):
  - byte 0: contador/tiempo.
  - byte 1: botones — bit 0 = botón superior (rojo), bit 1 = botón de la palanca.
  - bytes 2–3: eje X de la palanca, con los nibbles reordenados (la cadena hex `abcd` se interpreta como `dacb`); rango observado aprox. 7980..49620.
  - bytes 4–5: eje Y, big-endian; rango aprox. 13350..50280, invertido al normalizar.
  - bytes 6–13: giroscopio/cuaternión (4 valores de 16 bits con signo).
  - últimos 3 bytes: acelerómetro (un byte con signo por eje).
- El gist deja comentada la suscripción a notificaciones de entrada y en su lugar intenta escribir patrones de luz al handle 113; sus propias notas dicen que esa escritura falló con "Protocol Error 0x85: Unknown". Es decir: **leer entrada parece libre; comandar luz por esa vía no funcionó** en ese intento, coherente con que LED/vibración están tras SFIDA.

### Certificación SFIDA (modo GO Plus) — Tinyhack, "Reverse Engineering Pokémon GO Plus"
Fuente: https://tinyhack.com/2018/11/21/reverse-engineering-pokemon-go-plus/amp/

- El periférico GO Plus ofrece tres servicios: batería (estándar), LED y botón (personalizado) y certificación (personalizado).
- La certificación usa tres características: SFIDA_COMMANDS (notificaciones), CENTRAL_TO_SFIDA (escritura) y SFIDA_TO_CENTRAL (lectura). El intercambio usa AES-CTR/AES-hash con una **clave por dispositivo** ligada a su dirección Bluetooth y un blob OTP de 256 bytes; sin la clave del aparato no se completa.
- Solo tras certificar, la app se suscribe a notificaciones de botón y escribe patrones LED/vibración.
- Esto aplica al botón de captura y al LED del modo GO Plus. **No** es requisito documentado para leer la característica de entrada tipo control.

### LED/vibración
- El patrón LED/vibración del modo GO Plus está descrito por la comunidad (encabezado con retardo/prioridad y patrones de 3 bytes color/retardo; ver también Fortinet, análisis del plugin GO Plus: https://www.fortinet.com/blog/threat-research/pokemon-go-plus-preview-through-reverse-engineering ), pero su uso exige SFIDA previa.
- Conclusión práctica: en esta fase **no** intentamos LED/vibración. Si algún día se quiere, el camino es implementar el cliente SFIDA, lo que exige la clave por dispositivo: no es viable sin extraerla del hardware. Queda fuera de alcance y se documenta como límite, no como tarea pendiente simple.

## Qué aplica la app (esta entrega)

- Escaneo BLE por nombre que contenga "Pokemon", conexión GATT, descubrimiento completo de servicios/características y suscripción a **todas** las características NOTIFY/INDICATE (CCCD 0x2902), con registro de UUID + hex de cada notificación.
- Parseo defensivo del paquete de entrada descrito arriba (reimplementación propia desde la descripción del formato; no se copió código del gist). Si un paquete no calza con el formato, solo se muestra su hex.
- Traductor de navegación por accesibilidad usando palanca/botones parseados.
- Sin SFIDA, sin escritura a características de la bola (solo CCCD para suscribirse), sin red, sin cuentas.

## Por verificar en la unidad de el usuario (Fase 0 real)

1. Qué servicios/características anuncia su unidad (UUIDs y propiedades) — la app los lista y el botón "Copiar registro" los captura.
2. Si la característica de entrada manda notificaciones sin certificación al mover la palanca/presionar botones, y con qué frecuencia.
3. Si el formato de paquete de su unidad calza con el descrito (largo, botones, rangos de ejes) o difiere por firmware.
4. Latencia y estabilidad de la conexión en un teléfono Android, y si Android exige emparejamiento (bonding) para suscribirse.

## Siguiente paso exacto según resultado

- **Si llegan notificaciones de entrada**: calibrar centro/zona muerta con datos reales y pulir el traductor (repetición, umbrales). Fase 1 queda funcional.
- **Si conecta pero no llegan notificaciones**: revisar en el registro qué características NOTIFY existen y si alguna escritura CCCD fue rechazada; probar presionar el botón superior durante la conexión (la bola puede requerir "despertar") y reintentar. Si aun así nada, el siguiente paso es analizar el registro completo (UUIDs) contra lo documentado antes de pensar en SFIDA.
- **Si ni siquiera aparece en escaneo**: verificar que no esté conectada a otro aparato, acercarla, presionar el botón rojo para anunciarse y revisar permisos de Bluetooth de la app.


## Combinaciones físicas de fábrica (verificadas en fuentes públicas, 25-dic-2026)

> Importante para no chocar con el firmware interno de la Poké Ball Plus (hallazgo de Freddy en §168).

| Combinación física | Qué hace el firmware de fábrica | Riesgo / regla para nuestra app |
|---|---|---|
| **Mantener solo la palanca ~2 s** | Activa **Modo Juego / Paseo (*Stroll / Play Mode*)** para el Pokémon guardado dentro: enciende LED en su color; al agitar/mover la palanca vibra (1–2 veces) y parpadea (incluso arcoíris). | **Evitar mantener la palanca presionada.** Usar la palanca como **toque corto**. Si queda presionada >= 1 s, avisar en pantalla e ignorar el gesto para no chocar con el firmware. |
| **Botón rojo + clic de palanca (simultáneo)** | **Mute / Unmute** de sonidos (1 vibración larga = silencio, 2 cortas = sonido). | No mapear atajos a ojo + clic de palanca. |
| **Botón rojo + clic de palanca (~3–5 s)** | **Batería / Modo Soporte:** verde >66%, amarillo 33–66%, rojo <33%. *Salir: presionar la palanca una vez.* | Si se entra por error, salir con 1 clic de palanca. |
| **En Modo Soporte, ambos ~5 s (luz azul / blanca)** | Azul = borra emparejamiento Switch; Blanco = borra datos del accesorio. | **No usar ni recomendar jamás.** |
| **Regla oficial Pokémon GO (1 hora)** | Desemparejamiento/cierre de sesión automático tras ~1 h (independiente del corte de ~30.4 s sin SFIDA medido en dumpsys). | Son dos límites distintos del hardware. Detectar pérdida de enlace/bond y guiar reconexión con 1 toque del botón rojo. |
| **Botón físico RESET** (junto a la correa) | Reinicio de hardware solo si se congela (no borra datos de juego según comunidad, pero fuera de alcance). | No usar como rutina. |

**Fuentes consultadas:** Bulbapedia (Poké Ball Plus / Stroll & Play Mode), Thonky (Mute/Battery), soporte oficial Pokémon (pairing/1 h disconnect).
