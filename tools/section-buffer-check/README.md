# Section buffer lifetime regression

This bounded correctness check extracts the actual `DrawBuffers.releaseBuffers()` and `DrawBuffers.free()` method bodies. A small fixture replaces mesh buffers, the section uniform buffer, and draw-parameter memory with a tracked allocation ledger. It does not initialize Vulkan, run the game, measure performance, or claim validation of driver synchronization.

Coverage: an empty area; a populated area with both vertex and index buffers; repeated reusable releases; repopulation while old meshes are queued; persistent section UBO ownership across reuse; one final free; deferred destruction of GPU buffers; immediate one-time destruction of CPU-only draw-parameter memory; and final created/destroyed balance. Final `free()` is called once because the production draw-parameter allocation already requires that ownership contract.

Run only after coordinating with any device measurements:

```sh
sh tools/section-buffer-check/check.sh
```

The baseline negative control compiles the baseline production method bodies with the same allocation fixture. It must fail with `final free must retire section UBO exactly once` because the actual UBO remains allocated, rather than because of a string search:

```sh
SOURCE_REV=fa1e317 sh tools/section-buffer-check/check.sh empty
```

`SV_CPU_AFFINITY` defaults to `6,7`. `JAVA_HOME` defaults to the Ubuntu Java 21 ARM64 installation. Java runs with `ActiveProcessorCount=2`.
