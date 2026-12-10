# Sodium radix integration experiment (not a stable release)

Pinned baseline: f90b90ea822e46eb725838e418921cafc0f5f31a. Upstream source comparisons: VulkanMod Android a43c82539b07ce52f98b172c1d0eb3aea31bac4d and Sodium 2acb1f86e56ab0109cca8d63d6f8c88825b20e68 (0.8.15).

A complete tracked-blob inventory (675 baseline blobs, 395 VulkanMod blobs, 799 Sodium blobs) found 262 relocated unchanged Sodium Java files, 10 modified imports and 2 bridge classes. The original VulkanMod meshing, visibility and draw path remain active at f90b90e. The imported CPU mesher is not called by BuildTask; it must not be considered a live optimization. Later commits c64b925 through 240798b introduce a separate experimental mesher, but its worker-thread snapshot, missing service/mixin wiring, translucent sorting and layer-compaction issues are not resolved here.

## Experiment

The only production change is SortUtil's two-argument wrapper used by QuadSorter. It calls the already-imported Sodium stable indirect radix sort for sufficiently large (>= 2048) and sufficiently mixed-order identity permutations with nonnegative float distances. Other inputs preserve the old merge path. No Vulkan calls, shaders, mesh layouts, resource ownership or mixins change. Stable equal-distance ordering and Float.compare semantics are checked against the unmodified recursive merge routine, including negative/NaN inputs and nonidentity permutations.

The initial radix-only benchmark selected an adaptive policy: ordered runs are dramatically faster in the original merge sorter. The hybrid test then used three new seeds and 11 input distributions, with 5 alternating timed samples per method after warmup. Java 21 ARM64, MT6769, core 7, SerialGC, 192 MiB fixed heap. Input generation is outside timed intervals; resetting the permutation and encoding radix keys are included. 12,336 hybrid correctness comparisons passed. The data are synthetic distance arrays, not real world captures or in-game frame timings. Ratios are median of three per-process median ratios.

| Quad count / workload | Old / hybrid time |
|---|---:|
| 2048 / grid near | 1.423x |
| 2048 / water plane | 1.611x |
| 4096 / random | 2.336x |
| 4096 / grid near | 1.570x |
| 4096 / water plane | 1.614x |
| 4096 / ties | 2.365x |
| 4096 / ordered | 0.977x |
| 8192 / grid near | 1.678x |
| 8192 / water plane | 1.653x |

Worst median ratio across the 66 tested size/distribution pairs was 0.9773x (about 2.3% slowdown). The high-disorder radix branch also allocates extra temporary heap: 12,400 bytes at 2,048 quads; 20,592 at 4,096; 36,976 at 8,192. Ordered inputs had no additional measured allocation. This is evidence for a narrower CPU sorting optimization, not evidence of higher whole-game FPS. On-device frame time, sort workload frequency, thermal and GC measurements and visual parity are still required before accepting the experiment as a stable build.

Reproduction: set JAVA_HOME to a JDK 21 installation, set FASTUTIL_JAR to the Minecraft dependency, then run `taskset -c 7 tools/quad-sort-bench/run.sh` (adjust CPU affinity for the test machine). Raw pilot and hybrid CSV files and allocation results are in this directory. The baseline SortUtil and RadixSort disassemblies were checked against the existing stable jar before replacing a single class in a separate experimental jar; this is not a full Gradle rebuild.

## Further port gates

1. Preserve VulkanMod's Vulkan device, queues, swapchain, memory allocator, pipelines, shaders and command submission; no OpenGL calls.
2. For real Sodium meshing, snapshot on the render thread, honor cancellation, reuse per-worker buffers, wire Fabric services and lifecycle, preserve block entities/FRAPI and layer compaction. Avoid merge-and-repack: emit the existing Vulkan vertex layout directly, or justify a replacement layout by measured total CPU/GPU cost. Check output geometry, texture/light/material semantics and transparency.
3. Port Sodium visibility, section tree, render lists and translucent sorting in independently measurable stages. Preserve current Vulkan uploads and draw contracts. Require controlled baseline/candidate comparisons and correct rendering before enabling changes by default.
4. The pinned Sodium source is licensed under PolyForm Shield 1.0.0, not simply an unrestricted open-source license; the current repo does not contain its license file. Check notices and distribution/competition conditions before publishing derivative builds.
