#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
"${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-arm64}/bin/javac" -d "$tmp" src/main/java/net/vulkanmod/render/chunk/buffer/FrameIndirectBuffers.java tools/lazy-indirect/FrameIndirectBuffersCheck.java
taskset -c 6,7 "${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-arm64}/bin/java" -XX:ActiveProcessorCount=2 -cp "$tmp" FrameIndirectBuffersCheck
