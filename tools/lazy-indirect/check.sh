#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
"${JAVA_HOME:?JAVA_HOME must point to JDK 21}/bin/javac" -J-XX:ActiveProcessorCount=2 -d "$tmp" src/main/java/net/vulkanmod/render/chunk/buffer/FrameIndirectBuffers.java tools/lazy-indirect/FrameIndirectBuffersCheck.java
if [ -n "${SV_CPU_AFFINITY:-}" ]; then
  taskset -c "$SV_CPU_AFFINITY" "$JAVA_HOME/bin/java" -XX:ActiveProcessorCount=2 -cp "$tmp" FrameIndirectBuffersCheck
else
  "$JAVA_HOME/bin/java" -XX:ActiveProcessorCount=2 -cp "$tmp" FrameIndirectBuffersCheck
fi
