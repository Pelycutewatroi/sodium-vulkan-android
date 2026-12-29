# Balanced optimization candidate

Baseline: `fa1e3171ff815dce4aee56a83d1957e1b044b2a5`.
This branch is an experimental candidate. It is not a validated final release.
The separate default-OFF math integration in this draft is documented in [experimental-balanced-math.md](experimental-balanced-math.md); its GPU performance and Minecraft validation remain pending.

## Independent controls

Both controls default to OFF and are exposed in Video Settings → Optimizations → Experimental Optimizations, with English and Vietnamese tooltips.

- **Opaque Draw Runs** (`directOpaqueRuns`): groups existing visible nonempty opaque face runs with bit arithmetic. Direct solid/cutout draws with backface culling only; draw order, five draw arguments, indirect drawing and translucency remain unchanged. Applies at the next terrain frame.
- **Release Idle Indirect Buffers** (`lazyIndirectBuffers`): releases the current frame slot when direct rendering is selected, through the existing deferred-free queue. Indirect use recreates buffers when required. At queue size five, logical idle indirect buffer capacity decreases by 5,000,000 bytes after retirement. This is not a claim of equal RSS savings or VMA committed-block release.

Correctness fixes also free temporary native mapping pointer containers, report VMA mapping errors, retire newly failed allocations without double retirement on resize, and retire per-area section UBOs when a terrain generation is finally destroyed.

## Evidence and limits

The ARM64 direct-draw source harness exhaustively compares 32,768 occupancy/visibility combinations, both opaque layers, camera boundaries, fallback paths and large face counts. The warmed, paired three-seed CPU microbenchmark measured mixed-workload median reductions of 29.22–33.23% in command preparation; this is not a whole-frame or Minecraft FPS claim. The benchmark invokes a recording stub rather than Vulkan submission.

The frame-pool check covers 240,000 randomized transitions and explicit 2→5→2 frame-manager replacement, partial retirement, constructor failure and repeated cleanup. Mapping tests use actual production Buffer source and extracted MemoryManager methods with real LWJGL native pointer allocation accounting; VMA calls are simulated. Baseline negative controls reproduce the 8-byte mapping container leak and ignored VMA error. The section-buffer test reproduces the baseline missing final retirement and checks preservation during area reuse. GPU fences in ownership fixtures are simulated.

`./gradlew build bridgeSelfCheck optimizationCheck` runs the build and deterministic source checks. Set `SV_CPU_AFFINITY=6,7` for device checks. `JAVA_HOME` must select Java 21. Standalone direct/mapping tests need `LWJGL_CP` containing LWJGL core and the native jar matching the running JVM. The direct benchmark is ARM64-only; tests may run on CI without affinity pinning.

GPU shader candidates tested separately (no-mipmap specialization, clear-fog shortcut, expanded section uniforms) did not meet the predeclared Mali acceptance gates and are excluded. No GPU improvement is claimed for this commit. Full Minecraft A/B/C measurements, GPU acceptance, live GUI/reload validation and inspection of the final Actions artifact remain release gates.
