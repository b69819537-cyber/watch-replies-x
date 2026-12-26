#!/usr/bin/env bash
# Builds dist/watch-replies-x-phone.apk without Gradle: kotlinc (from the Gradle cache) + Android SDK build-tools.
# Needs: Android Studio's JDK (jbr), Android SDK platform android-34 and build-tools 36.0.0.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_SDK_ROOT:-$LOCALAPPDATA/Android/Sdk}"
BT="$SDK/build-tools/36.0.0"
PLATFORM="$SDK/platforms/android-34/android.jar"
JAVA_BIN="/c/Program Files/Android/Android Studio/jbr/bin"
JAVA="$JAVA_BIN/java"; KEYTOOL="$JAVA_BIN/keytool"; JAR="$JAVA_BIN/jar"
C="$USERPROFILE/.gradle/caches/modules-2/files-2.1"
one() { ls "$@" 2>/dev/null | grep -v sources | grep -v javadoc | head -1; }
STDLIB="$(one "$C/org.jetbrains.kotlin/kotlin-stdlib/1.9.24"/*/kotlin-stdlib-1.9.24.jar)"
COMPILER="$(one "$C/org.jetbrains.kotlin/kotlin-compiler-embeddable/1.9.24"/*/kotlin-compiler-embeddable-1.9.24.jar)"
SCRIPT_RT="$(one "$C/org.jetbrains.kotlin/kotlin-script-runtime/1.9.24"/*/kotlin-script-runtime-1.9.24.jar)"
TROVE="$(one "$C/org.jetbrains.intellij.deps/trove4j"/*/*/trove4j-*.jar)"
CORO_CORE="$(one "$C/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.8.1"/*/kotlinx-coroutines-core-jvm-1.8.1.jar)"
ANNOT="$(one "$C/org.jetbrains/annotations/23.0.0"/*/annotations-23.0.0.jar)"
for f in "$STDLIB" "$COMPILER" "$SCRIPT_RT" "$TROVE" "$CORO_CORE" "$ANNOT" "$PLATFORM" "$BT/aapt2.exe"; do
  [ -e "$f" ] || { echo "missing: $f" >&2; exit 1; }
done
OUT="$ROOT/build/phone"
rm -rf "$OUT"; mkdir -p "$OUT/classes" "$OUT/dex"
w() { cygpath -w "$1"; }

echo "== kotlinc"
"$JAVA" -cp "$(w "$COMPILER");$(w "$STDLIB");$(w "$SCRIPT_RT");$(w "$TROVE");$(w "$ANNOT")" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-jdk -no-stdlib -no-reflect -jvm-target 17 -nowarn \
  -classpath "$(w "$PLATFORM");$(w "$STDLIB");$(w "$CORO_CORE");$(w "$ANNOT")" \
  -d "$(w "$OUT/classes")" "$(w "$ROOT/phone/src")"

echo "== jar + d8"
"$JAR" cf "$(w "$OUT/classes.jar")" -C "$(w "$OUT/classes")" .
export JAVA_HOME="$(cygpath -m "$JAVA_BIN/..")"
export PATH="$JAVA_BIN:$PATH"
"$BT/d8.bat" --release --min-api 31 --lib "$(w "$PLATFORM")" \
  --output "$(w "$OUT/dex")" "$(w "$OUT/classes.jar")" "$(w "$STDLIB")" "$(w "$CORO_CORE")"

echo "== aapt2 link"
# The watch app travels inside the APK: the phone app installs and updates it over Bluetooth.
WATCH_PKG="$ROOT/dist/watch-replies-x.wp2app"
[ -e "$WATCH_PKG" ] || { echo "missing $WATCH_PKG (run: node tools/pack_app.mjs)" >&2; exit 1; }
mkdir -p "$ROOT/phone/assets"
cp -f "$WATCH_PKG" "$ROOT/phone/assets/watch-replies-x.wp2app"
# Resource XML (the accessibility service config), compiled to .flat files first.
mkdir -p "$OUT/res"
RES_FLATS=()
if [ -d "$ROOT/phone/res" ]; then
  "$BT/aapt2.exe" compile --dir "$(w "$ROOT/phone/res")" -o "$(w "$OUT/res")"
  while IFS= read -r f; do RES_FLATS+=("$(w "$f")"); done < <(find "$OUT/res" -name '*.flat' | sort)
fi
"$BT/aapt2.exe" link -o "$(w "$OUT/base.apk")" --manifest "$(w "$ROOT/phone/AndroidManifest.xml")" \
  -I "$(w "$PLATFORM")" -A "$(w "$ROOT/phone/assets")" --min-sdk-version 31 --target-sdk-version 34 "${RES_FLATS[@]}"
"$JAR" uf "$(w "$OUT/base.apk")" -C "$(w "$OUT/dex")" classes.dex

echo "== zipalign + sign"
"$BT/zipalign.exe" -f -p 4 "$(w "$OUT/base.apk")" "$(w "$OUT/aligned.apk")"
KS="$ROOT/phone/release.keystore"
if [ ! -e "$KS" ]; then
  "$KEYTOOL" -genkeypair -keystore "$(w "$KS")" -alias watchrepliesx -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass watchrepliesx -keypass watchrepliesx -dname "CN=Watch Replies X, O=WatchRepliesX, C=IR" >/dev/null 2>&1
fi
mkdir -p "$ROOT/dist"
APK="$ROOT/dist/watch-replies-x-phone.apk"
rm -f "$APK"
"$BT/apksigner.bat" sign --ks "$(w "$KS")" --ks-pass pass:watchrepliesx --key-pass pass:watchrepliesx \
  --out "$(w "$APK")" "$(w "$OUT/aligned.apk")"
"$BT/apksigner.bat" verify --print-certs "$(w "$APK")" | head -4
ls -la "$APK"
