"""Compile production Buffer and selected MemoryManager bodies with a fake VMA driver.

LWJGL pointer containers and mapped host storage use the real native allocator.
No Vulkan instance, device, or Android bridge is touched.
"""
from pathlib import Path
import subprocess
import sys

out = Path(sys.argv[1]) / "src"
revision = sys.argv[2]

def read_source(relative):
    if revision:
        return subprocess.check_output(["git", "show", revision + ":" + relative], text=True)
    return Path(relative).read_text()

def method(source, signature, optional=False):
    start = source.find(signature)
    if start < 0:
        if optional:
            return ""
        raise ValueError("Production method missing: " + signature)
    brace = source.index("{", start)
    depth = 1
    end = brace + 1
    while depth:
        if source[end] == "{":
            depth += 1
        elif source[end] == "}":
            depth -= 1
        end += 1
    return source[start:end]

def write(relative, content):
    path = out / relative
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content)

manager = read_source("src/main/java/net/vulkanmod/vulkan/memory/MemoryManager.java")
selected = [
    method(manager, "public synchronized void createBuffer(Buffer buffer, long size, int usage, int properties)"),
    method(manager, "public PointerBuffer Map(long allocation)"),
    method(manager, "public synchronized void freeBuffer(Buffer buffer)", optional=True),
    method(manager, "private static void freeBuffer(Buffer.BufferInfo bufferInfo)"),
    method(manager, "public synchronized void addToFreeable(Buffer buffer)"),
    method(manager, "private void freeBuffers(int frame)"),
    method(manager, "private void checkBuffer(Buffer.BufferInfo bufferInfo)"),
]
write("net/vulkanmod/vulkan/memory/buffer/Buffer.java", read_source("src/main/java/net/vulkanmod/vulkan/memory/buffer/Buffer.java"))
write("net/vulkanmod/vulkan/memory/MemoryManager.java", r"""
package net.vulkanmod.vulkan.memory;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.*;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import net.vulkanmod.vulkan.memory.buffer.Buffer;
import net.vulkanmod.vulkan.util.VkResult;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class MemoryManager {
    private static final long ALLOCATOR = 1;
    private static final boolean DEBUG = false;
    private static final MemoryManager INSTANCE = new MemoryManager();
    private static final Map<Long, Buffer> buffers = new HashMap<>();
    private static long nativeMemory, deviceMemory;
    private final int currentFrame = 0;
    @SuppressWarnings("unchecked")
    private final List<Buffer.BufferInfo>[] freeableBuffers = new List[]{new ArrayList<>()};
    @SuppressWarnings("unchecked")
    private final List<StackTraceElement[]>[] stackTraces = new List[]{new ArrayList<>()};

    // Driver fixture. The methods appended below this fixture are production bodies.
    private static final Map<Long, ByteBuffer> nativeAllocations = new HashMap<>();
    private static final Map<Long, Long> bufferAllocations = new HashMap<>();
    private static final Map<Long, Integer> destroyCounts = new HashMap<>();
    private static long nextId;
    public static int nextMapResult = VK_SUCCESS;
    public static RuntimeException nextMapFailure, nextCreateFailure, nextDestroyFailure;
    public static MemoryManager getInstance() { return INSTANCE; }
    public static long nativeBytes() { return nativeMemory; }
    public static long deviceBytes() { return deviceMemory; }
    public static int nativeCount() { return nativeAllocations.size(); }
    public static int trackedCount() { return buffers.size(); }
    public int retiredCount() { return freeableBuffers[0].size(); }
    public static int destroyed(long id) { return destroyCounts.getOrDefault(id, 0); }
    public static long lastId() { return nextId; }
    public void drain() { freeBuffers(0); }

    public void createBuffer(long size, int usage, int properties, LongBuffer pBuffer, PointerBuffer pAllocation) {
        if (nextCreateFailure != null) {
            RuntimeException failure = nextCreateFailure;
            nextCreateFailure = null;
            throw failure;
        }
        long id = ++nextId;
        long allocation = id + 1000;
        nativeAllocations.put(allocation, MemoryUtil.memAlloc(Math.toIntExact(size)));
        bufferAllocations.put(id, allocation);
        pBuffer.put(0, id);
        pAllocation.put(0, allocation);
    }
    private static int vmaMapMemory(long allocator, long allocation, PointerBuffer data) {
        if (nextMapFailure != null) {
            RuntimeException failure = nextMapFailure;
            nextMapFailure = null;
            throw failure;
        }
        int result = nextMapResult;
        nextMapResult = VK_SUCCESS;
        if (result != VK_SUCCESS) {
            data.put(0, 0L);
            return result;
        }
        ByteBuffer storage = nativeAllocations.get(allocation);
        if (storage == null) throw new AssertionError("mapping unknown allocation");
        data.put(0, MemoryUtil.memAddress(storage));
        return VK_SUCCESS;
    }
    private static void vmaDestroyBuffer(long allocator, long id, long allocation) {
        if (nextDestroyFailure != null) {
            RuntimeException failure = nextDestroyFailure;
            nextDestroyFailure = null;
            throw failure;
        }
        Long expected = bufferAllocations.remove(id);
        if (expected == null || expected != allocation) throw new AssertionError("double or mismatched native destroy");
        ByteBuffer storage = nativeAllocations.remove(allocation);
        if (storage == null) throw new AssertionError("unknown native allocation");
        MemoryUtil.memFree(storage);
        destroyCounts.merge(id, 1, Integer::sum);
    }
    // Used solely to clean up the artificial destroy-throws fixture after checking suppression.
    public static void recoverInjectedDestroyFailure() {
        for (ByteBuffer storage : nativeAllocations.values()) MemoryUtil.memFree(storage);
        nativeAllocations.clear();
        bufferAllocations.clear();
        buffers.clear();
        nativeMemory = deviceMemory = 0;
    }
""" + "\n\n".join(selected) + "\n}\n")
write("net/vulkanmod/vulkan/memory/MemoryType.java", r"""
package net.vulkanmod.vulkan.memory;
import java.nio.ByteBuffer;
import net.vulkanmod.vulkan.memory.buffer.Buffer;
import static org.lwjgl.vulkan.VK10.*;
public final class MemoryType {
    public enum Type { DEVICE_LOCAL, HOST_LOCAL }
    private final boolean mapped;
    private final Type type;
    public MemoryType(boolean mapped, Type type) { this.mapped = mapped; this.type = type; }
    public void createBuffer(Buffer buffer, long size) {
        MemoryManager.getInstance().createBuffer(buffer, size, 0,
                type == Type.DEVICE_LOCAL ? VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT : 0);
    }
    public boolean mappable() { return mapped; }
    public Type getType() { return type; }
    public void copyToBuffer(Buffer buffer, ByteBuffer bytes, long size, long src, long dst) {
        throw new AssertionError("copy is outside this ownership check");
    }
}
""")
write("net/vulkanmod/vulkan/Vulkan.java", r"""
package net.vulkanmod.vulkan;
import org.lwjgl.system.MemoryStack;
public final class Vulkan {
    public static final class Debug {
        public static RuntimeException nextFailure;
        public static void setDebugLabel(MemoryStack stack, int type, long id, String name) {
            if (nextFailure != null) {
                RuntimeException failure = nextFailure;
                nextFailure = null;
                throw failure;
            }
        }
    }
}
""")
write("net/vulkanmod/vulkan/util/VkResult.java", r"""
package net.vulkanmod.vulkan.util;
public final class VkResult {
    public static String decode(int result) { return result == -5 ? "VK_ERROR_MEMORY_MAP_FAILED" : "VK_RESULT_" + result; }
}
""")
write("org/lwjgl/vulkan/VK10.java", r"""
package org.lwjgl.vulkan;
public final class VK10 {
    public static final long VK_NULL_HANDLE = 0L;
    public static final int VK_SUCCESS = 0, VK_ERROR_MEMORY_MAP_FAILED = -5,
            VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT = 1, VK_OBJECT_TYPE_BUFFER = 9;
}
""")
write("MappedBufferCheck.java", Path("tools/mapped-buffer-check/MappedBufferCheck.java").read_text())
