import java.util.HashMap;
import java.util.Map;
import net.vulkanmod.vulkan.Vulkan;
import net.vulkanmod.vulkan.memory.MemoryManager;
import net.vulkanmod.vulkan.memory.MemoryType;
import net.vulkanmod.vulkan.memory.buffer.Buffer;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import static org.lwjgl.vulkan.VK10.*;

/** Native pointer ownership and production buffer bookkeeping; no Vulkan device. */
public final class MappedBufferCheck {
    private static final MemoryManager manager = MemoryManager.getInstance();
    private static final MemoryType host = new MemoryType(true, MemoryType.Type.HOST_LOCAL);
    private static final MemoryType deviceMapped = new MemoryType(true, MemoryType.Type.DEVICE_LOCAL);
    private static Map<Long, Long> baseline;

    private static final class PositionedBuffer extends Buffer {
        PositionedBuffer() { super(null, 0, host); }
        void setPosition(long used, long offset) { this.usedBytes = used; this.offset = offset; }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static RuntimeException failure(Runnable operation) {
        try {
            operation.run();
        } catch (RuntimeException expected) {
            return expected;
        }
        throw new AssertionError("operation should have failed");
    }

    private static Map<Long, Long> nativeAllocations() {
        Map<Long, Long> result = new HashMap<>();
        MemoryUtil.memReport((address, size, threadId, threadName, trace) -> result.put(address, size));
        return result;
    }

    private static void state(int live, int retired, long hostBytes, long deviceBytes) {
        require(MemoryManager.nativeCount() == live, "native object count");
        require(MemoryManager.trackedCount() == live, "registered object count");
        require(manager.retiredCount() == retired, "deferred object count");
        require(MemoryManager.nativeBytes() == hostBytes, "host byte accounting");
        require(MemoryManager.deviceBytes() == deviceBytes, "device byte accounting");
    }

    private static void balanced(String label) {
        state(0, 0, 0, 0);
        Map<Long, Long> current = nativeAllocations();
        require(current.equals(baseline), label + ": native allocator imbalance; baseline="
                + baseline.size() + " allocations, current=" + current.size());
    }

    private static void empty(Buffer buffer) {
        require(buffer.getId() == VK_NULL_HANDLE && buffer.getAllocation() == VK_NULL_HANDLE
                && buffer.getDataPtr() == 0 && buffer.getBufferSize() == 0, "failed buffer still has an owned handle");
    }

    private static Buffer create(MemoryType type, long size) {
        Buffer buffer = new Buffer(null, 0, type);
        buffer.createBuffer(size);
        return buffer;
    }

    private static void warmup() {
        try (MemoryStack stack = MemoryStack.stackPush()) { stack.mallocPointer(1); }
        Buffer buffer = create(host, 64);
        buffer.scheduleFree();
        manager.drain();
        PointerBuffer probe = MemoryUtil.memAllocPointer(1);
        require(nativeAllocations().containsKey(MemoryUtil.memAddress(probe)),
                "LWJGL debug allocator must track real pointer allocations");
        MemoryUtil.memFree(probe);
        baseline = nativeAllocations();
        state(0, 0, 0, 0);
    }

    private static void pointerLeak() {
        for (int i = 0; i < 256; i++) {
            Buffer buffer = create(host, 64);
            // The pointer container has gone away, but its pointee must remain valid.
            MemoryUtil.memPutLong(buffer.getDataPtr(), 0x4c574a474c000000L + i);
            require(MemoryUtil.memGetLong(buffer.getDataPtr()) == 0x4c574a474c000000L + i,
                    "freeing pointer container invalidated mapped storage");
            buffer.scheduleFree();
            manager.drain();
        }
        balanced("repeated successful mapping");
        System.out.println("PASS 256 successful map/create/free cycles: no native pointer leak");
    }

    private static void publicMapOwnership() {
        Buffer buffer = create(host, 64);
        Map<Long, Long> before = nativeAllocations();
        PointerBuffer pointer = manager.Map(buffer.getAllocation());
        require(nativeAllocations().containsKey(MemoryUtil.memAddress(pointer)), "Map caller must own pointer container");
        require(pointer.get(0) == buffer.getDataPtr(), "Map address changed");
        MemoryUtil.memFree(pointer);
        require(nativeAllocations().equals(before), "caller free did not release pointer container");

        MemoryManager.nextMapResult = VK_ERROR_MEMORY_MAP_FAILED;
        RuntimeException error = failure(() -> manager.Map(buffer.getAllocation()));
        require(error.getMessage().contains("VK_ERROR_MEMORY_MAP_FAILED"), "map result was not decoded");
        require(nativeAllocations().equals(before), "failed Map leaked pointer container or freed caller allocation");
        state(1, 0, 64, 0);
        buffer.scheduleFree();
        manager.drain();
        balanced("public Map ownership");
        System.out.println("PASS public Map signature and caller-owned container, including failure");
    }

    private static void failedMapping() {
        for (MemoryType type : new MemoryType[]{host, deviceMapped}) {
            Buffer buffer = new Buffer(null, 0, type);
            MemoryManager.nextMapResult = VK_ERROR_MEMORY_MAP_FAILED;
            RuntimeException error = failure(() -> buffer.createBuffer(96));
            require(error.getMessage().contains("VK_ERROR_MEMORY_MAP_FAILED"), "mapping failure was ignored");
            long failedId = MemoryManager.lastId();
            empty(buffer);
            require(MemoryManager.destroyed(failedId) == 1, "failed new native buffer was not destroyed exactly once");
            buffer.scheduleFree();
            manager.addToFreeable(buffer);
            manager.drain();
            balanced("failed mapping " + type.getType());
        }
        RuntimeException primary = new IllegalStateException("injected map invocation failure");
        MemoryManager.nextMapFailure = primary;
        Buffer buffer = new Buffer(null, 0, host);
        require(failure(() -> buffer.createBuffer(96)) == primary, "map exception identity was lost");
        empty(buffer);
        balanced("thrown map invocation");
        System.out.println("PASS map error/exception cleanup and host/device byte counters");
    }

    private static void resizing() {
        PositionedBuffer buffer = new PositionedBuffer();
        buffer.createBuffer(64);
        buffer.setPosition(11, 7);
        long oldId = buffer.getId();
        long oldPointer = buffer.getDataPtr();
        MemoryUtil.memPutLong(oldPointer, 42);
        buffer.resizeBuffer(128);
        require(buffer.getUsedBytes() == 11 && buffer.getOffset() == 7, "successful resize changed copy offsets");
        require(buffer.getId() != oldId && MemoryManager.destroyed(oldId) == 0, "old allocation was freed before retirement");
        require(MemoryUtil.memGetLong(oldPointer) == 42, "pending old allocation became invalid");
        state(2, 1, 192, 0);
        manager.drain();
        state(1, 0, 128, 0);
        buffer.scheduleFree();
        manager.drain();
        balanced("successful resize");

        for (boolean failCreate : new boolean[]{false, true}) {
            Buffer failed = create(host, 64);
            long priorId = failed.getId();
            long priorPointer = failed.getDataPtr();
            MemoryUtil.memPutLong(priorPointer, 123);
            RuntimeException createError = new IllegalStateException("injected create failure");
            if (failCreate) MemoryManager.nextCreateFailure = createError;
            else MemoryManager.nextMapResult = VK_ERROR_MEMORY_MAP_FAILED;
            RuntimeException error = failure(() -> failed.resizeBuffer(128));
            if (failCreate) require(error == createError, "create exception identity was lost");
            else require(MemoryManager.destroyed(MemoryManager.lastId()) == 1, "new failed resize allocation not freed");
            empty(failed);
            state(1, 1, 64, 0);
            require(MemoryManager.destroyed(priorId) == 0 && MemoryUtil.memGetLong(priorPointer) == 123,
                    "resize failure destroyed the old in-flight allocation");
            failed.scheduleFree();
            manager.addToFreeable(failed);
            require(manager.retiredCount() == 1, "failed resize queued old/new allocation twice");
            manager.drain();
            require(MemoryManager.destroyed(priorId) == 1, "old resize allocation not freed exactly once");
            balanced("failed resize " + (failCreate ? "create" : "map"));
        }
        System.out.println("PASS successful resize offsets and failed resize retirement ownership");
    }

    private static void otherFailures() {
        Buffer buffer = new Buffer(null, 0, host);
        RuntimeException createError = new IllegalStateException("injected first create failure");
        MemoryManager.nextCreateFailure = createError;
        require(failure(() -> buffer.createBuffer(32)) == createError, "new create exception identity");
        empty(buffer);
        buffer.scheduleFree();
        balanced("new create failure");

        Buffer labelled = new Buffer("label", 0, host);
        RuntimeException labelError = new IllegalStateException("injected label failure");
        Vulkan.Debug.nextFailure = labelError;
        require(failure(() -> labelled.createBuffer(32)) == labelError, "debug label exception identity");
        empty(labelled);
        balanced("post-create label failure");

        MemoryManager.nextMapResult = VK_ERROR_MEMORY_MAP_FAILED;
        Buffer unmapped = create(new MemoryType(false, MemoryType.Type.DEVICE_LOCAL), 32);
        require(unmapped.getDataPtr() == 0 && MemoryManager.nextMapResult == VK_ERROR_MEMORY_MAP_FAILED,
                "nonmappable buffer attempted mapping");
        MemoryManager.nextMapResult = VK_SUCCESS;
        state(1, 0, 0, 32);
        unmapped.scheduleFree();
        manager.drain();
        balanced("nonmappable buffer");

        RuntimeException primary = new IllegalStateException("primary map failure");
        RuntimeException secondary = new IllegalStateException("injected native destroy failure");
        MemoryManager.nextMapFailure = primary;
        MemoryManager.nextDestroyFailure = secondary;
        Buffer failed = new Buffer(null, 0, host);
        RuntimeException actual = failure(() -> failed.createBuffer(32));
        require(actual == primary && actual.getSuppressed().length == 1
                && actual.getSuppressed()[0] == secondary, "cleanup masked the original failure");
        // A real VMA destroy returns void. This injected Java failure tests suppression only.
        MemoryManager.recoverInjectedDestroyFailure();
        balanced("suppressed artificial cleanup failure");
        System.out.println("PASS new-create/label failures, nonmappable buffers, original exception preservation");
    }

    public static void main(String[] args) {
        warmup();
        String mode = args.length == 0 ? "all" : args[0];
        switch (mode) {
            case "leak" -> pointerLeak();
            case "map-failure" -> failedMapping();
            case "all" -> {
                pointerLeak();
                publicMapOwnership();
                failedMapping();
                resizing();
                otherFailures();
            }
            default -> throw new IllegalArgumentException("Unknown check: " + mode);
        }
        balanced("final");
        System.out.println("PASS production method ownership checks with real LWJGL native pointer accounting");
    }
}
