package com.alfredogomez.pokeballmouse;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Tras reiniciar el teléfono, si el mouse quedó encendido, retoma el
 * servicio para que la bola se reconecte sola con su botón rojo.
 * Si Android no permite arrancar el servicio desde el arranque, queda
 * registrado y basta abrir la app una vez.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        if (!MouseService.mouseEnabledPref(context)) return;
        BallState.mouseEnabled = true;
        boolean ok = MouseService.start(context);
        BallEngine.get(context).log(ok
                ? "Reinicio del teléfono: servicio del mouse retomado."
                : "Reinicio del teléfono: abre la app una vez para retomar el mouse.");
    }
}
