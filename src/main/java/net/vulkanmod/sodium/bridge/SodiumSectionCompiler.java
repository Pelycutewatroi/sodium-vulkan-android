package net.vulkanmod.sodium.bridge;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.vulkanmod.render.chunk.build.UploadBuffer;
import net.vulkanmod.render.vertex.TerrainRenderType;
import net.vulkanmod.sodium.client.render.chunk.RenderSection;
import net.vulkanmod.sodium.client.render.chunk.compile.ChunkBuildContext;
import net.vulkanmod.sodium.client.render.chunk.compile.ChunkBuildOutput;
import net.vulkanmod.sodium.client.render.chunk.compile.tasks.ChunkBuilderMeshingTask;
import net.vulkanmod.sodium.client.render.chunk.region.RenderRegion;
import net.vulkanmod.sodium.client.render.chunk.vertex.format.ChunkMeshFormats;
import net.vulkanmod.sodium.client.util.task.CancellationToken;
import net.vulkanmod.sodium.client.world.LevelSlice;
import net.vulkanmod.sodium.client.world.cloned.ChunkRenderContext;
import net.vulkanmod.sodium.client.world.cloned.ClonedChunkSectionCache;
import org.joml.Vector3d;

import java.io.File;
import java.util.EnumMap;

/**
 * Meshes one chunk section with Sodium's CPU pipeline and returns VulkanMod upload buffers.
 *
 * On by default. Create config/vulkanmod_sodium_mesh_off in the game directory to opt out.
 * If a build fails, that section falls back to VulkanMod's meshing.
 *
 * Known gaps: no translucent sorting yet (SortBehavior.OFF), and the level is read from the build
 * thread. Sodium normally snapshots the level on the main thread, so this can race.
 */
public final class SodiumSectionCompiler {
    /** Create this file in the game directory to turn Sodium meshing off. */
    private static final String OPT_OUT_FILE = "config/vulkanmod_sodium_mesh_off";

    private static final ThreadLocal<BuildHolder> BUILD = new ThreadLocal<>();

    private static final CancellationToken NEVER_CANCELLED = new CancellationToken() {
        @Override
        public boolean isCancelled() {
            return false;
        }

        @Override
        public void setCancelled() {
        }
    };

    private SodiumSectionCompiler() {
    }

    private record BuildHolder(ClientLevel level, ChunkBuildContext context) {
    }

    public static boolean enabled() {
        return !new File(OPT_OUT_FILE).exists();
    }

    private static final java.util.concurrent.atomic.AtomicInteger FAILURES = new java.util.concurrent.atomic.AtomicInteger();

    /** Logs the first few failures with stack traces, then stays quiet. */
    public static void reportFailure(Throwable t) {
        if (FAILURES.incrementAndGet() <= 5) {
            System.err.println("[VulkanMod] Sodium meshing failed, using VulkanMod meshing for this section:");
            t.printStackTrace();
        }
    }

    /** Drops this thread's build context, e.g. after a failed build. */
    public static void reset() {
        BUILD.remove();
    }

    /**
     * Returns an empty map when there is nothing to mesh (no level, or an empty section).
     * Throws on failure so the caller can fall back to VulkanMod's own meshing.
     */
    public static EnumMap<TerrainRenderType, UploadBuffer> compile(ClientLevel level, int chunkX, int chunkY, int chunkZ) {
        if (level == null) {
            return new EnumMap<>(TerrainRenderType.class);
        }

        ClonedChunkSectionCache cache = new ClonedChunkSectionCache(level);
        try {
            ChunkRenderContext renderContext = LevelSlice.prepare(level, SectionPos.of(chunkX, chunkY, chunkZ), cache);
            if (renderContext == null) {
                return new EnumMap<>(TerrainRenderType.class);
            }

            RenderRegion region = new RenderRegion(
                    chunkX >> RenderRegion.REGION_WIDTH_SH,
                    chunkY >> RenderRegion.REGION_HEIGHT_SH,
                    chunkZ >> RenderRegion.REGION_LENGTH_SH);
            RenderSection section = new RenderSection(region, chunkX, chunkY, chunkZ);

            ChunkBuildContext buildContext = contextFor(level);
            ChunkBuilderMeshingTask task = new ChunkBuilderMeshingTask(
                    section, 0, new Vector3d(), renderContext, net.vulkanmod.sodium.client.render.chunk.translucent_sorting.SortBehavior.OFF, false);
            ChunkBuildOutput output = task.execute(buildContext, NEVER_CANCELLED);
            if (output == null) {
                return new EnumMap<>(TerrainRenderType.class);
            }

            EnumMap<TerrainRenderType, UploadBuffer> uploads = SodiumMeshBridge.toUploads(output);
            output.destroy();
            return uploads;
        } finally {
            cache.cleanup();
        }
    }

    /** One build context per worker thread, rebuilt when the level changes. */
    private static ChunkBuildContext contextFor(ClientLevel level) {
        BuildHolder holder = BUILD.get();
        if (holder == null || holder.level() != level) {
            holder = new BuildHolder(level, new ChunkBuildContext(level, ChunkMeshFormats.COMPACT));
            BUILD.set(holder);
        }
        return holder.context();
    }
}
