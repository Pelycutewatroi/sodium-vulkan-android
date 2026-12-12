#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
: "${LWJGL_CP:?Set LWJGL_CP to lwjgl core jar plus the native jar for this JVM}"
JAVA="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-arm64}/bin/java"
JAVAC="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-arm64}/bin/javac"
CHECK_OUT=$(mktemp -d)
trap 'rm -rf "$CHECK_OUT"' EXIT HUP INT TERM
python3 tools/mapped-buffer-check/prepare.py "$CHECK_OUT" "${SOURCE_REV:-}"
find "$CHECK_OUT/src" -name '*.java' -print > "$CHECK_OUT/sources"
"$JAVAC" -J-XX:ActiveProcessorCount=2 --release 21 -cp "$LWJGL_CP" -d "$CHECK_OUT/classes" @"$CHECK_OUT/sources"
if [ -n "${SV_CPU_AFFINITY:-}" ]; then
  set -- taskset -c "$SV_CPU_AFFINITY" "$JAVA" -XX:ActiveProcessorCount=2 -Dorg.lwjgl.util.DebugAllocator=true -cp "$CHECK_OUT/classes:$LWJGL_CP" MappedBufferCheck "$@"
else
  set -- "$JAVA" -XX:ActiveProcessorCount=2 -Dorg.lwjgl.util.DebugAllocator=true -cp "$CHECK_OUT/classes:$LWJGL_CP" MappedBufferCheck "$@"
fi
"$@"
