#!/usr/bin/env sh
# Compile and run the domain checks with the pinned Kotlin compiler.
# No Android SDK, no Gradle, no network after the first run.
set -eu
KOTLIN_VERSION=2.3.21
COROUTINES_VERSION=1.10.2
ANNOTATIONS_VERSION=26.0.2
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../.." && pwd)
CACHE="$HERE/.cache"
MC=https://repo1.maven.org/maven2

fetch() { # url dest -- Maven Central rate-limits (429), so back off and retry.
  [ -f "$2" ] && return 0
  echo "  fetching $(basename "$2")"
  delay=2
  i=1
  while [ "$i" -le 5 ]; do
    if curl -fsS --retry 0 -o "$2.part" "$1"; then
      mv "$2.part" "$2"
      return 0
    fi
    rm -f "$2.part"
    [ "$i" -eq 5 ] && break
    echo "    retry $i in ${delay}s"
    sleep "$delay"
    delay=$((delay * 2))
    i=$((i + 1))
  done
  echo "  could not fetch $1" >&2
  return 1
}

mkdir -p "$CACHE"
fetch "$MC/org/jetbrains/kotlin/kotlin-compiler-embeddable/$KOTLIN_VERSION/kotlin-compiler-embeddable-$KOTLIN_VERSION.jar" "$CACHE/compiler.jar"
fetch "$MC/org/jetbrains/kotlin/kotlin-stdlib/$KOTLIN_VERSION/kotlin-stdlib-$KOTLIN_VERSION.jar" "$CACHE/stdlib.jar"
fetch "$MC/org/jetbrains/kotlin/kotlin-reflect/$KOTLIN_VERSION/kotlin-reflect-$KOTLIN_VERSION.jar" "$CACHE/reflect.jar"
fetch "$MC/org/jetbrains/kotlin/kotlin-script-runtime/$KOTLIN_VERSION/kotlin-script-runtime-$KOTLIN_VERSION.jar" "$CACHE/script-runtime.jar"
fetch "$MC/org/jetbrains/annotations/$ANNOTATIONS_VERSION/annotations-$ANNOTATIONS_VERSION.jar" "$CACHE/annotations.jar"
fetch "$MC/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/$COROUTINES_VERSION/kotlinx-coroutines-core-jvm-$COROUTINES_VERSION.jar" "$CACHE/coroutines.jar"

HOST="$CACHE/compiler.jar:$CACHE/stdlib.jar:$CACHE/reflect.jar:$CACHE/script-runtime.jar:$CACHE/annotations.jar:$CACHE/coroutines.jar"
SRC="$ROOT/app/src/main/java/com/inspira/app"
OUT="$CACHE/out"
rm -rf "$OUT"

echo "compiling domain + data"
java -cp "$HOST" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -nowarn -no-stdlib -classpath "$CACHE/stdlib.jar" -d "$OUT/main" \
  "$SRC/domain" "$SRC/data"

echo "compiling checks"
java -cp "$HOST" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -nowarn -no-stdlib -classpath "$CACHE/stdlib.jar:$OUT/main" -d "$OUT/test" \
  "$HERE/DomainChecks.kt"

echo "running checks"
exec java -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 \
  -cp "$OUT/test:$OUT/main:$CACHE/stdlib.jar" DomainChecksKt
