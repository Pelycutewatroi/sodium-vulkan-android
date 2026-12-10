#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
: "${FASTUTIL_JAR:?Set FASTUTIL_JAR to Minecraft fastutil 8.5.18 jar}"
JAVA=${JAVA_HOME:+$JAVA_HOME/bin/}java
JAVAC=${JAVA_HOME:+$JAVA_HOME/bin/}javac
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT HUP INT TERM
"$JAVAC" --release 21 -cp "$FASTUTIL_JAR" -d "$OUT" \
 src/main/java/net/vulkanmod/render/util/SortUtil.java \
 src/main/java/net/vulkanmod/sodium/client/util/sorting/RadixSort.java \
 tools/quad-sort-bench/HybridSortBench.java tools/quad-sort-bench/AllocationCheck.java
for seed in 71581 840331 91267; do
 echo "=== seed $seed ==="
 "$JAVA" -Xms192m -Xmx192m -XX:+UseSerialGC -cp "$OUT:$FASTUTIL_JAR" HybridSortBench "$seed"
done
"$JAVA" -Xms192m -Xmx192m -XX:+UseSerialGC -cp "$OUT:$FASTUTIL_JAR" AllocationCheck
