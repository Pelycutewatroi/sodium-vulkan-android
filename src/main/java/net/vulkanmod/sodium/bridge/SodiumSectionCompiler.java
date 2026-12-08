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
 * Opt-in: the path is used only when the game directory contains config/vulkanmod_sodium_mesh.
 * Without that file, VulkanMod's own meshing runs as before.
 *
 * Known gaps: no translucent sorting yet (SortBehavior.OFF), and the level is read from the build
 * thread. Sodium normally snapshots the level on the main thread, so this can race.
 */
public final class SodiumSectionCompiler {
    private static final String FLAG_FILE = "config/vulkanmod_sodium_mesh";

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
        return new File(FLAG_FILE).exists();
    }

    /**
     * Returns null when there is nothing to mesh (no level, or an empty section).
     */
    public static EnumMap<TerrainRenderType, UploadBuffer> compile(ClientLevel level, int chunkX, int chunkY, int chunkZ) {
        if (level == null) {
            return null;
        }

        ClonedChunkSectionCache cache = new ClonedChunkSectionCache(level);
        try {
            ChunkRenderContext renderContext = LevelSlice.prepare(level, SectionPos.of(chunkX, chunkY, chunkZ), cache);
            if (renderContext == null) {
                return null;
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
                return null;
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
