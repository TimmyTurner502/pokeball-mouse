# Cómo compilar

## Android
Java puro, sin Gradle: aapt2 + javac + d8 + zipalign + apksigner.

Requisitos: Android SDK (build-tools 36, platform android-35), JDK 17.

```bash
cd android
ANDROID_SDK=$HOME/Android ./build.sh
```

El script produce `build/aligned.apk` sin firmar. Para probar en tu propio teléfono, fírmalo con tu propia llave de depuración:

```bash
keytool -genkeypair -keystore mi-debug.keystore -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000
apksigner sign --ks mi-debug.keystore --out pokeball-mouse.apk build/aligned.apk
```

**La llave de firma oficial del proyecto nunca se sube al repositorio.** Los APK oficiales los firma el mantenedor fuera del repo. Si compilas tu versión, usa tu llave: Android no permitirá actualizar encima de la oficial (firma distinta), tendrás que desinstalar primero.

## Nombre de paquete
**Nombre de paquete definitivo:** `com.alfredogomez.pokeballmouse`. No se cambia en ninguna versión futura (Android ni TV): cambiarlo rompe las actualizaciones de quienes ya instalaron la app, porque Android lo trata como una app distinta.

## Arte CGI
```bash
cd arte
python3 render_cgi_numpy.py   # genera el puntero 2048 y su variante de clic
python3 anillo_centro.py      # vista previa del anillo central
```
