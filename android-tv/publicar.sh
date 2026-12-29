#!/bin/bash
# Prepara los dos archivos de una versión en build/publicar. No los sube.
#   ./publicar.sh                      la de la tele
#   ./publicar.sh movil "Novedades"    la del móvil, que las enseña al actualizarse
set -euo pipefail
cd "$(dirname "$0")"
OUT=build/publicar
NEWS=""
if [ "${1:-}" = movil ]; then
    FILE=rio-tv-movil; NEWS=${2:?Faltan las novedades}
    APK=app/build/outputs/apk/movil/app-movil.apk
    CODE=$(sed -n 's/^val movilCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
    NAME=$(sed -n 's/^val movilName = "\(.*\)".*/\1/p' app/build.gradle.kts)
    # La pública no lleva la dirección del PC de nadie: el móvil ya la tiene guardada de la primera vez
    if unzip -p "$APK" resources.arsc | grep -aqE '100\.[0-9]+\.[0-9]+\.[0-9]+:[0-9]+'; then
        echo "Este instalable lleva la dirección del PC: compílalo sin -PpcPrivado" >&2; exit 1
    fi
else
    FILE=rio-tv
    APK=app/build/outputs/apk/debug/app-debug.apk
    CODE=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
    NAME=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
fi
mkdir -p "$OUT"
cp "$APK" "$OUT/$FILE.apk"
SHA=$(sha256sum "$OUT/$FILE.apk" | cut -d' ' -f1)
if [ -n "$NEWS" ]; then
    case $NEWS in *[\"\\]*) echo "Las novedades, sin comillas ni barras" >&2; exit 1;; esac
    printf '{"versionCode":%s,"versionName":"%s","sha256":"%s","news":"%s"}\n' "$CODE" "$NAME" "$SHA" "$NEWS" > "$OUT/$FILE.json"
else
    printf '{"versionCode":%s,"versionName":"%s","sha256":"%s"}\n' "$CODE" "$NAME" "$SHA" > "$OUT/$FILE.json"
fi
cat "$OUT/$FILE.json"
