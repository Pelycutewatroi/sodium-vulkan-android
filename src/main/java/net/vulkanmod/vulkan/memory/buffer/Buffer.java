package net.vulkanmod.vulkan.memory.buffer;

import net.vulkanmod.vulkan.Vulkan;
import net.vulkanmod.vulkan.memory.MemoryManager;
import net.vulkanmod.vulkan.memory.MemoryType;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;
import static org.lwjgl.vulkan.VK10.VK_OBJECT_TYPE_BUFFER;

public class Buffer {
    public final String name;
    public final MemoryType type;
    public final int usage;

    protected long id;
    protected long allocation;

    protected long bufferSize;
    protected long usedBytes;
    protected long offset;

    protected long dataPtr;

    public Buffer(String name, int usage, MemoryType type) {
        this.name = name;
        this.usage = usage;
        this.type = type;
    }

    public void createBuffer(long bufferSize) {
        this.type.createBuffer(this, bufferSize);

        try {
            if (this.name != null) {
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    Vulkan.Debug.setDebugLabel(stack, VK_OBJECT_TYPE_BUFFER, this.id, this.name);
                }
            }

            if (this.type.mappable()) {
                PointerBuffer mapped = MemoryManager.getInstance().Map(this.allocation);
                try {
                    this.dataPtr = mapped.get(0);
                } finally {
                    MemoryUtil.memFree(mapped);
                }
            }
        } catch (RuntimeException | Error failure) {
            // No command can refer to this new allocation yet. Destroy it now so
            // failed constructors do not strand a registered native allocation.
            try {
                MemoryManager.getInstance().freeBuffer(this);
            } catch (RuntimeException | Error cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            clearBufferHandle();
            throw failure;
        }
    }

    public void resizeBuffer(long newSize) {
        MemoryManager.getInstance().addToFreeable(this);
        // The old handle is already owned by the deferred-free queue. A failed
        // replacement must not leave it on this object for cleanup to queue twice.
        clearBufferHandle();
        this.createBuffer(newSize);
    }

    private void clearBufferHandle() {
        this.id = VK_NULL_HANDLE;
        this.allocation = VK_NULL_HANDLE;
        this.dataPtr = 0L;
        this.bufferSize = 0L;
    }

    public void copyBuffer(ByteBuffer byteBuffer, int size) {
        if (size > this.bufferSize - this.usedBytes) {
            resizeBuffer((this.bufferSize + size) * 2);
        }

        this.type.copyToBuffer(this, byteBuffer, size, 0, this.usedBytes);
        this.offset = this.usedBytes;
        this.usedBytes += size;
    }

    public void copyBuffer(ByteBuffer byteBuffer, int size, int dstOffset) {
        if (size > this.bufferSize - dstOffset) {
            resizeBuffer((this.bufferSize + size) * 2);
        }

        this.type.copyToBuffer(this, byteBuffer, size, 0, dstOffset);
        this.offset = dstOffset;
        this.usedBytes = dstOffset + size;
    }

    public void scheduleFree() {
        MemoryManager.getInstance().addToFreeable(this);
    }

    public void reset() {
        usedBytes = 0;
    }

    public long getAllocation() {
        return allocation;
    }

    public long getUsedBytes() {
        return usedBytes;
    }

    public long getOffset() {
        return offset;
    }

    public long getId() {
        return id;
    }

    public long getBufferSize() {
        return bufferSize;
    }

    public long getDataPtr() {
        return dataPtr;
    }

    public void setBufferSize(long size) {
        this.bufferSize = size;
    }

    public void setId(long id) {
        this.id = id;
    }

    public void setAllocation(long allocation) {
        this.allocation = allocation;
    }

    public BufferInfo getBufferInfo() {
        return new BufferInfo(this.id, this.allocation, this.bufferSize, this.type.getType());
    }

    public record BufferInfo(long id, long allocation, long bufferSize, MemoryType.Type type) {
    }
}
