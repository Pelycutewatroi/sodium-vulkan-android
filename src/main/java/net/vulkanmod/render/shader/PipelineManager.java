package net.vulkanmod.render.shader;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.vulkanmod.Initializer;
import net.vulkanmod.render.chunk.build.thread.ThreadBuilderPack;
import net.vulkanmod.render.vertex.CustomVertexFormat;
import net.vulkanmod.render.vertex.TerrainRenderType;
import net.vulkanmod.vulkan.shader.*;

import java.util.function.Function;

public abstract class PipelineManager {
    public static VertexFormat terrainVertexFormat;

    static GraphicsPipeline
            terrainShader, terrainShaderEarlyZ,
            fastBlitPipeline, cloudsPipeline;

    private static Function<TerrainRenderType, GraphicsPipeline> shaderGetter;
    private static GraphicsPipeline terrainMathShader;
    private static boolean terrainMathFailed;

    public static void init() {
        setTerrainVertexFormat(CustomVertexFormat.COMPRESSED_TERRAIN);
        createBasicPipelines();
        setDefaultTerrainShaderGetter();
        ThreadBuilderPack.defaultTerrainBuilderConstructor();
    }

    public static void setDefaultTerrainShaderGetter() {
        setShaderGetter(PipelineManager::getDefaultTerrainShader);
    }

    private static GraphicsPipeline getDefaultTerrainShader(TerrainRenderType renderType) {
        // OFF keeps the existing pipeline without touching atlas state or options.
        if (!Initializer.CONFIG.fastTerrainSampling || terrainMathFailed) return terrainShader;
        if (!RenderSystem.isOnRenderThread()
                || terrainVertexFormat != CustomVertexFormat.COMPRESSED_TERRAIN) return terrainShader;

        var minecraft = Minecraft.getInstance();
        if (minecraft.options.mipmapLevels().get() != 0
                || minecraft.options.textureFiltering().get() != TextureFilteringMethod.NONE) return terrainShader;

        // WorldRenderer selects a pipeline before binding the atlas and updating TextureSize.
        // Inspect the live block-atlas GPU allocation; the previous uniform value can be stale.
        var atlas = minecraft.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS);
        if (!(atlas instanceof TextureAtlas)) return terrainShader;
        var view = atlas.getTextureView();
        if (view == null || view.isClosed() || view.baseMipLevel() != 0 || view.mipLevels() != 1)
            return terrainShader;
        var texture = view.texture();
        if (texture == null || texture.isClosed() || texture.getMipLevels() != 1) return terrainShader;
        if (!isPositivePowerOfTwo(texture.getWidth(0)) || !isPositivePowerOfTwo(texture.getHeight(0)))
            return terrainShader;

        if (terrainMathShader == null) {
            try {
                // Reuse the original vertex shader, descriptors, UBOs and push constants verbatim.
                terrainMathShader = createPipeline("terrain_math", "basic", PipelineConfigs.TERRAIN,
                        CustomVertexFormat.COMPRESSED_TERRAIN, "terrain/terrain_math.fsh");
            } catch (RuntimeException | LinkageError failure) {
                terrainMathFailed = true;
                Initializer.LOGGER.error("Fast Terrain Sampling shader creation failed; using the original "
                        + "terrain shader. The experimental path will not retry until restart.", failure);
                return terrainShader;
            }
        }
        return terrainMathShader;
    }

    private static boolean isPositivePowerOfTwo(int value) {
        return value > 0 && (value & (value - 1)) == 0;
    }

    private static void createBasicPipelines() {
        terrainShader = createPipeline("terrain", "basic", PipelineConfigs.TERRAIN, CustomVertexFormat.COMPRESSED_TERRAIN);
        terrainShaderEarlyZ = createPipeline("terrain_earlyZ", "basic", CustomVertexFormat.COMPRESSED_TERRAIN);
        fastBlitPipeline = createPipeline("blit", "basic/blit", CustomVertexFormat.NONE);
        cloudsPipeline = createPipeline("clouds", "basic/clouds", DefaultVertexFormat.POSITION_COLOR);
    }

    private static GraphicsPipeline createPipeline(String configName, String shaderPath, PipelineConfig config, VertexFormat vertexFormat) {
        return createPipeline(configName, shaderPath, config, vertexFormat,
                "%s.fsh".formatted(config.shaderPaths.get(SpirvCompiler.ShaderKind.FRAGMENT_SHADER)));
    }

    private static GraphicsPipeline createPipeline(String configName, String shaderPath, PipelineConfig config,
                                                   VertexFormat vertexFormat, String fragmentShader) {
        Pipeline.Builder pipelineBuilder = new Pipeline.Builder(vertexFormat, configName);

        final String path = ShaderLoadUtil.resolveShaderPath(shaderPath);

        pipelineBuilder.applyConfig(config);

        pipelineBuilder.setShaderSrc(SpirvCompiler.ShaderKind.VERTEX_SHADER, ShaderLoadUtil.loadShader(path, "%s.vsh".formatted(config.shaderPaths.get(SpirvCompiler.ShaderKind.VERTEX_SHADER))));
        pipelineBuilder.setShaderSrc(SpirvCompiler.ShaderKind.FRAGMENT_SHADER, ShaderLoadUtil.loadShader(path, fragmentShader));

        var pipeline = pipelineBuilder.createGraphicsPipeline();

        for (var buffer : pipeline.getBuffers()) {
            buffer.setUseGlobalBuffer(true);
        }

        return pipeline;
    }

    private static GraphicsPipeline createPipeline(String configName, String shaderPath, VertexFormat vertexFormat) {
        Pipeline.Builder pipelineBuilder = new Pipeline.Builder(vertexFormat, configName);

        final String path = ShaderLoadUtil.resolveShaderPath(shaderPath);
        JsonObject config = ShaderLoadUtil.getJsonConfig(path, configName);
        var pipelineConfig = PipelineConfig.fromJson(configName, config);
        pipelineBuilder.applyConfig(pipelineConfig);

        pipelineBuilder.setShaderSrc(SpirvCompiler.ShaderKind.VERTEX_SHADER, ShaderLoadUtil.loadShader(path, "%s.vsh".formatted(pipelineConfig.shaderPaths.get(SpirvCompiler.ShaderKind.VERTEX_SHADER))));
        pipelineBuilder.setShaderSrc(SpirvCompiler.ShaderKind.FRAGMENT_SHADER, ShaderLoadUtil.loadShader(path, "%s.fsh".formatted(pipelineConfig.shaderPaths.get(SpirvCompiler.ShaderKind.FRAGMENT_SHADER))));

        var pipeline = pipelineBuilder.createGraphicsPipeline();

        for (var buffer : pipeline.getBuffers()) {
            buffer.setUseGlobalBuffer(true);
        }

        return pipeline;
    }

    public static GraphicsPipeline getTerrainShader(TerrainRenderType renderType) {
        return shaderGetter.apply(renderType);
    }

    public static void setShaderGetter(Function<TerrainRenderType, GraphicsPipeline> consumer) {
        shaderGetter = consumer;
    }

    public static void setTerrainVertexFormat(VertexFormat format) {
        terrainVertexFormat = format;
    }

    public static VertexFormat getTerrainVertexFormat() {
        return terrainVertexFormat;
    }

    public static GraphicsPipeline getTerrainDirectShader(RenderType renderType) {
        return terrainShader;
    }

    public static GraphicsPipeline getTerrainIndirectShader(RenderType renderType) {
        return terrainShaderEarlyZ;
    }

    public static GraphicsPipeline getFastBlitPipeline() {
        return fastBlitPipeline;
    }

    public static GraphicsPipeline getCloudsPipeline() {
        return cloudsPipeline;
    }

    public static void destroyPipelines() {
        // Retain the optional pipeline across toggles and retire it with the original pipelines.
        if (terrainMathShader != null) {
            terrainMathShader.cleanUp();
            terrainMathShader = null;
        }
        terrainShaderEarlyZ.cleanUp();
        terrainShader.cleanUp();
        fastBlitPipeline.cleanUp();
        cloudsPipeline.cleanUp();
    }
}
