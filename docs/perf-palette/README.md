# Sodium-style packed section decode (experiment)

Baseline f90b90e. Sodium 0.8.15 at 2acb1f8 provides sequential SimpleBitStorage unpacking and a ZeroBitStorage uniform fill. This adapts those algorithms into the original VulkanMod RenderRegion, without replacing the chunk scheduler, snapshots, 20x20x20 slice or Vulkan resource management. The center section is decoded sequentially from packed words; a uniform section uses row fills; neighbor halos use a single captured storage/palette pair. No additional output array is allocated. A narrowly scoped access widener exposes the data record on the already-cloned PalettedContainer; the original render-thread cloning is unchanged.

Tests use the actual Mojang-mapped Minecraft 1.21.11 PalettedContainer, Strategy, BitStorage and Palette implementations with synthetic identity objects as block-state stand-ins. All 8000 object references must match the original coordinate-get loop. There were 180 checks per process, three independent timed runs and one initial check-only run (720 total cases). Each timed method alternated five samples per workload after warmup. The candidate includes reflective retrieval of the Data record in the standalone harness; the mod uses the direct widened field. ARM64 MT6769, Java 21, cores 7/7/3, SerialGC, 128-192 MiB heap. These are isolated decoding timings, not in-game FPS or entire mesh-build measurements.

| Palette cardinality | Center speed ratio | Region speed ratio |
|---:|---:|---:|
| 1 | 10.283 | 6.425 |
| 2 | 1.504 | 1.217 |
| 8 | 1.535 | 1.235 |
| 16 | 1.539 | 1.255 |
| 32 | 1.471 | 1.322 |
| 128 | 1.487 | 1.333 |
| 256 | 1.647 | 1.365 |
| 512 | 1.452 | 1.323 |
| 1024 | 1.433 | 1.343 |

Each table value is the median across four distributions of their three-run medians (baseline/candidate). Worst per-size/distribution/scope median 1.2137. Two individual sparse-neighbor runs regressed (0.7769 and 0.8217); the other two runs for each workload improved. Raw CSVs are included. Full game/device A/B remains required before accepting as stable.

Reproduce using tools/palette-bench/run.sh with JAVA_HOME pointing to JDK 21 and MINECRAFT_CP containing a 1.21.11 Mojang-mapped game jar and its library dependencies. Raw runs used taskset core:seed 7:427315, 7:84172, 3:722193.
