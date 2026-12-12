import java.util.*;

/** Bounded ownership regression. GPU allocation/fence behavior is simulated. */
public final class SectionBufferCheck {
    enum Kind { UBO, MESH, PARAMETERS }

    static final class Device {
        private static long nextId;
        private static final Map<Long, Device> owners = new HashMap<>();
        final Map<Long, Kind> live = new HashMap<>();
        final Set<Long> pending = new HashSet<>();
        final Set<Long> inFlight = new HashSet<>();
        final Map<Long, Integer> retireCounts = new HashMap<>();
        long created, destroyed, gpuDestroyed, parametersDestroyed;

        long allocate(Kind kind) {
            long id = ++nextId;
            require(live.put(id, kind) == null && owners.put(id, this) == null, "duplicate allocation");
            created++;
            return id;
        }

        void use(long id) {
            require(live.containsKey(id) && live.get(id) != Kind.PARAMETERS, "GPU uses unknown or CPU-only storage");
            require(!pending.contains(id), "reusing a retired GPU buffer");
            inFlight.add(id);
        }

        void retire(long id) {
            require(live.containsKey(id) && live.get(id) != Kind.PARAMETERS, "retire unknown or CPU-only storage");
            require(pending.add(id), "buffer retired twice");
            require(retireCounts.merge(id, 1, Integer::sum) == 1, "repeated lifetime retirement");
        }

        static void freeParameters(long id) {
            Device owner = owners.get(id);
            require(owner != null && owner.live.get(id) == Kind.PARAMETERS, "draw parameters freed twice or unknown");
            owner.destroy(id);
        }

        private void destroy(long id) {
            require(!inFlight.contains(id), "native GPU buffer destroyed before its fence");
            Kind kind = live.remove(id);
            require(kind != null && owners.remove(id) == this, "native allocation destroyed twice");
            destroyed++;
            if (kind == Kind.PARAMETERS) parametersDestroyed++;
            else gpuDestroyed++;
        }

        void fence() {
            inFlight.clear();
            for (long id : pending) destroy(id);
            pending.clear();
        }

        void balanced() {
            require(live.isEmpty() && pending.isEmpty() && inFlight.isEmpty(), "native lifetime leak");
            require(created == destroyed, "created/destroyed imbalance");
        }
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void reusable(SectionArea area, Set<Long> oldMeshes, long destroyedBefore) {
        Device device = area.device;
        long ubo = area.sectionDataBuffer.id;
        require(area.cleared(), "release did not clear reusable mesh state");
        require(device.pending.equals(oldMeshes), "release retired wrong mesh set");
        require(device.live.containsKey(ubo) && !device.pending.contains(ubo), "reusable release retired persistent section UBO");
        require(device.retireCounts.getOrDefault(ubo, 0) == 0, "section UBO scheduled during reusable release");
        require(device.live.containsKey(area.drawParamsPtr), "reusable release freed draw parameters");
        require(device.gpuDestroyed == destroyedBefore, "mesh destroyed before fence");
    }

    private static void finalFree(SectionArea area, Set<Long> meshes, long destroyedBefore) {
        Device device = area.device;
        long ubo = area.sectionDataBuffer.id;
        area.free(); // Exactly one final free, as required by the existing draw-parameters ownership.
        require(device.retireCounts.getOrDefault(ubo, 0) == 1,
                "final free must retire section UBO exactly once");
        Set<Long> expected = new HashSet<>(meshes);
        expected.add(ubo);
        require(device.pending.equals(expected), "final free retired wrong GPU buffer set");
        require(area.cleared(), "final free retained mesh state");
        require(device.parametersDestroyed == 1 && !device.live.containsKey(area.drawParamsPtr),
                "final free did not free draw parameters exactly once");
        // DrawParametersBuffer is CPU-only and intentionally freed immediately.
        // Every GPU buffer, including the section UBO, must remain alive until fence.
        require(device.gpuDestroyed == destroyedBefore, "GPU buffer destroyed during final free");
        for (long id : expected) require(device.live.containsKey(id), "scheduled GPU buffer disappeared before fence");
        device.fence();
        device.balanced();
    }

    private static void emptyArea() {
        Device device = new Device();
        SectionArea area = new SectionArea(device);
        require(device.created == 2, "empty area still owns UBO and draw parameters");
        area.releaseBuffers();
        area.releaseBuffers();
        reusable(area, Set.of(), 0);
        finalFree(area, Set.of(), 0);
        System.out.printf("PASS empty area: created=%d destroyed=%d%n", device.created, device.destroyed);
    }

    private static void populatedArea() {
        Device device = new Device();
        SectionArea area = new SectionArea(device);
        area.populate(3, true);
        Set<Long> meshes = area.meshIds();
        require(meshes.size() == 4, "fixture needs vertex and index buffers");
        area.useAll();
        finalFree(area, meshes, 0);
        System.out.printf("PASS populated area: created=%d destroyed=%d%n", device.created, device.destroyed);
    }

    private static void reuseArea() {
        Device device = new Device();
        SectionArea area = new SectionArea(device);
        long originalUbo = area.sectionDataBuffer.id;
        area.populate(2, true);
        Set<Long> firstMeshes = area.meshIds();
        area.useAll();
        area.releaseBuffers();
        area.releaseBuffers();
        area.releaseBuffers();
        reusable(area, firstMeshes, 0);

        // Area reuse can occur while the previous mesh buffers are still queued.
        area.populate(1, false);
        require(area.sectionDataBuffer.id == originalUbo, "reuse replaced the persistent section UBO");
        area.useAll();
        device.fence();
        require(device.live.size() == 3, "old mesh retirement affected the new generation");
        Set<Long> secondMeshes = area.meshIds();
        long freedBefore = device.gpuDestroyed;
        area.releaseBuffers();
        area.releaseBuffers();
        reusable(area, secondMeshes, freedBefore);
        device.fence();
        require(device.live.size() == 2 && device.live.containsKey(originalUbo), "repeated release lost persistent storage");

        area.populate(4, true);
        area.useAll();
        finalFree(area, area.meshIds(), device.gpuDestroyed);
        require(device.retireCounts.get(originalUbo) == 1, "UBO retirement count changed across reuse");
        System.out.printf("PASS repeated release/repopulation: created=%d destroyed=%d%n", device.created, device.destroyed);
    }

    public static void main(String[] args) {
        String mode = args.length == 0 ? "all" : args[0];
        if (mode.equals("empty") || mode.equals("all")) emptyArea();
        if (mode.equals("all")) {
            populatedArea();
            reuseArea();
        } else if (!mode.equals("empty")) {
            throw new IllegalArgumentException("Unknown mode: " + mode);
        }
        require(Device.owners.isEmpty(), "global allocation owner leak");
        System.out.println("PASS production DrawBuffers release/final-free ownership checks");
    }
}
