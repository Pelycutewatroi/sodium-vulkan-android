package net.vulkanmod.render.chunk.build.task;

import net.vulkanmod.render.chunk.RenderSection;
import net.vulkanmod.render.chunk.WorldRenderer;
import net.vulkanmod.render.chunk.build.UploadBuffer;
import net.vulkanmod.render.chunk.build.thread.BuilderResources;
import net.vulkanmod.render.chunk.build.thread.ThreadBuilderPack;
import net.vulkanmod.render.vertex.QuadSorter;
import net.vulkanmod.render.vertex.TerrainBuilder;
import net.vulkanmod.render.vertex.TerrainRenderType;
import org.joml.Vector3d;

public class SortTransparencyTask extends ChunkTask {
    private final CompiledSection source;

    public SortTransparencyTask(RenderSection renderSection, Vector3d cameraPos) {
        super(renderSection, cameraPos);
        this.source = adaptive ? renderSection.getCompiledSection() : null;
    }

    public String name() {
        return "rend_chk_sort";
    }

    public Result runTask(BuilderResources context) {
        ThreadBuilderPack builderPack = context.builderPack;

        if (this.cancelled.get()) {
            return Result.CANCELLED;
        }

        Vector3d cameraPos = adaptive ? this.cameraPos : WorldRenderer.getCameraPos();
        float x = (float) cameraPos.x;
        float y = (float) cameraPos.y;
        float z = (float) cameraPos.z;

        CompiledSection compiledSection = adaptive ? source : this.section.getCompiledSection();
        QuadSorter.SortState transparencyState = compiledSection.transparencyState;

        if (transparencyState == null) {
            return Result.CANCELLED;
        }

        TerrainBuilder bufferBuilder = builderPack.builder(TerrainRenderType.TRANSLUCENT);
        bufferBuilder.begin();
        bufferBuilder.restoreSortState(transparencyState);

        bufferBuilder.setupQuadSorting(x - (float)(adaptive ? originX : section.xOffset()),
                y - (float)(adaptive ? originY : section.yOffset()), z - (float)(adaptive ? originZ : section.zOffset()));
        TerrainBuilder.DrawState drawState = bufferBuilder.endDrawing();

        CompileResult compileResult = new CompileResult(this.section, false);
        UploadBuffer uploadBuffer = new UploadBuffer(bufferBuilder, drawState);
        compileResult.renderedLayers.put(TerrainRenderType.TRANSLUCENT, uploadBuffer);

        bufferBuilder.reset();

        if (this.cancelled.get()) {
            compileResult.renderedLayers.values().forEach(UploadBuffer::release);
            return Result.CANCELLED;
        }

        if (adaptive) compileResult.sortSource = compiledSection;
        taskDispatcher.scheduleSectionUpdate(compileResult, this);
        return Result.SUCCESSFUL;
    }
}
