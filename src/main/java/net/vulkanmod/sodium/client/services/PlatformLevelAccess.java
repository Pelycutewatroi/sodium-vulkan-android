package net.vulkanmod.sodium.client.services;

import net.vulkanmod.sodium.client.world.SodiumAuxiliaryLightManager;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/**
 * Fabric-only replacement for Sodium's loader service. The original loaded an implementation through
 * ServiceLoader. VulkanMod Android targets Fabric only, so this is a direct singleton.
 *
 * Known gap: block entity render data returns null. The original read it through a Fabric renderer
 * API hook that is not wired into this build yet.
 */
public final class PlatformLevelAccess {
    public static final PlatformLevelAccess INSTANCE = new PlatformLevelAccess();

    private PlatformLevelAccess() {
    }

    public static PlatformLevelAccess getInstance() {
        return INSTANCE;
    }

    public @Nullable Object getBlockEntityData(BlockEntity blockEntity) {
        return null;
    }

    public @Nullable SodiumAuxiliaryLightManager getLightManager(LevelChunk chunk, SectionPos pos) {
        return null;
    }
}
