#!/usr/bin/env bash
# Builds a SLIM office core (Collabora's branch of LibreOffice) for Android arm64,
# installs it into :engine, and packs it as engine-slim-arm64.tar.zst.
#
# Run on Linux x86_64 after scripts/vm-setup.sh (4 vCPU / 15 GB RAM / 8 GB swap / ~60 GB free is enough).
# First build on 4 cores: roughly 4–7 h. Re-runs reuse ccache and are much faster.
#
# What stays: Writer, Calc, Impress, Draw, Math (formulas inside docx/pptx), charts, all MS/ODF/RTF
#             import+export filters, PDF/EPUB export, password-protected files (NSS), embedded audio/video.
# What goes:  Java, Python, BeanShell/JavaScript macros, help, spell dictionaries, galleries, templates,
#             extensions UI, report builder, wiki publisher, Calc solvers, LibreLogo, Impress remote,
#             SQL drivers, PDF import, Lotus WordPro, QR codes, online update, SDK, every UI language but fa/en-US.
# Kept on purpose: BASIC/VBA storage, so docm/xlsm/pptm keep their macros when Daftar saves them.
# Database connectivity and the extension mechanism are KEPT: their --disable-* switches are
#   "work in progress" upstream and break the Android link (undefined com_sun_star_comp_dba_*).
#   NODB=1 tries them anyway. AGGRESSIVE=1 also drops BASIC (macros may be lost on save).
#
# Env knobs:
#   CORE_BRANCH   default distro/collabora/co-26.04
#   NODB=1 / AGGRESSIVE=1  see above     LTO=1  link-time optimisation (smaller/faster .so, needs lots of RAM)
#   JOBS          default nproc          PRUNE_FONTS=0  keep every bundled font (default keeps only the MS-metric + Arabic-script ones)
#   GH_TOKEN      if set, uploads the tarball to the repo release "engine-slim" so CI can use it
set -euo pipefail

CORE_REPO="${CORE_REPO:-https://git.libreoffice.org/core}"
CORE_BRANCH="${CORE_BRANCH:-distro/collabora/co-26.04}"
WORK="${WORK:-$HOME/daftar-core}"
JOBS="${JOBS:-$(nproc)}"
SDK="${ANDROID_HOME:?run: source ~/.daftar-env}"
NDK="${ANDROID_NDK_HOME:?run: source ~/.daftar-env}"
HERE="$(cd "$(dirname "$0")/.." && pwd)"
ENGINE="$HERE/engine/src/main"
REPO="${REPO:-akbari138500-coder/daftar}"
LOG="$WORK/build.log"

mkdir -p "$WORK"
if [ ! -d "$WORK/core/.git" ]; then
  git clone --depth 1 --branch "$CORE_BRANCH" "$CORE_REPO" "$WORK/core"
fi
cd "$WORK/core"

cat > autogen.input <<CONF
--with-distro=LibreOfficeAndroidAarch64
--with-android-sdk=$SDK
--with-android-ndk=$NDK
--with-android-api-level=26
--enable-release-build
--disable-debug
--with-parallelism=$JOBS
--enable-ccache
--with-lang=fa en-US
--without-help
--without-helppack-integration
--without-myspell-dicts
--without-docrepair-fonts
--without-java
--without-junit
--disable-scripting-beanshell
--disable-scripting-javascript
--disable-extension-integration
--disable-report-builder
--disable-ext-wiki-publisher
--disable-lpsolve
--disable-coinmp
--disable-librelogo
--disable-lotuswordpro
--disable-sdremote
--disable-sdremote-bluetooth
--disable-firebird-sdbc
--disable-postgresql-sdbc
--disable-mariadb-sdbc
--disable-pdfimport
--disable-poppler
--disable-zxing
--disable-gpgmepp
--disable-ldap
--disable-online-update
--disable-odk
--disable-cve-tests
--with-galleries=no
--with-templates=no
--with-theme=colibre
CONF
if [ "${NODB:-0}" = 1 ]; then
  printf '%s\n' --disable-database-connectivity --disable-extensions >> autogen.input
fi
if [ "${AGGRESSIVE:-0}" = 1 ]; then echo --disable-scripting >> autogen.input; fi
if [ "${LTO:-0}" = 1 ]; then echo --enable-lto >> autogen.input; fi
echo "== configure ($CORE_BRANCH, NODB=${NODB:-0}, AGGRESSIVE=${AGGRESSIVE:-0}, LTO=${LTO:-0}, jobs=$JOBS)"; cat autogen.input

./autogen.sh 2>&1 | tee "$LOG"
echo "== make (log: $LOG)"; start=$(date +%s)
make -j"$JOBS" 2>&1 | tee -a "$LOG"
echo "== core built in $(( ($(date +%s) - start) / 60 )) min"

# The core links one big liblo-native-code.so and packages its own Android app;
# take the native libs + assets from that APK, exactly as the core lays them out.
# The top-level make links liblo-native-code.so (+ NSS + libc++_shared) into
# android/jniLibs/<abi> ("link-so"). With Java disabled it never runs gradle, so
# there is no APK and no assets dir: rebuild the assets here exactly as
# android/source/build.gradle does (copyUnpackAssets, copyAssets, createRCfiles,
# StrippedUI config). If an APK does exist (Java-enabled build), use it instead.
rm -rf "$ENGINE/assets" "$ENGINE/jniLibs"
mkdir -p "$ENGINE/assets" "$ENGINE/jniLibs/arm64-v8a"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
APK="$(find android -name '*.apk' -printf '%T@ %p\n' 2>/dev/null | sort -nr | head -n1 | cut -d' ' -f2- || true)"
if [ -n "$APK" ]; then
  echo "== using $APK"
  unzip -q "$APK" 'assets/*' 'lib/arm64-v8a/*' -d "$TMP"
  cp -a "$TMP/assets/." "$ENGINE/assets/"
  cp -a "$TMP/lib/arm64-v8a/." "$ENGINE/jniLibs/arm64-v8a/"
else
  echo "== no APK (Java off, gradle skipped): assembling engine from instdir like build.gradle"
  CORE="$PWD"
  # make sure link-so ran (cheap if already up to date)
  if [ ! -s android/jniLibs/arm64-v8a/liblo-native-code.so ]; then
    make -C android/source link-so
  fi
  cp -a android/jniLibs/arm64-v8a/. "$ENGINE/jniLibs/arm64-v8a/"
  cfg() { sed -n "s/^export $1=//p" "$CORE/config_host.mk" | tail -n1; }
  INST="$CORE/instdir"
  ETC="$(cfg LIBO_ETC_FOLDER)"; ETC="${ETC:-program}"
  UREMISC="$(cfg LIBO_URE_MISC_FOLDER)"; UREMISC="${UREMISC:-program}"
  RES="$(cfg LIBO_SHARE_RESOURCE_FOLDER)"; RES="${RES:-program/resource}"
  MAJ="$(cfg LIBO_VERSION_MAJOR)"; MIN="$(cfg LIBO_VERSION_MINOR)"
  A="$ENGINE/assets"; U="$A/unpack"
  # copyUnpackAssets
  mkdir -p "$U/program" "$U/user/fonts" "$U/etc/fonts"
  cp "$INST/$ETC/types/offapi.rdb" "$U/program/"
  [ -f "$INST/$ETC/types/oovbaapi.rdb" ] && cp "$INST/$ETC/types/oovbaapi.rdb" "$U/program/"
  cp "$INST/$UREMISC/types.rdb" "$U/program/udkapi.rdb"
  for p in 'Liberation*.ttf' 'Caladea-*.ttf' 'Carlito-*.ttf' 'Gen*.ttf' 'opens___.ttf'; do
    find "$INST/share/fonts/truetype" -maxdepth 1 -name "$p" -exec cp {} "$U/user/fonts/" \; 2>/dev/null || true
  done
  sed 's/@@APPLICATION_ID@@/app.mahdi.daftar/g' android/source/fonts.conf > "$U/etc/fonts/fonts.conf"
  # copyAssets
  mkdir -p "$A/program/resource" "$A/share/config" "$A/share/registry/res"
  ( cd "$INST/share/config" && find . \( -name 'images_*.zip' -o -path '*/simpress/*.xml' \
      -o -name annotation.ui -o -name hfmenubutton.ui -o -name inforeadonlydialog.ui -o -name pbmenubutton.ui \
      -o -name scrollbars.ui -o -name tabbuttons.ui -o -name tabbuttonsmirrored.ui -o -name tabviewbar.ui \) \
      -type f -print0 | xargs -0 -r cp --parents -t "$A/share/config" )
  cp "$INST/program/services.rdb" "$A/program/"
  if [ -f "$INST/program/services/services.rdb" ]; then mkdir -p "$A/program/services"; cp "$INST/program/services/services.rdb" "$A/program/services/"; fi
  cp "$INST/$RES"/*en-US.res "$A/program/resource/" 2>/dev/null || true
  ( cd "$INST/share" && find registry filter -type f ! -path registry/main.xcd ! -path registry/res/registry_en-US.xcd \
      -print0 2>/dev/null | xargs -0 -r cp --parents -t "$A/share" )
  cp workdir/CustomTarget/i18npool/breakiterator/*.data "$A/share/" 2>/dev/null || true
  # StrippedUI flavour: trimmed main.xcd + en-US registry, empty soffice.cfg marker
  python3 android/mobile-config.py "$INST/share/registry/main.xcd" "$A/share/registry/main.xcd"
  python3 android/mobile-config.py "$INST/share/registry/res/registry_en-US.xcd" "$A/share/registry/res/registry_en-US.xcd"
  mkdir -p "$A/share/config/soffice.cfg"; : > "$A/share/config/soffice.cfg/empty"
  # createRCfiles
  printf '%s\n' '[Bootstrap]' 'Logo=1' 'NativeProgress=1' 'URE_BOOTSTRAP=file:///assets/program/fundamentalrc' \
    'HOME=$APP_DATA_DIR/cache' 'OSL_SOCKET_PATH=$APP_DATA_DIR/cache' > "$U/program/sofficerc"
  printf '%s\n' '[Bootstrap]' 'LO_LIB_DIR=file://$APP_DATA_DIR/lib/' 'BRAND_BASE_DIR=file:///assets' 'BRAND_SHARE_SUBDIR=share' \
    'CONFIGURATION_LAYERS=xcsxcu:${BRAND_BASE_DIR}/share/registry res:${BRAND_BASE_DIR}/share/registry' \
    'URE_BIN_DIR=file:///assets/ure/bin/dir/nothing-here/we-can/exec-anyway' > "$A/program/fundamentalrc"
  printf '%s\n' '[Bootstrap]' 'InstallMode=<installmode>' "ProductKey=LibreOffice $MAJ.$MIN" 'UserInstallation=file://$APP_DATA_DIR' > "$A/program/bootstraprc"
  printf '%s\n' '[Bootstrap]' 'URE_INTERNAL_LIB_DIR=file://$APP_DATA_DIR/lib/' \
    'UNO_TYPES=file://$APP_DATA_DIR/program/udkapi.rdb file://$APP_DATA_DIR/program/offapi.rdb file://$APP_DATA_DIR/program/oovbaapi.rdb' \
    'UNO_SERVICES=file:///assets/program/services.rdb file:///assets/program/services/services.rdb' > "$A/program/unorc"
  printf '%s\n' '[Version]' 'AllLanguages=en-US' "buildid=$(git -C "$CORE" log -1 --format=%H 2>/dev/null || echo unknown)" 'ReferenceOOoMajorMinor=4.1' > "$A/program/versionrc"
fi

# ---- prune what the build still drags in -------------------------------------------------
A="$ENGINE/assets"
before=$(du -sb "$A" "$ENGINE/jniLibs" | awk '{s+=$1} END {print s}')
# autocorrect lists: keep Persian and English only
find "$A" -path '*/autocorr/*' -type f ! -name 'acor_fa*' ! -name 'acor_en-US*' -delete 2>/dev/null || true
# icon themes: Daftar draws its own UI; keep only colibre (the core still asks for one theme)
find "$A" -name 'images_*.zip' ! -name 'images_colibre.zip' -delete 2>/dev/null || true
# leftovers of features we never show
rm -rf "$A"/share/gallery "$A"/share/template "$A"/share/wizards "$A"/share/Scripts/java \
       "$A"/share/Scripts/javascript "$A"/share/Scripts/beanshell "$A"/share/Scripts/python \
       "$A"/share/extensions "$A"/share/uno_packages "$A"/share/wordbook/*.dic.bak 2>/dev/null || true
if [ "${PRUNE_FONTS:-1}" = 1 ]; then
  # metric-compatible fonts (Calibri→Carlito, Cambria→Caladea, Arial/Times/Courier→Liberation) + DejaVu + Amiri/Noto Naskh for Arabic script
  find "$A" -path '*fonts*' -type f \( -name '*.ttf' -o -name '*.otf' \) \
       ! -iname 'Carlito*' ! -iname 'Caladea*' ! -iname 'Liberation*' ! -iname 'DejaVuSans*' \
       ! -iname 'Amiri*' ! -iname 'NotoNaskh*' ! -iname 'NotoSansArabic*' ! -iname 'opens___*' \
       ! -path '*/unpack/user/fonts/*' -print -delete
fi
# strip native libs (debug info / symbol tables are dead weight on the phone)
STRIP="$(ls "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip | head -n1)"
for so in "$ENGINE"/jniLibs/arm64-v8a/*.so; do "$STRIP" --strip-unneeded "$so"; done
after=$(du -sb "$A" "$ENGINE/jniLibs" | awk '{s+=$1} END {print s}')
echo "== pruned: $((before/1048576)) MiB -> $((after/1048576)) MiB (uncompressed engine)"

# Persian fonts for document rendering (Vazirmatn as the fallback for Persian text).
mkdir -p "$A/unpack/user/fonts"
cp "$HERE"/app/src/main/res/font/vazirmatn_*.ttf "$A/unpack/user/fonts/"

# Keep Daftar's own small Java additions; flag any JNI signature change against this core.
for j in LibreOfficeKit.java Office.java Document.java DirectBufferAllocator.java; do
  src="android/Bootstrap/src/org/libreoffice/kit/$j"
  dst="$HERE/engine/src/main/java/org/libreoffice/kit/$j"
  [ -f "$src" ] || continue
  if ! cmp -s "$src" "$dst"; then cp "$src" "$dst.upstream"; fi
  if ! diff <(grep -E '\bnative\b' "$src" | sed 's/[[:space:]]\+/ /g' | sort) \
            <(grep -E '\bnative\b' "$dst" | sed 's/[[:space:]]\+/ /g' | sort) >/dev/null; then
    echo "!! JNI native methods in $j differ from this core (see $dst.upstream). Merge before shipping, or the app crashes with UnsatisfiedLinkError." >&2
  fi
done

# Sanity: everything the runtime needs must be there.
for f in jniLibs/arm64-v8a/liblo-native-code.so jniLibs/arm64-v8a/libc++_shared.so \
         assets/program/fundamentalrc assets/program/services.rdb assets/share/registry/main.xcd \
         assets/unpack/program/udkapi.rdb assets/unpack/program/offapi.rdb assets/unpack/program/sofficerc \
         assets/unpack/etc/fonts/fonts.conf; do
  test -s "$ENGINE/$f" || { echo "missing $f" >&2; exit 1; }
done
if [ ! -s "$A/unpack/program/oovbaapi.rdb" ]; then
  echo "!! unpack/program/oovbaapi.rdb missing (AGGRESSIVE build?). AssetUnpacker.REQUIRED lists it: drop it there and check sofficerc UNO_TYPES." >&2
fi

# Pack for CI (scripts/fetch-engine.sh ENGINE=slim) and for re-use.
OUT="$HERE/out"; mkdir -p "$OUT"
TAR="$OUT/engine-slim-arm64.tar.zst"
tar -C "$ENGINE" -cf - assets jniLibs | zstd -19 -T0 -f -o "$TAR"
sha256sum "$TAR" | tee "$TAR.sha256"
du -sh "$ENGINE/jniLibs" "$ENGINE/assets" "$TAR"

if [ -n "${GH_TOKEN:-}" ]; then
  echo "== uploading to release engine-slim of $REPO"
  api() { curl -fsS -H "Authorization: Bearer $GH_TOKEN" -H "Accept: application/vnd.github+json" "$@"; }
  rel=$(api "https://api.github.com/repos/$REPO/releases/tags/engine-slim" 2>/dev/null || \
        api -X POST "https://api.github.com/repos/$REPO/releases" \
            -d '{"tag_name":"engine-slim","name":"Slim office core (arm64)","prerelease":true,"body":"Built by scripts/build-engine.sh"}')
  rid=$(printf '%s' "$rel" | python3 -c 'import json,sys; print(json.load(sys.stdin)["id"])')
  for aid in $(printf '%s' "$rel" | python3 -c 'import json,sys; [print(a["id"]) for a in json.load(sys.stdin).get("assets",[])]'); do
    api -X DELETE "https://api.github.com/repos/$REPO/releases/assets/$aid" || true
  done
  for f in "$TAR" "$TAR.sha256"; do
    api -X POST -H "Content-Type: application/octet-stream" --data-binary @"$f" \
      "https://uploads.github.com/repos/$REPO/releases/$rid/assets?name=$(basename "$f")" >/dev/null
  done
  echo "Uploaded. Build the APK in GitHub Actions: Build Daftar → Run workflow → engine = slim."
else
  echo "Engine installed. Build here with: gradle :app:assembleRelease  (or set GH_TOKEN and re-run to publish for CI)"
fi
