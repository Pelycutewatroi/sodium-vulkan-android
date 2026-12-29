import net.vulkanmod.render.chunk.buffer.FrameIndirectBuffers;
import java.util.*;

public final class FrameIndirectBuffersCheck {
    static final class FrameManager {
        int current;
        final List<Set<Long>> retired = new ArrayList<>();
        final List<Set<Long>> inFlight = new ArrayList<>();
        FrameManager(int frames) {
            for (int i = 0; i < frames; i++) {
                retired.add(new HashSet<>());
                inFlight.add(new HashSet<>());
            }
        }
    }

    static final class Device {
        long created, destroyed, peak;
        final Set<Long> live = new HashSet<>();
        FrameManager manager;

        Device(int frames) { manager = new FrameManager(frames); }

        Long alloc() {
            long id = ++created;
            require(live.add(id), "duplicate alloc");
            peak = Math.max(peak, live.size());
            return id;
        }

        void retire(Long id) {
            require(live.contains(id), "retire unknown");
            for (Set<Long> queue : manager.retired) require(!queue.contains(id), "retire twice");
            require(manager.retired.get(manager.current).add(id), "retire duplicate");
        }

        void use(int frame, Long id) {
            require(frame == manager.current, "use on wrong current frame");
            require(live.contains(id), "GPU uses a freed allocation");
            manager.inFlight.get(frame).add(id);
        }

        private void freeQueued(int frame) {
            for (long id : manager.retired.get(frame)) {
                for (Set<Long> reads : manager.inFlight) {
                    require(!reads.contains(id), "free before GPU completion");
                }
                require(live.remove(id), "double free");
                destroyed++;
            }
            manager.retired.get(frame).clear();
        }

        void fence(int frame) {
            manager.current = frame;
            manager.inFlight.get(frame).clear();
            freeQueued(frame);
        }

        void waitIdle() {
            for (Set<Long> reads : manager.inFlight) reads.clear();
        }

        void drainAll() {
            for (int frame = 0; frame < manager.retired.size(); frame++) freeQueued(frame);
        }

        void idle() {
            waitIdle();
            drainAll();
        }

        void replaceManager(int frames) {
            for (Set<Long> reads : manager.inFlight) require(reads.isEmpty(), "manager replaced before waitIdle");
            for (Set<Long> queue : manager.retired) require(queue.isEmpty(), "old deferred queue was dropped");
            manager = new FrameManager(frames);
        }
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static Set<Long> resident(FrameIndirectBuffers<Long> pool) {
        Set<Long> ids = new HashSet<>();
        for (int frame = 0; frame < pool.size(); frame++) {
            Long id = pool.peek(frame);
            if (id != null) require(ids.add(id), "two slots share an allocation");
        }
        return ids;
    }

    static void ownershipValid(Device device, FrameIndirectBuffers<Long> pool) {
        for (long id : resident(pool)) {
            require(device.live.contains(id), "slot freed early");
            for (Set<Long> queue : device.manager.retired) require(!queue.contains(id), "retired slot still referenced");
        }
        for (Set<Long> reads : device.manager.inFlight) {
            for (long id : reads) require(device.live.contains(id), "GPU reference freed early");
        }
    }

    static void ownership(int frames, long seed) {
        Device device = new Device(frames);
        FrameIndirectBuffers<Long> pool = new FrameIndirectBuffers<>(frames, true, device::alloc, device::retire);
        require(device.live.size() == frames, "baseline capacity");
        for (int i = 0; i < 2 * frames; i++) {
            int frame = i % frames;
            device.fence(frame);
            require(pool.prepare(frame, false) == null, "direct slot should be empty");
        }
        require(device.live.isEmpty(), "idle retirement didn't converge");
        long saved = 1_000_000L * frames;
        require(pool.prepare(0, true) != null && device.live.size() == frames, "toggle off restores eager slots");
        device.idle();
        Random random = new Random(seed);
        for (int i = 0; i < 20_000; i++) {
            int frame = i % frames;
            device.fence(frame);
            boolean eager = random.nextBoolean();
            Long value = pool.prepare(frame, eager);
            require((value != null) == eager, "prepare mode");
            if (value != null) device.use(frame, value);
            if (random.nextBoolean()) {
                Long id = pool.getOrCreate(frame);
                require(device.live.contains(id) && pool.peek(frame) == id, "lookup");
                require(pool.getOrCreate(frame) == id, "no replacement");
                device.use(frame, id);
            }
            ownershipValid(device, pool);
            if (i % 91 == 0) {
                device.idle();
                pool.resize(frames, eager);
                device.idle();
            }
        }
        device.idle();
        pool.releaseAll();
        pool.releaseAll();
        device.idle();
        require(device.created == device.destroyed && device.live.isEmpty(), "leak");
        System.out.printf("PASS queue=%d seed=%d savedCapacity=%d created=%d destroyed=%d peakSimulatedBytes=%d%n",
                frames, seed, saved, device.created, device.destroyed, device.peak * 1_000_000L);
    }

    // Includes work recorded earlier in this frame before the lazy switch takes effect.
    static void partiallyRetire(Device device, FrameIndirectBuffers<Long> pool, int frame) {
        device.fence(frame);
        Long id = pool.peek(frame);
        require(id != null, "partial retirement needs a resident slot");
        device.use(frame, id);
        require(pool.prepare(frame, false) == null && pool.peek(frame) == null, "slot not released");
        require(device.live.contains(id), "retirement destroyed a buffer immediately");
        require(device.manager.retired.get(frame).contains(id), "retirement not queued on current frame");
        require(device.manager.inFlight.get(frame).contains(id), "test lost prior GPU use");
        require(!resident(pool).isEmpty(), "partial retirement emptied the entire pool");
        ownershipValid(device, pool);
    }

    static void replaceRing(Device device, FrameIndirectBuffers<Long> pool, int frames, boolean eager) {
        require(frames != pool.size(), "ring check must change the actual frame count");
        FrameManager oldManager = device.manager;
        Set<Long> pendingOld = new HashSet<>();
        for (Set<Long> queue : oldManager.retired) pendingOld.addAll(queue);
        Set<Long> residentOld = resident(pool);
        require(!pendingOld.isEmpty() && !residentOld.isEmpty(), "resize must include queued and resident old buffers");

        // Renderer.recreateSwapChain order: GPU idle, drain old manager, install
        // new manager, and only then execute WorldRenderer's resize callback.
        long destroyedBeforeWait = device.destroyed;
        device.waitIdle();
        require(device.destroyed == destroyedBeforeWait, "waitIdle unexpectedly destroyed allocations");
        device.drainAll();
        for (long id : pendingOld) require(!device.live.contains(id), "old queue was not drained");
        for (long id : residentOld) require(device.live.contains(id), "resident allocation freed with old queue");
        device.replaceManager(frames);
        require(device.manager != oldManager && device.manager.current == 0, "new manager did not reset frame zero");
        require(device.manager.retired.size() == frames, "new manager ring size");

        long createdBeforeResize = device.created;
        pool.resize(frames, eager);
        require(pool.size() == frames, "pool ring size");
        require(device.created - createdBeforeResize == (eager ? frames : 0), "resize allocation policy");
        require(device.manager.retired.get(0).equals(residentOld), "old resident slots were not retired into new manager");
        for (int frame = 1; frame < frames; frame++) {
            require(device.manager.retired.get(frame).isEmpty(), "resize used a stale old frame index");
        }
        for (long id : residentOld) require(device.live.contains(id), "resize freed a resident before new queue drain");
        require(resident(pool).size() == (eager ? frames : 0), "resized slot occupancy");
        ownershipValid(device, pool);

        device.fence(0);
        for (long id : residentOld) require(!device.live.contains(id), "old resident survived new queue drain");
        require(device.live.size() == (eager ? frames : 0), "native ownership after ring replacement");
        ownershipValid(device, pool);
    }

    static void ringChanges(boolean expandEager, boolean shrinkEager) {
        Device device = new Device(2);
        FrameIndirectBuffers<Long> pool = new FrameIndirectBuffers<>(2, true, device::alloc, device::retire);
        for (int frame = 0; frame < 2; frame++) {
            device.fence(frame);
            device.use(frame, pool.prepare(frame, true));
        }
        partiallyRetire(device, pool, 0);
        replaceRing(device, pool, 5, expandEager);

        if (expandEager) {
            for (int frame = 0; frame < 5; frame++) {
                device.fence(frame);
                device.use(frame, pool.prepare(frame, true));
            }
            partiallyRetire(device, pool, 2);
        } else {
            // Lazy pool: direct setup, followed by late indirect work in two slots.
            for (int frame : new int[]{1, 4}) {
                device.fence(frame);
                require(pool.prepare(frame, false) == null, "idle frame eagerly allocated");
                device.use(frame, pool.getOrCreate(frame));
            }
            partiallyRetire(device, pool, 1);
        }
        replaceRing(device, pool, 2, shrinkEager);

        for (int frame = 0; frame < 2; frame++) {
            device.fence(frame);
            Long id = pool.prepare(frame, shrinkEager);
            if (id != null) device.use(frame, id);
        }
        if (!shrinkEager) device.use(1, pool.getOrCreate(1));
        ownershipValid(device, pool);

        // Shutdown waits for all GPU work before retiring the remaining slots.
        device.waitIdle();
        pool.releaseAll();
        pool.releaseAll();
        device.drainAll();
        require(resident(pool).isEmpty() && device.live.isEmpty(), "ring transition shutdown leak");
        require(device.created == device.destroyed, "ring transition allocation imbalance");
        System.out.printf("PASS ring=2->5->2 expand=%s shrink=%s partialRetirement=true created=%d destroyed=%d%n",
                expandEager ? "active" : "idle", shrinkEager ? "active" : "idle",
                device.created, device.destroyed);
    }

    static void failures() {
        Device device = new Device(5);
        final int[] calls = {0};
        try {
            new FrameIndirectBuffers<>(5, true, () -> {
                if (++calls[0] == 3) throw new IllegalStateException("simulated OOM");
                return device.alloc();
            }, device::retire);
            throw new AssertionError("missing failure");
        } catch (IllegalStateException expected) {
            device.idle();
            require(device.live.isEmpty(), "partial constructor leak");
        }
        FrameIndirectBuffers<Long> pool = new FrameIndirectBuffers<>(5, false, device::alloc, device::retire);
        require(device.live.isEmpty(), "lazy startup");
        pool.getOrCreate(0);
        pool.releaseAll();
        device.idle();
        require(device.live.isEmpty() && device.created == device.destroyed, "lazy shutdown");
        System.out.println("PASS startup failure and lazy shutdown");
    }

    public static void main(String[] args) {
        for (int frames = 2; frames <= 5; frames++) {
            for (long seed : new long[]{1, 41, 999}) ownership(frames, seed);
        }
        for (boolean expand : new boolean[]{true, false}) {
            for (boolean shrink : new boolean[]{true, false}) ringChanges(expand, shrink);
        }
        failures();
    }
}
