package net.vulkanmod.render.chunk.build.task;

/** Render-thread policy. Frame intervals include waits; they are not GPU timestamps.
 * No FPS cap, graphics adjustment, or invented thermal reading.
 */
public final class AdaptiveChunkBudget {
    private static final long MS = 1_000_000L;
    private final int maxWorkers;
    private int workerLimit;
    private long lastFrame, nextDecision;
    private double frameMs = 20.0, referenceMs = 20.0, uploadCostMs = 0.25, buildCostMs = 4.0;
    private int badWindows, goodWindows;
    public AdaptiveChunkBudget(int maxWorkers) {
        this.maxWorkers = Math.max(1, maxWorkers);
        this.workerLimit = this.maxWorkers;
    }
    public void frame(long now, int queued, int active, int completed, int thermalStatus) {
        if (lastFrame != 0) {
            double delta = (now - lastFrame) / (double) MS;
            // Ignore suspension / debugger pauses. Never infer that a long pause is heat.
            if (delta > 0 && delta < 250) {
                frameMs += (delta - frameMs) * 0.12;
                if (queued == 0 && active == 0 && completed == 0) {
                    referenceMs += (frameMs - referenceMs) * 0.08;
                } else if (frameMs < referenceMs) {
                    referenceMs += (frameMs - referenceMs) * 0.04;
                }
            }
        }
        lastFrame = now;
        if (now < nextDecision) return;
        nextDecision = now + 500 * MS;
        boolean thermalPressure = thermalStatus >= 3 && thermalStatus <= 6;
        boolean busy = queued + active + completed > 0;
        boolean pressure = busy && frameMs > Math.max(referenceMs * 1.20, referenceMs + 3.0);
        if (thermalPressure || pressure) {
            badWindows++; goodWindows = 0;
            if (badWindows >= (thermalPressure ? 1 : 2)) {
                workerLimit = Math.max(1, workerLimit - 1);
                badWindows = 0;
            }
        } else {
            badWindows = 0;
            // Do not infer recovery merely from an unavailable sensor.
            if (busy && frameMs <= Math.max(referenceMs * 1.08, referenceMs + 1.0)
                    && (thermalStatus < 0 || thermalStatus <= 1)) {
                if (++goodWindows >= 4) {
                    workerLimit = Math.min(maxWorkers, workerLimit + 1);
                    goodWindows = 0;
                }
            } else goodWindows = 0;
        }
    }
    public int workers() { return workerLimit; }
    public int queueCap() { return Math.max(4, workerLimit * 4); }
    public int completedCap() { return Math.max(4, workerLimit * 3); }
    public long snapshotBudgetNanos() { return (long)(Math.max(0.35, Math.min(2.0, referenceMs * 0.065)) * MS); }
    public int admissionCount() {
        return Math.max(1, Math.min(queueCap(), (int)Math.ceil(workerLimit * Math.min(referenceMs, 40.0) / Math.max(0.25, buildCostMs))));
    }
    public long uploadBudgetNanos(int backlog) {
        double b = Math.max(0.4, Math.min(3.0, referenceMs * 0.09));
        if (frameMs > referenceMs * 1.2) b *= 0.65;
        // A bounded backlog bonus avoids starving completed meshes.
        if (backlog >= completedCap()) b = Math.min(4.0, b * 1.5);
        return (long)(b * MS);
    }
    public int uploadCount(int backlog) {
        return Math.max(1, Math.min(16, (int)Math.ceil(uploadBudgetNanos(backlog) / (uploadCostMs * MS))));
    }
    public void uploadSample(long nanos) {
        if (nanos >= 0) uploadCostMs += (Math.max(0.01, Math.min(100, nanos / (double)MS)) - uploadCostMs) * 0.12;
    }
    public void buildSample(long nanos) {
        if (nanos >= 0) buildCostMs += (Math.max(0.01, Math.min(250, nanos / (double)MS)) - buildCostMs) * 0.10;
    }
}
