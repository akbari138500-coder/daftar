#!/usr/bin/env bash
# Builds the office core for Android arm64 and installs it into :engine.
#
# Default core = Collabora's production branch of LibreOffice (better MS-Office
# fidelity, mobile-tested). Same LibreOfficeKit API, so CORE_BRANCH can point at
# LibreOffice too (e.g. libreoffice-25-8).
#
# Requirements (Linux x86_64): Android SDK + NDK r27+, JDK 17, ~60 GB disk, 16 GB RAM,
# the usual LibreOffice build deps (see https://wiki.documentfoundation.org/Development/BuildingForAndroid).
# First build: 1–3 h. Re-runs are incremental.
set -euo pipefail

CORE_REPO="${CORE_REPO:-https://git.libreoffice.org/core}"
CORE_BRANCH="${CORE_BRANCH:-distro/collabora/co-25.04}"
WORK="${WORK:-$HOME/daftar-core}"
SDK="${ANDROID_HOME:?set ANDROID_HOME}"
NDK="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}"
HERE="$(cd "$(dirname "$0")/.." && pwd)"
ENGINE="$HERE/engine/src/main"

mkdir -p "$WORK"
if [ ! -d "$WORK/core/.git" ]; then
  git clone --depth 1 --branch "$CORE_BRANCH" "$CORE_REPO" "$WORK/core"
fi
cd "$WORK/core"

cat > autogen.input <<CONF
--with-distro=LibreOfficeAndroidAarch64
--with-android-sdk=$SDK
--with-android-ndk=$NDK
--enable-release-build
--with-lang=fa en-US
--without-helppack-integration
--disable-online-update
CONF

./autogen.sh
make -j"$(nproc)"

# The core build links one big liblo-native-code.so and packages its own Android
# app; take the native libs + assets from there, exactly as the core lays them out.
APK="$(find android -name '*.apk' -newer autogen.input -print 2>/dev/null | head -n1 || true)"
if [ -z "$APK" ]; then
  echo "No core APK found. Run 'make' inside $WORK/core/android/source (or the app dir of your branch), then re-run this script." >&2
  exit 1
fi
echo "Using $APK"

rm -rf "$ENGINE/assets" "$ENGINE/jniLibs"
mkdir -p "$ENGINE/assets" "$ENGINE/jniLibs/arm64-v8a"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
unzip -q "$APK" 'assets/*' 'lib/arm64-v8a/*' -d "$TMP"
cp -a "$TMP/assets/." "$ENGINE/assets/"
cp -a "$TMP/lib/arm64-v8a/." "$ENGINE/jniLibs/arm64-v8a/"

# Persian fonts for document rendering (Vazirmatn as the fallback for Persian text).
mkdir -p "$ENGINE/assets/unpack/user/fonts"
cp "$HERE"/app/src/main/res/font/vazirmatn_*.ttf "$ENGINE/assets/unpack/user/fonts/"

# Do NOT overwrite Daftar's small Java additions (isInitialized() in LibreOfficeKit.java,
# rebindMessageCallback() in Document.java). Save upstream copies alongside for diffing if needed.
for j in LibreOfficeKit.java Office.java Document.java DirectBufferAllocator.java; do
  src="android/Bootstrap/src/org/libreoffice/kit/$j"
  dst="$HERE/engine/src/main/java/org/libreoffice/kit/$j"
  if [ -f "$src" ] && ! cmp -s "$src" "$dst"; then
    cp "$src" "$dst.upstream"
    echo "NOTE: upstream $j differs from local copy; saved to $dst.upstream (preserve Daftar additions when merging)." >&2
  fi
done

for f in jniLibs/arm64-v8a/liblo-native-code.so jniLibs/arm64-v8a/libc++_shared.so \
         assets/program/fundamentalrc assets/program/services.rdb assets/share/registry/main.xcd \
         assets/unpack/program/udkapi.rdb assets/unpack/program/offapi.rdb assets/unpack/program/sofficerc \
         assets/unpack/etc/fonts/fonts.conf; do
  test -s "$ENGINE/$f" || { echo "missing $f" >&2; exit 1; }
done

du -sh "$ENGINE/jniLibs" "$ENGINE/assets"
echo "Engine installed. Now: gradle :app:assembleRelease"
