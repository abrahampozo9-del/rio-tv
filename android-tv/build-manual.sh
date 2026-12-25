#!/bin/bash
# Compilación manual sin Gradle (útil donde el daemon de Gradle no puede usar TCP local).
# Requiere en ~/workspace/toolchain: jdk17, android-sdk (platforms/android-34, build-tools/34.0.0),
# kotlinc y deps/ con los AAR/JAR de dependencias. En un entorno normal basta ./gradlew assembleDebug.
set -euo pipefail
cd "$(dirname "$0")"
TC="$HOME/workspace/toolchain"
export JAVA_HOME="$TC/jdk17"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$TC/android-sdk/build-tools/34.0.0"
ANDROID_JAR="$TC/android-sdk/platforms/android-34/android.jar"
WORK="$PWD/build/manual"
# La firma vive fuera del repositorio y no se borra: Android solo actualiza si es siempre la misma
SIGNING="${ALIOSA_SIGNING:-$HOME/.aliosa}"
KEYSTORE="$SIGNING/aliosa.keystore"
VERSION_CODE=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
VERSION_NAME=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
rm -rf "$WORK"
mkdir -p "$WORK/flat" "$WORK/gen" "$WORK/classes" "$WORK/dex" "$WORK/libs"

# Extraer AARs
PACKAGES=""
for aar in "$TC"/deps/*.aar; do
  name=$(basename "$aar" .aar)
  mkdir -p "$WORK/libs/$name"
  (cd "$WORK/libs/$name" && unzip -qo "$aar")
  pkg=$(grep -o 'package="[^"]*"' "$WORK/libs/$name/AndroidManifest.xml" | head -1 | cut -d'"' -f2 || true)
  if [ -n "$pkg" ]; then PACKAGES="$PACKAGES:$pkg"; fi
done

# Compilar recursos (app + librerías)
mkdir -p "$WORK/flat/app"
"$BT/aapt2" compile --dir app/src/main/res -o "$WORK/flat/app"
for d in "$WORK"/libs/*/res; do
  if [ -d "$d" ]; then
    out="$WORK/flat/$(basename "$(dirname "$d")")"
    mkdir -p "$out"
    "$BT/aapt2" compile --dir "$d" -o "$out"
  fi
done

# Enlazar APK sin firmar + generar R.java (aapt2 exige package=; Gradle lo inyecta solo)
sed 's|<manifest |<manifest package="tv.aliosa" |' app/src/main/AndroidManifest.xml > "$WORK/AndroidManifest.xml"
"$BT/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest "$WORK/AndroidManifest.xml" \
  --min-sdk-version 23 --target-sdk-version 34 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  --auto-add-overlay \
  --extra-packages "${PACKAGES#:}" \
  --java "$WORK/gen" \
  -o "$WORK/unsigned.apk" \
  $(find "$WORK/flat" -name "*.flat")

# Classpath
CP="$ANDROID_JAR"
for j in "$TC"/deps/*.jar; do CP="$CP:$j"; done
for j in "$WORK"/libs/*/classes.jar; do CP="$CP:$j"; done
for j in "$WORK"/libs/*/libs/*.jar; do [ -f "$j" ] && CP="$CP:$j"; done

# Compilar Kotlin + R.java
# OJO: kotlinc solo usa los .java como símbolos, NO genera su bytecode. Las clases
# R de la app y de las librerías AndroidX (androidx.recyclerview.R$attr, media3,
# core...) hay que compilarlas con javac o la app crashea al inflar layouts.
find app/src/main/java -name '*.kt' > "$WORK/sources.txt"
find "$WORK/gen" -name '*.java' >> "$WORK/sources.txt"
JAVA_OPTS="-Xmx1024m" "$TC/kotlinc/bin/kotlinc" \
  -classpath "$CP" -jvm-target 17 -d "$WORK/classes" @"$WORK/sources.txt"
find "$WORK/gen" -name '*.java' > "$WORK/r-sources.txt"
"$JAVA_HOME/bin/javac" -classpath "$CP:$WORK/classes" -d "$WORK/classes" @"$WORK/r-sources.txt"
# Verificación: las R de las librerías con recursos deben estar compiladas
for cls in tv/aliosa/R.class androidx/recyclerview/R.class androidx/media3/ui/R.class androidx/core/R.class; do
  if [ ! -f "$WORK/classes/$cls" ]; then echo "FALTA $cls" >&2; exit 1; fi
done
echo "R.java compiladas: $(find "$WORK/gen" -name 'R.java' | wc -l) paquetes"

# Dex (app + dependencias, sin android.jar)
(cd "$WORK/classes" && zip -qr "$WORK/app-classes.jar" .)
DEX_INPUTS=("$WORK/app-classes.jar")
for j in "$TC"/deps/*.jar; do
  case "$(basename "$j")" in
    listenablefuture-*|annotations-*|jsr305-*|checker-qual-*|error_prone_annotations-*|j2objc-annotations-*|annotation-1*) ;;
    *) DEX_INPUTS+=("$j") ;;
  esac
done
for j in "$WORK"/libs/*/classes.jar; do DEX_INPUTS+=("$j"); done
"$BT/d8" --min-api 23 --lib "$ANDROID_JAR" --output "$WORK/dex" "${DEX_INPUTS[@]}"
# Sin esto la app se cierra al arrancar, y las pruebas en el PC no lo notan
if ! grep -aqF 'kotlinx.coroutines.android.AndroidDispatcherFactory' "$WORK"/dex/classes*.dex; then
  echo "FALTA el hilo principal de las corrutinas" >&2; exit 1
fi

# Meter dex en el APK, alinear y firmar (debug)
cp "$WORK/unsigned.apk" "$WORK/aliosa-unsigned.apk"
(cd "$WORK/dex" && zip -q "$WORK/aliosa-unsigned.apk" classes*.dex)
# JLayer (sonido MP2) lee sus tablas de un archivo, que tiene que ir dentro del APK
mkdir -p "$WORK/res-java"
(cd "$WORK/res-java" && unzip -qo "$TC"/deps/jlayer-1.0.1.jar 'javazoom/jl/decoder/*.ser' && zip -qr "$WORK/aliosa-unsigned.apk" javazoom)
"$BT/zipalign" -f 4 "$WORK/aliosa-unsigned.apk" "$WORK/aliosa-aligned.apk"
if [ ! -f "$KEYSTORE" ]; then
  if [ "${CREAR_FIRMA:-}" != "si" ]; then
    echo "Falta la firma en $KEYSTORE. Cópiala ahí desde el PC." >&2
    echo "Solo si no existe ninguna: CREAR_FIRMA=si $0 (obliga a desinstalar la app una vez)." >&2
    exit 1
  fi
  mkdir -p "$SIGNING" && chmod 700 "$SIGNING"
  (umask 077; echo "password=$(od -An -tx1 -N24 /dev/urandom | tr -d ' \n')" > "$SIGNING/keystore.properties")
  KEY_PASS=$(sed -n 's/^password=//p' "$SIGNING/keystore.properties") \
    "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEYSTORE" \
    -storepass:env KEY_PASS -alias aliosa \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Aliosa TV,C=ES" >/dev/null 2>&1
fi
export KEY_PASS=$(sed -n 's/^password=//p' "$SIGNING/keystore.properties")
mkdir -p app/build/outputs/apk/debug
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass env:KEY_PASS \
  --key-pass env:KEY_PASS --out app/build/outputs/apk/debug/app-debug.apk \
  "$WORK/aliosa-aligned.apk"
"$BT/apksigner" verify app/build/outputs/apk/debug/app-debug.apk
ls -lh app/build/outputs/apk/debug/app-debug.apk
