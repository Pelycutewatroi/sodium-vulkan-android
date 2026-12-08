#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
OUT=$(mktemp -d)
javac -d "$OUT" src/main/java/net/vulkanmod/render/chunk/build/sodium/SodiumVertexMath.java tools/vertex-harness/VertexMathHarness.java
java -cp "$OUT" VertexMathHarness
