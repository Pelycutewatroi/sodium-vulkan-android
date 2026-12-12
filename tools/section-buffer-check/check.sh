#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
JAVA="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-arm64}/bin/java"
JAVAC="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-arm64}/bin/javac"
CHECK_OUT=$(mktemp -d)
trap 'rm -rf "$CHECK_OUT"' EXIT HUP INT TERM
python3 tools/section-buffer-check/prepare.py "$CHECK_OUT" "${SOURCE_REV:-}"
"$JAVAC" -J-XX:ActiveProcessorCount=2 --release 21 -d "$CHECK_OUT" "$CHECK_OUT/SectionArea.java" tools/section-buffer-check/SectionBufferCheck.java
if [ -n "${SV_CPU_AFFINITY:-}" ]; then
  set -- taskset -c "$SV_CPU_AFFINITY" "$JAVA" -XX:ActiveProcessorCount=2 -cp "$CHECK_OUT" SectionBufferCheck "$@"
else
  set -- "$JAVA" -XX:ActiveProcessorCount=2 -cp "$CHECK_OUT" SectionBufferCheck "$@"
fi
"$@"
