#!/usr/bin/env bash
# Compiles the watch installer protocol code (Wire.kt, WatchInstall.kt, Protocol.kt) with a fake watch on the JVM
# and runs phone/test/InstallTest.kt. No Android runtime is needed: only the pure protocol logic is exercised.
# Output classes go to build/jvmtest-out (deleted and rebuilt on every run).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_SDK_ROOT:-$LOCALAPPDATA/Android/Sdk}"
PLATFORM="$SDK/platforms/android-34/android.jar"
JAVA_BIN="/c/Program Files/Android/Android Studio/jbr/bin"
JAVA="$JAVA_BIN/java"
C="$USERPROFILE/.gradle/caches/modules-2/files-2.1"
one() { ls "$@" 2>/dev/null | grep -v sources | grep -v javadoc | head -1; }
STDLIB="$(one "$C/org.jetbrains.kotlin/kotlin-stdlib/1.9.24"/*/kotlin-stdlib-1.9.24.jar)"
COMPILER="$(one "$C/org.jetbrains.kotlin/kotlin-compiler-embeddable/1.9.24"/*/kotlin-compiler-embeddable-1.9.24.jar)"
SCRIPT_RT="$(one "$C/org.jetbrains.kotlin/kotlin-script-runtime/1.9.24"/*/kotlin-script-runtime-1.9.24.jar)"
TROVE="$(one "$C/org.jetbrains.intellij.deps/trove4j"/*/*/trove4j-*.jar)"
CORO_CORE="$(one "$C/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.8.1"/*/kotlinx-coroutines-core-jvm-1.8.1.jar)"
ANNOT="$(one "$C/org.jetbrains/annotations/23.0.0"/*/annotations-23.0.0.jar)"
OUT="$ROOT/build/jvmtest-out"
rm -rf "$OUT"; mkdir -p "$OUT"
w() { cygpath -w "$1"; }
"$JAVA" -cp "$(w "$COMPILER");$(w "$STDLIB");$(w "$SCRIPT_RT");$(w "$TROVE");$(w "$ANNOT")" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-jdk -no-stdlib -no-reflect -jvm-target 17 -nowarn \
  -classpath "$(w "$PLATFORM");$(w "$STDLIB");$(w "$CORO_CORE");$(w "$ANNOT")" \
  -d "$(w "$OUT")" \
  "$(w "$ROOT/phone/src/app/watchrepliesx/Wire.kt")" \
  "$(w "$ROOT/phone/src/app/watchrepliesx/WatchInstall.kt")" \
  "$(w "$ROOT/phone/src/app/watchrepliesx/Settings.kt")" \
  "$(w "$ROOT/phone/src/app/watchrepliesx/L.kt")" \
  "$(w "$ROOT/phone/src/app/watchrepliesx/Protocol.kt")" \
  "$(w "$ROOT/phone/src/app/watchrepliesx/WatchImg.kt")" \
  "$(w "$ROOT/phone/test/InstallTest.kt")"
"$JAVA" -cp "$(w "$OUT");$(w "$STDLIB");$(w "$CORO_CORE")" InstallTestKt
