#!/bin/bash
# Prepara los dos archivos de una versión en build/publicar. No los sube.
set -euo pipefail
cd "$(dirname "$0")"
APK=app/build/outputs/apk/debug/app-debug.apk
CODE=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
NAME=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
OUT=build/publicar
mkdir -p "$OUT"
cp "$APK" "$OUT/rio-tv.apk"
SHA=$(sha256sum "$OUT/rio-tv.apk" | cut -d' ' -f1)
printf '{"versionCode":%s,"versionName":"%s","sha256":"%s"}\n' "$CODE" "$NAME" "$SHA" > "$OUT/rio-tv.json"
cat "$OUT/rio-tv.json"
