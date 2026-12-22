#!/usr/bin/env bash
# One-time setup of a fresh Ubuntu 24.04 x86_64 VM for building Daftar's slim office core.
# Tested target: 4 vCPU, 15 GB RAM (+8 GB swap), ~98 GB disk, no GPU.
#
#   bash scripts/vm-setup.sh          # then: source ~/.daftar-env && bash scripts/build-engine.sh
set -euo pipefail

SDK="${ANDROID_HOME:-$HOME/android-sdk}"
NDK_VER="${NDK_VER:-28.2.13676358}"        # NDK r28c (core accepts 27.* – 29.*)
CMDLINE_ZIP="commandlinetools-linux-13114758_latest.zip"

echo "== apt packages"
# Enable deb-src so we can pull LibreOffice's own build dependencies.
if [ -f /etc/apt/sources.list.d/ubuntu.sources ]; then
  sudo sed -i 's/^Types: deb$/Types: deb deb-src/' /etc/apt/sources.list.d/ubuntu.sources
fi
sudo apt-get update
sudo DEBIAN_FRONTEND=noninteractive apt-get install -y \
  git build-essential autoconf automake libtool pkg-config bison flex gperf nasm \
  zip unzip ccache python3 python3-dev xsltproc libxml2-utils libxslt1-dev \
  libfontconfig-dev libnss3-dev libkrb5-dev openjdk-17-jdk-headless ant curl \
  zstd tmux rsync
sudo DEBIAN_FRONTEND=noninteractive apt-get build-dep -y libreoffice || \
  echo "WARN: apt build-dep libreoffice failed; the packages above usually suffice for Android." >&2

echo "== swap (only if none)"
if [ "$(swapon --show | wc -l)" -eq 0 ]; then
  sudo fallocate -l 8G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile && sudo swapon /swapfile
fi

echo "== Android SDK + NDK into $SDK"
mkdir -p "$SDK/cmdline-tools"
if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  curl -fL --retry 5 -o /tmp/cmdline.zip "https://dl.google.com/android/repository/$CMDLINE_ZIP"
  rm -rf "$SDK/cmdline-tools/latest" /tmp/cmdline-tools
  unzip -q /tmp/cmdline.zip -d /tmp && mv /tmp/cmdline-tools "$SDK/cmdline-tools/latest"
fi
yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" --licenses >/dev/null || true
"$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" \
  "platform-tools" "platforms;android-35" "build-tools;35.0.0" "ndk;$NDK_VER"

cat > "$HOME/.daftar-env" <<ENV
export ANDROID_HOME="$SDK"
export ANDROID_SDK_ROOT="$SDK"
export ANDROID_NDK_HOME="$SDK/ndk/$NDK_VER"
export JAVA_HOME="/usr/lib/jvm/java-17-openjdk-amd64"
export PATH="\$JAVA_HOME/bin:\$PATH"
export CCACHE_DIR="\$HOME/.ccache"
ENV
ccache -M 25G >/dev/null 2>&1 || true

echo
echo "Done. Next:"
echo "  source ~/.daftar-env"
echo "  tmux new -s core      # the build takes hours; tmux survives a dropped connection"
echo "  bash scripts/build-engine.sh"
df -h "$HOME" | tail -1; free -g | head -2; nproc
