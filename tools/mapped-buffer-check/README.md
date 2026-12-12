# Mapped buffer ownership check

This is a bounded correctness check, not a Vulkan integration test or a performance benchmark. It compiles the actual `Buffer.java` and extracts the actual changed `MemoryManager` methods into a fixture. VMA calls and the debug label helper are simulated. LWJGL pointer containers, mapped host storage, and debug allocator accounting use the real native library.

The check covers successful mapping (the pointee remains valid after its pointer container is freed), caller ownership of the existing public `Map(long)` API, map result and exception failures, host/device byte accounting, deferred old-buffer ownership after a failed resize, successful resize offsets, creation/label failures, empty-buffer cleanup, and preservation of the original exception. The artificial destroy exception checks suppression only; real `vmaDestroyBuffer` has no error result. No GPU synchronization or Vulkan driver behavior is claimed.

```sh
LWJGL_CP=/path/lwjgl-3.3.3.jar:/path/lwjgl-3.3.3-natives-linux-arm64.jar \
  sh tools/mapped-buffer-check/check.sh
```

`SV_CPU_AFFINITY=6,7` pins device checks to the two selected cores; CI can omit it. `JAVA_HOME` selects the Java 21 installation. Only 256 successful native mapping cycles and a small set of failure cases run.

Negative controls compile baseline production source with the same fixture and must fail. The first detects leaked pointer containers; the second detects the ignored VMA mapping error.

```sh
SOURCE_REV=fa1e317 LWJGL_CP="$LWJGL_CP" sh tools/mapped-buffer-check/check.sh leak
SOURCE_REV=fa1e317 LWJGL_CP="$LWJGL_CP" sh tools/mapped-buffer-check/check.sh map-failure
```

The normal project build must still compile the complete real `MemoryManager` against its real dependencies. Device rendering and validation-layer testing remain separate.
