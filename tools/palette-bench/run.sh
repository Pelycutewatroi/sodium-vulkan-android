#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
: "${MINECRAFT_CP:?Set MINECRAFT_CP to Mojang-mapped Minecraft 1.21.11 and its Java library dependencies}"
JAVA=${JAVA_HOME:+$JAVA_HOME/bin/}java
JAVAC=${JAVA_HOME:+$JAVA_HOME/bin/}javac
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT HUP INT TERM
"$JAVAC" --release 21 -cp "$MINECRAFT_CP" -d "$OUT" src/main/java/net/vulkanmod/render/chunk/build/PaletteCopy.java tools/palette-bench/PaletteBench.java
for seed in 427315 84172 722193; do
 "$JAVA" -Xms128m -Xmx192m -XX:+UseSerialGC -cp "$OUT:$MINECRAFT_CP" PaletteBench "$seed"
done
