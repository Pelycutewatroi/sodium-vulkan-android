# Balanced math integration draft

This draft starts at `afe5442a1f579559bf141d88477d7f93030ff803`, the balanced candidate based on `fa1e3171ff815dce4aee56a83d1957e1b044b2a5`. Its version is `0.6.8+1.21.11-dev-android-balanced-math-candidate`.

**GPU performance and operation inside Minecraft are UNVALIDATED. This is a draft for review, not an accepted optimization or a release artifact.**

## Opt-in control

`fastTerrainSampling` defaults to `false`. The English and Vietnamese switch is in Video Settings → Optimizations → Experimental Optimizations. It takes effect through the default terrain shader getter and changes only pipeline selection; its setter does not rebuild terrain or workers, change render distance, resize the framebuffer, or change render scale.

The optional path is eligible only when all of these conditions hold:

- The caller uses the default terrain getter and the compressed terrain vertex format.
- Selection occurs on the render thread.
- Minecraft mipmaps are set to zero and `TextureFilteringMethod.NONE` is selected. In Minecraft 1.21.11, `NONE` is the normal filtering setting stored as legacy value `0`; RGSS and anisotropic filtering use the original pipeline.
- The live block atlas has an open GPU texture/view, base mip zero, and exactly one mip level in both the view and allocation.
- Both base-level GPU texture dimensions are positive powers of two.

The guard reads the actual texture obtained from `TextureAtlas.LOCATION_BLOCKS`. It does not inspect `VRenderSystem.TextureSize`, which WorldRenderer updates after choosing a terrain pipeline. Texture reloads, changes to mip/filter settings, an incompatible atlas or vertex format, and custom shader getters therefore use the original pipeline whenever eligibility is absent.

`setShaderGetter` and the direct/indirect getter APIs are unchanged. A custom getter remains in complete control of its pipeline choice.

## Pipeline ownership and failure behavior

The first eligible enabled draw creates the optional pipeline lazily on the render thread. Both pipelines use the same `PipelineConfigs.TERRAIN`, compressed vertex format, original vertex source, global-buffer setup, descriptors, uniform definitions and push constants. Only the fragment source path differs.

`terrain/terrain_math.fsh` is copied without text changes from the separately tested GPU math candidate. No new UBO, descriptor or shader-layout configuration is introduced.

The optional pipeline remains allocated across ON/OFF changes and temporarily incompatible atlas states. Cleanup is added to the existing `PipelineManager.destroyPipelines()` lifecycle beside cleanup of the original terrain pipelines. A shader-creation runtime/linkage failure is logged once, returns the original pipeline and latches the experimental path off until process restart; it is not retried every frame.

## Evidence and remaining gates

Before this integration, the exact fragment shader passed 42 host validation cases and 42 Mali colour/alpha/depth readback cases in its isolated native harness. These results address the shader cases exercised by that harness. They do not establish game compatibility, performance, image equivalence in arbitrary worlds/resource packs, or whole-frame FPS improvement.

Required next gates remain review of this integration, CI/local build checks, a marked isolated Minecraft smoke test, live ON/OFF and resource-reload checks, representative image comparison, and paired GPU performance measurement on the target device. No acceptance or speedup is claimed here. The existing balanced CPU and native-lifetime checks remain available through `./gradlew build bridgeSelfCheck optimizationCheck`.
