#!/usr/bin/env bash
# v2.2 «Poké Ball Mouse» (batería en tiempo real + puntero CGI). Compilación manual sin Gradle:
# aapt2 + javac + d8 + zipalign + apksigner.
# Produce el APK SIN FIRMAR. La llave oficial nunca vive en el repo.
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$(cd .. && pwd)"
SDK="${ANDROID_SDK:-$HOME/Android}"
BT="$SDK/build-tools/36.0.0"
PLATFORM="$SDK/platforms/android-35/android.jar"
export JAVA_HOME="$SDK/jdk-17"
export PATH="$JAVA_HOME/bin:$PATH"


rm -rf build && mkdir -p build/gen build/classes build/dex

"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -I "$PLATFORM" --manifest AndroidManifest.xml \
  --min-sdk-version 26 --target-sdk-version 35 \
  --version-code 11 --version-name 2.3.3-mouse \
  --java build/gen -o build/unsigned.apk build/res.zip

find src build/gen -name '*.java' > build/sources.txt
javac -encoding UTF-8 --release 11 -cp "$PLATFORM" \
  -d build/classes @build/sources.txt

"$BT/d8" --lib "$PLATFORM" --min-api 26 --output build/dex \
  $(find build/classes -name '*.class')

cp build/unsigned.apk build/with-dex.apk
(cd build/dex && zip -q ../with-dex.apk classes.dex)
"$BT/zipalign" -f 4 build/with-dex.apk build/aligned.apk
echo "APK sin firmar: build/aligned.apk"
echo "Fírmalo con tu propia llave (ver ../docs/como-compilar.md)."
ls -l build/aligned.apk
