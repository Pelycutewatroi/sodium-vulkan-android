"""Extract production DrawBuffers release/final-free methods into an ownership fixture."""
from pathlib import Path
import subprocess
import sys

relative = "src/main/java/net/vulkanmod/render/chunk/buffer/DrawBuffers.java"
revision = sys.argv[2]
source = subprocess.check_output(["git", "show", revision + ":" + relative], text=True) if revision else Path(relative).read_text()

def method(signature):
    start = source.index(signature)
    end = source.index("{", start) + 1
    depth = 1
    while depth:
        if source[end] == "{":
            depth += 1
        elif source[end] == "}":
            depth -= 1
        end += 1
    return source[start:end]

fixture = r"""
import java.util.*;

final class SectionArea {
    final SectionBufferCheck.Device device;
    private boolean allocated;
    private final Map<Integer, AreaBuffer> vertexBuffers = new HashMap<>();
    private AreaBuffer indexBuffer;
    final UniformBuffer sectionDataBuffer;
    final long drawParamsPtr;

    SectionArea(SectionBufferCheck.Device device) {
        this.device = device;
        this.sectionDataBuffer = new UniformBuffer(device);
        this.drawParamsPtr = device.allocate(SectionBufferCheck.Kind.PARAMETERS);
    }

    void populate(int vertexTypes, boolean indexed) {
        SectionBufferCheck.require(vertexTypes > 0 && cleared(), "invalid fixture repopulation");
        for (int i = 0; i < vertexTypes; i++) vertexBuffers.put(i, new AreaBuffer(device));
        if (indexed) indexBuffer = new AreaBuffer(device);
        allocated = true;
    }

    Set<Long> meshIds() {
        Set<Long> result = new HashSet<>();
        for (AreaBuffer buffer : vertexBuffers.values()) result.add(buffer.id);
        if (indexBuffer != null) result.add(indexBuffer.id);
        return result;
    }

    boolean cleared() { return !allocated && vertexBuffers.isEmpty() && indexBuffer == null; }

    void useAll() {
        device.use(sectionDataBuffer.id);
        for (long id : meshIds()) device.use(id);
    }

    static final class UniformBuffer {
        final SectionBufferCheck.Device device;
        final long id;
        UniformBuffer(SectionBufferCheck.Device device) {
            this.device = device;
            this.id = device.allocate(SectionBufferCheck.Kind.UBO);
        }
        void scheduleFree() { device.retire(id); }
    }

    static final class AreaBuffer {
        final SectionBufferCheck.Device device;
        final long id;
        AreaBuffer(SectionBufferCheck.Device device) {
            this.device = device;
            this.id = device.allocate(SectionBufferCheck.Kind.MESH);
        }
        void freeBuffer() { device.retire(id); }
    }

    static final class DrawParametersBuffer {
        static void freeBuffer(long id) { SectionBufferCheck.Device.freeParameters(id); }
    }

    // Production method bodies follow unchanged.
"""
fixture += method("public void releaseBuffers()") + "\n\n" + method("public void free()") + "\n}\n"
Path(sys.argv[1], "SectionArea.java").write_text(fixture)
