#!/usr/bin/env bash
# Installs a ready-made office core into :engine — no multi-hour core build.
#
# Source: the official LibreOffice for Android build published on F-Droid
# (org.documentfoundation.libreoffice, LibreOffice 26.2.7.3, versionCode 135, arm64-v8a, MPL-2.0).
# Its liblo-native-code.so exports exactly the org.libreoffice.kit JNI API in
# engine/src/main/java/org/libreoffice/kit (checked symbol by symbol). Pinned by SHA-256.
#
# Layout produced (what the core expects at runtime):
#   jniLibs/arm64-v8a/*.so          liblo-native-code + NSS + libc++_shared (loaded by NativeLibLoader)
#   assets/program, assets/share    read in place through AAssetManager ("file:///assets/...")
#   assets/unpack/**                copied to the app's dataDir on first start by AssetUnpacker
#                                   (program/*.rdb, etc/fonts/fonts.conf, user/fonts/*)
set -euo pipefail

# ENGINE=slim: use the slim core built by scripts/build-engine.sh and published as the
# "engine-slim" release of this repo (needs GITHUB_TOKEN / GH_TOKEN with read access).
if [ "${ENGINE:-fdroid}" = slim ]; then
  HERE="$(cd "$(dirname "$0")/.." && pwd)"; ENGINE_DIR="$HERE/engine/src/main"
  REPO="${GITHUB_REPOSITORY:-akbari138500-coder/daftar}"; TOK="${GH_TOKEN:-${GITHUB_TOKEN:?set GITHUB_TOKEN}}"
  api() { curl -fsSL -H "Authorization: Bearer $TOK" "$@"; }
  rel=$(api -H "Accept: application/vnd.github+json" "https://api.github.com/repos/$REPO/releases/tags/engine-slim")
  asset() { printf '%s' "$rel" | python3 -c "import json,sys; print([a['url'] for a in json.load(sys.stdin)['assets'] if a['name']=='$1'][0])"; }
  TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
  api -H "Accept: application/octet-stream" -o "$TMP/e.tar.zst" "$(asset engine-slim-arm64.tar.zst)"
  api -H "Accept: application/octet-stream" -o "$TMP/e.sha" "$(asset engine-slim-arm64.tar.zst.sha256)"
  echo "$(cut -d' ' -f1 "$TMP/e.sha")  $TMP/e.tar.zst" | sha256sum -c
  rm -rf "$ENGINE_DIR/assets" "$ENGINE_DIR/jniLibs"
  zstd -dc "$TMP/e.tar.zst" | tar -C "$ENGINE_DIR" -xf -
  for f in jniLibs/arm64-v8a/liblo-native-code.so assets/program/fundamentalrc assets/unpack/program/sofficerc; do
    test -s "$ENGINE_DIR/$f" || { echo "missing $f" >&2; exit 1; }
  done
  du -sh "$ENGINE_DIR/jniLibs" "$ENGINE_DIR/assets"; echo "Engine installed (slim, from release engine-slim)."
  exit 0
fi
URL="${ENGINE_APK_URL:-https://f-droid.org/repo/org.documentfoundation.libreoffice_135.apk}"
SHA="${ENGINE_APK_SHA256:-e921bfb14170824572eb1e33643538803681226427948c245084f5e6356c3775}"
HERE="$(cd "$(dirname "$0")/.." && pwd)"
ENGINE="$HERE/engine/src/main"
CACHE="${ENGINE_CACHE:-$HOME/.cache/daftar}"
mkdir -p "$CACHE"
APK="$CACHE/$(basename "$URL")"

if [ ! -f "$APK" ] || ! echo "$SHA  $APK" | sha256sum -c --status; then
  curl -fL --retry 5 --retry-delay 5 -o "$APK.tmp" "$URL"
  echo "$SHA  $APK.tmp" | sha256sum -c
  mv "$APK.tmp" "$APK"
else
  echo "$SHA  $APK" | sha256sum -c
fi

rm -rf "$ENGINE/assets" "$ENGINE/jniLibs"
mkdir -p "$ENGINE/assets" "$ENGINE/jniLibs/arm64-v8a"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
unzip -q "$APK" 'assets/program/*' 'assets/share/*' 'assets/unpack/*' 'lib/arm64-v8a/*' -d "$TMP"
cp -a "$TMP/assets/." "$ENGINE/assets/"
cp -a "$TMP/lib/arm64-v8a/." "$ENGINE/jniLibs/arm64-v8a/"

# Persian fonts for document rendering (Vazirmatn as the fallback for Persian text).
mkdir -p "$ENGINE/assets/unpack/user/fonts"
cp "$HERE"/app/src/main/res/font/vazirmatn_*.ttf "$ENGINE/assets/unpack/user/fonts/"

# Sanity: everything the runtime needs must be there.
for f in jniLibs/arm64-v8a/liblo-native-code.so jniLibs/arm64-v8a/libc++_shared.so \
         assets/program/fundamentalrc assets/program/services.rdb assets/share/registry/main.xcd \
         assets/unpack/program/udkapi.rdb assets/unpack/program/offapi.rdb assets/unpack/program/sofficerc \
         assets/unpack/etc/fonts/fonts.conf; do
  test -s "$ENGINE/$f" || { echo "missing $f" >&2; exit 1; }
done
du -sh "$ENGINE/jniLibs" "$ENGINE/assets"
echo "Engine installed (LibreOffice 26.2.7.3)."
