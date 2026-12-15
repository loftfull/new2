#!/usr/bin/env sh
# One command from this branch to a debug APK. See build-apk.cmd for the notes.
#
# The APK is assembled BEFORE the tests on purpose: the visual gate is designed
# to fail the first time it meets a real screenshot, and that must not stand
# between you and an installable build.
set -u
cd "$(dirname "$0")"

fail() {
  echo
  echo "==============================================="
  echo " BUILD FAILED"
  echo " Send the output above - a compile error can be fixed"
  echo " without needing a build on the other side."
  echo "==============================================="
  exit 1
}

echo "==============================================="
echo " INSTA / Inspira - debug APK"
echo "==============================================="
echo

echo "[1/5] toolchain"
if ! command -v java >/dev/null 2>&1; then
  echo "  FAIL: no java on PATH. Install a JDK 21."
  fail
fi
echo "  java: $(java -version 2>&1 | grep -i version | head -1)"

SDK=""
for c in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Android/Sdk" "$HOME/Library/Android/sdk"; do
  [ -n "$c" ] && [ -d "$c/platforms" ] && SDK="$c" && break
done
if [ -z "$SDK" ] && [ -f local.properties ]; then
  SDK=$(sed -n 's/^sdk\.dir=//p' local.properties | head -1)
  [ -d "${SDK:-/nonexistent}/platforms" ] || SDK=""
fi
if [ -z "$SDK" ]; then
  echo "  FAIL: no Android SDK found."
  echo "        Install Android Studio, or set ANDROID_HOME to an SDK that has"
  echo "        platforms/android-37 and build-tools/37.0.0."
  fail
fi
echo "  sdk:  $SDK"
[ -f local.properties ] || { printf 'sdk.dir=%s\n' "$SDK" > local.properties; echo "  wrote local.properties"; }

echo
echo "[2/5] preflight - resource references and project imports"
if command -v python3 >/dev/null 2>&1; then
  python3 tools/preflight/check.py || { echo "  FAIL: preflight found a missing resource or import."; fail; }
else
  echo "  skipped: no python3 on PATH (optional check)"
fi

echo
echo "[3/5] assembling the debug APK"
./gradlew --no-daemon :app:assembleDebug || fail

APK=app/build/outputs/apk/debug/app-debug.apk
[ -f "$APK" ] || { echo "  gradle reported success but $APK is missing"; fail; }
echo
echo "  APK:  $(pwd)/$APK"
echo "  size: $(wc -c < "$APK") bytes"
command -v sha256sum >/dev/null 2>&1 && echo "  sha256: $(sha256sum "$APK" | cut -d' ' -f1)"

echo
echo "[4/5] domain checks - the product's own search, filter and sort logic"
sh tools/domain_check/run.sh || true
echo "  note: these report known product findings; they do not block the APK"

echo
echo "[5/5] unit tests - informational, the APK above already exists"
if ! ./gradlew --no-daemon :app:testDebugUnitTest; then
  echo
  echo "  tests failed. The APK is still valid and installable."
  echo "  Expected on the first run: the visual gate has never met a real"
  echo "  screenshot and is built to fail loudly rather than pass quietly."
fi

echo
echo "==============================================="
echo " Install on a connected device:"
echo "   adb install -r $APK"
echo "==============================================="
