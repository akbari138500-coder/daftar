#!/usr/bin/env bash
# Installs a ready-made office core into :engine — no multi-hour core build.
#
# Source: the official LibreOffice for Android build published on F-Droid
# (org.documentfoundation.libreoffice, LibreOffice 26.2.7.3, arm64-v8a, MPL-2.0).
# Its liblo-native-code.so exports exactly the org.libreoffice.kit JNI API that
# :engine binds to. The download is pinned by SHA-256.
#
# To use a self-built Collabora/LibreOffice core instead, run build-engine.sh.
set -euo pipefail
URL="${ENGINE_APK_URL:-https://f-droid.org/repo/org.documentfoundation.libreoffice_135.apk}"
SHA="${ENGINE_APK_SHA256:-e921bfb14170824572eb1e33643538803681226427948c245084f5e6356c3775}"
HERE="$(cd "$(dirname "$0")/.." && pwd)"
ENGINE="$HERE/engine/src/main"
CACHE="${ENGINE_CACHE:-$HOME/.cache/daftar}"
mkdir -p "$CACHE"
APK="$CACHE/$(basename "$URL")"

if [ ! -f "$APK" ] || ! echo "$SHA  $APK" | sha256sum -c --status; then
  curl -fL --retry 3 -o "$APK" "$URL"
fi
echo "$SHA  $APK" | sha256sum -c

rm -rf "$ENGINE/assets" "$ENGINE/jniLibs"
mkdir -p "$ENGINE/assets" "$ENGINE/jniLibs/arm64-v8a"
TMP="$(mktemp -d)"
unzip -q "$APK" 'assets/*' 'lib/arm64-v8a/*' -x 'assets/dexopt/*' -d "$TMP"
cp -a "$TMP/assets/." "$ENGINE/assets/"
cp -a "$TMP/lib/arm64-v8a/." "$ENGINE/jniLibs/arm64-v8a/"
rm -rf "$TMP"
test -f "$ENGINE/jniLibs/arm64-v8a/liblo-native-code.so"
du -sh "$ENGINE/jniLibs" "$ENGINE/assets"
echo "Engine installed (LibreOffice 26.2.7.3)."
